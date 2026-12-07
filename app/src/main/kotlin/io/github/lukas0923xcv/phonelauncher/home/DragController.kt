package io.github.lukas0923xcv.phonelauncher.home

import android.content.ClipData
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.view.DragEvent
import android.view.View
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.ui.dp
import kotlin.math.hypot

/** What is being dragged. */
class DragPayload(
    val item: HomeItem,
    /** True for something that is not on the home screen yet, such as an app dragged out of the app list. */
    val isNew: Boolean,
    /** The view the drag started from. */
    val source: View,
)

/**
 * Moves items around the home screen with Android's own drag and drop.
 *
 * The layout is only changed once, when the finger lifts over a valid place.
 * A drag that ends anywhere else leaves everything as it was.
 */
class DragController(private val layer: DragLayer, private val host: Host) : View.OnDragListener {

    interface Host {
        val layout: HomeLayout
        val workspace: Workspace
        val hotseat: CellLayout
        val dropBar: DropBar

        /** The finger has left the spot of the long press: this is a drag now, not a request for the menu. */
        fun onDragMoved(payload: DragPayload)

        /**
         * The drag is over. [changed] tells whether the layout was modified, [moved]
         * whether the finger ever left the spot of the long press.
         */
        fun onDragFinished(changed: Boolean, moved: Boolean)

        fun removeFromHome(item: HomeItem)

        /** Appends an empty page for the dragged item. Returns false when the page limit is reached. */
        fun addPageForDrag(): Boolean

        fun showMessage(textRes: Int)
    }

    private sealed class Target {
        object None : Target()

        /** Over a page or dock that has no room left. */
        object Full : Target()

        object Bar : Target()

        class Place(val container: Container, val page: Int, val x: Int, val y: Int, val spanX: Int, val spanY: Int) : Target()

        class Folder(val container: Container, val page: Int, val occupant: HomeItem) : Target()
    }

    var payload: DragPayload? = null
        private set

    val isDragging: Boolean
        get() = payload != null

    private var accepted = false
    private var moved = false
    private var startX = 0f
    private var startY = 0f
    private var pendingDrop: Target? = null
    private var highlighted: CellLayout? = null
    private var edge = 0
    private val moveSlop = layer.dp(14)
    private val edgeWidth = layer.dp(28)
    private val rect = Rect()
    private val point = FloatArray(2)
    private val inverse = Matrix()
    private val flip = Runnable { flipPage() }

    /** Starts dragging. Returns false when Android refuses, in which case nothing has changed. */
    fun start(payload: DragPayload, shadow: View.DragShadowBuilder): Boolean {
        // A drag whose end was never reported must not leak into this one.
        this.payload?.let { finish(it) }
        this.payload = payload
        accepted = false
        moved = false
        pendingDrop = null
        edge = 0
        startX = layer.lastTouchX
        startY = layer.lastTouchY
        val view = if (payload.source.isAttachedToWindow) payload.source else layer
        val started = try {
            view.startDragAndDrop(ClipData.newPlainText("", ""), shadow, payload, View.DRAG_FLAG_OPAQUE)
        } catch (e: RuntimeException) {
            false
        }
        if (!started) this.payload = null
        return started
    }

    /** Ends bookkeeping for a drag when the screen goes away in the middle of it. */
    fun cancel() {
        payload?.let { finish(it) }
    }

    override fun onDrag(view: View, event: DragEvent): Boolean {
        val current = payload ?: return false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                accepted = event.localState === current
                return accepted
            }
            DragEvent.ACTION_DRAG_LOCATION -> if (accepted) onMove(current, event.x, event.y)
            DragEvent.ACTION_DRAG_EXITED -> if (accepted) {
                show(Target.None)
                stopFlipping()
            }
            DragEvent.ACTION_DROP -> {
                if (!accepted) return false
                val target = if (moved) targetAt(current, event.x, event.y) else Target.None
                pendingDrop = target
                return target is Target.Place || target is Target.Folder || target is Target.Bar
            }
            DragEvent.ACTION_DRAG_ENDED -> if (accepted) finish(current)
        }
        return accepted
    }

    private fun onMove(current: DragPayload, x: Float, y: Float) {
        if (!moved) {
            if (hypot(x - startX, y - startY) < moveSlop) return
            moved = true
            if (!current.isNew) current.source.alpha = 0.3f
            host.dropBar.show(if (current.isNew) R.string.drop_cancel else R.string.drop_remove)
            host.onDragMoved(current)
        }
        show(targetAt(current, x, y))
        updateEdge(x, y)
    }

    private fun finish(current: DragPayload) {
        stopFlipping()
        show(Target.None)
        host.dropBar.hide()
        val drop = pendingDrop
        payload = null
        pendingDrop = null
        accepted = false
        current.source.alpha = 1f
        val changed = drop != null && apply(current, drop)
        if (drop === Target.Full) host.showMessage(R.string.no_room_here)
        host.onDragFinished(changed, moved)
    }

    private fun apply(current: DragPayload, target: Target): Boolean {
        val layout = host.layout
        val item = current.item
        return when (target) {
            is Target.Bar -> {
                if (current.isNew) return false
                host.removeFromHome(item)
                true
            }
            is Target.Place -> layout.place(item, target.container, target.page, target.x, target.y)
            is Target.Folder -> {
                val occupant = target.occupant
                when {
                    layout.items.none { it === occupant } -> false
                    occupant is FolderItem -> layout.addToFolder(occupant, item)
                    else -> layout.createFolder(occupant, item, "") != null
                }
            }
            else -> false
        }
    }

    // Finding the place under the finger

    private fun targetAt(current: DragPayload, x: Float, y: Float): Target {
        if (host.dropBar.isOver(y)) return Target.Bar
        val workspace = host.workspace
        val hotseat = host.hotseat
        val dockStart = (workspace.bottom + hotseat.top) / 2
        if (y >= dockStart) {
            if (current.item is WidgetItem) return Target.None
            return cellTarget(current, Container.DOCK, 0, hotseat, x - hotseat.left, y - hotseat.top)
        }
        val page = workspace.currentPageView() ?: return Target.None
        // The pages are drawn smaller while something is dragged, so the point is taken back
        // through that scaling before the grid is asked which cell it is in.
        point[0] = x - workspace.left
        point[1] = y - workspace.top
        val matrix = workspace.matrix
        if (!matrix.isIdentity && matrix.invert(inverse)) inverse.mapPoints(point)
        return cellTarget(current, Container.DESKTOP, workspace.currentPage, page, point[0], point[1])
    }

    private fun cellTarget(
        current: DragPayload, container: Container, pageIndex: Int, cells: CellLayout, x: Float, y: Float,
    ): Target {
        val layout = host.layout
        val item = current.item
        val cell = cells.cellAt(x, y)
        val occupant = layout.itemAt(container, pageIndex, cell.x, cell.y)
        if (occupant != null && occupant !== item && canCombine(item, occupant)) {
            // Only the middle of an icon means "into a folder". Its rim means "next to it".
            cells.regionRect(occupant.x, occupant.y, 1, 1, rect)
            val insetX = rect.width() * 0.2f
            val insetY = rect.height() * 0.2f
            if (x > rect.left + insetX && x < rect.right - insetX && y > rect.top + insetY && y < rect.bottom - insetY) {
                return Target.Folder(container, pageIndex, occupant)
            }
        }
        val spanX = if (container == Container.DOCK) 1 else item.spanX.coerceIn(1, layout.columns)
        val spanY = if (container == Container.DOCK) 1 else item.spanY.coerceIn(1, layout.rows)
        val around = cells.regionAround(x, y, spanX, spanY)
        val free = layout.findFreeCell(container, pageIndex, spanX, spanY, around.x, around.y, ignore = item)
            ?: return Target.Full
        return Target.Place(container, pageIndex, free.x, free.y, spanX, spanY)
    }

    private fun canCombine(dragged: HomeItem, occupant: HomeItem): Boolean =
        (dragged is AppItem || dragged is ShortcutItem) &&
            (occupant is AppItem || occupant is ShortcutItem || occupant is FolderItem)

    private fun show(target: Target) {
        val cells = when (target) {
            is Target.Place -> cellsOf(target.container, target.page)
            is Target.Folder -> cellsOf(target.container, target.page)
            else -> null
        }
        if (highlighted !== cells) highlighted?.setHighlight(CellLayout.Highlight.NONE)
        highlighted = cells
        when (target) {
            is Target.Place ->
                cells?.setHighlight(CellLayout.Highlight.PLACE, target.x, target.y, target.spanX, target.spanY)
            is Target.Folder ->
                cells?.setHighlight(CellLayout.Highlight.FOLDER, target.occupant.x, target.occupant.y, 1, 1)
            else -> {}
        }
        host.dropBar.active = target === Target.Bar
    }

    private fun cellsOf(container: Container, page: Int): CellLayout? {
        if (container == Container.DOCK) return host.hotseat
        val workspace = host.workspace
        return if (page in 0 until workspace.pageCount) workspace.pageAt(page) else null
    }

    // Holding the item at the left or right edge turns the page

    private fun updateEdge(x: Float, y: Float) {
        val workspace = host.workspace
        val overPages = y >= workspace.top && y < workspace.bottom
        val next = when {
            !overPages -> 0
            x < edgeWidth -> -1
            x > layer.width - edgeWidth -> 1
            else -> 0
        }
        if (next == edge) return
        layer.removeCallbacks(flip)
        edge = next
        if (next != 0) layer.postDelayed(flip, FIRST_FLIP_MILLIS)
    }

    private fun stopFlipping() {
        layer.removeCallbacks(flip)
        edge = 0
    }

    private fun flipPage() {
        val current = payload ?: return
        if (edge == 0) return
        val workspace = host.workspace
        val target = workspace.currentPage + edge
        if (target < 0) return
        if (target >= workspace.pageCount) {
            // A new page only makes sense when the last one holds something besides the dragged item.
            val layout = host.layout
            val lastPageUsed = layout.itemsOn(Container.DESKTOP, layout.pageCount - 1).any { it !== current.item }
            if (!lastPageUsed || !host.addPageForDrag()) return
        }
        show(Target.None)
        workspace.snapToPage(target)
        layer.postDelayed(flip, NEXT_FLIP_MILLIS)
    }

    /** The picture under the finger for an icon: the icon alone, a little larger than on the grid. */
    class IconShadow(private val icon: IconView, private val size: Int) : View.DragShadowBuilder() {
        override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
            outShadowSize.set(size, size)
            outShadowTouchPoint.set(size / 2, size / 2)
        }

        override fun onDrawShadow(canvas: Canvas) {
            icon.drawIconOnly(canvas, size)
        }
    }

    /** The picture under the finger for a widget: the widget as it looks, held at its centre. */
    class ViewShadow(private val source: View) : View.DragShadowBuilder(source) {
        override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
            val width = source.width.coerceAtLeast(1)
            val height = source.height.coerceAtLeast(1)
            outShadowSize.set(width, height)
            outShadowTouchPoint.set(width / 2, height / 2)
        }

        override fun onDrawShadow(canvas: Canvas) {
            try {
                source.draw(canvas)
            } catch (e: RuntimeException) {
                // Some widgets hold pictures that cannot be drawn into a drag shadow. A plain tile stands in.
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                paint.color = 0x66FFFFFF
                val radius = source.dp(16).toFloat()
                canvas.drawRoundRect(0f, 0f, source.width.toFloat(), source.height.toFloat(), radius, radius, paint)
            }
        }
    }

    private companion object {
        const val FIRST_FLIP_MILLIS = 700L
        const val NEXT_FLIP_MILLIS = 1100L
    }
}
