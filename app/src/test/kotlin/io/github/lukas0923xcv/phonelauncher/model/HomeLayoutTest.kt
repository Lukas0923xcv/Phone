package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {

    private fun app(name: String) = AppItem("pkg.$name", "pkg.$name.Main", 0, name)

    private fun layout() = HomeLayout(4, 6, 4)

    @Test
    fun `an item lands on a free cell and gets an id`() {
        val layout = layout()
        val item = app("a")
        assertTrue(layout.place(item, Container.DESKTOP, 0, 1, 2))
        assertSame(item, layout.itemAt(Container.DESKTOP, 0, 1, 2))
        assertTrue(item.id > 0)
    }

    @Test
    fun `a taken cell refuses a second item and keeps the first`() {
        val layout = layout()
        val first = app("a")
        val second = app("b")
        layout.place(first, Container.DESKTOP, 0, 0, 0)
        assertFalse(layout.place(second, Container.DESKTOP, 0, 0, 0))
        assertSame(first, layout.itemAt(Container.DESKTOP, 0, 0, 0))
        assertEquals(1, layout.items.size)
    }

    @Test
    fun `cells outside the grid are refused`() {
        val layout = layout()
        assertFalse(layout.place(app("a"), Container.DESKTOP, 0, 4, 0))
        assertFalse(layout.place(app("b"), Container.DESKTOP, 0, 0, 6))
        assertFalse(layout.place(app("c"), Container.DESKTOP, 0, -1, 0))
        assertFalse(layout.place(app("d"), Container.DOCK, 0, 4, 0))
        assertTrue(layout.items.isEmpty())
    }

    @Test
    fun `moving an item frees its old cell`() {
        val layout = layout()
        val item = app("a")
        layout.place(item, Container.DESKTOP, 0, 0, 0)
        assertTrue(layout.place(item, Container.DESKTOP, 0, 3, 5))
        assertNull(layout.itemAt(Container.DESKTOP, 0, 0, 0))
        assertEquals(1, layout.items.size)
    }

    @Test
    fun `a widget blocks every cell it spans`() {
        val layout = layout()
        val widget = WidgetItem(7, "pkg.w", "pkg.w.Provider", 0).apply { spanX = 2; spanY = 2 }
        assertTrue(layout.place(widget, Container.DESKTOP, 0, 1, 1))
        assertFalse(layout.isRegionFree(Container.DESKTOP, 0, 2, 2, 1, 1))
        assertTrue(layout.isRegionFree(Container.DESKTOP, 0, 3, 1, 1, 1))
        assertTrue(layout.isRegionFree(Container.DESKTOP, 0, 1, 1, 2, 2, ignore = widget))
        assertFalse("widgets do not fit the dock", layout.place(widget, Container.DOCK, 0, 0, 0))
        assertSame(widget, layout.itemAt(Container.DESKTOP, 0, 2, 2))
    }

    @Test
    fun `the nearest free cell is found around a taken one`() {
        val layout = layout()
        layout.place(app("a"), Container.DESKTOP, 0, 1, 1)
        val cell = layout.findFreeCell(Container.DESKTOP, 0, 1, 1, 1, 1)
        assertNotNull(cell)
        val distance = Math.abs(cell!!.x - 1) + Math.abs(cell.y - 1)
        assertEquals(1, distance)
    }

    @Test
    fun `a full page has no free cell`() {
        val layout = layout()
        for (y in 0 until 6) for (x in 0 until 4) layout.place(app("a$x$y"), Container.DESKTOP, 0, x, y)
        assertNull(layout.findFreeCell(Container.DESKTOP, 0, 1, 1, 0, 0))
    }

    @Test
    fun `placing anywhere opens a new page when all are full`() {
        val layout = layout()
        for (y in 0 until 6) for (x in 0 until 4) layout.place(app("a$x$y"), Container.DESKTOP, 0, x, y)
        val spot = layout.placeAnywhere(app("extra"))
        assertEquals(Placement(1, 0, 0), spot)
        assertEquals(2, layout.pageCount)
        assertEquals(25, layout.items.size)
    }

    @Test
    fun `dropping an app on another makes a folder in the same cell`() {
        val layout = layout()
        val target = app("a")
        val added = app("b")
        layout.place(target, Container.DESKTOP, 0, 2, 3)
        layout.place(added, Container.DESKTOP, 0, 0, 0)
        val folder = layout.createFolder(target, added, "")
        assertNotNull(folder)
        assertSame(folder, layout.itemAt(Container.DESKTOP, 0, 2, 3))
        assertNull(layout.itemAt(Container.DESKTOP, 0, 0, 0))
        assertEquals(listOf<HomeItem>(target, added), folder!!.children)
        assertEquals(1, layout.items.size)
        assertEquals(3, layout.allItemsDeep().size)
    }

    @Test
    fun `widgets and folders cannot go into a folder`() {
        val layout = layout()
        val target = app("a")
        val widget = WidgetItem(1, "p", "c", 0)
        layout.place(target, Container.DESKTOP, 0, 0, 0)
        layout.place(widget, Container.DESKTOP, 0, 1, 0)
        assertNull(layout.createFolder(target, widget, ""))
        assertEquals(2, layout.items.size)
    }

    @Test
    fun `a folder with one app left becomes that app again`() {
        val layout = layout()
        val a = app("a")
        val b = app("b")
        layout.place(a, Container.DESKTOP, 0, 2, 3)
        layout.place(b, Container.DESKTOP, 0, 0, 0)
        val folder = layout.createFolder(a, b, "")!!
        // Moving b out leaves a alone in the folder.
        assertTrue(layout.place(b, Container.DESKTOP, 0, 0, 0))
        assertSame(a, layout.itemAt(Container.DESKTOP, 0, 2, 3))
        assertSame(b, layout.itemAt(Container.DESKTOP, 0, 0, 0))
        assertFalse(layout.items.contains(folder))
        assertEquals(2, layout.items.size)
    }

    @Test
    fun `adding to a folder moves the item out of the grid`() {
        val layout = layout()
        val a = app("a")
        val b = app("b")
        val c = app("c")
        layout.place(a, Container.DESKTOP, 0, 0, 0)
        layout.place(b, Container.DESKTOP, 0, 1, 0)
        layout.place(c, Container.DOCK, 0, 0, 0)
        val folder = layout.createFolder(a, b, "Tools")!!
        assertTrue(layout.addToFolder(folder, c))
        assertEquals(3, folder.children.size)
        assertNull(layout.itemAt(Container.DOCK, 0, 0, 0))
        assertFalse("adding twice changes nothing", layout.addToFolder(folder, c))
        assertEquals(3, folder.children.size)
    }

    @Test
    fun `removing by package also reaches into folders`() {
        val layout = layout()
        val a = app("a")
        val b = app("b")
        val c = app("c")
        layout.place(a, Container.DESKTOP, 0, 0, 0)
        layout.place(b, Container.DESKTOP, 0, 1, 0)
        layout.place(c, Container.DESKTOP, 0, 2, 0)
        layout.createFolder(a, b, "")
        val removed = layout.removeWhere { it is AppItem && it.packageName == "pkg.b" }
        assertEquals(1, removed)
        // The folder had two apps, so it dissolves back into the remaining one.
        assertSame(a, layout.itemAt(Container.DESKTOP, 0, 0, 0))
        assertEquals(2, layout.items.size)
    }

    @Test
    fun `a smaller grid moves items but never loses one`() {
        val layout = HomeLayout(5, 7, 5)
        val all = ArrayList<HomeItem>()
        for (y in 0 until 7) for (x in 0 until 5) {
            val item = app("a$x$y")
            layout.place(item, Container.DESKTOP, 0, x, y)
            all.add(item)
        }
        for (x in 0 until 5) {
            val item = app("dock$x")
            layout.place(item, Container.DOCK, 0, x, 0)
            all.add(item)
        }
        layout.resize(3, 4, 3)
        assertEquals(all.size, layout.items.size)
        assertTrue(layout.items.containsAll(all))
        for (item in layout.items) {
            assertTrue(item.x >= 0 && item.x < layout.columnsOf(item.container))
            assertTrue(item.y >= 0 && item.y < layout.rowsOf(item.container))
        }
        // No two items share a cell.
        val cells = layout.items.map { Triple(it.container, if (it.container == Container.DOCK) 0 else it.page, it.x to it.y) }
        assertEquals(cells.size, cells.toSet().size)
    }

    @Test
    fun `a widget wider than the new grid is narrowed, not dropped`() {
        val layout = HomeLayout(5, 6, 4)
        val widget = WidgetItem(3, "p", "c", 0).apply { spanX = 5; spanY = 2 }
        layout.place(widget, Container.DESKTOP, 0, 0, 0)
        layout.resize(3, 6, 4)
        assertTrue(layout.items.contains(widget))
        assertEquals(3, widget.spanX)
    }

    @Test
    fun `empty pages at the end go away but one page always stays`() {
        val layout = layout()
        val item = app("a")
        layout.place(item, Container.DESKTOP, 2, 0, 0)
        assertEquals(3, layout.pageCount)
        layout.remove(item)
        layout.trimEmptyPages()
        assertEquals(1, layout.pageCount)
    }

    @Test
    fun `removing an empty middle page shifts the later pages`() {
        val layout = layout()
        val first = app("a")
        val last = app("b")
        layout.place(first, Container.DESKTOP, 0, 0, 0)
        layout.place(last, Container.DESKTOP, 2, 1, 1)
        assertFalse("a page with items stays", layout.removePageIfEmpty(0))
        assertTrue(layout.removePageIfEmpty(1))
        assertEquals(2, layout.pageCount)
        assertEquals(1, last.page)
        assertSame(last, layout.itemAt(Container.DESKTOP, 1, 1, 1))
    }

    @Test
    fun `the page count stops at the maximum`() {
        val layout = layout()
        repeat(40) { layout.addPage() }
        assertEquals(HomeLayout.MAX_PAGES, layout.pageCount)
        layout.ensurePageCount(500)
        assertEquals(HomeLayout.MAX_PAGES, layout.pageCount)
    }

    @Test
    fun `a full home screen grows past the maximum and gives the page back when it empties`() {
        val layout = layout()
        for (i in 0 until HomeLayout.MAX_PAGES * 24) layout.placeAnywhere(app("a$i"))
        assertEquals(HomeLayout.MAX_PAGES, layout.pageCount)
        val extra = app("extra")
        assertEquals(Placement(HomeLayout.MAX_PAGES, 0, 0), layout.placeAnywhere(extra))
        assertEquals(HomeLayout.MAX_PAGES + 1, layout.pageCount)
        layout.trimEmptyPages()
        assertEquals("a page with an item stays", HomeLayout.MAX_PAGES + 1, layout.pageCount)
        layout.remove(extra)
        layout.trimEmptyPages()
        assertEquals(HomeLayout.MAX_PAGES, layout.pageCount)
    }

    @Test
    fun `an empty page past the maximum closes up, one before it stays`() {
        val layout = layout()
        val all = (0 until (HomeLayout.MAX_PAGES + 2) * 24).map { app("a$it").also { item -> layout.placeAnywhere(item) } }
        assertEquals(HomeLayout.MAX_PAGES + 2, layout.pageCount)
        val last = all.last()
        assertEquals(HomeLayout.MAX_PAGES + 1, last.page)
        // Page 3 and the first page past the maximum lose all their items.
        for (item in all.filter { it.page == 2 || it.page == HomeLayout.MAX_PAGES }) layout.remove(item)
        layout.trimEmptyPages()
        assertEquals(HomeLayout.MAX_PAGES + 1, layout.pageCount)
        assertEquals(HomeLayout.MAX_PAGES, last.page)
        assertTrue("an empty page among the first twelve is the user's to keep", layout.itemsOn(Container.DESKTOP, 2).isEmpty())
    }

    @Test
    fun `a refused placement opens no page`() {
        val layout = layout()
        assertFalse(layout.place(app("a"), Container.DESKTOP, 5, -1, 0))
        assertFalse(layout.place(app("b"), Container.DESKTOP, 5, 0, 99))
        assertEquals(1, layout.pageCount)
        assertFalse("a page past the maximum cannot be opened by hand", layout.place(app("c"), Container.DESKTOP, HomeLayout.MAX_PAGES, 0, 0))
        assertEquals(1, layout.pageCount)
    }

    @Test
    fun `a widget stays out of the dock, whatever its size`() {
        val layout = layout()
        val widget = WidgetItem(9, "p", "c", 0)
        assertFalse(layout.place(widget, Container.DOCK, 0, 0, 0))
        assertTrue(layout.items.isEmpty())
    }

    @Test
    fun `the dock reports its first free slot`() {
        val layout = layout()
        layout.place(app("a"), Container.DOCK, 0, 0, 0)
        layout.place(app("b"), Container.DOCK, 0, 1, 0)
        assertEquals(2, layout.firstFreeDockSlot())
        layout.place(app("c"), Container.DOCK, 0, 2, 0)
        layout.place(app("d"), Container.DOCK, 0, 3, 0)
        assertNull(layout.firstFreeDockSlot())
    }
}
