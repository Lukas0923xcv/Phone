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
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Finds a photo for the wallpaper. The phone narrows the gallery down first (date range, album,
 * upright photos first), then one sheet of up to 20 numbered previews goes to the fast model in a
 * single request, which names the photo that fits the user's words best.
 */
class WallpaperFinder(private val context: Context) {

    class Found(val uri: Uri, val takenAt: Long, val album: String)

    private class Candidate(val uri: Uri, val takenAt: Long, val album: String, val upright: Boolean)

    /** True when the launcher may read photos: all of them, or the ones the user picked for it. */
    fun hasAccess(): Boolean = hasFullAccess() || hasPartialAccess()

    fun hasFullAccess(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED

    /** Android 14 and newer let the user hand over single photos instead of the whole gallery. */
    fun hasPartialAccess(): Boolean = Build.VERSION.SDK_INT >= 34 && !hasFullAccess() &&
        context.checkSelfPermission(PERMISSION_SELECTED_PHOTOS) == PackageManager.PERMISSION_GRANTED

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
        val chosen = PhotoChoice.parseAnswer(answer, candidates.size)?.let { candidates[it] } ?: return null
        return Found(chosen.uri, chosen.takenAt, chosen.album)
    }

    private fun candidates(from: String?, to: String?, album: String?): List<Candidate> {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.ORIENTATION,
        )
        val rows = ArrayList<PhotoChoice.Row>()
        try {
            // Many pictures have no date taken, so the dates are compared here and not in the query.
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, null, null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                while (c.moveToNext() && rows.size < MAX_SCANNED) {
                    rows.add(
                        PhotoChoice.Row(
                            c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getString(4).orEmpty(),
                            c.getInt(5), c.getInt(6), c.getInt(7),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return PhotoChoice.choose(rows, PhotoChoice.parseDate(from), PhotoChoice.parseDate(to), album, SHEET_SIZE).map {
            Candidate(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it.id), it.takenAt, it.album, it.upright)
        }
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

    companion object {
        /** Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, which only exists from Android 14 on. */
        const val PERMISSION_SELECTED_PHOTOS = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

        /** What to ask Android for. Asking for both lets the user choose between all photos and some. */
        fun permissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= 34) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, PERMISSION_SELECTED_PHOTOS)
            else arrayOf(Manifest.permission.READ_MEDIA_IMAGES)

        private const val SHEET_SIZE = 20
        private const val CELL = 256
        private const val MAX_SCANNED = 5000
        private const val MAX_ALBUMS = 30
    }
}
