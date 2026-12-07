package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import io.github.lukas0923xcv.phonelauncher.model.Cell
import io.github.lukas0923xcv.phonelauncher.ui.dp
import kotlin.math.roundToInt

/** A fixed grid. Children say which cell they start in and how many cells they span. */
class CellLayout(context: Context) : ViewGroup(context) {

    class LayoutParams(var cellX: Int, var cellY: Int, var spanX: Int, var spanY: Int) :
        ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)

    enum class Highlight { NONE, PLACE, FOLDER }

    var columns = 4
        private set
    var rows = 5
        private set

    var cellWidth = 0
        private set
    var cellHeight = 0
        private set

    /** Above 0, every row gets this height and the view is as tall as its rows. For grids inside a scrolling parent. */
    var fixedCellHeight = 0
        set(value) {
            field = value
            requestLayout()
        }

    private var highlight = Highlight.NONE
    private val highlightRect = RectF()
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
    }

    fun setGrid(columns: Int, rows: Int) {
        if (columns == this.columns && rows == this.rows) return
        this.columns = columns
        this.rows = rows
        requestLayout()
    }

    fun addItemView(view: View, cellX: Int, cellY: Int, spanX: Int, spanY: Int) {
        addView(view, LayoutParams(cellX, cellY, spanX, spanY))
    }

    override fun checkLayoutParams(p: ViewGroup.LayoutParams?): Boolean = p is LayoutParams

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = if (fixedCellHeight > 0) {
            rows * fixedCellHeight + paddingTop + paddingBottom
        } else {
            MeasureSpec.getSize(heightMeasureSpec)
        }
        setMeasuredDimension(width, height)
        cellWidth = ((width - paddingLeft - paddingRight) / columns).coerceAtLeast(0)
        cellHeight = ((height - paddingTop - paddingBottom) / rows).coerceAtLeast(0)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val lp = child.layoutParams as LayoutParams
            child.measure(
                MeasureSpec.makeMeasureSpec(lp.spanX * cellWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(lp.spanY * cellHeight, MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val lp = child.layoutParams as LayoutParams
            val left = paddingLeft + lp.cellX * cellWidth
            val top = paddingTop + lp.cellY * cellHeight
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }
    }

    /** The rectangle of a cell region in this view's coordinates. */
    fun regionRect(cellX: Int, cellY: Int, spanX: Int, spanY: Int, out: Rect) {
        val left = paddingLeft + cellX * cellWidth
        val top = paddingTop + cellY * cellHeight
        out.set(left, top, left + spanX * cellWidth, top + spanY * cellHeight)
    }

    /** The cell under a point, clamped to the grid. */
    fun cellAt(x: Float, y: Float): Cell {
        if (cellWidth <= 0 || cellHeight <= 0) return Cell(0, 0)
        val cx = ((x - paddingLeft) / cellWidth).toInt().coerceIn(0, columns - 1)
        val cy = ((y - paddingTop) / cellHeight).toInt().coerceIn(0, rows - 1)
        return Cell(cx, cy)
    }

    /** The top-left cell of the region whose centre is closest to a point. */
    fun regionAround(centerX: Float, centerY: Float, spanX: Int, spanY: Int): Cell {
        if (cellWidth <= 0 || cellHeight <= 0) return Cell(0, 0)
        val x = ((centerX - paddingLeft - spanX * cellWidth / 2f) / cellWidth).roundToInt()
        val y = ((centerY - paddingTop - spanY * cellHeight / 2f) / cellHeight).roundToInt()
        return Cell(x.coerceIn(0, (columns - spanX).coerceAtLeast(0)), y.coerceIn(0, (rows - spanY).coerceAtLeast(0)))
    }

    fun setHighlight(mode: Highlight, cellX: Int = 0, cellY: Int = 0, spanX: Int = 1, spanY: Int = 1) {
        val rect = Rect()
        regionRect(cellX, cellY, spanX, spanY, rect)
        val inset = dp(4).toFloat()
        val next = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
        if (mode == highlight && (mode == Highlight.NONE || next == highlightRect)) return
        highlight = mode
        highlightRect.set(next)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (highlight == Highlight.NONE) return
        val radius = dp(18).toFloat()
        if (highlight == Highlight.PLACE) {
            highlightPaint.style = Paint.Style.FILL
            highlightPaint.color = 0x33FFFFFF
            canvas.drawRoundRect(highlightRect, radius, radius, highlightPaint)
            highlightPaint.style = Paint.Style.STROKE
            highlightPaint.strokeWidth = dp(1.5f).toFloat()
            highlightPaint.color = 0xAAFFFFFF.toInt()
            canvas.drawRoundRect(highlightRect, radius, radius, highlightPaint)
        } else {
            highlightPaint.style = Paint.Style.STROKE
            highlightPaint.strokeWidth = dp(3).toFloat()
            highlightPaint.color = 0xEEFFFFFF.toInt()
            canvas.drawRoundRect(highlightRect, radius, radius, highlightPaint)
        }
    }
}
