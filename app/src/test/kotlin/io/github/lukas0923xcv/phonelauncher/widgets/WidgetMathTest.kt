package io.github.lukas0923xcv.phonelauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetMathTest {

    private fun spans(
        targetX: Int = 0, targetY: Int = 0, minWidth: Int = 0, minHeight: Int = 0,
        cellWidth: Int = 250, cellHeight: Int = 300, columns: Int = 4, rows: Int = 6,
    ) = WidgetMath.spans(targetX, targetY, minWidth, minHeight, cellWidth, cellHeight, columns, rows)

    @Test
    fun `the developer's own count of cells wins`() {
        assertEquals(3 to 2, spans(targetX = 3, targetY = 2, minWidth = 2000, minHeight = 2000))
    }

    @Test
    fun `a count of cells larger than the page is cut to the page`() {
        assertEquals(4 to 6, spans(targetX = 9, targetY = 9))
        assertEquals(3 to 4, spans(targetX = 5, targetY = 5, columns = 3, rows = 4))
    }

    @Test
    fun `a count for one side only is not used`() {
        assertEquals(2 to 1, spans(targetX = 4, targetY = 0, minWidth = 400, minHeight = 100))
        assertEquals(2 to 1, spans(targetX = 0, targetY = 4, minWidth = 400, minHeight = 100))
    }

    @Test
    fun `without a count the smallest size is rounded up to whole cells`() {
        assertEquals(2 to 1, spans(minWidth = 251, minHeight = 300))
        assertEquals(1 to 2, spans(minWidth = 250, minHeight = 301))
        assertEquals(4 to 2, spans(minWidth = 1000, minHeight = 600))
    }

    @Test
    fun `a widget that asks for nothing takes one cell`() {
        assertEquals(1 to 1, spans())
        assertEquals(1 to 1, spans(minWidth = -50, minHeight = -50))
    }

    @Test
    fun `a widget wider than the page is cut to the page`() {
        assertEquals(4 to 6, spans(minWidth = 99_999, minHeight = 99_999))
    }

    @Test
    fun `without a measured cell a widget takes two by one`() {
        assertEquals(2 to 1, spans(minWidth = 800, minHeight = 800, cellWidth = 0, cellHeight = 0))
    }

    @Test
    fun `the result always fits on the page`() {
        val random = java.util.Random(6)
        repeat(3000) {
            val columns = 3 + random.nextInt(5)
            val rows = 4 + random.nextInt(6)
            val (x, y) = WidgetMath.spans(
                random.nextInt(12) - 2, random.nextInt(12) - 2, random.nextInt(3000) - 100, random.nextInt(3000) - 100,
                random.nextInt(400), random.nextInt(400), columns, rows,
            )
            assertTrue(x in 1..columns)
            assertTrue(y in 1..rows)
        }
    }

    @Test
    fun `the guessed cell divides the screen without the bars`() {
        // 1080 x 2400 at density 3: 48 px of side padding, 570 px for bars, dock and dots.
        assertEquals(258 to 305, WidgetMath.estimatedCell(1080, 2400, 3f, 4, 6))
    }

    @Test
    fun `more columns make narrower cells`() {
        val four = WidgetMath.estimatedCell(1080, 2400, 3f, 4, 6).first
        val seven = WidgetMath.estimatedCell(1080, 2400, 3f, 7, 6).first
        assertTrue(seven < four)
    }

    @Test
    fun `a tiny screen still gives a cell of one pixel`() {
        assertEquals(1 to 1, WidgetMath.estimatedCell(10, 10, 3f, 7, 9))
        assertEquals(1 to 1, WidgetMath.estimatedCell(0, 0, 1f, 4, 6))
    }

    @Test
    fun `a widget of the declared size fits the guessed cells`() {
        val (cellWidth, cellHeight) = WidgetMath.estimatedCell(1080, 2400, 3f, 4, 6)
        // A clock widget that asks for two cells' worth of pixels gets two cells.
        assertEquals(2 to 1, WidgetMath.spans(0, 0, cellWidth * 2, cellHeight, cellWidth, cellHeight, 4, 6))
        assertEquals(3 to 2, WidgetMath.spans(0, 0, cellWidth * 2 + 1, cellHeight + 1, cellWidth, cellHeight, 4, 6))
    }
}
