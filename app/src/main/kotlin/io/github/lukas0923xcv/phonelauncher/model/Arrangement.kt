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

        for (ref in spec.remove) lookup(ref)?.let { if (it !is WidgetItem) take(it) }

        for (entry in spec.dock) {
            val item = build(entry) ?: continue
            val slot = entry.x?.takeIf { layout.isRegionFree(Container.DOCK, 0, it, 0, 1, 1) } ?: layout.firstFreeDockSlot()
            if (slot == null || !layout.place(item, Container.DOCK, 0, slot, 0)) layout.placeAnywhere(item)
        }

        spec.pages.forEachIndexed { pageIndex, entries ->
            val page = pageIndex.coerceAtMost(HomeLayout.MAX_PAGES - 1)
            layout.ensurePageCount(page + 1)
            for (entry in entries) {
                val item = build(entry) ?: continue
                placeOnPage(layout, item, page, entry.x, entry.y)
            }
        }

        // Everything the spec left out keeps a place, where it was if that cell is still free.
        for (item in oldTop) {
            if (item in used) continue
            val kept = if (item is FolderItem) settle(item) else item
            if (kept == null) continue
            used.add(kept)
            val old = oldPositions[item] ?: Placement(0, 0, 0)
            if (item.container == Container.DOCK &&
                layout.isRegionFree(Container.DOCK, 0, old.x, 0, 1, 1) &&
                layout.place(kept, Container.DOCK, 0, old.x, 0)
            ) {
                continue
            }
            kept.container = Container.DESKTOP
            placeOnPage(layout, kept, old.page, old.x, old.y)
        }
        for ((item, page) in orphans) {
            if (item in used) continue
            used.add(item)
            layout.placeAnywhere(item, page.coerceIn(0, layout.pageCount - 1))
        }
        // An entry can put a folder somewhere and a later entry take apps out of it. What is left
        // with fewer than two apps is no folder any more.
        for (folder in layout.items.filterIsInstance<FolderItem>()) layout.dissolveIfSmall(folder)
        layout.trimEmptyPages()
        return Result(unknown.distinct())
    }

    private fun placeOnPage(layout: HomeLayout, item: HomeItem, page: Int, x: Int?, y: Int?) {
        if (page < HomeLayout.MAX_PAGES) layout.ensurePageCount(page + 1)
        if (x != null && y != null) {
            if (layout.place(item, Container.DESKTOP, page, x, y)) return
            val near = layout.findFreeCell(Container.DESKTOP, page, item.spanX, item.spanY, x, y)
            if (near != null && layout.place(item, Container.DESKTOP, page, near.x, near.y)) return
        } else if (page < layout.pageCount) {
            // Without a position the item takes the next free cell in reading order.
            for (cy in 0..layout.rows - item.spanY) {
                for (cx in 0..layout.columns - item.spanX) {
                    if (layout.place(item, Container.DESKTOP, page, cx, cy)) return
                }
            }
        }
        layout.placeAnywhere(item, page.coerceIn(0, layout.pageCount - 1))
    }
}
