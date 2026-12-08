package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationFacts
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The parts of the phone's description for Claude that need no Android class. Claude reads refs
 * out of these lines (i12, r3, f7), so their form is fixed by unit tests.
 */
internal object StateText {

    /** At most this many notifications are listed per kind. */
    const val MAX_LISTED = 60

    fun grid(layout: HomeLayout): String =
        "Grid: ${layout.columns} columns x ${layout.rows} rows per page, ${layout.dockSlots} dock slots. " +
            "A position is x,y: x is the column from 0 on the left, y the row from 0 at the top.\n"

    /**
     * The pages and the dock. [appRef] gives the a-ref of an installed app, or null when the app
     * is gone. [onItem] is told every i-ref that was written, with its item.
     */
    fun home(layout: HomeLayout, appRef: (AppItem) -> String?, onItem: (String, HomeItem) -> Unit): String {
        val out = StringBuilder()

        fun label(item: HomeItem): String = when (item) {
            is AppItem -> item.label
            is ShortcutItem -> item.label
            is FolderItem -> item.title
            is WidgetItem -> item.providerPackage
        }

        fun describe(item: HomeItem): String {
            val ref = "i${item.id}"
            onItem(ref, item)
            return when (item) {
                is AppItem -> "$ref app \"${item.label}\" (${appRef(item) ?: "not installed"})"
                is ShortcutItem -> "$ref shortcut \"${item.label}\""
                is FolderItem -> "$ref folder \"${item.title}\" containing: " +
                    item.children.joinToString(", ") { child ->
                        val childRef = "i${child.id}"
                        onItem(childRef, child)
                        "$childRef \"${label(child)}\""
                    }
                is WidgetItem -> "$ref widget of ${item.providerPackage} (fixed, takes ${item.spanX}x${item.spanY} cells)"
            }
        }

        out.append("\nHome screen:\n")
        for (page in 0 until layout.pageCount) {
            out.append("Page ${page + 1}:\n")
            val items = layout.itemsOn(Container.DESKTOP, page).sortedWith(compareBy({ it.y }, { it.x }))
            if (items.isEmpty()) out.append("  (empty)\n")
            for (item in items) out.append("  ").append(describe(item)).append(" at ${item.x},${item.y}\n")
        }
        out.append("Dock:\n")
        for (item in layout.itemsOn(Container.DOCK, 0).sortedBy { it.x }) {
            out.append("  ").append(describe(item)).append(" in slot ${item.x}\n")
        }
        return out.toString()
    }

    fun rules(rules: List<NotificationRule>): String {
        val out = StringBuilder("Notification rules:\n")
        if (rules.isEmpty()) out.append("  none\n")
        for (rule in rules) {
            out.append("  r${rule.id} ${rule.action}")
            rule.packageName?.let { out.append(" app=").append(rule.appLabel ?: it).append(" (").append(it).append(')') }
            rule.titleContains?.let { out.append(" title contains \"").append(it).append('"') }
            rule.textContains?.let { out.append(" text contains \"").append(it).append('"') }
            if (rule.note.isNotBlank()) out.append(" - \"").append(rule.note).append('"')
            out.append('\n')
        }
        return out.toString()
    }

    fun focusTimes(list: List<FocusTime>): String {
        val out = StringBuilder("Focus times:\n")
        if (list.isEmpty()) out.append("  none\n")
        for (f in list) {
            out.append("  f${f.id} \"${f.name}\" ${f.describeTime()} days ${f.days.sorted()} ")
            out.append(if (f.enabled) "on" else "off").append(", apps: ").append(f.packages.joinToString(", ")).append('\n')
        }
        return out.toString()
    }

    /**
     * What `get_notifications` answers. [active] is null without notification access. Times are
     * written in [zone], the phone's own by default.
     */
    fun notifications(
        active: List<NotificationFacts>?,
        cleaned: List<ClaudeData.Cleaned>,
        zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val out = StringBuilder()
        if (active == null) {
            out.append("Notification access is not granted, so the current notifications cannot be read.\n")
        } else {
            out.append("Current notifications (${active.size}):\n")
            for (n in active.take(MAX_LISTED)) out.append("- ${n.appLabel}: ${n.title} - ${n.text.take(200)}\n")
        }
        out.append("Cleaned up in the last 24 hours (${cleaned.size}):\n")
        val format = SimpleDateFormat("HH:mm", Locale.ROOT)
        format.timeZone = zone
        for (c in cleaned.take(MAX_LISTED)) {
            out.append("- ${format.format(Date(c.time))} ${c.appLabel}: ${c.title} - ${c.text.take(160)} (by ${c.reason})\n")
        }
        return out.toString()
    }

    fun onOff(on: Boolean) = if (on) "on" else "off"
}
