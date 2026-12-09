package io.github.lukas0923xcv.phonelauncher.model

import java.util.Collections
import java.util.IdentityHashMap

/**
 * A new arrangement of the home screen as Claude describes it: what goes on which page, what
 * goes into the dock and which folders hold what. Widgets keep their place.
 */
class ArrangementSpec(
    val pages: List<List<Entry>>,
    val dock: List<Entry>,
    /** Refs to take off the home screen. Taking an icon off never uninstalls the app. */
    val remove: Set<String> = emptySet(),
) {
    /**
     * One position. [ref] names an existing item or an app. A [folderName] without a ref makes a
     * new folder of [apps]. With the ref of a folder, [folderName] renames it and [apps], when
     * given, becomes its new content.
     */
    class Entry(
        val ref: String? = null,
        val folderName: String? = null,
        val apps: List<String>? = null,
        val x: Int? = null,
        val y: Int? = null,
    )
}

/**
 * Applies an [ArrangementSpec] to a [HomeLayout]. The rule of [HomeLayout] holds here too: an
 * item that the spec does not mention keeps a place on the home screen. Only refs in
 * [ArrangementSpec.remove] go away.
 */
object ArrangementBuilder {

    class Result(val unknownRefs: List<String>)

    /**
     * [resolve] turns a ref into the item it names: the same object for an item already on the
     * home screen, a new [AppItem] for an app that is not there yet, null for an unknown ref.
     */
    fun apply(layout: HomeLayout, spec: ArrangementSpec, resolve: (String) -> HomeItem?): Result {
        val unknown = ArrayList<String>()
        val cache = HashMap<String, HomeItem?>()
        fun lookup(ref: String): HomeItem? = cache.getOrPut(ref) { resolve(ref) }.also { if (it == null) unknown.add(ref) }

        val oldTop = layout.items.filter { it !is WidgetItem || it.container != Container.DESKTOP }
        val oldPositions = IdentityHashMap<HomeItem, Placement>()
        for (item in oldTop) oldPositions[item] = Placement(item.page, item.x, item.y)
        val oldFolders = oldTop.filterIsInstance<FolderItem>()
        layout.items.removeAll { it !is WidgetItem || it.container != Container.DESKTOP }

        val used: MutableSet<HomeItem> = Collections.newSetFromMap(IdentityHashMap())
        // Apps that left a folder because the folder got new content, and are not placed elsewhere.
        val orphans = ArrayList<Pair<HomeItem, Int>>()

        fun take(item: HomeItem): HomeItem {
            for (folder in oldFolders) folder.children.removeAll { it === item }
            used.add(item)
            if (item.id == 0L) item.id = layout.newId()
            return item
        }

        fun canLiveInFolder(item: HomeItem) = item is AppItem || item is ShortcutItem

        fun childrenOf(refs: List<String>): MutableList<HomeItem> {
            val children = ArrayList<HomeItem>()
            for (ref in refs) {
                val item = lookup(ref) ?: continue
                if (!canLiveInFolder(item) || item in used) continue
                children.add(take(item))
            }
            return children
        }

        /**
         * A folder with fewer than two apps is no folder: it becomes its one app, or nothing. That
         * app then has its place, so an entry further down that names it again must not take it.
         */
        fun settle(folder: FolderItem): HomeItem? = when (folder.children.size) {
            0 -> null
            1 -> folder.children.removeAt(0).also { used.add(it) }
            else -> folder
        }

        fun build(entry: ArrangementSpec.Entry): HomeItem? {
            val ref = entry.ref
            if (ref == null) {
                val name = entry.folderName ?: return null
                val folder = FolderItem(name.trim())
                folder.id = layout.newId()
                folder.children.addAll(childrenOf(entry.apps.orEmpty()))
                return settle(folder)
            }
            val item = lookup(ref) ?: return null
            if (item in used || item is WidgetItem) return null
            if (item is FolderItem) {
                used.add(item)
                entry.folderName?.trim()?.takeIf { it.isNotEmpty() }?.let { item.title = it }
                val apps = entry.apps
                if (apps != null) {
                    val before = item.children.toList()
                    item.children.clear()
                    val page = oldPositions[item]?.page ?: 0
                    item.children.addAll(childrenOf(apps))
                    for (child in before) if (child !in used) orphans.add(child to page)
                }
                return settle(item)
            }
            return take(item)
        }

        // What the spec does not mention stays where it is. An entry without a position goes around
        // those cells and slots, so that "put this app on the first page" moves nothing else. They
        // still hold their old place here: nothing touches them before the entries are placed.
        val mentioned: MutableSet<HomeItem> = Collections.newSetFromMap(IdentityHashMap())
        fun mention(ref: String?, intoFolder: Boolean) {
            val item = ref?.let { cache.getOrPut(it) { resolve(it) } } ?: return
            if (!intoFolder || canLiveInFolder(item)) mentioned.add(item)
        }
        for (ref in spec.remove) mention(ref, false)
        for (entry in spec.dock + spec.pages.flatten()) {
            mention(entry.ref, false)
            entry.apps?.forEach { mention(it, true) }
        }
        // A folder all of whose apps the spec takes elsewhere goes away, so its cell is to be had.
        val staying = oldTop.filter { it !in mentioned && (it !is FolderItem || it.children.any { child -> child !in mentioned }) }
        fun keepsSlot(slot: Int) = staying.any { it.container == Container.DOCK && it.x == slot }
        fun keepsCell(page: Int, x: Int, y: Int) = staying.any {
            it.container == Container.DESKTOP && it.page == page &&
                x >= it.x && x < it.x + it.spanX && y >= it.y && y < it.y + it.spanY
        }

        for (ref in spec.remove) lookup(ref)?.let { if (it !is WidgetItem) take(it) }

        for (entry in spec.dock) {
            val item = build(entry) ?: continue
            val slot = entry.x?.takeIf { layout.isRegionFree(Container.DOCK, 0, it, 0, 1, 1) }
                ?: (0 until layout.dockSlots).firstOrNull { layout.isRegionFree(Container.DOCK, 0, it, 0, 1, 1) && !keepsSlot(it) }
                ?: layout.firstFreeDockSlot()
            if (slot == null || !layout.place(item, Container.DOCK, 0, slot, 0)) layout.placeAnywhere(item)
        }

        spec.pages.forEachIndexed { pageIndex, entries ->
            val page = pageIndex.coerceAtMost(HomeLayout.MAX_PAGES - 1)
            layout.ensurePageCount(page + 1)
            for (entry in entries) {
                val item = build(entry) ?: continue
                placeOnPage(layout, item, page, entry.x, entry.y) { x, y -> keepsCell(page, x, y) }
            }
        }

        // An entry can put a folder somewhere and a later entry take apps out of it. What is left
        // with fewer than two apps is no folder any more. That is settled before the items the spec
        // left out come back, so that a folder that went away does not keep one of them out of its cell.
        for (folder in layout.items.filterIsInstance<FolderItem>()) layout.dissolveIfSmall(folder)

        // Everything the spec left out keeps a place: where it was if that cell is still free. Those
        // go first, so that an item whose cell was given away does not take the cell of another one
        // on its way and send it off in turn.
        val displaced = ArrayList<Pair<HomeItem, Placement>>()
        for (item in oldTop) {
            if (item in used) continue
            val kept = if (item is FolderItem) settle(item) else item
            if (kept == null) continue
            used.add(kept)
            val old = oldPositions[item] ?: Placement(0, 0, 0)
            val back = if (item.container == Container.DOCK) {
                layout.isRegionFree(Container.DOCK, 0, old.x, 0, 1, 1) && layout.place(kept, Container.DOCK, 0, old.x, 0)
            } else {
                if (old.page < HomeLayout.MAX_PAGES) layout.ensurePageCount(old.page + 1)
                layout.place(kept, Container.DESKTOP, old.page, old.x, old.y)
            }
            if (!back) displaced += kept to old
        }
        for ((kept, old) in displaced) {
            kept.container = Container.DESKTOP
            placeOnPage(layout, kept, old.page, old.x, old.y) { _, _ -> false }
        }
        for ((item, page) in orphans) {
            if (item in used) continue
            used.add(item)
            layout.placeAnywhere(item, page.coerceIn(0, layout.pageCount - 1))
        }
        layout.trimEmptyPages()
        return Result(unknown.distinct())
    }

    /** [kept] says whether a cell of the page belongs to an item that stays where it is. */
    private fun placeOnPage(layout: HomeLayout, item: HomeItem, page: Int, x: Int?, y: Int?, kept: (Int, Int) -> Boolean) {
        if (page < HomeLayout.MAX_PAGES) layout.ensurePageCount(page + 1)
        if (x != null && y != null) {
            if (layout.place(item, Container.DESKTOP, page, x, y)) return
            // The named cell is taken or outside the grid. The nearest one it is then: again one
            // that nothing is about to keep, and one that is only on a page without such a cell.
            val near = nearestFree(layout, item, page, x, y, kept)
                ?: layout.findFreeCell(Container.DESKTOP, page, item.spanX, item.spanY, x, y)
            if (near != null && layout.place(item, Container.DESKTOP, page, near.x, near.y)) return
        } else if (page < layout.pageCount) {
            // Without a position the item takes the next free cell in reading order: first one that
            // nothing is about to keep, and only on a page without such a cell one that is.
            for (around in listOf(true, false)) {
                for (cy in 0..layout.rows - item.spanY) {
                    for (cx in 0..layout.columns - item.spanX) {
                        if (around && covers(item, cx, cy, kept)) continue
                        if (layout.place(item, Container.DESKTOP, page, cx, cy)) return
                    }
                }
            }
        }
        layout.placeAnywhere(item, page.coerceIn(0, layout.pageCount - 1))
    }

    private fun nearestFree(layout: HomeLayout, item: HomeItem, page: Int, nearX: Int, nearY: Int, kept: (Int, Int) -> Boolean): Cell? {
        if (page !in 0 until layout.pageCount) return null
        var best: Cell? = null
        var bestDistance = Long.MAX_VALUE
        for (cy in 0..layout.rows - item.spanY) {
            for (cx in 0..layout.columns - item.spanX) {
                if (covers(item, cx, cy, kept)) continue
                if (!layout.isRegionFree(Container.DESKTOP, page, cx, cy, item.spanX, item.spanY, ignore = item)) continue
                val dx = (cx - nearX).toLong()
                val dy = (cy - nearY).toLong()
                if (dx * dx + dy * dy < bestDistance) {
                    bestDistance = dx * dx + dy * dy
                    best = Cell(cx, cy)
                }
            }
        }
        return best
    }

    private fun covers(item: HomeItem, x: Int, y: Int, kept: (Int, Int) -> Boolean): Boolean {
        for (cy in y until y + item.spanY) for (cx in x until x + item.spanX) if (kept(cx, cy)) return true
        return false
    }
}
