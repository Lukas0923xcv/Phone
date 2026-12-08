package io.github.lukas0923xcv.phonelauncher.ai

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Which photos of the gallery go on the sheet that Claude looks at for a wallpaper. Plain logic
 * with nothing of Android in it, so it runs in unit tests.
 */
object PhotoChoice {

    /** One photo as the gallery lists it. Dates the gallery does not know are 0. */
    class Row(
        val id: Long,
        /** Milliseconds. Missing for screenshots, downloads and pictures from chats. */
        val dateTaken: Long,
        /** Seconds. */
        val dateModified: Long,
        /** Seconds. */
        val dateAdded: Long,
        val album: String,
        val width: Int,
        val height: Int,
        /** Degrees the picture is turned when shown: 0, 90, 180 or 270. */
        val orientation: Int,
    )

    class Picked(val id: Long, val takenAt: Long, val album: String, val upright: Boolean)

    const val DAY_MS = 24 * 60 * 60 * 1000L

    /** When the photo was made, in milliseconds, from the best date the gallery has. */
    fun takenAt(row: Row): Long = when {
        row.dateTaken > 0 -> row.dateTaken
        row.dateModified > 0 -> row.dateModified * 1000
        else -> row.dateAdded * 1000
    }

    fun isUpright(width: Int, height: Int, orientation: Int): Boolean {
        val turned = ((orientation % 360) + 360) % 360 % 180 != 0
        return if (turned) width > height else height > width
    }

    /** The start of a day written as YYYY-MM-DD, in the given time zone. Null for anything else. */
    fun parseDate(text: String?, zone: TimeZone = TimeZone.getDefault()): Long? {
        val trimmed = text?.trim().orEmpty()
        if (!Regex("""\d{4}-\d{2}-\d{2}""").matches(trimmed)) return null
        return try {
            val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
            format.timeZone = zone
            format.isLenient = false
            format.parse(trimmed)?.time
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Narrows the gallery down to at most [limit] photos: inside the dates ([to] is a whole day and
     * counts fully), in the album if one is named, upright ones first, newest first. Screenshots are
     * left out unless an album was asked for: they are upright too, but rarely what someone wants
     * behind their icons.
     */
    fun choose(rows: List<Row>, from: Long?, to: Long?, album: String?, limit: Int): List<Picked> {
        val wanted = album?.trim()?.takeIf { it.isNotEmpty() }
        val upright = ArrayList<Picked>()
        val other = ArrayList<Picked>()
        val newestFirst = rows.map { it to takenAt(it) }.sortedByDescending { it.second }
        for ((row, taken) in newestFirst) {
            if (from != null && taken < from) continue
            if (to != null && taken >= to + DAY_MS) continue
            if (wanted != null) {
                if (!row.album.trim().equals(wanted, ignoreCase = true)) continue
            } else if (row.album.contains("screenshot", ignoreCase = true)) {
                continue
            }
            val picked = Picked(row.id, taken, row.album, isUpright(row.width, row.height, row.orientation))
            if (picked.upright) upright.add(picked) else other.add(picked)
            if (upright.size >= limit) break
        }
        return (upright + other).take(limit)
    }

    /**
     * The photo Claude named, as an index from 0. Claude is asked for the number alone and for 0
     * when nothing fits; a number outside the sheet counts as no choice.
     */
    fun parseAnswer(answer: String, count: Int): Int? {
        val number = Regex("""\d+""").find(answer)?.value?.toIntOrNull() ?: return null
        return if (number in 1..count) number - 1 else null
    }
}
