package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.ArrangementSpec
import io.github.lukas0923xcv.phonelauncher.settings.Prefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads what Claude put into a tool call. It is text from outside like any other: a value of the
 * wrong kind or out of range counts as not given, and [Assistant] then answers Claude in words.
 * No Android classes, so unit tests cover it.
 */
internal object ToolInput {

    /** The texts in a list, in order. Entries that are neither text nor a number, and blank ones, are left out. */
    fun strings(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            when (val value = array.opt(i)) {
                is String -> value.takeIf { it.isNotBlank() }
                is Number -> value.toString()
                else -> null
            }
        }
    }

    /** A whole number, also when it came as text or with decimals. Null when there is none. */
    fun int(json: JSONObject, name: String): Int? = toInt(json.opt(name))

    private fun toInt(value: Any?): Int? {
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        } ?: return null
        if (number.isNaN() || number < Int.MIN_VALUE || number > Int.MAX_VALUE) return null
        return number.toInt()
    }

    /** A yes or no. Null when it is neither, so that a setting is not switched off by a muddled value. */
    fun bool(json: JSONObject, name: String): Boolean? = when (val value = json.opt(name)) {
        is Boolean -> value
        is String -> when (value.trim().lowercase()) {
            "true", "on", "yes" -> true
            "false", "off", "no" -> false
            else -> null
        }
        else -> null
    }

    /** The entries of a page or of the dock: a bare ref, or an object with a ref, a folder and a position. */
    fun entries(array: JSONArray?): List<ArrangementSpec.Entry> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            when (val value = array.opt(i)) {
                is String -> value.takeIf { it.isNotBlank() }?.let { ArrangementSpec.Entry(ref = it) }
                is JSONObject -> ArrangementSpec.Entry(
                    ref = text(value, "ref"),
                    folderName = text(value, "folder"),
                    apps = value.optJSONArray("apps")?.let { strings(it) },
                    x = int(value, "x"),
                    y = int(value, "y"),
                )
                else -> null
            }
        }
    }

    fun arrangement(input: JSONObject): ArrangementSpec = ArrangementSpec(
        pages = input.optJSONArray("pages")?.let { pages ->
            (0 until pages.length()).map { p -> entries(pages.optJSONArray(p)) }
        }.orEmpty(),
        dock = entries(input.optJSONArray("dock")),
        remove = strings(input.optJSONArray("remove")).toSet(),
    )

    /** Every ref an arrangement names, each once, in the order they appear. */
    fun refsIn(spec: ArrangementSpec): List<String> =
        ((spec.pages.flatten() + spec.dock).flatMap { listOfNotNull(it.ref) + it.apps.orEmpty() } + spec.remove).distinct()

    /** Days of the week from 1 for Monday to 7 for Sunday, each once, in the order given. */
    fun days(array: JSONArray?): List<Int> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { toInt(array.opt(it)) }.filter { it in 1..7 }.distinct()
    }

    /** The length of a timer in seconds, or null when it is not between one second and 24 hours. */
    fun timerSeconds(input: JSONObject): Int? = int(input, "seconds")?.takeIf { it in 1..MAX_TIMER_SECONDS }

    /** Hour and minute of an alarm, or null when they are no time of day. */
    fun alarmTime(input: JSONObject): Pair<Int, Int>? {
        val hour = int(input, "hour") ?: return null
        val minute = int(input, "minute") ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    /**
     * The icon colour the way the settings keep it: "" for the apps' own colours, "wallpaper", or
     * #RRGGBB in capitals. Null when the text is none of these.
     */
    fun iconTint(text: String): String? {
        val value = text.trim()
        return when (value.lowercase()) {
            "original" -> ""
            "wallpaper" -> Prefs.TINT_WALLPAPER
            else -> Prefs.parseColor(value)?.let { Prefs.formatColor(it) }
        }
    }

    /** The number in a ref such as "r17" or "f17". The letter may be missing. */
    fun id(text: String, prefix: Char): Long? = text.trim().removePrefix(prefix.toString()).toLongOrNull()

    /**
     * A text, or null when it is missing, blank or an explicit null. Android's own optString turns an
     * explicit null into the word "null", which would then be searched for as an album or a title.
     */
    fun text(json: JSONObject, name: String): String? = when (val value = json.opt(name)) {
        is String -> value.takeIf { it.isNotBlank() }
        is Number -> value.toString()
        else -> null
    }

    const val MAX_TIMER_SECONDS = 86_400
}
