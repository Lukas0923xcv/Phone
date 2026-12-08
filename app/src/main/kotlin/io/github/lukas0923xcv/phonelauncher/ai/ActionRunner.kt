package io.github.lukas0923xcv.phonelauncher.ai

import android.Manifest
import android.app.Activity
import android.app.WallpaperManager
import android.content.Intent
import android.provider.AlarmClock
import android.util.Log
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.ArrangementBuilder
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Carries out what the user applied. Every change to the home screen, the settings, the rules or
 * the focus times is recorded first, so the history can take it back.
 */
class ActionRunner(private val activity: Activity, private val app: LauncherApp, private val onLayoutChanged: () -> Unit) {

    /** Runs the actions. Returns false when nothing could be done. */
    fun run(actions: List<PlannedAction>): Boolean {
        // What "undo the last change" means, taken before this run adds its own record.
        val lastChange = app.claude.history().firstOrNull()
        val recordable = actions.filter { it.changesState() }
        if (recordable.isNotEmpty()) {
            val description = recordable.joinToString("; ") { it.describe(activity) }
            app.claude.addChange(
                ClaudeData.Change(System.currentTimeMillis(), description, LayoutJson.encode(app.layouts.layout), settingsSnapshot()),
            )
        }
        var layoutChanged = false
        var any = false
        for (action in actions) {
            try {
                when (action) {
                    is PlannedAction.Arrange -> {
                        arrange(action)
                        layoutChanged = true
                    }
                    is PlannedAction.Launch -> app.apps.launch(action.entry, null, null)
                    is PlannedAction.OpenSettings -> start(Intent(action.action))
                    is PlannedAction.Timer -> start(
                        Intent(AlarmClock.ACTION_SET_TIMER)
                            .putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            .apply { action.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) } },
                    )
                    is PlannedAction.Alarm -> start(
                        Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, action.hour)
                            .putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            .apply {
                                action.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
                                // Calendar numbers Sunday 1 and Monday 2.
                                if (action.days.isNotEmpty()) putIntegerArrayListExtra(
                                    AlarmClock.EXTRA_DAYS, ArrayList(action.days.map { it % 7 + 1 }),
                                )
                            },
                    )
                    is PlannedAction.ChangeSettings -> {
                        changeSettings(action)
                        layoutChanged = true
                    }
                    is PlannedAction.HideApps -> {
                        val keys = action.entries.map { it.key }
                        app.prefs.hiddenApps = if (action.hidden) app.prefs.hiddenApps + keys else app.prefs.hiddenApps - keys.toSet()
                    }
                    is PlannedAction.Wallpaper -> setWallpaper(action)
                    PlannedAction.RequestPhotoAccess ->
                        activity.requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES), REQUEST_PHOTOS)
                    is PlannedAction.AddRule -> app.claude.setRules(app.claude.rules() + action.rule)
                    is PlannedAction.DeleteRule -> app.claude.setRules(app.claude.rules().filter { it.id != action.rule.id })
                    is PlannedAction.SetFocus -> app.claude.setFocusTimes(
                        app.claude.focusTimes().filter { it.id != action.focus.id && it.id != action.replaces } + action.focus,
                    )
                    is PlannedAction.DeleteFocus ->
                        app.claude.setFocusTimes(app.claude.focusTimes().filter { it.id != action.focus.id })
                    is PlannedAction.SetAutoSort -> app.prefs.autoSort = action.on
                    PlannedAction.UndoLast -> {
                        lastChange?.let { undo(it) }
                        layoutChanged = true
                    }
                }
                any = true
            } catch (e: Exception) {
                Log.w(TAG, "could not apply ${action.javaClass.simpleName}", e)
            }
        }
        if (layoutChanged) {
            app.layouts.save()
            onLayoutChanged()
        }
        return any
    }

    /** Brings back the home screen, settings, rules and focus times from before a change. */
    fun undo(change: ClaudeData.Change) {
        try {
            app.layouts.replaceWith(LayoutJson.decode(change.layoutBefore))
        } catch (e: Exception) {
            Log.w(TAG, "the arrangement before the change could not be read", e)
        }
        restoreSettings(change.settingsBefore)
        app.claude.removeChange(change.time)
        app.layouts.save()
        onLayoutChanged()
    }

    private fun PlannedAction.changesState(): Boolean = when (this) {
        is PlannedAction.Launch, is PlannedAction.OpenSettings, is PlannedAction.Timer, is PlannedAction.Alarm,
        is PlannedAction.Wallpaper, PlannedAction.RequestPhotoAccess, PlannedAction.UndoLast -> false
        else -> true
    }

    private fun arrange(action: PlannedAction.Arrange) {
        val layout = app.layouts.layout
        val live: MutableSet<HomeItem> = Collections.newSetFromMap(IdentityHashMap())
        live.addAll(layout.allItemsDeep())
        val byKey = layout.allItemsDeep().filterIsInstance<AppItem>()
            .associateBy { AppEntry.keyOf(it.packageName, it.className, it.userSerial) }
        ArrangementBuilder.apply(layout, action.spec) { ref ->
            when (val target = action.refs[ref]) {
                is Assistant.Ref.Item -> target.item.takeIf { it in live }
                is Assistant.Ref.App -> byKey[target.entry.key] ?: AppItem(
                    target.entry.component.packageName, target.entry.component.className,
                    target.entry.userSerial, target.entry.label,
                )
                else -> null
            }
        }
    }

    private fun changeSettings(action: PlannedAction.ChangeSettings) {
        val layout = app.layouts.layout
        if (action.columns != null || action.rows != null || action.dockSlots != null) {
            layout.resize(action.columns ?: layout.columns, action.rows ?: layout.rows, action.dockSlots ?: layout.dockSlots)
            layout.trimEmptyPages()
        }
        val prefs = app.prefs
        action.iconSize?.let { prefs.iconSizeDp = it }
        action.showLabels?.let { prefs.showLabels = it }
        action.iconPack?.let { prefs.iconPack = it.ifEmpty { null } }
        action.iconColor?.let { prefs.iconColor = it.ifEmpty { null } }
        action.swipeDown?.let { prefs.swipeDownNotifications = it }
        action.keyboard?.let { prefs.keyboardOnDrawerOpen = it }
    }

    private fun setWallpaper(action: PlannedAction.Wallpaper) {
        val which = when (action.target) {
            "lock" -> WallpaperManager.FLAG_LOCK
            "both" -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
            else -> WallpaperManager.FLAG_SYSTEM
        }
        val context = activity.applicationContext
        // Decoding and scaling a large photo takes a moment. The home screen stays responsive meanwhile.
        Thread {
            val ok = try {
                context.contentResolver.openInputStream(action.uri)?.use {
                    WallpaperManager.getInstance(context).setStream(it, null, true, which)
                } != null
            } catch (e: Exception) {
                Log.w(TAG, "cannot set the wallpaper", e)
                false
            }
            activity.runOnUiThread {
                Toast.makeText(context, if (ok) R.string.wallpaper_set else R.string.wallpaper_failed, Toast.LENGTH_SHORT).show()
                // Label colours and icons that follow the wallpaper's colour are worked out again.
                if (ok && !activity.isDestroyed) onLayoutChanged()
            }
        }.start()
    }

    private fun start(intent: Intent) {
        activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun settingsSnapshot(): JSONObject {
        val prefs = app.prefs
        return JSONObject()
            .put("iconSize", prefs.iconSizeDp)
            .put("labels", prefs.showLabels)
            .put("iconPack", prefs.iconPack ?: "")
            .put("iconColor", prefs.iconColor ?: "")
            .put("hidden", JSONArray(prefs.hiddenApps.toList()))
            .put("swipeDown", prefs.swipeDownNotifications)
            .put("keyboard", prefs.keyboardOnDrawerOpen)
            .put("autoSort", prefs.autoSort)
            .put("rules", NotificationRule.listToJson(app.claude.rules()))
            .put("focus", FocusTime.listToJson(app.claude.focusTimes()))
    }

    private fun restoreSettings(json: JSONObject) {
        val prefs = app.prefs
        if (json.has("iconSize")) prefs.iconSizeDp = json.optInt("iconSize")
        if (json.has("labels")) prefs.showLabels = json.optBoolean("labels")
        if (json.has("iconPack")) prefs.iconPack = json.optString("iconPack").ifEmpty { null }
        if (json.has("iconColor")) prefs.iconColor = json.optString("iconColor").ifEmpty { null }
        json.optJSONArray("hidden")?.let { a -> prefs.hiddenApps = (0 until a.length()).map { a.optString(it) }.toSet() }
        if (json.has("swipeDown")) prefs.swipeDownNotifications = json.optBoolean("swipeDown")
        if (json.has("keyboard")) prefs.keyboardOnDrawerOpen = json.optBoolean("keyboard")
        if (json.has("autoSort")) prefs.autoSort = json.optBoolean("autoSort")
        json.optJSONArray("rules")?.let { app.claude.setRules(NotificationRule.listFromJson(it)) }
        json.optJSONArray("focus")?.let { app.claude.setFocusTimes(FocusTime.listFromJson(it)) }
    }

    companion object {
        private const val TAG = "PhoneLauncher"
        const val REQUEST_PHOTOS = 401
    }
}
