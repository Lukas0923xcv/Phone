package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import io.github.lukas0923xcv.phonelauncher.settings.LauncherSettings
import org.json.JSONArray
import org.json.JSONObject

/**
 * The settings as they were before a change, written into the history, and the way back. No
 * Android class is used here, so unit tests can play an Undo through.
 */
internal object SettingsRecord {

    fun snapshot(settings: LauncherSettings, rules: List<NotificationRule>, focus: List<FocusTime>): JSONObject =
        JSONObject()
            .put("iconSize", settings.iconSizeDp)
            .put("labels", settings.showLabels)
            .put("iconPack", settings.iconPack ?: "")
            .put("iconTint", settings.iconTint ?: "")
            .put("hidden", JSONArray(settings.hiddenApps.toList()))
            .put("swipeDown", settings.swipeDownNotifications)
            .put("keyboard", settings.keyboardOnDrawerOpen)
            .put("autoSort", settings.autoSort)
            .put("rules", NotificationRule.listToJson(rules))
            .put("focus", FocusTime.listToJson(focus))

    /**
     * Puts back what [json] holds. What it does not name stays as it is: entries written by an
     * older version of the app know fewer settings.
     */
    fun restore(
        json: JSONObject,
        settings: LauncherSettings,
        setRules: (List<NotificationRule>) -> Unit,
        setFocus: (List<FocusTime>) -> Unit,
    ) {
        if (json.has("iconSize")) settings.iconSizeDp = json.optInt("iconSize")
        if (json.has("labels")) settings.showLabels = json.optBoolean("labels")
        if (json.has("iconPack")) settings.iconPack = json.optString("iconPack").ifEmpty { null }
        if (json.has("iconTint")) settings.iconTint = json.optString("iconTint").ifEmpty { null }
        json.optJSONArray("hidden")?.let { a -> settings.hiddenApps = (0 until a.length()).map { a.optString(it) }.toSet() }
        if (json.has("swipeDown")) settings.swipeDownNotifications = json.optBoolean("swipeDown")
        if (json.has("keyboard")) settings.keyboardOnDrawerOpen = json.optBoolean("keyboard")
        if (json.has("autoSort")) settings.autoSort = json.optBoolean("autoSort")
        json.optJSONArray("rules")?.let { setRules(NotificationRule.listFromJson(it)) }
        json.optJSONArray("focus")?.let { setFocus(FocusTime.listFromJson(it)) }
    }

    /** Carries out a change of settings that the user applied. Only what the change names is touched. */
    fun apply(change: PlannedAction.ChangeSettings, layout: HomeLayout, settings: LauncherSettings) {
        if (change.columns != null || change.rows != null || change.dockSlots != null) {
            layout.resize(change.columns ?: layout.columns, change.rows ?: layout.rows, change.dockSlots ?: layout.dockSlots)
            layout.trimEmptyPages()
        }
        change.iconSize?.let { settings.iconSizeDp = it }
        change.showLabels?.let { settings.showLabels = it }
        change.iconPack?.let { settings.iconPack = it.ifEmpty { null } }
        change.iconTint?.let { settings.iconTint = it.ifEmpty { null } }
        change.swipeDown?.let { settings.swipeDownNotifications = it }
        change.keyboard?.let { settings.keyboardOnDrawerOpen = it }
    }

    /** The list of hidden apps after hiding or showing [keys]. */
    fun hidden(current: Set<String>, keys: Collection<String>, hide: Boolean): Set<String> =
        if (hide) current + keys else current - keys.toSet()

    /** The focus times after one was made or changed. One with the same id, or the one it replaces, goes. */
    fun withFocus(current: List<FocusTime>, focus: FocusTime, replaces: Long?): List<FocusTime> =
        current.filter { it.id != focus.id && it.id != replaces } + focus
}
