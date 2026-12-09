package io.github.lukas0923xcv.phonelauncher.ai

import android.content.Context
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What the Claude features keep on the phone: the notification rules, the focus times, the list
 * of cleaned-up notifications and the history of changes Claude made. Each is a small JSON file in
 * the app's private storage. Called from the main thread and from the notification service.
 */
class ClaudeData internal constructor(
    private val dir: File,
    /** Runs a piece of code on the main thread. */
    private val onMain: (Runnable) -> Unit,
) {

    constructor(context: Context) : this(File(context.applicationContext.filesDir, "claude"), MainThread::post)

    private val rulesFile = File(dir, "rules.json")
    private val focusFile = File(dir, "focus.json")
    private val cleanedFile = File(dir, "cleaned.json")
    private val historyFile = File(dir, "history.json")

    /** Called on the main thread after rules or focus times changed. */
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    // Notification rules

    // Rules and focus times are read for every notification and every return to the home screen,
    // so they are kept in memory after the first read.
    private var rulesCache: List<NotificationRule>? = null
    private var focusCache: List<FocusTime>? = null

    @Synchronized
    fun rules(): List<NotificationRule> =
        rulesCache ?: NotificationRule.listFromJson(readArray(rulesFile)).also { rulesCache = it }

    @Synchronized
    fun setRules(rules: List<NotificationRule>) {
        rulesCache = rules.toList()
        writeArray(rulesFile, NotificationRule.listToJson(rules))
        changed()
    }

    @Synchronized
    fun nextId(): Long = System.currentTimeMillis()

    // Focus times

    @Synchronized
    fun focusTimes(): List<FocusTime> =
        focusCache ?: FocusTime.listFromJson(readArray(focusFile)).also { focusCache = it }

    @Synchronized
    fun setFocusTimes(list: List<FocusTime>) {
        focusCache = list.toList()
        writeArray(focusFile, FocusTime.listToJson(list))
        changed()
    }

    // Cleaned-up notifications, kept for 24 hours

    class Cleaned(
        val time: Long,
        val key: String,
        val packageName: String,
        val appLabel: String,
        val title: String,
        val text: String,
        /** "rule", "filter", "claude" or "focus". */
        val reason: String,
    )

    @Synchronized
    fun cleaned(now: Long = System.currentTimeMillis()): List<Cleaned> {
        val array = readArray(cleanedFile) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            .map {
                Cleaned(
                    it.optLong("time"), it.optString("key"), it.optString("package"), it.optString("app"),
                    it.optString("title"), it.optString("text"), it.optString("reason"),
                )
            }
            .filter { now - it.time < DAY_MS }
            .sortedByDescending { it.time }
    }

    @Synchronized
    fun addCleaned(entry: Cleaned) {
        val kept = (listOf(entry) + cleaned()).take(MAX_CLEANED)
        val array = JSONArray()
        for (c in kept) {
            array.put(
                JSONObject().put("time", c.time).put("key", c.key).put("package", c.packageName).put("app", c.appLabel)
                    .put("title", c.title).put("text", c.text).put("reason", c.reason),
            )
        }
        writeArray(cleanedFile, array)
    }

    // History of changes Claude made, each with what it takes to undo it

    class Change(val time: Long, val description: String, val layoutBefore: String, val settingsBefore: JSONObject)

    @Synchronized
    fun history(): List<Change> {
        val array = readArray(historyFile) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map {
            Change(
                it.optLong("time"), it.optString("description"), it.optString("layout"),
                it.optJSONObject("settings") ?: JSONObject(),
            )
        }.sortedByDescending { it.time }
    }

    /**
     * Stores the change and returns the time it is kept under. Undo finds an entry by its time, so
     * a change that comes in the same millisecond as one already kept moves to the next free
     * millisecond instead of sharing it. Otherwise one Undo would take both away.
     */
    @Synchronized
    fun addChange(change: Change): Long {
        val before = history()
        var time = change.time
        while (before.any { it.time == time }) time++
        val stored = if (time == change.time) change else Change(time, change.description, change.layoutBefore, change.settingsBefore)
        val kept = (listOf(stored) + before).take(MAX_HISTORY)
        val array = JSONArray()
        for (c in kept) {
            array.put(
                JSONObject().put("time", c.time).put("description", c.description).put("layout", c.layoutBefore)
                    .put("settings", c.settingsBefore),
            )
        }
        writeArray(historyFile, array)
        return time
    }

    @Synchronized
    fun removeChange(time: Long) {
        val kept = history().filter { it.time != time }
        val array = JSONArray()
        for (c in kept) {
            array.put(
                JSONObject().put("time", c.time).put("description", c.description).put("layout", c.layoutBefore)
                    .put("settings", c.settingsBefore),
            )
        }
        writeArray(historyFile, array)
    }

    // Files

    private fun readArray(file: File): JSONArray? = try {
        if (file.exists()) JSONArray(file.readText(Charsets.UTF_8)) else null
    } catch (e: Exception) {
        null
    }

    private fun writeArray(file: File, array: JSONArray) {
        try {
            dir.mkdirs()
            val temp = File(dir, file.name + ".tmp")
            temp.writeText(array.toString(), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        } catch (e: Exception) {
            // A full storage loses this one entry. The launcher itself keeps working.
        }
    }

    private fun changed() {
        onMain(Runnable { listeners.forEach { it() } })
    }

    companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val MAX_CLEANED = 400
        const val MAX_HISTORY = 20
    }
}

/** Kept apart from [ClaudeData] so that the files can be read and written without a phone. */
private object MainThread {
    fun post(run: Runnable) {
        android.os.Handler(android.os.Looper.getMainLooper()).post(run)
    }
}
