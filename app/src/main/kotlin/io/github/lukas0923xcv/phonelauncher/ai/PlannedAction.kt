package io.github.lukas0923xcv.phonelauncher.ai

import android.content.Context
import android.net.Uri
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.model.ArrangementSpec
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import java.util.Locale

/**
 * One thing Claude wants to do. The panel shows [describe] for each in the preview, and nothing
 * happens before the user taps Apply, except for [instant] actions that only open something.
 */
sealed class PlannedAction {

    open val instant: Boolean = false

    abstract fun describe(context: Context): String

    class Arrange(val spec: ArrangementSpec, val summary: String, val refs: Map<String, Assistant.Ref>) : PlannedAction() {
        override fun describe(context: Context) = context.getString(R.string.plan_arrange, summary)
    }

    class Launch(val entry: AppEntry) : PlannedAction() {
        override val instant = true
        override fun describe(context: Context) = context.getString(R.string.plan_launch, entry.label)
    }

    class OpenSettings(val page: String, val action: String) : PlannedAction() {
        override val instant = true
        override fun describe(context: Context) = context.getString(R.string.plan_open_settings, page)
    }

    class Timer(val seconds: Int, val label: String?) : PlannedAction() {
        override fun describe(context: Context): String =
            context.getString(R.string.plan_timer, clock(seconds)) + (label?.let { " ($it)" } ?: "")
    }

    class Alarm(val hour: Int, val minute: Int, val label: String?, val days: List<Int>) : PlannedAction() {
        override fun describe(context: Context) =
            context.getString(R.string.plan_alarm, timeOfDay(hour, minute)) + (label?.let { " ($it)" } ?: "")
    }

    class ChangeSettings(
        val columns: Int? = null,
        val rows: Int? = null,
        val dockSlots: Int? = null,
        val iconSize: Int? = null,
        val showLabels: Boolean? = null,
        /** A package name, "" for the apps' own icons, null for no change. */
        val iconPack: String? = null,
        val iconPackLabel: String? = null,
        /** "" for the apps' own colours, "wallpaper", or #RRGGBB. Null for no change. */
        val iconTint: String? = null,
        val swipeDown: Boolean? = null,
        val keyboard: Boolean? = null,
    ) : PlannedAction() {

        /** True when it would change nothing at all. */
        val isEmpty: Boolean
            get() = columns == null && rows == null && dockSlots == null && iconSize == null && showLabels == null &&
                iconPack == null && iconTint == null && swipeDown == null && keyboard == null

        override fun describe(context: Context): String {
            val parts = ArrayList<String>()
            columns?.let { parts += context.getString(R.string.settings_columns) + " " + it }
            rows?.let { parts += context.getString(R.string.settings_rows) + " " + it }
            dockSlots?.let { parts += context.getString(R.string.settings_dock) + " " + it }
            iconSize?.let { parts += context.getString(R.string.settings_icon_size) + " " + it }
            showLabels?.let { parts += context.getString(R.string.settings_labels) + ": " + onOff(context, it) }
            iconPack?.let {
                parts += context.getString(R.string.settings_icon_pack) + ": " +
                    (iconPackLabel ?: context.getString(R.string.settings_icon_pack_default))
            }
            iconTint?.let { parts += context.getString(R.string.settings_icon_color) + ": " + describeTint(context, it) }
            swipeDown?.let { parts += context.getString(R.string.settings_swipe_down) + ": " + onOff(context, it) }
            keyboard?.let { parts += context.getString(R.string.settings_keyboard) + ": " + onOff(context, it) }
            return context.getString(R.string.plan_settings, parts.joinToString(", "))
        }
    }

    class HideApps(val entries: List<AppEntry>, val hidden: Boolean) : PlannedAction() {
        override fun describe(context: Context) = context.getString(
            if (hidden) R.string.plan_hide else R.string.plan_unhide,
            entries.joinToString(", ") { it.label },
        )
    }

    class Wallpaper(val uri: Uri, val target: String, val what: String) : PlannedAction() {
        override fun describe(context: Context) = context.getString(R.string.plan_wallpaper, what)
    }

    object RequestPhotoAccess : PlannedAction() {
        override fun describe(context: Context) = context.getString(R.string.plan_photo_access)
    }

    class AddRule(val rule: NotificationRule) : PlannedAction() {
        override fun describe(context: Context) = context.getString(
            if (rule.action == NotificationRule.Action.REMOVE) R.string.plan_rule_remove else R.string.plan_rule_keep,
            rule.note.ifBlank { listOfNotNull(rule.appLabel, rule.titleContains, rule.textContains).joinToString(", ") },
        )
    }

    class DeleteRule(val rule: NotificationRule) : PlannedAction() {
        override fun describe(context: Context) = context.getString(R.string.plan_rule_delete, rule.note)
    }

    class SetFocus(val focus: FocusTime, val replaces: Long?) : PlannedAction() {
        override fun describe(context: Context) =
            context.resources.getQuantityString(
                R.plurals.plan_focus, focus.packages.size, focus.name, focus.describeTime(), focus.packages.size,
            )
    }

    class DeleteFocus(val focus: FocusTime) : PlannedAction() {
        override fun describe(context: Context) = context.getString(R.string.plan_focus_delete, focus.name)
    }

    class SetAutoSort(val on: Boolean) : PlannedAction() {
        override fun describe(context: Context) = context.getString(R.string.plan_auto_sort, onOff(context, on))
    }

    object UndoLast : PlannedAction() {
        override fun describe(context: Context) = context.getString(R.string.plan_undo)
    }

    companion object {
        /** A length of time the way a timer shows it: 1:30 for ninety seconds, 1:00:00 for an hour. */
        fun clock(seconds: Int): String {
            val total = seconds.coerceAtLeast(0)
            val m = total / 60
            val s = total % 60
            // Locale.ROOT: some languages have their own digits, which a clock app does not show either.
            return if (m >= 60) String.format(Locale.ROOT, "%d:%02d:%02d", m / 60, m % 60, s)
            else String.format(Locale.ROOT, "%d:%02d", m, s)
        }

        /** A time of day as 07:05. */
        fun timeOfDay(hour: Int, minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

        fun describeTint(context: Context, tint: String): String = when (tint) {
            "" -> context.getString(R.string.icon_color_original)
            "wallpaper" -> context.getString(R.string.icon_color_wallpaper)
            else -> tint
        }
    }

    protected fun onOff(context: Context, on: Boolean) = context.getString(if (on) R.string.on else R.string.off)
}
