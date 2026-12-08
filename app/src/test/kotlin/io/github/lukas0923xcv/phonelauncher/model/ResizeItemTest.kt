package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** A widget gets a new size: it stays where it is if it can, moves aside if it must, and never lands on another item. */
class ResizeItemTest {

    private fun app(name: String) = AppItem("pkg.$name", "pkg.$name.Main", 0, name)

    private fun widget(id: Int, spanX: Int = 2, spanY: Int = 2) = WidgetItem(id, "pkg.widgets", "pkg.widgets.W$id", 0).also {
        it.spanX = spanX
        it.spanY = spanY
    }

    private fun layout() = HomeLayout(4, 6, 4)

    private fun placed(layout: HomeLayout, item: HomeItem, x: Int, y: Int, page: Int = 0): HomeItem {
        assertTrue(layout.place(item, Container.DESKTOP, page, x, y))
        return item
    }

    private fun where(item: HomeItem) = "${item.page}:${item.x},${item.y} ${item.spanX}x${item.spanY}"

    // Staying in place

    @Test
    fun `a widget grows in place when the cells next to it are free`() {
        val layout = layout()
        val w = placed(layout, widget(1), 0, 0)
        assertTrue(layout.resizeItem(w, 4, 3))
        assertEquals("0:0,0 4x3", where(w))
        LayoutRules.check(layout, "grown")
    }

    @Test
    fun `a widget shrinks in place`() {
        val layout = layout()
        val w = placed(layout, widget(1, 4, 4), 0, 1)
        assertTrue(layout.resizeItem(w, 1, 1))
        assertEquals("0:0,1 1x1", where(w))
    }

    @Test
    fun `shrinking frees the cells it gave up`() {
        val layout = layout()
        val w = placed(layout, widget(1, 4, 2), 0, 0)
        assertFalse(layout.place(app("a"), Container.DESKTOP, 0, 3, 1))
        layout.resizeItem(w, 2, 2)
        assertTrue(layout.place(app("a"), Container.DESKTOP, 0, 3, 1))
    }

    @Test
    fun `growing takes the new cells`() {
        val layout = layout()
        val w = placed(layout, widget(1, 1, 1), 1, 1)
        layout.resizeItem(w, 3, 2)
        for (x in 1..3) for (y in 1..2) assertSame(w, layout.itemAt(Container.DESKTOP, 0, x, y))
        assertFalse(layout.place(app("a"), Container.DESKTOP, 0, 3, 2))
    }

    @Test
    fun `the widget's own cells do not stand in its way`() {
        val layout = layout()
        val w = placed(layout, widget(1, 2, 2), 1, 1)
        assertTrue(layout.resizeItem(w, 3, 3))
        assertEquals("0:1,1 3x3", where(w))
    }

    @Test
    fun `the same size changes nothing and is fine`() {
        val layout = layout()
        val w = placed(layout, widget(1, 2, 3), 2, 1)
        assertTrue(layout.resizeItem(w, 2, 3))
        assertEquals("0:2,1 2x3", where(w))
    }

    @Test
    fun `a widget can fill the whole page`() {
        val layout = layout()
        val w = placed(layout, widget(1, 1, 1), 3, 5)
        assertTrue(layout.resizeItem(w, 4, 6))
        assertEquals("0:0,0 4x6", where(w))
        LayoutRules.check(layout, "full page")
    }

    // Moving aside

    @Test
    fun `a widget at the right edge moves left to grow wider`() {
        val layout = layout()
        val w = placed(layout, widget(1, 2, 1), 2, 0)
        assertTrue(layout.resizeItem(w, 3, 1))
        assertEquals("0:1,0 3x1", where(w))
    }

    @Test
    fun `a widget at the bottom edge moves up to grow taller`() {
        val layout = layout()
        val w = placed(layout, widget(1, 1, 2), 0, 4)
        assertTrue(layout.resizeItem(w, 1, 4))
        assertEquals("0:0,2 1x4", where(w))
    }

    @Test
    fun `a widget blocked by an icon moves to the nearest region with room`() {
        val layout = layout()
        val w = placed(layout, widget(1, 2, 2), 0, 0)
        placed(layout, app("a"), 2, 0)
        assertTrue(layout.resizeItem(w, 3, 2))
        // Row 0 is blocked at column 2, so the nearest place for three columns is one row down.
        assertEquals("0:0,1 3x2", where(w))
        LayoutRules.check(layout, "moved aside")
    }

    @Test
    fun `the icon that was in the way stays where it was`() {
        val layout = layout()
        val w = placed(layout, widget(1, 2, 2), 0, 0)
        val a = placed(layout, app("a"), 2, 0)
        val b = placed(layout, app("b"), 3, 5)
        layout.resizeItem(w, 3, 2)
        assertEquals("0:2,0 1x1", where(a))
        assertEquals("0:3,5 1x1", where(b))
    }

    @Test
    fun `a widget stays on its page when it moves aside`() {
        val layout = layout()
        layout.addPage()
        val w = placed(layout, widget(1, 2, 2), 2, 4, page = 1)
        placed(layout, app("a"), 1, 4, page = 1)
        assertTrue(layout.resizeItem(w, 4, 2))
        assertEquals(1, w.page)
        assertEquals(2, layout.pageCount)
        LayoutRules.check(layout, "second page")
    }

    @Test
    fun `items on another page do not stand in the way`() {
        val layout = layout()
        layout.addPage()
        val w = placed(layout, widget(1, 1, 1), 0, 0)
        placed(layout, app("a"), 1, 0, page = 1)
        assertTrue(layout.resizeItem(w, 4, 1))
        assertEquals("0:0,0 4x1", where(w))
    }

    @Test
    fun `dock items do not stand in the way`() {
        val layout = layout()
        val w = placed(layout, widget(1, 1, 1), 0, 0)
        assertTrue(layout.place(app("dock"), Container.DOCK, 0, 1, 0))
        assertTrue(layout.resizeItem(w, 4, 1))
        assertEquals("0:0,0 4x1", where(w))
    }

    // Refusing

    @Test
    fun `no room on the page means no change at all`() {
        val layout = layout()
        val w = placed(layout, widget(1, 2, 2), 0, 0)
        // One icon in every row leaves no row free for the full width.
        for (y in 0 until 6) placed(layout, app("a$y"), 3, y)
        val before = LayoutRules.describe(layout)
        assertFalse(layout.resizeItem(w, 4, 1))
        assertEquals(before, LayoutRules.describe(layout))
        assertEquals("0:0,0 2x2", where(w))
    }

    @Test
    fun `a size larger than the grid is refused`() {
        val layout = layout()
        val w = placed(layout, widget(1), 0, 0)
        assertFalse(layout.resizeItem(w, 5, 2))
        assertFalse(layout.resizeItem(w, 2, 7))
        assertEquals("0:0,0 2x2", where(w))
    }

    @Test
    fun `a size of zero or less is refused`() {
        val layout = layout()
        val w = placed(layout, widget(1), 1, 1)
        assertFalse(layout.resizeItem(w, 0, 2))
        assertFalse(layout.resizeItem(w, 2, 0))
        assertFalse(layout.resizeItem(w, -1, -1))
        assertFalse(layout.resizeItem(w, Int.MIN_VALUE, 1))
        assertEquals("0:1,1 2x2", where(w))
    }

    @Test
    fun `a huge size is refused without counting cells one by one`() {
        val layout = layout()
        val w = placed(layout, widget(1), 0, 0)
        assertFalse(layout.resizeItem(w, Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals("0:0,0 2x2", where(w))
    }

    @Test
    fun `a widget that is not on the home screen is refused`() {
        val layout = layout()
        val w = widget(1)
        assertFalse(layout.resizeItem(w, 3, 3))
        assertEquals(2, w.spanX)
        assertTrue(layout.items.isEmpty())
    }

    @Test
    fun `a widget that was removed is refused`() {
        val layout = layout()
        val w = placed(layout, widget(1), 0, 0)
        layout.remove(w)
        assertFalse(layout.resizeItem(w, 3, 3))
        assertEquals(2, w.spanX)
    }

    @Test
    fun `an icon in the dock keeps its size`() {
        val layout = layout()
        val a = app("a")
        assertTrue(layout.place(a, Container.DOCK, 0, 0, 0))
        assertFalse(layout.resizeItem(a, 2, 1))
        assertEquals(1, a.spanX)
        LayoutRules.check(layout, "dock")
    }

    @Test
    fun `an app inside a folder keeps its size`() {
        val layout = layout()
        val a = placed(layout, app("a"), 0, 0)
        val b = app("b")
        val folder = layout.createFolder(a, b, "Folder")!!
        assertFalse(layout.resizeItem(b, 2, 2))
        assertEquals(1, b.spanX)
        assertEquals(2, folder.children.size)
        LayoutRules.check(layout, "folder")
    }

    @Test
    fun `an equal widget that is another object is not mistaken for the one on the page`() {
        val layout = layout()
        placed(layout, widget(1), 0, 0)
        val twin = widget(1)
        assertFalse(layout.resizeItem(twin, 1, 1))
        assertEquals(2, twin.spanX)
    }

    // Everything else is left alone

    @Test
    fun `resizing keeps the widget's id, and no item is added or lost`() {
        val layout = layout()
        val w = placed(layout, widget(1), 0, 0)
        placed(layout, app("a"), 3, 3)
        val id = w.id
        layout.resizeItem(w, 3, 3)
        assertEquals(id, w.id)
        assertEquals(2, layout.items.size)
        assertEquals(1, layout.items.count { it === w })
    }

    @Test
    fun `resizing adds no page`() {
        val layout = layout()
        val w = placed(layout, widget(1), 0, 0)
        for (y in 0 until 6) placed(layout, app("a$y"), 3, y)
        layout.resizeItem(w, 4, 4)
        assertEquals(1, layout.pageCount)
    }

    @Test
    fun `a resized widget survives saving and loading`() {
        val layout = layout()
        val w = placed(layout, widget(7), 1, 1)
        placed(layout, app("a"), 0, 0)
        assertTrue(layout.resizeItem(w, 3, 4))
        val loaded = LayoutJson.decode(LayoutJson.encode(layout))
        assertEquals(LayoutRules.describe(layout), LayoutRules.describe(loaded))
    }

    // At random

    @Test
    fun `whatever sizes are asked for, the rules of the home screen hold`() {
        val random = Random(20261208)
        repeat(300) { round ->
            val layout = HomeLayout(3 + random.nextInt(5), 4 + random.nextInt(6), 4)
            repeat(1 + random.nextInt(2)) { layout.addPage() }
            val widgets = ArrayList<HomeItem>()
            repeat(2 + random.nextInt(4)) { n ->
                val w = widget(n, 1 + random.nextInt(2), 1 + random.nextInt(2))
                layout.placeAnywhere(w, random.nextInt(layout.pageCount))
                widgets += w
            }
            repeat(random.nextInt(12)) { n -> layout.placeAnywhere(app("a$n"), random.nextInt(layout.pageCount)) }
            LayoutRules.check(layout, "round $round, start")
            repeat(40) { step ->
                val w = widgets[random.nextInt(widgets.size)]
                val spanX = random.nextInt(layout.columns + 3) - 1
                val spanY = random.nextInt(layout.rows + 3) - 1
                val before = LayoutRules.describe(layout)
                val others = layout.items.filter { it !== w }.associateWith { where(it) }
                val page = w.page
                val done = layout.resizeItem(w, spanX, spanY)
                val label = "round $round, step $step: ${spanX}x$spanY"
                LayoutRules.check(layout, label)
                if (done) {
                    assertEquals(label, spanX, w.spanX)
                    assertEquals(label, spanY, w.spanY)
                    assertEquals(label, page, w.page)
                } else {
                    assertEquals(label, before, LayoutRules.describe(layout))
                }
                for ((other, place) in others) assertEquals(label, place, where(other))
            }
        }
    }

    @Test
    fun `a size is only refused when no region of the page has room for it`() {
        val random = Random(4711)
        repeat(200) { round ->
            val layout = HomeLayout(4, 6, 4)
            val w = placed(layout, widget(1, 1, 1), random.nextInt(4), random.nextInt(6))
            repeat(random.nextInt(14)) { n ->
                val a = app("a$n")
                val x = random.nextInt(4)
                val y = random.nextInt(6)
                layout.place(a, Container.DESKTOP, 0, x, y)
            }
            val spanX = 1 + random.nextInt(4)
            val spanY = 1 + random.nextInt(6)
            var room = false
            for (y in 0..6 - spanY) for (x in 0..4 - spanX) {
                if (layout.isRegionFree(Container.DESKTOP, 0, x, y, spanX, spanY, ignore = w)) room = true
            }
            assertEquals("round $round: ${spanX}x$spanY", room, layout.resizeItem(w, spanX, spanY))
        }
    }

    @Test
    fun `a widget that has to move goes no further than it must`() {
        val random = Random(99)
        repeat(200) { round ->
            val layout = HomeLayout(5, 7, 4)
            val w = placed(layout, widget(1, 1, 1), random.nextInt(5), random.nextInt(7))
            repeat(random.nextInt(10)) { n -> layout.place(app("a$n"), Container.DESKTOP, 0, random.nextInt(5), random.nextInt(7)) }
            val fromX = w.x
            val fromY = w.y
            val spanX = 1 + random.nextInt(3)
            val spanY = 1 + random.nextInt(3)
            val free = ArrayList<Cell>()
            for (y in 0..7 - spanY) for (x in 0..5 - spanX) {
                if (layout.isRegionFree(Container.DESKTOP, 0, x, y, spanX, spanY, ignore = w)) free += Cell(x, y)
            }
            if (!layout.resizeItem(w, spanX, spanY)) return@repeat
            fun distance(c: Cell) = (c.x - fromX) * (c.x - fromX) + (c.y - fromY) * (c.y - fromY)
            val moved = distance(Cell(w.x, w.y))
            assertEquals("round $round", free.minOf { distance(it) }, moved)
        }
    }
}
