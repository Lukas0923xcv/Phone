package io.github.lukas0923xcv.phonelauncher.settings

import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ai.ActionRunner
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.notify.CleanupService
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationFacts
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import io.github.lukas0923xcv.phonelauncher.ui.PlainEditText
import io.github.lukas0923xcv.phonelauncher.ui.dp
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * The Claude and notification sections of the settings screen. The rules and focus times are made
 * by talking to Claude in the bar on the home screen; here they can be read, switched and deleted.
 */
class ClaudeSettings(private val screen: SettingsActivity) {

    private val app by lazy { screen.launcherApp }
    private lateinit var keyValue: TextView
    private lateinit var barSwitch: Switch
    private lateinit var autoSortSwitch: Switch
    private lateinit var historyValue: TextView
    private lateinit var cleanupSwitch: Switch
    private lateinit var cleanupStatus: TextView
    private lateinit var askSwitch: Switch
    private lateinit var filterSwitch: Switch
    private lateinit var filterStatus: TextView
    private lateinit var rulesValue: TextView
    private lateinit var cleanedValue: TextView
    private lateinit var focusValue: TextView

    fun build(column: LinearLayout) {
        val prefs = app.prefs
        column.addView(screen.header(R.string.settings_claude))
        column.addView(screen.note(R.string.settings_claude_note))
        keyValue = screen.valueRow(column, R.string.settings_api_key) { editKey() }
        barSwitch = screen.switchRow(R.string.settings_claude_bar, prefs.assistantEnabled) { on ->
            prefs.assistantEnabled = on
            if (on && !app.apiKey.hasKey) editKey()
        }
        column.addView(barSwitch)
        autoSortSwitch = screen.switchRow(R.string.settings_auto_sort, prefs.autoSort) { on ->
            prefs.autoSort = on
            if (on && !app.apiKey.hasKey) editKey()
        }
        column.addView(autoSortSwitch)
        historyValue = screen.valueRow(column, R.string.settings_history) { showHistory() }

        column.addView(screen.header(R.string.settings_notifications))
        cleanupSwitch = screen.switchRow(R.string.settings_cleanup, prefs.cleanupEnabled) { on ->
            prefs.cleanupEnabled = on
            if (on && !CleanupService.hasAccess(screen)) showAccessSetup()
            refresh()
        }
        column.addView(cleanupSwitch)
        cleanupStatus = screen.note(R.string.settings_cleanup_no_access).apply {
            setOnClickListener {
                if (!CleanupService.hasAccess(screen)) {
                    showAccessSetup()
                } else if (!CleanupService.isConnected) {
                    CleanupService.ensureConnected(screen)
                    screen.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } else {
                    refresh()
                }
            }
        }
        column.addView(cleanupStatus)
        filterSwitch = screen.switchRow(R.string.settings_local_filter, prefs.localFilter) { on ->
            prefs.localFilter = on
            refresh()
        }
        column.addView(filterSwitch)
        filterStatus = screen.note(R.string.settings_local_filter_note).apply { setOnClickListener { forgetFilter() } }
        column.addView(filterStatus)
        askSwitch = screen.switchRow(R.string.settings_ask_claude, prefs.askClaudeAboutUnknown) { on ->
            prefs.askClaudeAboutUnknown = on
            if (on && !app.apiKey.hasKey) editKey()
        }
        column.addView(askSwitch)
        column.addView(screen.note(R.string.settings_protected_note))
        rulesValue = screen.valueRow(column, R.string.settings_rules) { showRules() }
        cleanedValue = screen.valueRow(column, R.string.settings_cleaned) { showCleaned() }
        focusValue = screen.valueRow(column, R.string.settings_focus) { showFocusTimes() }
    }

    fun refresh() {
        val prefs = app.prefs
        keyValue.setText(if (app.apiKey.hasKey) R.string.settings_api_key_set else R.string.settings_api_key_none)
        screen.setQuietly(barSwitch, prefs.assistantEnabled)
        screen.setQuietly(autoSortSwitch, prefs.autoSort)
        screen.setQuietly(cleanupSwitch, prefs.cleanupEnabled)
        screen.setQuietly(askSwitch, prefs.askClaudeAboutUnknown)
        screen.setQuietly(filterSwitch, prefs.localFilter)
        val learned = app.localFilter.learnedCount()
        filterStatus.text = screen.getString(
            if (app.localFilter.isReady()) R.string.settings_local_filter_ready else R.string.settings_local_filter_learning,
            learned,
        )
        historyValue.text = count(app.claude.history().size)
        cleanupStatus.visibility = if (prefs.cleanupEnabled) View.VISIBLE else View.GONE
        if (prefs.cleanupEnabled) {
            CleanupService.ensureConnected(screen)
            cleanupStatus.text = when {
                !CleanupService.hasAccess(screen) -> screen.getString(R.string.settings_cleanup_no_access)
                !CleanupService.isConnected -> screen.getString(R.string.settings_cleanup_not_connected)
                else -> screen.getString(
                    R.string.settings_cleanup_connected,
                    CleanupService.seen.get(), CleanupService.swiped.get(), CleanupService.opened.get(),
                )
            }
        }
        rulesValue.text = count(app.claude.rules().size)
        cleanedValue.text = count(app.claude.cleaned().size)
        focusValue.text = count(app.claude.focusTimes().size)
    }

    private fun count(n: Int) = if (n == 0) screen.getString(R.string.none) else n.toString()

    // API key

    private fun editKey() {
        val builder = AlertDialog.Builder(screen)
        val input = PlainEditText(builder.context)
        input.isSingleLine = true
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.setHint(R.string.settings_api_key_hint)
        val frame = FrameLayout(builder.context)
        frame.setPadding(screen.dp(20), screen.dp(8), screen.dp(20), 0)
        frame.addView(input, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        builder.setTitle(R.string.settings_api_key)
            .setMessage(R.string.settings_api_key_text)
            .setView(frame)
            .setPositiveButton(R.string.save) { _, _ ->
                val key = input.text.toString().trim()
                if (key.startsWith("sk-ant-") && key.length > 20) {
                    val saved = try {
                        app.apiKey.write(key)
                        true
                    } catch (e: Exception) {
                        false
                    }
                    toast(if (saved) R.string.settings_api_key_saved else R.string.settings_api_key_failed)
                } else if (key.isNotEmpty()) {
                    toast(R.string.settings_api_key_invalid)
                }
                refresh()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> refresh() }
        if (app.apiKey.hasKey) {
            builder.setNeutralButton(R.string.remove) { _, _ ->
                app.apiKey.clear()
                refresh()
            }
        }
        builder.setOnCancelListener { refresh() }
        builder.show()
    }

    // History

    private fun showHistory() {
        val history = app.claude.history()
        if (history.isEmpty()) {
            message(R.string.settings_history, R.string.settings_history_none)
            return
        }
        val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val labels = history.map { format.format(Date(it.time)) + "\n" + it.description }.toTypedArray()
        AlertDialog.Builder(screen)
            .setTitle(R.string.settings_history)
            .setItems(labels) { _, which ->
                val change = history[which]
                AlertDialog.Builder(screen)
                    .setTitle(R.string.assistant_undo)
                    .setMessage(screen.getString(R.string.settings_undo_confirm, change.description))
                    .setPositiveButton(R.string.assistant_undo) { _, _ ->
                        ActionRunner(screen, app) { app.layouts.notifyChangedElsewhere() }.undo(change)
                        toast(R.string.assistant_undone)
                        refresh()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Notification access

    /**
     * Android 13 and newer block notification access for apps that were not installed from a
     * store until the user allows restricted settings in the app info.
     */
    private fun showAccessSetup() {
        AlertDialog.Builder(screen)
            .setTitle(R.string.settings_cleanup)
            .setMessage(R.string.settings_access_text)
            .setPositiveButton(R.string.settings_open_access) { _, _ ->
                screen.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            .setNeutralButton(R.string.app_info) { _, _ ->
                screen.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", screen.packageName, null)))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Rules

    private fun showRules() {
        val rules = app.claude.rules()
        if (rules.isEmpty()) {
            message(R.string.settings_rules, R.string.settings_rules_none)
            return
        }
        val labels = rules.map { describe(it) }.toTypedArray()
        AlertDialog.Builder(screen)
            .setTitle(R.string.settings_rules)
            .setItems(labels) { _, which ->
                val rule = rules[which]
                AlertDialog.Builder(screen)
                    .setMessage(screen.getString(R.string.settings_rule_delete, describe(rule)))
                    .setPositiveButton(R.string.delete) { _, _ ->
                        app.claude.setRules(app.claude.rules().filter { it.id != rule.id })
                        refresh()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun describe(rule: NotificationRule): String {
        val what = rule.note.ifBlank { listOfNotNull(rule.appLabel, rule.titleContains, rule.textContains).joinToString(", ") }
        return screen.getString(
            if (rule.action == NotificationRule.Action.REMOVE) R.string.plan_rule_remove else R.string.plan_rule_keep,
            what,
        )
    }

    // Cleaned-up notifications

    private fun showCleaned() {
        val cleaned = app.claude.cleaned()
        if (cleaned.isEmpty()) {
            message(R.string.settings_cleaned, R.string.settings_cleaned_none)
            return
        }
        val format = DateFormat.getTimeInstance(DateFormat.SHORT)
        val labels = cleaned.map { c ->
            val why = screen.getString(
                when (c.reason) {
                    "claude" -> R.string.cleaned_by_claude
                    "focus" -> R.string.cleaned_by_focus
                    "filter" -> R.string.cleaned_by_filter
                    else -> R.string.cleaned_by_rule
                },
            )
            "${format.format(Date(c.time))}  ${c.appLabel}: ${c.title}\n${c.text.take(120)}\n($why)"
        }.toTypedArray()
        AlertDialog.Builder(screen)
            .setTitle(R.string.settings_cleaned)
            .setItems(labels) { _, which ->
                val c = cleaned[which]
                // Opening one that was removed by guessing tells the filter it guessed wrong.
                if (c.reason == "filter" || c.reason == "claude") {
                    val facts = NotificationFacts(c.packageName, c.appLabel, c.title, c.text)
                    Thread { app.localFilter.learn(facts, unwanted = false, weight = 3) }.start()
                }
                openCleaned(c.key, c.packageName)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Opens what the notification would have opened, or else its app. */
    private fun openCleaned(key: String, packageName: String) {
        val intent = CleanupService.intents[key]
        if (intent != null) {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    // Android 14 lets a tap in this screen start the other app only when asked for explicitly.
                    val options = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    intent.send(screen, 0, null, null, null, null, options.toBundle())
                } else {
                    intent.send()
                }
                return
            } catch (e: PendingIntent.CanceledException) {
                // The app took the notification back. Its start screen is the next best thing.
            }
        }
        val launch = screen.packageManager.getLaunchIntentForPackage(packageName)
        if (launch == null) toast(R.string.app_not_available) else screen.open(launch)
    }

    private fun forgetFilter() {
        AlertDialog.Builder(screen)
            .setTitle(R.string.settings_local_filter)
            .setMessage(R.string.settings_local_filter_forget)
            .setPositiveButton(R.string.delete) { _, _ ->
                app.localFilter.forget()
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Focus times

    private fun showFocusTimes() {
        val list = app.claude.focusTimes()
        if (list.isEmpty()) {
            message(R.string.settings_focus, R.string.settings_focus_none)
            return
        }
        val labels = list.map { describe(it) }.toTypedArray()
        AlertDialog.Builder(screen)
            .setTitle(R.string.settings_focus)
            .setItems(labels) { _, which ->
                val focus = list[which]
                AlertDialog.Builder(screen)
                    .setTitle(focus.name)
                    .setMessage(describe(focus))
                    .setPositiveButton(if (focus.enabled) R.string.switch_off else R.string.switch_on) { _, _ ->
                        app.claude.setFocusTimes(app.claude.focusTimes().map { if (it.id == focus.id) it.withEnabled(!focus.enabled) else it })
                        refresh()
                    }
                    .setNeutralButton(R.string.delete) { _, _ ->
                        app.claude.setFocusTimes(app.claude.focusTimes().filter { it.id != focus.id })
                        refresh()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun describe(focus: FocusTime): String {
        val days = if (focus.days.size == 7) {
            screen.getString(R.string.every_day)
        } else {
            val names = screen.resources.getStringArray(R.array.weekdays_short)
            focus.days.sorted().joinToString(" ") { names[it - 1] }
        }
        val apps = focus.packages.map { pkg -> app.apps.apps.firstOrNull { it.component.packageName == pkg }?.label ?: pkg }
        val state = if (focus.enabled) "" else " (" + screen.getString(R.string.off) + ")"
        return "${focus.name}$state\n${focus.describeTime()}, $days\n${apps.joinToString(", ")}"
    }

    // Backup

    /** The rules, focus times and switches for the backup file. Never the API key. */
    fun exportExtras(): JSONObject = JSONObject()
        .put("rules", NotificationRule.listToJson(app.claude.rules()))
        .put("focus", FocusTime.listToJson(app.claude.focusTimes()))
        .put("assistant", app.prefs.assistantEnabled)
        .put("autoSort", app.prefs.autoSort)
        .put("cleanup", app.prefs.cleanupEnabled)
        .put("askClaude", app.prefs.askClaudeAboutUnknown)

    fun importExtras(json: JSONObject) {
        json.optJSONArray("rules")?.let { app.claude.setRules(NotificationRule.listFromJson(it)) }
        json.optJSONArray("focus")?.let { app.claude.setFocusTimes(FocusTime.listFromJson(it)) }
        if (json.has("assistant")) app.prefs.assistantEnabled = json.optBoolean("assistant")
        if (json.has("autoSort")) app.prefs.autoSort = json.optBoolean("autoSort")
        if (json.has("cleanup")) app.prefs.cleanupEnabled = json.optBoolean("cleanup")
        if (json.has("askClaude")) app.prefs.askClaudeAboutUnknown = json.optBoolean("askClaude")
    }

    private fun message(title: Int, text: Int) {
        AlertDialog.Builder(screen).setTitle(title).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    private fun toast(text: Int) = Toast.makeText(screen, text, Toast.LENGTH_SHORT).show()
}
