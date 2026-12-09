package io.github.lukas0923xcv.phonelauncher.model

/**
 * The arrangement of the home screen: pages of a cell grid plus one dock row.
 *
 * Plain Kotlin without Android classes, so every rule here runs in JVM unit
 * tests. One rule holds throughout: an operation may move an item, but it never
 * drops one. Items only disappear through [remove] and [removeWhere].
 */
class HomeLayout(columns: Int, rows: Int, dockSlots: Int) {

    var columns: Int = columns.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        private set
    var rows: Int = rows.coerceIn(MIN_ROWS, MAX_ROWS)
        private set
    var dockSlots: Int = dockSlots.coerceIn(MIN_DOCK, MAX_DOCK)
        private set

    /** Top-level items. Folder children hang off their [FolderItem]. */
    val items = mutableListOf<HomeItem>()

    var pageCount: Int = 1
        private set

    private var nextId = 1L

    fun newId(): Long = nextId++

    /** Keeps [newId] ahead of ids that came from a saved file. */
    fun noteExistingId(id: Long) {
        // The largest number there is has no successor. It stays a valid id, but sets no new start.
        if (id >= nextId && id < Long.MAX_VALUE) nextId = id + 1
    }

    fun itemsOn(container: Container, page: Int): List<HomeItem> =
        items.filter { it.container == container && (container == Container.DOCK || it.page == page) }

    fun itemAt(container: Container, page: Int, x: Int, y: Int): HomeItem? =
        itemsOn(container, page).firstOrNull { x >= it.x && x < it.x + it.spanX && y >= it.y && y < it.y + it.spanY }

    fun columnsOf(container: Container): Int = if (container == Container.DOCK) dockSlots else columns

    fun rowsOf(container: Container): Int = if (container == Container.DOCK) 1 else rows

    fun isRegionFree(
        container: Container, page: Int, x: Int, y: Int, spanX: Int, spanY: Int, ignore: HomeItem? = null,
    ): Boolean =
        isInside(container, page, x, y, spanX, spanY) && isClear(itemsOn(container, page), x, y, spanX, spanY, ignore)

    private fun isInside(container: Container, page: Int, x: Int, y: Int, spanX: Int, spanY: Int): Boolean {
        val columns = columnsOf(container)
        val rows = rowsOf(container)
        if (x < 0 || y < 0 || spanX < 1 || spanY < 1) return false
        // Written without a sum: a cell number from a damaged file can be too large to add to.
        if (spanX > columns || spanY > rows || x > columns - spanX || y > rows - spanY) return false
        return container == Container.DOCK || page in 0 until pageCount
    }

    /** Whether the region touches none of [others], the items of one page or of the dock. */
    private fun isClear(others: List<HomeItem>, x: Int, y: Int, spanX: Int, spanY: Int, ignore: HomeItem?): Boolean =
        others.none { other ->
            other !== ignore &&
                x < other.x + other.spanX && other.x < x + spanX &&
                y < other.y + other.spanY && other.y < y + spanY
        }

    /** The free region closest to the wanted cell, or null when the page has no room. */
    fun findFreeCell(
        container: Container, page: Int, spanX: Int, spanY: Int, nearX: Int, nearY: Int, ignore: HomeItem? = null,
    ): Cell? {
        if (spanX < 1 || spanY < 1) return null
        if (container == Container.DESKTOP && page !in 0 until pageCount) return null
        val others = itemsOn(container, page)
        var best: Cell? = null
        var bestDistance = Int.MAX_VALUE
        for (y in 0..rowsOf(container) - spanY) {
            for (x in 0..columnsOf(container) - spanX) {
                if (!isClear(others, x, y, spanX, spanY, ignore)) continue
                val distance = (x - nearX) * (x - nearX) + (y - nearY) * (y - nearY)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = Cell(x, y)
                }
            }
        }
        return best
    }

    /**
     * The first free region in reading order, starting at [startPage]. Adds a
     * page when every existing one is full, so this always returns a place.
     * That page may lie past [MAX_PAGES], which only limits the pages a user
     * adds by hand.
     */
    fun firstFreeCell(startPage: Int, spanX: Int, spanY: Int): Placement {
        val sx = spanX.coerceIn(1, columns)
        val sy = spanY.coerceIn(1, rows)
        val byPage = items.filter { it.container == Container.DESKTOP }.groupBy { it.page }
        var page = startPage.coerceIn(0, pageCount - 1)
        while (true) {
            val others = byPage[page].orEmpty()
            // A page whose items take up every cell is passed over without trying its cells one by one.
            if (others.sumOf { it.spanX * it.spanY } < columns * rows) {
                for (y in 0..rows - sy) {
                    for (x in 0..columns - sx) {
                        if (!isClear(others, x, y, sx, sy, null)) continue
                        if (page >= pageCount) pageCount = page + 1
                        return Placement(page, x, y)
                    }
                }
            }
            page++
        }
    }

    fun firstFreeDockSlot(): Int? = (0 until dockSlots).firstOrNull { isRegionFree(Container.DOCK, 0, it, 0, 1, 1) }

    /** Puts an item on a free region. Returns false and changes nothing when the region is taken. */
    fun place(item: HomeItem, container: Container, page: Int, x: Int, y: Int): Boolean {
        val targetPage = if (container == Container.DOCK) 0 else page
        // The dock holds single icons. The home screen offers no way to put a widget there either.
        if (container == Container.DOCK && (item is WidgetItem || item.spanX != 1 || item.spanY != 1)) return false
        val pagesBefore = pageCount
        // A page after the last one opens with the first item put on it, up to the number a user may add.
        if (container == Container.DESKTOP && targetPage >= pageCount && targetPage < MAX_PAGES) {
            pageCount = targetPage + 1
        }
        if (!isRegionFree(container, targetPage, x, y, item.spanX, item.spanY, ignore = item)) {
            pageCount = pagesBefore
            return false
        }
        detach(item)
        item.container = container
        item.page = targetPage
        item.x = x
        item.y = y
        if (item.id == 0L) item.id = newId()
        items.add(item)
        return true
    }

    /**
     * Gives an item on a page a new size. It stays where it is when the new size fits there, and
     * moves to the nearest region with room otherwise. Returns false and changes nothing when the
     * item is not on a page or its page has no room for the new size.
     */
    fun resizeItem(item: HomeItem, spanX: Int, spanY: Int): Boolean {
        if (item.container != Container.DESKTOP || items.none { it === item }) return false
        val cell = if (isRegionFree(Container.DESKTOP, item.page, item.x, item.y, spanX, spanY, ignore = item)) {
            Cell(item.x, item.y)
        } else {
            findFreeCell(Container.DESKTOP, item.page, spanX, spanY, item.x, item.y, ignore = item) ?: return false
        }
        item.spanX = spanX
        item.spanY = spanY
        item.x = cell.x
        item.y = cell.y
        return true
    }

    /** Puts an item on the first free region from [startPage] on. */
    fun placeAnywhere(item: HomeItem, startPage: Int = 0): Placement {
        item.spanX = item.spanX.coerceIn(1, columns)
        item.spanY = item.spanY.coerceIn(1, rows)
        val spot = firstFreeCell(startPage, item.spanX, item.spanY)
        place(item, Container.DESKTOP, spot.page, spot.x, spot.y)
        return spot
    }

    fun remove(item: HomeItem) {
        val folder = folderOf(item)
        if (folder != null) {
            folder.children.remove(item)
            dissolveIfSmall(folder)
        } else {
            items.remove(item)
        }
    }

    fun folderOf(child: HomeItem): FolderItem? =
        items.asSequence().filterIsInstance<FolderItem>().firstOrNull { folder -> folder.children.any { it === child } }

    /**
     * Turns [target] into a folder that holds [target] and [added]. The folder
     * takes over the position of [target].
     */
    fun createFolder(target: HomeItem, added: HomeItem, title: String): FolderItem? {
        if (!canLiveInFolder(target) || !canLiveInFolder(added) || target === added) return null
        if (items.none { it === target }) return null
        val folder = FolderItem(title)
        folder.id = newId()
        folder.container = target.container
        folder.page = target.page
        folder.x = target.x
        folder.y = target.y
        detach(added)
        if (added.id == 0L) added.id = newId()
        items[items.indexOfFirst { it === target }] = folder
        folder.children.add(target)
        folder.children.add(added)
        return folder
    }

    fun addToFolder(folder: FolderItem, item: HomeItem): Boolean {
        if (!canLiveInFolder(item) || folder.children.any { it === item }) return false
        detach(item)
        if (item.id == 0L) item.id = newId()
        folder.children.add(item)
        return true
    }

    /**
     * A folder with one app left becomes that app again, and an empty folder
     * goes away. Returns the item that now sits where the folder was, if any.
     */
    fun dissolveIfSmall(folder: FolderItem): HomeItem? {
        val index = items.indexOfFirst { it === folder }
        if (index < 0 || folder.children.size > 1) return folder.takeIf { index >= 0 }
        if (folder.children.isEmpty()) {
            items.removeAt(index)
            return null
        }
        val last = folder.children.removeAt(0)
        last.container = folder.container
        last.page = folder.page
        last.x = folder.x
        last.y = folder.y
        items[index] = last
        return last
    }

    /** Removes every matching item, also inside folders. Returns how many went. */
    fun removeWhere(predicate: (HomeItem) -> Boolean): Int {
        var removed = 0
        for (folder in items.filterIsInstance<FolderItem>()) {
            val before = folder.children.size
            folder.children.removeAll(predicate)
            removed += before - folder.children.size
            if (folder.children.size < 2) dissolveIfSmall(folder)
        }
        val before = items.size
        items.removeAll { it !is FolderItem && predicate(it) }
        removed += before - items.size
        return removed
    }

    /**
     * Removes the icons and shortcuts of an app that was uninstalled for one user, also inside
     * folders. The same app of another profile stays, and so does a widget: it keeps its place
     * and shows as unavailable, in case the app comes back. Returns how many items went.
     */
    fun removeApp(packageName: String, userSerial: Long): Int = removeWhere { item ->
        (item is AppItem && item.packageName == packageName && item.userSerial == userSerial) ||
            (item is ShortcutItem && item.packageName == packageName && item.userSerial == userSerial)
    }

    /** Every app, shortcut, widget and folder, including folder contents. */
    fun allItemsDeep(): List<HomeItem> = items.flatMap { if (it is FolderItem) listOf(it) + it.children else listOf(it) }

    fun addPage(): Int {
        if (pageCount < MAX_PAGES) pageCount++
        return pageCount - 1
    }

    /**
     * Drops empty pages at the end, always keeping one. Past [MAX_PAGES] a page
     * only exists to hold items, so an empty one goes away there in the middle too.
     */
    fun trimEmptyPages() {
        while (pageCount > 1 && itemsOn(Container.DESKTOP, pageCount - 1).isEmpty()) pageCount--
        for (page in pageCount - 1 downTo MAX_PAGES) removePageIfEmpty(page)
    }

    /** Removes an empty page in the middle and closes the gap. */
    fun removePageIfEmpty(page: Int): Boolean {
        if (pageCount <= 1 || page !in 0 until pageCount) return false
        if (itemsOn(Container.DESKTOP, page).isNotEmpty()) return false
        for (item in items) {
            if (item.container == Container.DESKTOP && item.page > page) item.page--
        }
        pageCount--
        return true
    }

    fun ensurePageCount(count: Int) {
        pageCount = maxOf(pageCount, minOf(count, MAX_PAGES))
    }

    /**
     * Brings back the page count of a saved arrangement, which may lie past
     * [MAX_PAGES] where [firstFreeCell] needed the room. The caller makes sure
     * that the number is one that items account for.
     */
    fun restorePageCount(count: Int) {
        pageCount = maxOf(pageCount, count)
    }

    /**
     * Changes the grid. Items that still fit keep their cell. Everything else
     * moves to the next free cell, on a new page if need be.
     */
    fun resize(newColumns: Int, newRows: Int, newDockSlots: Int) {
        columns = newColumns.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        rows = newRows.coerceIn(MIN_ROWS, MAX_ROWS)
        dockSlots = newDockSlots.coerceIn(MIN_DOCK, MAX_DOCK)

        val desktop = items.filter { it.container == Container.DESKTOP }.sortedWith(compareBy({ it.page }, { it.y }, { it.x }))
        val dock = items.filter { it.container == Container.DOCK }.sortedBy { it.x }
        items.clear()

        val displaced = mutableListOf<HomeItem>()
        for (item in dock) {
            if (!place(item, Container.DOCK, 0, item.x, 0)) displaced.add(item)
        }
        for (item in desktop) {
            item.spanX = item.spanX.coerceIn(1, columns)
            item.spanY = item.spanY.coerceIn(1, rows)
            if (!place(item, Container.DESKTOP, item.page, item.x, item.y)) displaced.add(item)
        }
        for (item in displaced) {
            val startPage = if (item.container == Container.DESKTOP) item.page else 0
            item.container = Container.DESKTOP
            placeAnywhere(item, startPage)
        }
    }

    /**
     * Takes over a whole other arrangement, as an import and an undo do. This object stays the
     * same, so nobody holds a stale one. The items move over, so [other] is not to be used after.
     */
    fun replaceWith(other: HomeLayout) {
        if (other === this) return
        items.clear()
        resize(other.columns, other.rows, other.dockSlots)
        // The other layout was read from a file, which bounds its page count.
        restorePageCount(other.pageCount)
        for (item in other.allItemsDeep()) noteExistingId(item.id)
        for (item in other.items.toList()) {
            if (!place(item, item.container, item.page, item.x, item.y)) placeAnywhere(item)
        }
        trimEmptyPages()
    }

    private fun detach(item: HomeItem) {
        val folder = folderOf(item)
        if (folder != null) {
            folder.children.remove(item)
            dissolveIfSmall(folder)
        } else {
            items.remove(item)
        }
    }

    private fun canLiveInFolder(item: HomeItem) = item is AppItem || item is ShortcutItem

    companion object {
        const val MIN_COLUMNS = 3
        const val MAX_COLUMNS = 7
        const val MIN_ROWS = 4
        const val MAX_ROWS = 9
        const val MIN_DOCK = 3
        const val MAX_DOCK = 7
        const val MAX_PAGES = 12

        const val DEFAULT_COLUMNS = 4
        const val DEFAULT_ROWS = 6
        const val DEFAULT_DOCK = 4
    }
}
