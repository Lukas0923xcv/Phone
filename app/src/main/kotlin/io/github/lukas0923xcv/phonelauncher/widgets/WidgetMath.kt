package io.github.lukas0923xcv.phonelauncher.widgets

import kotlin.math.ceil

/** How much room a widget takes, free of Android classes. */
internal object WidgetMath {

    /**
     * How many cells a widget wants. The developer's own count of cells wins when there is one;
     * otherwise the smallest size in pixels is rounded up to whole cells. The result always fits
     * on a page.
     */
    fun spans(
        targetCellWidth: Int,
        targetCellHeight: Int,
        minWidth: Int,
        minHeight: Int,
        cellWidth: Int,
        cellHeight: Int,
        columns: Int,
        rows: Int,
    ): Pair<Int, Int> {
        if (targetCellWidth > 0 && targetCellHeight > 0) {
            return targetCellWidth.coerceIn(1, columns) to targetCellHeight.coerceIn(1, rows)
        }
        val x = if (cellWidth > 0) ceil(minWidth / cellWidth.toFloat()).toInt() else 2
        val y = if (cellHeight > 0) ceil(minHeight / cellHeight.toFloat()).toInt() else 1
        return x.coerceIn(1, columns) to y.coerceIn(1, rows)
    }

    /** A cell's size in pixels when no page is at hand to measure. Close enough to choose a widget's span. */
    fun estimatedCell(widthPixels: Int, heightPixels: Int, density: Float, columns: Int, rows: Int): Pair<Int, Int> {
        val width = widthPixels - (16 * density).toInt()
        // Status bar, navigation bar, dock and page dots together take about this much.
        val height = heightPixels - (190 * density).toInt()
        return (width / columns).coerceAtLeast(1) to (height / rows).coerceAtLeast(1)
    }
}
