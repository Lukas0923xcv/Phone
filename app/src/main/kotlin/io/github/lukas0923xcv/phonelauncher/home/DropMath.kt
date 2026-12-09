package io.github.lukas0923xcv.phonelauncher.home

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem

/** Where a dragged item would land. */
internal sealed class DropTarget {
    object None : DropTarget()

    /** Over a page or dock that has no room left. */
    object Full : DropTarget()

    object Bar : DropTarget()

    class Place(val container: Container, val page: Int, val x: Int, val y: Int, val spanX: Int, val spanY: Int) : DropTarget()

    class Folder(val container: Container, val page: Int, val occupant: HomeItem) : DropTarget()
}

/** A grid as the finger meets it: where its cells start and how large they are, in pixels. */
internal class GridShape(
    val paddingLeft: Int, val paddingTop: Int, val cellWidth: Int, val cellHeight: Int, val columns: Int, val rows: Int,
)

/**
 * What a drag means for the arrangement: which place lies under the finger and what a drop
 * there changes. Nothing of Android in it, so unit tests cover it.
 */
internal object DropMath {

    /** Apps and shortcuts go into folders. Widgets and folders are never put into one. */
    fun canCombine(dragged: HomeItem, occupant: HomeItem): Boolean =
        (dragged is AppItem || dragged is ShortcutItem) &&
            (occupant is AppItem || occupant is ShortcutItem || occupant is FolderItem)

    /**
     * The target for a point on one grid, given in that grid's own coordinates. [hidden] tells
     * which items are not shown right now, because a focus time hides them. Their cells look
     * empty and stay theirs: an item let go over one lands next to it and makes no folder with
     * an icon the user cannot see.
     */
    fun targetOnGrid(
        layout: HomeLayout, item: HomeItem, container: Container, page: Int, grid: GridShape, x: Float, y: Float,
        hidden: (HomeItem) -> Boolean = { false },
    ): DropTarget {
        val cell = GridMath.cellAt(
            x, y, grid.paddingLeft, grid.paddingTop, grid.cellWidth, grid.cellHeight, grid.columns, grid.rows,
        )
        val occupant = layout.itemAt(container, page, cell.x, cell.y)
        if (occupant != null && occupant !== item && !hidden(occupant) && canCombine(item, occupant)) {
            // Only the middle of an icon means "into a folder". Its rim means "next to it".
            val left = grid.paddingLeft + occupant.x * grid.cellWidth
            val top = grid.paddingTop + occupant.y * grid.cellHeight
            if (GridMath.inMiddle(x, y, left, top, left + grid.cellWidth, top + grid.cellHeight)) {
                return DropTarget.Folder(container, page, occupant)
            }
        }
        val spanX = if (container == Container.DOCK) 1 else item.spanX.coerceIn(1, layout.columns)
        val spanY = if (container == Container.DOCK) 1 else item.spanY.coerceIn(1, layout.rows)
        val around = GridMath.regionAround(
            x, y, spanX, spanY, grid.paddingLeft, grid.paddingTop, grid.cellWidth, grid.cellHeight, grid.columns, grid.rows,
        )
        val free = layout.findFreeCell(container, page, spanX, spanY, around.x, around.y, ignore = item)
            ?: return DropTarget.Full
        return DropTarget.Place(container, page, free.x, free.y, spanX, spanY)
    }

    /**
     * Changes the arrangement for a drop and tells whether anything changed. Something that
     * is not on the home screen yet cannot be removed from it: over the bar it is let go of.
     */
    fun apply(layout: HomeLayout, item: HomeItem, isNew: Boolean, target: DropTarget, remove: (HomeItem) -> Unit): Boolean =
        when (target) {
            is DropTarget.Bar -> {
                if (!isNew) remove(item)
                !isNew
            }
            is DropTarget.Place -> layout.place(item, target.container, target.page, target.x, target.y)
            is DropTarget.Folder -> {
                val occupant = target.occupant
                when {
                    // The icon under the finger went away while the item was held over it.
                    layout.items.none { it === occupant } -> false
                    occupant is FolderItem -> layout.addToFolder(occupant, item)
                    else -> layout.createFolder(occupant, item, "") != null
                }
            }
            else -> false
        }

    /** Whether a point belongs to the dock: from halfway between the pages and the dock downward. */
    fun isOverDock(y: Float, pagesBottom: Int, dockTop: Int): Boolean = y >= (pagesBottom + dockTop) / 2

    /** The page turn a held item asks for: -1 at the left edge of the pages, 1 at the right edge, otherwise 0. */
    fun edge(x: Float, y: Float, pagesTop: Int, pagesBottom: Int, width: Int, edgeWidth: Int): Int = when {
        y < pagesTop || y >= pagesBottom -> 0
        x < edgeWidth -> -1
        x > width - edgeWidth -> 1
        else -> 0
    }

    /** A new page for a held item only makes sense when the last page holds something besides that item. */
    fun lastPageHoldsOthers(layout: HomeLayout, dragged: HomeItem): Boolean =
        layout.itemsOn(Container.DESKTOP, layout.pageCount - 1).any { it !== dragged }
}
