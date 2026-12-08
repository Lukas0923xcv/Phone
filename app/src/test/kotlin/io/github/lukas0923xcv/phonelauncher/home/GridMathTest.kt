package io.github.lukas0923xcv.phonelauncher.home

import io.github.lukas0923xcv.phonelauncher.model.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a finger is on the grid, and which page a swipe ends on. */
class GridMathTest {

    // A grid of 4 by 5 cells, each 100 wide and 120 high, with a padding of 10 left and 20 on top.
    private fun cellAt(x: Float, y: Float) = GridMath.cellAt(x, y, 10, 20, 100, 120, 4, 5)

    private fun around(x: Float, y: Float, spanX: Int = 1, spanY: Int = 1) =
        GridMath.regionAround(x, y, spanX, spanY, 10, 20, 100, 120, 4, 5)

    // The cell under a point

    @Test
    fun `the first cell starts after the padding`() {
        assertEquals(Cell(0, 0), cellAt(10f, 20f))
        assertEquals(Cell(0, 0), cellAt(109.9f, 139.9f))
    }

    @Test
    fun `a cell begins exactly on its left and top edge`() {
        assertEquals(Cell(1, 0), cellAt(110f, 20f))
        assertEquals(Cell(0, 1), cellAt(10f, 140f))
        assertEquals(Cell(3, 4), cellAt(310f, 500f))
    }

    @Test
    fun `every cell is found by its centre`() {
        for (cx in 0 until 4) for (cy in 0 until 5) {
            assertEquals(Cell(cx, cy), cellAt(10 + cx * 100 + 50f, 20 + cy * 120 + 60f))
        }
    }

    @Test
    fun `a point in the padding or left of the grid counts as the nearest cell`() {
        assertEquals(Cell(0, 0), cellAt(0f, 0f))
        assertEquals(Cell(0, 2), cellAt(-500f, 20 + 2 * 120 + 5f))
        assertEquals(Cell(2, 0), cellAt(10 + 2 * 100 + 5f, -500f))
    }

    @Test
    fun `a point right of or below the grid counts as the last column or row`() {
        assertEquals(Cell(3, 4), cellAt(10_000f, 10_000f))
        assertEquals(Cell(3, 0), cellAt(410f, 30f))
        assertEquals(Cell(0, 4), cellAt(20f, 620f))
    }

    @Test
    fun `a grid that has not been measured yet gives the first cell and does not divide by zero`() {
        assertEquals(Cell(0, 0), GridMath.cellAt(300f, 300f, 0, 0, 0, 0, 4, 5))
        assertEquals(Cell(0, 0), GridMath.cellAt(300f, 300f, 0, 0, 100, 0, 4, 5))
        assertEquals(Cell(0, 0), GridMath.cellAt(300f, 300f, 0, 0, -5, 100, 4, 5))
    }

    @Test
    fun `a grid without columns or rows gives the first cell`() {
        assertEquals(Cell(0, 0), GridMath.cellAt(300f, 300f, 0, 0, 100, 100, 0, 0))
    }

    @Test
    fun `a point that is no number gives a cell inside the grid`() {
        val cell = cellAt(Float.NaN, Float.NaN)
        assertTrue(cell.x in 0..3 && cell.y in 0..4)
        val far = cellAt(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        assertEquals(Cell(3, 0), far)
    }

    @Test
    fun `the cell is inside the grid for any point`() {
        val random = java.util.Random(21)
        repeat(20_000) {
            val columns = 1 + random.nextInt(9)
            val rows = 1 + random.nextInt(9)
            val cell = GridMath.cellAt(
                random.nextFloat() * 4000 - 1000, random.nextFloat() * 4000 - 1000,
                random.nextInt(60), random.nextInt(60), 1 + random.nextInt(300), 1 + random.nextInt(300), columns, rows,
            )
            assertTrue(cell.x in 0 until columns && cell.y in 0 until rows)
        }
    }

    // The region around a point

    @Test
    fun `an icon dropped on the centre of a cell lands in that cell`() {
        for (cx in 0 until 4) for (cy in 0 until 5) {
            assertEquals(Cell(cx, cy), around(10 + cx * 100 + 50f, 20 + cy * 120 + 60f))
        }
    }

    @Test
    fun `an icon dropped anywhere inside a cell lands in that cell`() {
        assertEquals(Cell(1, 1), around(10 + 100 + 1f, 20 + 120 + 1f))
        assertEquals(Cell(1, 1), around(10 + 100 + 99f, 20 + 120 + 119f))
    }

    @Test
    fun `a widget of two by two cells is placed around its centre`() {
        // Centred on the corner where the cells (1,1), (2,1), (1,2) and (2,2) meet.
        assertEquals(Cell(1, 1), around(10 + 200f, 20 + 240f, 2, 2))
        // Centred in the middle of cell (0,0): the nearest place is the top left corner.
        assertEquals(Cell(0, 0), around(10 + 50f, 20 + 60f, 2, 2))
    }

    @Test
    fun `a widget never sticks out of the grid`() {
        assertEquals(Cell(2, 3), around(10_000f, 10_000f, 2, 2))
        assertEquals(Cell(0, 0), around(-10_000f, -10_000f, 2, 2))
        assertEquals(Cell(0, 4), around(10_000f, 10_000f, 4, 1))
        assertEquals(Cell(3, 0), around(10_000f, 10_000f, 1, 5))
    }

    @Test
    fun `a widget larger than the grid starts in the first cell`() {
        assertEquals(Cell(0, 0), around(200f, 300f, 6, 8))
    }

    @Test
    fun `a region on a grid that has not been measured yet is the first cell`() {
        assertEquals(Cell(0, 0), GridMath.regionAround(300f, 300f, 2, 2, 0, 0, 0, 0, 4, 5))
    }

    @Test
    fun `the region fits into the grid for any point and any size that fits`() {
        val random = java.util.Random(22)
        repeat(20_000) {
            val columns = 1 + random.nextInt(9)
            val rows = 1 + random.nextInt(9)
            val spanX = 1 + random.nextInt(columns)
            val spanY = 1 + random.nextInt(rows)
            val cell = GridMath.regionAround(
                random.nextFloat() * 4000 - 1000, random.nextFloat() * 4000 - 1000, spanX, spanY,
                random.nextInt(60), random.nextInt(60), 1 + random.nextInt(300), 1 + random.nextInt(300), columns, rows,
            )
            assertTrue(cell.x >= 0 && cell.y >= 0 && cell.x + spanX <= columns && cell.y + spanY <= rows)
        }
    }

    @Test
    fun `for a single cell the region around a point is the cell under it`() {
        val random = java.util.Random(23)
        repeat(20_000) {
            val x = random.nextFloat() * 600 - 100
            val y = random.nextFloat() * 800 - 100
            // Exactly on an edge the two round differently. Anywhere else they agree.
            val onEdge = ((x - 10) % 100).let { it == 0f } || ((y - 20) % 120).let { it == 0f }
            if (!onEdge) assertEquals("$x,$y", cellAt(x, y), around(x, y))
        }
    }

    // Middle or rim

    @Test
    fun `the centre of an icon is its middle`() {
        assertTrue(GridMath.inMiddle(50f, 60f, 0, 0, 100, 120))
    }

    @Test
    fun `the outer fifth on every side is the rim`() {
        assertFalse(GridMath.inMiddle(19f, 60f, 0, 0, 100, 120))
        assertTrue(GridMath.inMiddle(21f, 60f, 0, 0, 100, 120))
        assertTrue(GridMath.inMiddle(79f, 60f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(81f, 60f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(50f, 23f, 0, 0, 100, 120))
        assertTrue(GridMath.inMiddle(50f, 25f, 0, 0, 100, 120))
        assertTrue(GridMath.inMiddle(50f, 95f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(50f, 97f, 0, 0, 100, 120))
    }

    @Test
    fun `the border between rim and middle belongs to the rim`() {
        assertFalse(GridMath.inMiddle(20f, 60f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(80f, 60f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(50f, 24f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(50f, 96f, 0, 0, 100, 120))
    }

    @Test
    fun `a point outside the icon is not its middle`() {
        assertFalse(GridMath.inMiddle(-5f, 60f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(150f, 60f, 0, 0, 100, 120))
        assertFalse(GridMath.inMiddle(50f, 500f, 0, 0, 100, 120))
    }

    @Test
    fun `the middle moves with the icon`() {
        assertTrue(GridMath.inMiddle(350f, 660f, 300, 600, 400, 720))
        assertFalse(GridMath.inMiddle(50f, 60f, 300, 600, 400, 720))
    }

    @Test
    fun `an icon without a size has no middle`() {
        assertFalse(GridMath.inMiddle(10f, 10f, 10, 10, 10, 10))
    }

    @Test
    fun `corners are rim`() {
        for ((x, y) in listOf(5f to 5f, 95f to 5f, 5f to 115f, 95f to 115f)) {
            assertFalse(GridMath.inMiddle(x, y, 0, 0, 100, 120))
        }
    }

    // Dragging the pages

    @Test
    fun `between the pages the content follows the finger`() {
        assertEquals(150, GridMath.dragScroll(100, 50f, 1000, 3))
        assertEquals(50, GridMath.dragScroll(100, -50f, 1000, 3))
        assertEquals(2000, GridMath.dragScroll(1990, 10f, 1000, 3))
    }

    @Test
    fun `past the first page the content follows at a third of the speed`() {
        assertEquals(-30, GridMath.dragScroll(0, -90f, 1000, 3))
        assertEquals(-40, GridMath.dragScroll(-30, -30f, 1000, 3))
    }

    @Test
    fun `past the last page the content follows at a third of the speed`() {
        assertEquals(2030, GridMath.dragScroll(2000, 90f, 1000, 3))
    }

    @Test
    fun `the content stops a third of a page past either end`() {
        assertEquals(-333, GridMath.dragScroll(-330, -3000f, 1000, 3))
        assertEquals(2333, GridMath.dragScroll(2330, 3000f, 1000, 3))
    }

    @Test
    fun `with one page there is nowhere to go but the rubber band`() {
        assertEquals(30, GridMath.dragScroll(0, 90f, 1000, 1))
        assertEquals(-30, GridMath.dragScroll(0, -90f, 1000, 1))
    }

    @Test
    fun `without pages nothing breaks`() {
        assertEquals(0, GridMath.dragScroll(0, 0f, 1000, 0))
        assertEquals(10, GridMath.dragScroll(0, 30f, 1000, 0))
    }

    @Test
    fun `coming back from past the end moves at full speed again`() {
        assertEquals(1990, GridMath.dragScroll(2030, -40f, 1000, 3))
    }

    @Test
    fun `dragging never leaves the rubber band for any movement`() {
        val random = java.util.Random(24)
        repeat(20_000) {
            val width = 300 + random.nextInt(1500)
            val pages = 1 + random.nextInt(8)
            val max = (pages - 1) * width
            val limit = width / 3
            val start = random.nextInt(max + 2 * limit + 1) - limit
            val result = GridMath.dragScroll(start, random.nextFloat() * 6000 - 3000, width, pages)
            assertTrue("$result", result >= -limit - 1 && result <= max + limit + 1)
        }
    }

    // Where a swipe ends

    @Test
    fun `a slow swipe ends on the nearest page`() {
        assertEquals(0, GridMath.settlePage(400, 1000, 0f, 600f))
        assertEquals(1, GridMath.settlePage(600, 1000, 0f, 600f))
        assertEquals(2, GridMath.settlePage(1600, 1000, 100f, 600f))
        assertEquals(1, GridMath.settlePage(1400, 1000, -100f, 600f))
    }

    @Test
    fun `a fast swipe to the left goes on to the next page, however short it was`() {
        assertEquals(1, GridMath.settlePage(50, 1000, -900f, 600f))
        assertEquals(2, GridMath.settlePage(1050, 1000, -900f, 600f))
    }

    @Test
    fun `a fast swipe to the right goes back a page, however short it was`() {
        assertEquals(0, GridMath.settlePage(950, 1000, 900f, 600f))
        assertEquals(1, GridMath.settlePage(1950, 1000, 900f, 600f))
    }

    @Test
    fun `a swipe exactly as fast as the limit is still a slow one`() {
        assertEquals(0, GridMath.settlePage(100, 1000, -600f, 600f))
        assertEquals(1, GridMath.settlePage(900, 1000, 600f, 600f))
    }

    @Test
    fun `a fast swipe from rest on a page moves one page and not two`() {
        assertEquals(2, GridMath.settlePage(1000, 1000, -900f, 600f))
        assertEquals(1, GridMath.settlePage(1000, 1000, 900f, 600f))
    }

    @Test
    fun `a swipe past the first page asks for a page before it, which the caller clamps`() {
        assertEquals(-1, GridMath.settlePage(-100, 1000, 900f, 600f))
        assertEquals(0, GridMath.settlePage(-100, 1000, 0f, 600f))
        assertEquals(0, GridMath.settlePage(-100, 1000, -900f, 600f))
    }

    @Test
    fun `a swipe never jumps more than one page from where the finger let go`() {
        val random = java.util.Random(25)
        repeat(20_000) {
            val width = 300 + random.nextInt(1500)
            val scroll = random.nextInt(8 * width) - width
            val page = GridMath.settlePage(scroll, width, random.nextFloat() * 8000 - 4000, 600f)
            val position = scroll.toFloat() / width
            assertTrue("$page from $position", page >= position - 1 && page <= position + 1)
        }
    }
}
