package io.github.lukas0923xcv.phonelauncher.home

import io.github.lukas0923xcv.phonelauncher.model.Cell
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Where a finger is on the grid and which page a swipe ends on. Numbers in, numbers out, with
 * nothing of Android in it, so unit tests cover it.
 */
internal object GridMath {

    /** The cell under a point, clamped to the grid. */
    fun cellAt(
        x: Float, y: Float, paddingLeft: Int, paddingTop: Int, cellWidth: Int, cellHeight: Int, columns: Int, rows: Int,
    ): Cell {
        if (cellWidth <= 0 || cellHeight <= 0) return Cell(0, 0)
        val cx = ((x - paddingLeft) / cellWidth).toInt().coerceIn(0, (columns - 1).coerceAtLeast(0))
        val cy = ((y - paddingTop) / cellHeight).toInt().coerceIn(0, (rows - 1).coerceAtLeast(0))
        return Cell(cx, cy)
    }

    /** The top-left cell of the region of [spanX] by [spanY] cells whose centre is closest to a point. */
    fun regionAround(
        centerX: Float, centerY: Float, spanX: Int, spanY: Int,
        paddingLeft: Int, paddingTop: Int, cellWidth: Int, cellHeight: Int, columns: Int, rows: Int,
    ): Cell {
        if (cellWidth <= 0 || cellHeight <= 0) return Cell(0, 0)
        val x = ((centerX - paddingLeft - spanX * cellWidth / 2f) / cellWidth).roundToInt()
        val y = ((centerY - paddingTop - spanY * cellHeight / 2f) / cellHeight).roundToInt()
        return Cell(x.coerceIn(0, (columns - spanX).coerceAtLeast(0)), y.coerceIn(0, (rows - spanY).coerceAtLeast(0)))
    }

    /**
     * True when a point is in the middle of a rectangle and not on its rim, which is a fifth of
     * the width and height on every side. The middle of an icon means "into a folder with it",
     * the rim means "next to it".
     */
    fun inMiddle(x: Float, y: Float, left: Int, top: Int, right: Int, bottom: Int): Boolean {
        val insetX = (right - left) * RIM
        val insetY = (bottom - top) * RIM
        return x > left + insetX && x < right - insetX && y > top + insetY && y < bottom - insetY
    }

    /**
     * Where the pages scroll to when the finger moves by [delta]. Past the first or last page the
     * content follows at a third of the speed and stops a third of a page out.
     */
    fun dragScroll(scrollX: Int, delta: Float, width: Int, pageCount: Int): Int {
        val max = ((pageCount - 1) * width).coerceAtLeast(0)
        var target = scrollX + delta
        if (target < 0 || target > max) target = scrollX + delta / 3f
        val limit = width / 3f
        return target.coerceIn(-limit, max + limit).roundToInt()
    }

    /**
     * The page a swipe ends on: a fast swipe goes on to the next page in its direction, a slow one
     * to the nearest page. The result can lie outside the pages; the caller clamps it.
     */
    fun settlePage(scrollX: Int, width: Int, velocityX: Float, minFlingVelocity: Float): Int {
        val position = scrollX.toFloat() / width
        return when {
            velocityX < -minFlingVelocity -> floor(position).toInt() + 1
            velocityX > minFlingVelocity -> floor(position).toInt()
            else -> position.roundToInt()
        }
    }

    private const val RIM = 0.2f
}
