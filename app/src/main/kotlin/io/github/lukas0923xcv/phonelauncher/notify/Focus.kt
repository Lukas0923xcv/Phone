package io.github.lukas0923xcv.phonelauncher.notify

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * A focus time, for example "school, Monday to Friday, 08:00 to 12:00". While it runs, its apps
 * are hidden on the home screen and in the app list, and their notifications are held back
 * until it ends.
 */
class FocusTime(
    val id: Long,
    val name: String,
    /** Minutes after midnight. An end before the start runs over midnight. */
    val start: Int,
    val end: Int,
    /** 1 is Monday, 7 is Sunday. The day a time that runs over midnight starts on. */
    val days: Set<Int>,
    val packages: Set<String>,
    val enabled: Boolean = true,
) {

    /** [day] 1 to 7 from Monday, [minute] after midnight. */
    fun isActive(day: Int, minute: Int): Boolean {
        if (!enabled || start == end) return false
        if (start < end) return day in days && minute >= start && minute < end
        // Over midnight: the evening part belongs to today, the morning part to yesterday.
        val yesterday = if (day == 1) 7 else day - 1
        return (day in days && minute >= start) || (yesterday in days && minute < end)
    }

    /** Minutes from [minute] until this focus time ends, when it is active. */
    fun minutesLeft(minute: Int): Int = if (minute < end) end - minute else MINUTES_PER_DAY - minute + end

    // Locale.ROOT: Claude reads this text too, and some languages would write it in digits of their own.
    fun describeTime(): String =
        String.format(Locale.ROOT, "%02d:%02d-%02d:%02d", start / 60, start % 60, end / 60, end % 60)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("start", start)
        .put("end", end)
        .put("days", JSONArray(days.sorted()))
        .put("packages", JSONArray(packages.sorted()))
        .put("enabled", enabled)

    fun withEnabled(on: Boolean) = FocusTime(id, name, start, end, days, packages, on)

    companion object {
        const val MINUTES_PER_DAY = 24 * 60

        fun fromJson(json: JSONObject): FocusTime? {
            val start = json.optInt("start", -1)
            val end = json.optInt("end", -1)
            if (start !in 0 until MINUTES_PER_DAY || end !in 0 until MINUTES_PER_DAY) return null
            val days = json.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it in 1..7 } }
            val packages = json.optJSONArray("packages")?.let { a -> (0 until a.length()).map { a.optString(it) } }
            return FocusTime(
                json.optLong("id"), json.optString("name"), start, end,
                days.orEmpty().toSet(), packages.orEmpty().filter { it.isNotBlank() }.toSet(), json.optBoolean("enabled", true),
            )
        }

        fun listToJson(list: List<FocusTime>): JSONArray = JSONArray().apply { list.forEach { put(it.toJson()) } }

        fun listFromJson(array: JSONArray?): List<FocusTime> {
            if (array == null) return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
        }

        /** "08:30" to 510, or null. */
        fun parseTime(text: String): Int? {
            val parts = text.trim().split(':', '.')
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
    }
}

/**
 * What the focus times mean at a given moment. The moment is passed in as a day from 1 for Monday
 * to 7 for Sunday and a minute after midnight, so that unit tests can pick any.
 */
object FocusClock {

    /** The day and the minute of [calendar], which is now unless a test says otherwise. */
    fun dayMinute(calendar: Calendar = Calendar.getInstance()): Pair<Int, Int> {
        // Calendar counts Sunday as 1. Focus times count Monday as 1.
        val day = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7 + 1
        return day to (calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE))
    }

    /** Minutes until the focus time that holds this app back ends, or null. The longest one counts. */
    fun activeFocus(list: List<FocusTime>, packageName: String, day: Int, minute: Int): Int? =
        list.filter { packageName in it.packages && it.isActive(day, minute) }.maxOfOrNull { it.minutesLeft(minute) }

    /** Packages that active focus times hide. */
    fun hidden(list: List<FocusTime>, day: Int, minute: Int): Set<String> =
        list.filter { it.isActive(day, minute) }.flatMap { it.packages }.toSet()

    /** Minutes until the next start or end of a focus time, from 1 to a whole day, or null when there are none. */
    fun minutesToNextChange(list: List<FocusTime>, minute: Int): Int? =
        list.filter { it.enabled }.flatMap { listOf(it.start, it.end) }
            .map { (it - minute + FocusTime.MINUTES_PER_DAY) % FocusTime.MINUTES_PER_DAY }
            .map { if (it == 0) FocusTime.MINUTES_PER_DAY else it }
            .minOrNull()
}
