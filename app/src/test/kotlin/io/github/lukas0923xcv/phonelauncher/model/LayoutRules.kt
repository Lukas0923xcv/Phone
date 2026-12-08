package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.fail
import java.util.IdentityHashMap

/** What holds for every home screen, whatever was done to it. Shared by the tests that try things at random. */
object LayoutRules {

    /**
     * Fails with [label] in the message when the layout breaks a rule. Returns every item on the
     * home screen, folder contents included, with where it is.
     */
    fun check(layout: HomeLayout, label: Any): IdentityHashMap<HomeItem, String> {
        fun broken(what: String): Nothing {
            fail("$label: $what")
            throw IllegalStateException()
        }

        val where = IdentityHashMap<HomeItem, String>()
        for (item in layout.items) {
            if (where.put(item, "the home screen") != null) broken("an item is on the home screen twice")
            if (item is FolderItem) {
                if (item.children.size < 2) broken("the folder '${item.title}' holds ${item.children.size} apps")
                for (child in item.children) {
                    if (child !is AppItem && child !is ShortcutItem) broken("a folder holds something that is no app")
                    if (where.put(child, "the folder ${item.title}") != null) broken("an item is in two places")
                }
            }
        }
        if (layout.pageCount < 1) broken("no page at all")
        for (item in layout.items) {
            if (item.spanX < 1 || item.spanY < 1) broken("a span below one")
            if (item.container == Container.DOCK) {
                if (item is WidgetItem) broken("a widget in the dock")
                if (item.y != 0 || item.x !in 0 until layout.dockSlots) broken("a dock item outside the dock")
                if (item.spanX != 1 || item.spanY != 1) broken("a wide item in the dock")
            } else {
                if (item.page !in 0 until layout.pageCount) broken("an item on page ${item.page} of ${layout.pageCount}")
                if (item.x < 0 || item.y < 0) broken("an item outside the grid")
                if (item.x + item.spanX > layout.columns || item.y + item.spanY > layout.rows) broken("an item outside the grid")
            }
        }
        val items = layout.items
        for (i in items.indices) {
            for (j in i + 1 until items.size) {
                val a = items[i]
                val b = items[j]
                if (a.container != b.container) continue
                if (a.container == Container.DESKTOP && a.page != b.page) continue
                val apart = a.x + a.spanX <= b.x || b.x + b.spanX <= a.x || a.y + a.spanY <= b.y || b.y + b.spanY <= a.y
                if (!apart) broken("two items share a cell on page ${a.page} at ${a.x},${a.y}")
            }
        }
        val ids = layout.allItemsDeep().map { it.id }
        if (0L in ids) broken("an item without an id")
        if (ids.size != ids.toSet().size) broken("two items with one id")
        return where
    }

    /** A layout in words, the same for two layouts that show the same home screen. */
    fun describe(layout: HomeLayout): String {
        fun one(item: HomeItem): String = when (item) {
            is AppItem -> "app ${item.packageName}/${item.className}#${item.userSerial} '${item.label}' id${item.id}"
            is ShortcutItem -> "shortcut ${item.packageName}/${item.shortcutId}#${item.userSerial} '${item.label}' id${item.id}"
            is WidgetItem -> "widget ${item.appWidgetId} ${item.providerPackage}/${item.providerClass}#${item.userSerial} id${item.id}"
            is FolderItem -> "folder '${item.title}' id${item.id} [" + item.children.joinToString(" | ") { one(it) } + "]"
        }
        val lines = layout.items.map { "${it.container}:${it.page}:${it.x},${it.y}:${it.spanX}x${it.spanY} ${one(it)}" }.sorted()
        return "${layout.columns}x${layout.rows} dock ${layout.dockSlots} pages ${layout.pageCount}\n" + lines.joinToString("\n")
    }
}
