package io.github.lukas0923xcv.phonelauncher.model

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Reads and writes the layout file. The reader is forgiving on purpose: an
 * entry it cannot place where the file says is moved to a free cell instead of
 * being dropped, and an entry it cannot read at all is skipped without failing
 * the whole file. Only a file with far more entries than a home screen can
 * hold is turned down as a whole.
 */
object LayoutJson {

    private const val VERSION = 1

    /**
     * The most entries a file may hold, folder contents included. Twelve pages of the largest
     * grid and the dock have room for 763 items, so a file with more than this is no arrangement.
     */
    const val MAX_ENTRIES = 4000

    fun encode(layout: HomeLayout): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("columns", layout.columns)
        root.put("rows", layout.rows)
        root.put("dockSlots", layout.dockSlots)
        root.put("pages", layout.pageCount)
        val array = JSONArray()
        for (item in layout.items) array.put(encodeItem(item, topLevel = true))
        root.put("items", array)
        return root.toString(2)
    }

    /** An item as the file describes it, before it has a place in the layout. */
    private class Entry(val item: HomeItem, val container: Container, val page: Int, val x: Int, val y: Int)

    /** Throws [JSONException] when the text is not a layout file at all, or holds more than any home screen does. */
    fun decode(text: String): HomeLayout {
        val root = JSONObject(text)
        if (!root.has("items") || !root.has("columns")) throw JSONException("not a Phone Launcher layout")
        val layout = HomeLayout(
            root.optInt("columns", HomeLayout.DEFAULT_COLUMNS),
            root.optInt("rows", HomeLayout.DEFAULT_ROWS),
            root.optInt("dockSlots", HomeLayout.DEFAULT_DOCK),
        )
        val pages = root.optInt("pages", 1)
        layout.ensurePageCount(pages)

        val array = root.getJSONArray("items")
        if (array.length() > MAX_ENTRIES) throw JSONException("more than $MAX_ENTRIES entries")
        val entries = ArrayList<Entry>()
        val all = ArrayList<HomeItem>()
        for (i in 0 until array.length()) {
            val json = array.optJSONObject(i) ?: continue
            val item = decodeItem(json, allowFolder = true) ?: continue
            if (item is FolderItem && item.children.isEmpty()) continue
            all.add(item)
            if (item is FolderItem) all.addAll(item.children)
            if (all.size > MAX_ENTRIES) throw JSONException("more than $MAX_ENTRIES entries")

            val container = if (json.optString("container") == "dock") Container.DOCK else Container.DESKTOP
            val page = json.optInt("page", 0).coerceAtLeast(0)
            entries.add(Entry(item, container, page, json.optInt("x", -1), json.optInt("y", -1)))
        }

        // Every id is unique. The ids of the file are all noted before a missing or repeated one is replaced.
        val seen = HashSet<Long>()
        for (item in all) {
            if (item.id != 0L && seen.add(item.id)) layout.noteExistingId(item.id) else item.id = 0L
        }
        for (item in all) {
            if (item.id == 0L) item.id = layout.newId()
        }

        // Pages past the ones a user can add by hand come from a full home screen. They are kept
        // where the file's own page count covers them, and numbered without gaps, so that no file
        // can ask for more pages than it has items.
        val overflowPages = entries
            .filter { it.container == Container.DESKTOP && it.page >= HomeLayout.MAX_PAGES && it.page < pages }
            .map { it.page }
            .toSortedSet()
        val renumbered = HashMap<Int, Int>()
        overflowPages.forEachIndexed { index, page -> renumbered[page] = HomeLayout.MAX_PAGES + index }
        if (renumbered.isNotEmpty()) layout.restorePageCount(HomeLayout.MAX_PAGES + renumbered.size)

        val homeless = mutableListOf<HomeItem>()
        for (entry in entries) {
            val page = if (entry.container == Container.DESKTOP) renumbered[entry.page] ?: entry.page else 0
            if (!layout.place(entry.item, entry.container, page, entry.x, entry.y)) homeless.add(entry.item)
        }
        for (item in homeless) layout.placeAnywhere(item)
        for (folder in layout.items.filterIsInstance<FolderItem>()) layout.dissolveIfSmall(folder)
        return layout
    }

    private fun encodeItem(item: HomeItem, topLevel: Boolean): JSONObject {
        val json = JSONObject()
        json.put("id", item.id)
        if (topLevel) {
            json.put("container", if (item.container == Container.DOCK) "dock" else "desktop")
            json.put("page", item.page)
            json.put("x", item.x)
            json.put("y", item.y)
        }
        when (item) {
            is AppItem -> {
                json.put("type", "app")
                json.put("package", item.packageName)
                json.put("class", item.className)
                json.put("user", item.userSerial)
                json.put("label", item.label)
            }
            is ShortcutItem -> {
                json.put("type", "shortcut")
                json.put("package", item.packageName)
                json.put("shortcutId", item.shortcutId)
                json.put("user", item.userSerial)
                json.put("label", item.label)
            }
            is FolderItem -> {
                json.put("type", "folder")
                json.put("title", item.title)
                val children = JSONArray()
                for (child in item.children) children.put(encodeItem(child, topLevel = false))
                json.put("children", children)
            }
            is WidgetItem -> {
                json.put("type", "widget")
                json.put("spanX", item.spanX)
                json.put("spanY", item.spanY)
                json.put("appWidgetId", item.appWidgetId)
                json.put("providerPackage", item.providerPackage)
                json.put("providerClass", item.providerClass)
                json.put("user", item.userSerial)
            }
        }
        return json
    }

    private fun decodeItem(json: JSONObject, allowFolder: Boolean): HomeItem? {
        val item: HomeItem = when (json.optString("type")) {
            "app" -> {
                val pkg = json.optString("package")
                val cls = json.optString("class")
                if (pkg.isEmpty() || cls.isEmpty()) return null
                AppItem(pkg, cls, json.optLong("user", 0), json.optString("label"))
            }
            "shortcut" -> {
                val pkg = json.optString("package")
                val shortcutId = json.optString("shortcutId")
                if (pkg.isEmpty() || shortcutId.isEmpty()) return null
                ShortcutItem(pkg, shortcutId, json.optLong("user", 0), json.optString("label"))
            }
            "folder" -> {
                if (!allowFolder) return null
                val folder = FolderItem(json.optString("title"))
                val children = json.optJSONArray("children")
                if (children != null) {
                    for (i in 0 until children.length()) {
                        val child = children.optJSONObject(i)?.let { decodeItem(it, allowFolder = false) }
                        if (child is AppItem || child is ShortcutItem) folder.children.add(child)
                    }
                }
                folder
            }
            "widget" -> {
                val pkg = json.optString("providerPackage")
                val cls = json.optString("providerClass")
                if (pkg.isEmpty() || cls.isEmpty()) return null
                WidgetItem(json.optInt("appWidgetId", -1), pkg, cls, json.optLong("user", 0)).also {
                    it.spanX = json.optInt("spanX", 1).coerceAtLeast(1)
                    it.spanY = json.optInt("spanY", 1).coerceAtLeast(1)
                }
            }
            else -> return null
        }
        item.id = json.optLong("id", 0)
        return item
    }
}
