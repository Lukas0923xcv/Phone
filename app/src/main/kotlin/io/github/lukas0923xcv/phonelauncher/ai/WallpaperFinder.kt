package io.github.lukas0923xcv.phonelauncher.ai

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.provider.MediaStore
import android.util.Base64
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Finds a photo for the wallpaper. The phone narrows the gallery down first (date range, album,
 * upright photos first), then one sheet of up to 20 numbered previews goes to the fast model in a
 * single request, which names the photo that fits the user's words best.
 */
class WallpaperFinder(private val context: Context) {

    class Found(val uri: Uri, val takenAt: Long, val album: String)

    private class Candidate(val uri: Uri, val takenAt: Long, val album: String, val upright: Boolean)

    fun hasAccess(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED

    /** The names of the photo albums, for Claude to choose from. Empty without photo access. */
    fun albums(): List<String> {
        if (!hasAccess()) return emptyList()
        val names = LinkedHashSet<String>()
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                while (c.moveToNext() && names.size < MAX_ALBUMS) c.getString(0)?.let { names.add(it) }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return names.toList()
    }

    /** Blocks on the network. Returns null when no photo fits. */
    fun find(client: ClaudeClient, description: String, from: String?, to: String?, album: String?): Found? {
        val candidates = candidates(from, to, album)
        if (candidates.isEmpty()) return null
        val sheet = contactSheet(candidates)
        val prompt = "These are ${candidates.size} photos, numbered in their top left corners. " +
            "Which one fits this request for a phone wallpaper best: \"$description\"? " +
            "A wallpaper is upright and has a calm area where icons can sit. " +
            "Answer with the number only, or 0 if none of them fits."
        val content = JSONArray()
            .put(
                JSONObject().put("type", "image").put(
                    "source",
                    JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", sheet),
                ),
            )
            .put(JSONObject().put("type", "text").put("text", prompt))
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", content))
        val answer = ClaudeClient.textOf(
            client.send(ClaudeClient.Model.FAST, "You pick photos for a phone's wallpaper.", messages),
        )
        val number = Regex("""\d+""").find(answer)?.value?.toIntOrNull() ?: return null
        val chosen = candidates.getOrNull(number - 1) ?: return null
        return Found(chosen.uri, chosen.takenAt, chosen.album)
    }

    private fun candidates(from: String?, to: String?, album: String?): List<Candidate> {
        val selection = ArrayList<String>()
        val args = ArrayList<String>()
        parseDate(from)?.let {
            selection += "${MediaStore.Images.Media.DATE_TAKEN} >= ?"
            args += it.toString()
        }
        parseDate(to)?.let {
            selection += "${MediaStore.Images.Media.DATE_TAKEN} < ?"
            args += (it + DAY_MS).toString()
        }
        if (!album.isNullOrBlank()) {
            selection += "${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} = ?"
            args += album
        }
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.ORIENTATION,
        )
        val upright = ArrayList<Candidate>()
        val other = ArrayList<Candidate>()
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection,
                selection.joinToString(" AND ").ifEmpty { null }, args.toTypedArray().ifEmpty { null },
                "${MediaStore.Images.Media.DATE_TAKEN} DESC",
            )?.use { c ->
                var seen = 0
                while (c.moveToNext() && seen < MAX_SCANNED && upright.size < SHEET_SIZE) {
                    seen++
                    val id = c.getLong(0)
                    val width = c.getInt(3)
                    val height = c.getInt(4)
                    // Screenshots are upright too, but rarely what someone wants behind their icons.
                    val bucket = c.getString(2).orEmpty()
                    if (bucket.contains("screenshot", ignoreCase = true) && album.isNullOrBlank()) continue
                    val rotated = c.getInt(5) % 180 != 0
                    val isUpright = if (rotated) width > height else height > width
                    val candidate = Candidate(
                        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                        c.getLong(1), bucket, isUpright,
                    )
                    if (isUpright) upright.add(candidate) else if (other.size < SHEET_SIZE) other.add(candidate)
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return (upright + other).take(SHEET_SIZE)
    }

    /** Up to 20 previews in a grid of five columns, each with its number. Returned as base64 JPEG. */
    private fun contactSheet(candidates: List<Candidate>): String {
        val columns = 5
        val rows = (candidates.size + columns - 1) / columns
        val sheet = Bitmap.createBitmap(columns * CELL, rows * CELL, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.DKGRAY)
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f
            isFakeBoldText = true
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }
        val box = Paint().apply { color = 0xAA000000.toInt() }
        candidates.forEachIndexed { index, candidate ->
            val left = (index % columns) * CELL
            val top = (index / columns) * CELL
            try {
                val thumb = context.contentResolver.loadThumbnail(candidate.uri, Size(CELL, CELL), null)
                val scale = minOf(CELL.toFloat() / thumb.width, CELL.toFloat() / thumb.height)
                val w = (thumb.width * scale).toInt()
                val h = (thumb.height * scale).toInt()
                val dx = left + (CELL - w) / 2
                val dy = top + (CELL - h) / 2
                canvas.drawBitmap(thumb, null, Rect(dx, dy, dx + w, dy + h), null)
                thumb.recycle()
            } catch (e: Exception) {
                // A photo without a preview stays a grey square. Its number still counts.
            }
            canvas.drawRect(left.toFloat(), top.toFloat(), left + 64f, top + 52f, box)
            canvas.drawText("${index + 1}", left + 8f, top + 42f, label)
        }
        val out = ByteArrayOutputStream()
        sheet.compress(Bitmap.CompressFormat.JPEG, 80, out)
        sheet.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun parseDate(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        return try {
            SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(text.trim())?.time
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        const val SHEET_SIZE = 20
        const val CELL = 256
        const val MAX_SCANNED = 600
        const val MAX_ALBUMS = 30
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
