package io.github.lukas0923xcv.phonelauncher.ai

import java.text.SimpleDateFormat
import java.util.Calendar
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
     * The start of the day after the one that starts at [dayStart]. A day has 23 or 25 hours when
     * the clocks change, so this asks the calendar instead of adding 24 hours.
     */
    fun nextDay(dayStart: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val calendar = Calendar.getInstance(zone, Locale.ROOT)
        calendar.timeInMillis = dayStart
        calendar.add(Calendar.DAY_OF_MONTH, 1)
        return calendar.timeInMillis
    }

    /**
     * Narrows the gallery down to at most [limit] photos: inside the dates ([to] is a whole day and
     * counts fully), in the album if one is named, upright ones first, newest first. Screenshots are
     * left out unless an album was asked for: they are upright too, but rarely what someone wants
     * behind their icons.
     */
    fun choose(
        rows: List<Row>,
        from: Long?,
        to: Long?,
        album: String?,
        limit: Int,
        zone: TimeZone = TimeZone.getDefault(),
    ): List<Picked> {
        val wanted = album?.trim()?.takeIf { it.isNotEmpty() }
        val end = to?.let { nextDay(it, zone) }
        val upright = ArrayList<Picked>()
        val other = ArrayList<Picked>()
        val newestFirst = rows.map { it to takenAt(it) }.sortedByDescending { it.second }
        for ((row, taken) in newestFirst) {
            if (from != null && taken < from) continue
            if (end != null && taken >= end) continue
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

    const val SYSTEM = "You pick photos for a phone's wallpaper."

    /** The question that goes to Claude with the sheet of [count] numbered previews. */
    fun prompt(count: Int, description: String): String =
        "These are $count photos, numbered in their top left corners. " +
            "Which one fits this request for a phone wallpaper best: \"$description\"? " +
            "A wallpaper is upright and has a calm area where icons can sit. " +
            "Answer with the number only, or 0 if none of them fits."

    /** The sheet has five previews in a row. */
    const val SHEET_COLUMNS = 5

    fun sheetRows(count: Int): Int = (count + SHEET_COLUMNS - 1) / SHEET_COLUMNS

    /** Left and top of the cell of the preview with this index, for cells of [cell] pixels. */
    fun sheetCell(index: Int, cell: Int): Pair<Int, Int> = (index % SHEET_COLUMNS) * cell to (index / SHEET_COLUMNS) * cell

    /**
     * Where a preview of [width] by [height] pixels sits inside its cell: as large as fits, with
     * its proportions kept, in the middle. Returns left, top, right and bottom, counted from the
     * cell's corner. Null for a preview without a size.
     */
    fun fitInCell(width: Int, height: Int, cell: Int): IntArray? {
        if (width <= 0 || height <= 0 || cell <= 0) return null
        val scale = minOf(cell.toFloat() / width, cell.toFloat() / height)
        val w = (width * scale).toInt().coerceIn(1, cell)
        val h = (height * scale).toInt().coerceIn(1, cell)
        val left = (cell - w) / 2
        val top = (cell - h) / 2
        return intArrayOf(left, top, left + w, top + h)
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
