package io.github.lukas0923xcv.phonelauncher.settings

import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** The on and off switches of the Claude features, as the backup file carries them. */
interface ClaudeSwitches {
    var assistantEnabled: Boolean
    var autoSort: Boolean
    var cleanupEnabled: Boolean
    var askClaudeAboutUnknown: Boolean
    var localFilter: Boolean
}

/**
 * The file the user saves the arrangement to and loads it from: the arrangement itself, and next
 * to it the notification rules, the focus times and the switches of the Claude features. The API
 * key is not in it, and nothing here can reach the key. No Android class is used, so unit tests
 * can write a file and read it back.
 */
internal object BackupFile {

    /** The entry that holds everything besides the arrangement. A file without it is an arrangement alone. */
    const val EXTRAS = "claude"

    /** A larger file is no arrangement, whatever it holds. */
    const val MAX_BYTES = 2 * 1024 * 1024

    class Content(val layout: HomeLayout, val extras: JSONObject?)

    fun write(layout: HomeLayout, extras: JSONObject): String =
        JSONObject(LayoutJson.encode(layout)).put(EXTRAS, extras).toString(2)

    /** What a file holds, or null when it is no arrangement. */
    fun read(text: String?): Content? {
        if (text == null) return null
        val layout = try {
            LayoutJson.decode(text)
        } catch (e: Exception) {
            return null
        }
        val extras = try {
            JSONObject(text).optJSONObject(EXTRAS)
        } catch (e: Exception) {
            null
        }
        return Content(layout, extras)
    }

    /** Reads the text of a file, or null when it is far too large to be an arrangement. */
    fun readLimited(input: InputStream, maxBytes: Int = MAX_BYTES): String? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            buffer.write(chunk, 0, read)
            if (buffer.size() > maxBytes) return null
        }
        return buffer.toString("UTF-8")
    }

    fun extras(switches: ClaudeSwitches, rules: List<NotificationRule>, focus: List<FocusTime>): JSONObject = JSONObject()
        .put("rules", NotificationRule.listToJson(rules))
        .put("focus", FocusTime.listToJson(focus))
        .put("assistant", switches.assistantEnabled)
        .put("autoSort", switches.autoSort)
        .put("cleanup", switches.cleanupEnabled)
        .put("askClaude", switches.askClaudeAboutUnknown)
        .put("filter", switches.localFilter)

    /**
     * Takes over what [json] holds. What it does not name, or names with something that is neither
     * on nor off, stays as it is: a file from an older version knows fewer switches.
     */
    fun applyExtras(
        json: JSONObject,
        switches: ClaudeSwitches,
        setRules: (List<NotificationRule>) -> Unit,
        setFocus: (List<FocusTime>) -> Unit,
    ) {
        json.optJSONArray("rules")?.let { setRules(NotificationRule.listFromJson(it)) }
        json.optJSONArray("focus")?.let { setFocus(FocusTime.listFromJson(it)) }
        (json.opt("assistant") as? Boolean)?.let { switches.assistantEnabled = it }
        (json.opt("autoSort") as? Boolean)?.let { switches.autoSort = it }
        (json.opt("cleanup") as? Boolean)?.let { switches.cleanupEnabled = it }
        (json.opt("askClaude") as? Boolean)?.let { switches.askClaudeAboutUnknown = it }
        (json.opt("filter") as? Boolean)?.let { switches.localFilter = it }
    }
}
