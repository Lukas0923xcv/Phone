package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Single cases of applying an arrangement from Claude, each with the rule it stands for. */
class ArrangementRulesTest {

    private val refs = LinkedHashMap<String, HomeItem>()
    private val layout = HomeLayout(4, 5, 4)

    private fun app(name: String) = AppItem("com.$name", "com.$name.Main", 0, name)

    private fun onPage(name: String, page: Int, x: Int, y: Int): AppItem = app(name).also {
        assertTrue(layout.place(it, Container.DESKTOP, page, x, y))
        refs[name] = it
    }

    private fun inDock(name: String, slot: Int): AppItem = app(name).also {
        assertTrue(layout.place(it, Container.DOCK, 0, slot, 0))
        refs[name] = it
    }

    private fun folder(name: String, first: AppItem, second: AppItem, vararg more: AppItem): FolderItem {
        val made = layout.createFolder(first, second, name)!!
        for (item in more) assertTrue(layout.addToFolder(made, item))
        refs[name] = made
        return made
    }

    private fun entry(ref: String? = null, folder: String? = null, apps: List<String>? = null, x: Int? = null, y: Int? = null) =
        ArrangementSpec.Entry(ref, folder, apps, x, y)

    private fun apply(pages: List<List<ArrangementSpec.Entry>> = emptyList(), dock: List<ArrangementSpec.Entry> = emptyList(),
                      remove: Set<String> = emptySet()) =
        ArrangementBuilder.apply(layout, ArrangementSpec(pages, dock, remove)) { refs[it] }

    private fun place(item: HomeItem) = "${item.container} ${item.page} ${item.x},${item.y}"

    @Test
    fun `an item goes to the cell the answer names`() {
        val a = onPage("a", 0, 0, 0)
        apply(pages = listOf(listOf(entry("a", x = 3, y = 4))))
        assertEquals("DESKTOP 0 3,4", place(a))
    }

    @Test
    fun `without a cell the items fill the page in reading order`() {
        val a = onPage("a", 0, 3, 4)
        val b = onPage("b", 0, 2, 4)
        val c = onPage("c", 0, 1, 4)
        apply(pages = listOf(listOf(entry("c"), entry("a"), entry("b"))))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 0 1,0", "DESKTOP 0 2,0"), listOf(c, a, b).map(::place))
    }

    @Test
    fun `only one of two coordinates counts as no cell`() {
        val a = onPage("a", 0, 3, 4)
        apply(pages = listOf(listOf(entry("a", x = 2))))
        assertEquals("DESKTOP 0 0,0", place(a))
    }

    @Test
    fun `a taken cell sends the item to the nearest free one`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 3, 4)
        apply(pages = listOf(listOf(entry("a", x = 1, y = 1), entry("b", x = 1, y = 1))))
        assertEquals("DESKTOP 0 1,1", place(a))
        assertEquals(0, b.page)
        assertEquals(1, Math.abs(b.x - 1) + Math.abs(b.y - 1))
    }

    @Test
    fun `a cell outside the grid sends the item to the nearest one inside`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        apply(pages = listOf(listOf(entry("a", x = 40, y = 40), entry("b", x = -5, y = -5))))
        assertEquals("DESKTOP 0 3,4", place(a))
        assertEquals("DESKTOP 0 0,0", place(b))
    }

    @Test
    fun `the second list is the second page`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        apply(pages = listOf(listOf(entry("a")), listOf(entry("b"))))
        assertEquals(0, a.page)
        assertEquals(1, b.page)
        assertEquals(2, layout.pageCount)
    }

    @Test
    fun `an empty list keeps its page free and pages at the end go away`() {
        val a = onPage("a", 0, 0, 0)
        apply(pages = listOf(emptyList(), listOf(entry("a")), emptyList(), emptyList()))
        assertEquals(1, a.page)
        assertEquals(2, layout.pageCount)
    }

    @Test
    fun `more lists than pages allowed end on the last page`() {
        val names = (0 until HomeLayout.MAX_PAGES + 4).map { "n$it" }
        names.forEachIndexed { index, name -> onPage(name, 0, index % 4, index / 4) }
        apply(pages = names.map { listOf(entry(it)) })
        assertEquals(HomeLayout.MAX_PAGES, layout.pageCount)
        assertEquals(HomeLayout.MAX_PAGES - 1, refs.getValue(names.last()).page)
        assertEquals(names.size, layout.items.size)
    }

    @Test
    fun `a full page sends the rest to the next one`() {
        val names = (0 until 22).map { "n$it" }
        names.forEachIndexed { index, name -> onPage(name, index / 20, index % 4, (index % 20) / 4) }
        // All 22 are asked onto the first page, which has 20 cells.
        apply(pages = listOf(names.map { entry(it) }))
        assertEquals(20, layout.itemsOn(Container.DESKTOP, 0).size)
        assertEquals(2, layout.itemsOn(Container.DESKTOP, 1).size)
    }

    @Test
    fun `the dock takes items in the order given`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        apply(dock = listOf(entry("b"), entry("a")))
        assertEquals("DOCK 0 0,0", place(b))
        assertEquals("DOCK 0 1,0", place(a))
    }

    @Test
    fun `a dock slot that is named is used, a taken or missing one is replaced by the first free`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        apply(dock = listOf(entry("a", x = 2), entry("b", x = 2), entry("c", x = 9)))
        assertEquals("DOCK 0 2,0", place(a))
        assertEquals("DOCK 0 0,0", place(b))
        assertEquals("DOCK 0 1,0", place(c))
    }

    @Test
    fun `what does not fit into the dock lands on a page`() {
        val names = (0 until 6).map { "n$it" }
        names.forEachIndexed { index, name -> onPage(name, 0, index % 4, index / 4) }
        apply(dock = names.map { entry(it) })
        assertEquals(4, layout.itemsOn(Container.DOCK, 0).size)
        assertEquals(2, layout.itemsOn(Container.DESKTOP, 0).size)
    }

    @Test
    fun `a dock item nobody mentions keeps its slot`() {
        val a = inDock("a", 2)
        val b = onPage("b", 0, 0, 0)
        apply(dock = listOf(entry("b")))
        assertEquals("DOCK 0 2,0", place(a))
        assertEquals("DOCK 0 0,0", place(b))
    }

    @Test
    fun `a dock item whose slot was given away moves to a page`() {
        val a = inDock("a", 0)
        val b = onPage("b", 0, 0, 0)
        apply(dock = listOf(entry("b", x = 0)))
        assertEquals("DOCK 0 0,0", place(b))
        assertEquals(Container.DESKTOP, a.container)
        assertTrue(layout.items.any { it === a })
    }

    @Test
    fun `an item nobody mentions keeps its cell`() {
        val a = onPage("a", 0, 2, 3)
        val b = onPage("b", 0, 0, 0)
        apply(pages = listOf(listOf(entry("b", x = 1, y = 1))))
        assertEquals("DESKTOP 0 2,3", place(a))
    }

    @Test
    fun `an item whose cell was given away moves close by on its page`() {
        val a = onPage("a", 0, 2, 3)
        val b = onPage("b", 0, 0, 0)
        apply(pages = listOf(listOf(entry("b", x = 2, y = 3))))
        assertEquals("DESKTOP 0 2,3", place(b))
        assertEquals(0, a.page)
        assertEquals(1, Math.abs(a.x - 2) + Math.abs(a.y - 3))
    }

    @Test
    fun `a new item without a cell goes around the items nobody mentions`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1"))))
        assertEquals("DESKTOP 0 2,0", place(fresh))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 0 1,0"), listOf(a, b).map(::place))
    }

    @Test
    fun `several new items without a cell fill the gaps between the items nobody mentions`() {
        val a = onPage("a", 0, 1, 0)
        val b = onPage("b", 0, 3, 0)
        val fresh = (1..4).map { number -> app("fresh$number").also { refs["a$number"] = it } }
        apply(pages = listOf(fresh.indices.map { entry("a${it + 1}") }))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 0 2,0", "DESKTOP 0 0,1", "DESKTOP 0 1,1"), fresh.map(::place))
        assertEquals(listOf("DESKTOP 0 1,0", "DESKTOP 0 3,0"), listOf(a, b).map(::place))
    }

    @Test
    fun `an item that is mentioned gives up its cell to the entries before it`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        apply(pages = listOf(listOf(entry("b"), entry("a"))))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 0 1,0", "DESKTOP 0 2,0"), listOf(b, a, c).map(::place))
    }

    @Test
    fun `a new item named before an old one takes the first cell, and the old one the next`() {
        val a = onPage("a", 0, 0, 0)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1"), entry("a"))))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 0 1,0"), listOf(fresh, a).map(::place))
    }

    @Test
    fun `apps that go into a new folder give up their cells, the others keep theirs`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        apply(pages = listOf(listOf(entry(folder = "Pair", apps = listOf("b", "a")))))
        val made = layout.items.filterIsInstance<FolderItem>().single()
        assertEquals("DESKTOP 0 0,0", place(made))
        assertEquals(listOf(b, a), made.children)
        assertEquals("DESKTOP 0 2,0", place(c))
    }

    @Test
    fun `a new folder of apps from outside goes around the items nobody mentions`() {
        val a = onPage("a", 0, 0, 0)
        val first = app("first").also { refs["a1"] = it }
        val second = app("second").also { refs["a2"] = it }
        apply(pages = listOf(listOf(entry(folder = "Pair", apps = listOf("a1", "a2")))))
        val made = layout.items.filterIsInstance<FolderItem>().single()
        assertEquals("DESKTOP 0 1,0", place(made))
        assertEquals(listOf(first, second), made.children)
        assertEquals("DESKTOP 0 0,0", place(a))
    }

    @Test
    fun `a folder named inside another folder is not taken as mentioned and keeps its cell`() {
        val inner = folder("inner", onPage("a", 0, 0, 0), onPage("b", 0, 1, 0))
        val c = onPage("c", 0, 2, 0)
        val d = onPage("d", 0, 3, 0)
        apply(pages = listOf(listOf(entry(folder = "Outer", apps = listOf("inner", "c", "d")))))
        assertEquals("DESKTOP 0 0,0", place(inner))
        val outer = layout.items.filterIsInstance<FolderItem>().single { it.title == "Outer" }
        assertEquals("DESKTOP 0 1,0", place(outer))
        assertEquals(listOf(c, d), outer.children)
    }

    @Test
    fun `a removed item gives up its cell`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1"))), remove = setOf("a"))
        assertEquals("DESKTOP 0 0,0", place(fresh))
        assertEquals("DESKTOP 0 1,0", place(b))
        assertFalse(layout.items.any { it === a })
    }

    @Test
    fun `a new item on the second page leaves the first page alone`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 1, 0, 0)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(emptyList(), listOf(entry("a1"))))
        assertEquals("DESKTOP 1 1,0", place(fresh))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 1 0,0"), listOf(a, b).map(::place))
    }

    @Test
    fun `a page full of items nobody mentions still takes a new one, and one of them moves on`() {
        val old = (0 until 20).map { onPage("n$it", 0, it % 4, it / 4) }
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1"))))
        assertEquals("DESKTOP 0 0,0", place(fresh))
        assertEquals(19, old.count { it.page == 0 })
        assertEquals("DESKTOP 1 0,0", place(old[0]))
        assertEquals(21, layout.items.size)
        assertEquals(21, LayoutRules.check(layout, "full page").size)
    }

    @Test
    fun `a new item without a cell does not sit on a widget or on an item nobody mentions`() {
        val widget = WidgetItem(7, "com.w", "com.w.Provider", 0).apply { spanX = 2; spanY = 2 }
        assertTrue(layout.place(widget, Container.DESKTOP, 0, 0, 0))
        val a = onPage("a", 0, 2, 0)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1"))))
        assertEquals("DESKTOP 0 3,0", place(fresh))
        assertEquals("DESKTOP 0 2,0", place(a))
        assertEquals("DESKTOP 0 0,0", place(widget))
    }

    @Test
    fun `a new dock item without a slot goes around the dock items nobody mentions`() {
        val a = inDock("a", 0)
        val b = inDock("b", 1)
        val c = onPage("c", 0, 0, 0)
        apply(dock = listOf(entry("c")))
        assertEquals(listOf("DOCK 0 0,0", "DOCK 0 1,0", "DOCK 0 2,0"), listOf(a, b, c).map(::place))
    }

    @Test
    fun `a dock item that is mentioned gives up its slot to the entries before it`() {
        val a = inDock("a", 0)
        val b = inDock("b", 1)
        val c = onPage("c", 0, 0, 0)
        apply(dock = listOf(entry("c"), entry("a")))
        assertEquals(listOf("DOCK 0 0,0", "DOCK 0 2,0", "DOCK 0 1,0"), listOf(c, a, b).map(::place))
    }

    @Test
    fun `a full dock of items nobody mentions still takes a new one, and one of them moves to a page`() {
        val old = (0 until 4).map { inDock("d$it", it) }
        val c = onPage("c", 0, 0, 0)
        apply(dock = listOf(entry("c")))
        assertEquals("DOCK 0 0,0", place(c))
        assertEquals(Container.DESKTOP, old[0].container)
        assertEquals(listOf("DOCK 0 1,0", "DOCK 0 2,0", "DOCK 0 3,0"), old.drop(1).map(::place))
        assertEquals(5, layout.items.size)
    }

    @Test
    fun `a folder whose apps all go elsewhere gives up its cell`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 3, 3)
        folder("f", a, b)
        val c = onPage("c", 0, 1, 0)
        apply(pages = listOf(listOf(entry("a"), entry("b"))))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 0 2,0", "DESKTOP 0 1,0"), listOf(a, b, c).map(::place))
        assertTrue(layout.items.none { it is FolderItem })
    }

    @Test
    fun `a folder that keeps one app keeps its cell for it`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 3, 3)
        folder("f", a, b)
        apply(pages = listOf(listOf(entry("a"))))
        assertEquals(listOf("DESKTOP 0 1,0", "DESKTOP 0 0,0"), listOf(a, b).map(::place))
        assertTrue(layout.items.none { it is FolderItem })
    }

    @Test
    fun `an item keeps its cell when the folder that was put there goes away`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 3, 3)
        folder("f", a, b)
        val stays = onPage("stays", 0, 2, 2)
        apply(pages = listOf(listOf(entry("f", x = 2, y = 2), entry("a", x = 0, y = 1), entry("b", x = 1, y = 1))))
        assertEquals("DESKTOP 0 2,2", place(stays))
        assertEquals(listOf("DESKTOP 0 0,1", "DESKTOP 0 1,1"), listOf(a, b).map(::place))
        assertTrue(layout.items.none { it is FolderItem })
    }

    @Test
    fun `an item whose cell was given away does not push its neighbours on`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 0, 1)
        val d = onPage("d", 0, 1, 1)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1", x = 0, y = 0))))
        assertEquals("DESKTOP 0 0,0", place(fresh))
        assertEquals(listOf("DESKTOP 0 1,0", "DESKTOP 0 0,1", "DESKTOP 0 1,1"), listOf(b, c, d).map(::place))
        assertEquals(0, a.page)
        assertEquals(5, layout.items.size)
    }

    @Test
    fun `a dock item whose slot was given away does not push a page item on`() {
        val a = inDock("a", 0)
        val b = onPage("b", 0, 0, 0)
        val c = onPage("c", 0, 1, 0)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(dock = listOf(entry("a1", x = 0)))
        assertEquals("DOCK 0 0,0", place(fresh))
        assertEquals(listOf("DESKTOP 0 0,0", "DESKTOP 0 1,0"), listOf(b, c).map(::place))
        assertEquals(Container.DESKTOP, a.container)
    }

    @Test
    fun `a cell that is taken sends the item past the items nobody mentions`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val stays = onPage("stays", 0, 2, 0)
        apply(pages = listOf(listOf(entry("a", x = 1, y = 0), entry("b", x = 1, y = 0))))
        assertEquals("DESKTOP 0 1,0", place(a))
        // The free cell next to it on the left is as near as the one on the right, where an item stays.
        assertEquals("DESKTOP 0 2,0", place(stays))
        assertEquals(0, b.page)
        assertEquals(1, Math.abs(b.x - 1) + Math.abs(b.y))
    }

    @Test
    fun `a cell outside the grid sends the item to the nearest cell that nothing keeps`() {
        val stays = onPage("stays", 0, 3, 2)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1", x = 9, y = 2))))
        assertEquals("DESKTOP 0 3,2", place(stays))
        assertEquals(0, fresh.page)
        assertEquals(1, Math.abs(fresh.x - 3) + Math.abs(fresh.y - 2))
    }

    @Test
    fun `a cell under a widget sends the item past the items nobody mentions`() {
        val widget = WidgetItem(7, "com.w", "com.w.Provider", 0).apply { spanX = 4; spanY = 2 }
        assertTrue(layout.place(widget, Container.DESKTOP, 0, 0, 0))
        val stays = onPage("stays", 0, 1, 2)
        val fresh = app("fresh").also { refs["a1"] = it }
        apply(pages = listOf(listOf(entry("a1", x = 1, y = 1))))
        assertEquals("DESKTOP 0 1,2", place(stays))
        assertEquals(listOf(0, 2), listOf(fresh.page, fresh.y))
        assertEquals(1, Math.abs(fresh.x - 1))
    }

    @Test
    fun `a taken cell on a page full of items nobody mentions still gets the item, and one of them moves on`() {
        val old = (0 until 20).map { onPage("n$it", 0, it % 4, it / 4) }
        val first = app("first").also { refs["a1"] = it }
        val second = app("second").also { refs["a2"] = it }
        apply(pages = listOf(listOf(entry("a1", x = 2, y = 2), entry("a2", x = 2, y = 2))))
        assertEquals("DESKTOP 0 2,2", place(first))
        assertEquals(0, second.page)
        assertEquals(1, Math.abs(second.x - 2) + Math.abs(second.y - 2))
        assertEquals(18, old.count { it.page == 0 })
        assertEquals(22, LayoutRules.check(layout, "full page").size)
    }

    @Test
    fun `an item named twice is placed once, where it was named first`() {
        val a = onPage("a", 0, 0, 0)
        apply(pages = listOf(listOf(entry("a", x = 3, y = 0)), listOf(entry("a", x = 1, y = 1))), dock = emptyList())
        assertEquals("DESKTOP 0 3,0", place(a))
        assertEquals(1, layout.items.count { it === a })
    }

    @Test
    fun `the dock is filled before the pages`() {
        val a = onPage("a", 0, 0, 0)
        apply(pages = listOf(listOf(entry("a", x = 3, y = 0))), dock = listOf(entry("a")))
        assertEquals(Container.DOCK, a.container)
    }

    @Test
    fun `removing wins over placing`() {
        val a = onPage("a", 0, 0, 0)
        onPage("b", 0, 1, 0)
        apply(pages = listOf(listOf(entry("a", x = 3, y = 0))), remove = setOf("a"))
        assertFalse(layout.allItemsDeep().any { it === a })
        assertEquals(1, layout.items.size)
    }

    @Test
    fun `removing an app inside a folder leaves the folder`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        val games = folder("games", a, b, c)
        apply(remove = setOf("b"))
        assertEquals(listOf<HomeItem>(a, c), games.children)
        assertTrue(layout.items.any { it === games })
    }

    @Test
    fun `removing one of two apps in a folder leaves the other in the folder's cell`() {
        val a = onPage("a", 0, 2, 2)
        val b = onPage("b", 0, 1, 0)
        folder("games", a, b)
        apply(remove = setOf("b"))
        assertTrue(layout.items.none { it is FolderItem })
        assertEquals("DESKTOP 0 2,2", place(a))
    }

    @Test
    fun `removing a folder removes its icons and nothing else`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        folder("games", a, b)
        apply(remove = setOf("games"))
        assertEquals(listOf<HomeItem>(c), layout.allItemsDeep())
    }

    @Test
    fun `a widget cannot be removed or moved by an answer`() {
        val widget = WidgetItem(5, "com.w", "com.w.P", 0).apply { spanX = 2; spanY = 2 }
        assertTrue(layout.place(widget, Container.DESKTOP, 0, 1, 1))
        refs["w"] = widget
        apply(pages = listOf(listOf(entry("w", x = 0, y = 0))), dock = listOf(entry("w")), remove = setOf("w"))
        assertTrue(layout.items.any { it === widget })
        assertEquals("DESKTOP 0 1,1", place(widget))
    }

    @Test
    fun `a widget cannot go into a folder`() {
        val widget = WidgetItem(5, "com.w", "com.w.P", 0)
        assertTrue(layout.place(widget, Container.DESKTOP, 0, 3, 4))
        refs["w"] = widget
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        apply(pages = listOf(listOf(entry(folder = "Mix", apps = listOf("a", "w", "b")))))
        val made = layout.items.filterIsInstance<FolderItem>().single()
        assertEquals(listOf<HomeItem>(a, b), made.children)
        assertEquals("DESKTOP 0 3,4", place(widget))
    }

    @Test
    fun `a folder cannot go into a folder`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        val d = onPage("d", 0, 3, 0)
        val inner = folder("inner", a, b)
        apply(pages = listOf(listOf(entry(folder = "Outer", apps = listOf("inner", "c", "d")))))
        val outer = layout.items.filterIsInstance<FolderItem>().single { it.title == "Outer" }
        assertEquals(listOf<HomeItem>(c, d), outer.children)
        assertTrue(layout.items.any { it === inner })
        assertEquals(2, inner.children.size)
    }

    @Test
    fun `a new folder takes its apps out of the folders they were in`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        val d = onPage("d", 0, 3, 0)
        val old = folder("old", a, b, c)
        apply(pages = listOf(listOf(entry(folder = "New", apps = listOf("a", "d")))))
        val made = layout.items.filterIsInstance<FolderItem>().single { it.title == "New" }
        assertEquals(listOf<HomeItem>(a, d), made.children)
        assertEquals(listOf<HomeItem>(b, c), old.children)
    }

    @Test
    fun `a new folder with one app is just that app, with none it is nothing`() {
        val a = onPage("a", 0, 0, 0)
        apply(pages = listOf(listOf(entry(folder = "One", apps = listOf("a"), x = 2, y = 2), entry(folder = "None", apps = emptyList()))))
        assertEquals(listOf<HomeItem>(a), layout.items)
        assertEquals("DESKTOP 0 2,2", place(a))
    }

    @Test
    fun `a new folder without a list of apps is nothing`() {
        val a = onPage("a", 0, 0, 0)
        apply(pages = listOf(listOf(entry(folder = "Empty"))))
        assertEquals(listOf<HomeItem>(a), layout.items)
    }

    @Test
    fun `the name of a new folder loses the spaces around it`() {
        onPage("a", 0, 0, 0)
        onPage("b", 0, 1, 0)
        apply(pages = listOf(listOf(entry(folder = "  Games ", apps = listOf("a", "b")))))
        assertEquals("Games", layout.items.filterIsInstance<FolderItem>().single().title)
    }

    @Test
    fun `a folder is renamed and keeps its apps`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val games = folder("games", a, b)
        apply(pages = listOf(listOf(entry("games", folder = "Play"))))
        assertEquals("Play", games.title)
        assertEquals(listOf<HomeItem>(a, b), games.children)
    }

    @Test
    fun `an empty new name keeps the old one`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val games = folder("games", a, b)
        apply(pages = listOf(listOf(entry("games", folder = "   "))))
        assertEquals("games", games.title)
    }

    @Test
    fun `a folder with new content keeps what was left out on the home screen`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        val d = onPage("d", 0, 3, 0)
        val games = folder("games", a, b, c)
        apply(pages = listOf(listOf(entry("games", apps = listOf("a", "d")))))
        assertEquals(listOf<HomeItem>(a, d), games.children)
        // b and c were in the folder and are not in the new list. They are icons of their own now.
        assertTrue(layout.items.any { it === b })
        assertTrue(layout.items.any { it === c })
    }

    @Test
    fun `a folder emptied by its new content goes away and its apps stay`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        folder("games", a, b)
        apply(pages = listOf(listOf(entry("games", apps = emptyList()))))
        assertTrue(layout.items.none { it is FolderItem })
        assertEquals(setOf<HomeItem>(a, b), layout.items.toSet())
    }

    @Test
    fun `a folder that is placed and then loses apps to later entries is no folder any more`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val games = folder("games", a, b)
        apply(pages = listOf(listOf(entry("games", x = 3, y = 3), entry("b", x = 0, y = 4))))
        assertFalse(layout.items.any { it === games })
        assertEquals("DESKTOP 0 3,3", place(a))
        assertEquals("DESKTOP 0 0,4", place(b))
    }

    @Test
    fun `a folder that is placed and then loses all apps to later entries goes away`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val games = folder("games", a, b)
        apply(pages = listOf(listOf(entry("games", x = 3, y = 3), entry("a", x = 0, y = 4), entry("b", x = 1, y = 4))))
        assertFalse(layout.items.any { it === games })
        assertEquals(setOf<HomeItem>(a, b), layout.items.toSet())
    }

    @Test
    fun `the last app of a folder is not placed a second time by a later entry`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val c = onPage("c", 0, 2, 0)
        val d = onPage("d", 0, 3, 0)
        folder("games", a, b)
        // b leaves, so "games" is only a. A later folder asks for a again.
        apply(pages = listOf(listOf(entry("b", x = 0, y = 4), entry("games", x = 3, y = 3), entry(folder = "Late", apps = listOf("a", "c", "d")))))
        assertEquals(1, layout.allItemsDeep().count { it === a })
        assertEquals("DESKTOP 0 3,3", place(a))
        assertEquals(listOf<HomeItem>(c, d), layout.items.filterIsInstance<FolderItem>().single().children)
    }

    @Test
    fun `an app that is not on the home screen yet gets a place and an id`() {
        val fresh = app("fresh")
        refs["a1"] = fresh
        onPage("a", 0, 0, 0)
        apply(pages = listOf(listOf(entry("a1", x = 2, y = 2))))
        assertEquals("DESKTOP 0 2,2", place(fresh))
        assertNotEquals(0L, fresh.id)
    }

    @Test
    fun `an app that is not on the home screen and not mentioned stays away`() {
        refs["a1"] = app("fresh")
        val a = onPage("a", 0, 0, 0)
        apply(pages = listOf(listOf(entry("a"))))
        assertEquals(listOf<HomeItem>(a), layout.items)
    }

    @Test
    fun `two names for one item place it once`() {
        val a = onPage("a", 0, 0, 0)
        refs["alias"] = a
        apply(pages = listOf(listOf(entry("a", x = 1, y = 1), entry("alias", x = 2, y = 2))))
        assertEquals(1, layout.items.count { it === a })
        assertEquals("DESKTOP 0 1,1", place(a))
    }

    @Test
    fun `names that do not exist are reported once each, in the order met`() {
        onPage("a", 0, 0, 0)
        val result = apply(
            pages = listOf(listOf(entry("ghost"), entry(folder = "F", apps = listOf("a", "phantom", "ghost")))),
            dock = listOf(entry("spook")), remove = setOf("gone"),
        )
        assertEquals(listOf("gone", "spook", "ghost", "phantom"), result.unknownRefs)
    }

    @Test
    fun `an entry with nothing in it is skipped`() {
        val a = onPage("a", 0, 0, 0)
        val result = apply(pages = listOf(listOf(entry(), entry(x = 1, y = 1))), dock = listOf(entry()))
        assertTrue(result.unknownRefs.isEmpty())
        assertEquals("DESKTOP 0 0,0", place(a))
    }

    @Test
    fun `an answer for an empty home screen works`() {
        val result = apply(pages = listOf(listOf(entry("nobody"))), remove = setOf("nobody"))
        assertEquals(listOf("nobody"), result.unknownRefs)
        assertTrue(layout.items.isEmpty())
        assertEquals(1, layout.pageCount)
    }

    @Test
    fun `the items are the same objects afterwards`() {
        val a = onPage("a", 0, 0, 0)
        val before = a.id
        apply(pages = listOf(emptyList(), listOf(entry("a"))))
        assertSame(a, layout.items.single())
        assertEquals(before, a.id)
    }

    @Test
    fun `a shortcut is moved like an app and can live in a folder`() {
        val link = ShortcutItem("com.browser", "bookmark", 0, "Bookmark")
        assertTrue(layout.place(link, Container.DESKTOP, 0, 0, 0))
        refs["s"] = link
        onPage("a", 0, 1, 0)
        apply(pages = listOf(listOf(entry(folder = "Web", apps = listOf("s", "a")))))
        assertEquals(link, layout.items.filterIsInstance<FolderItem>().single().children.first())
    }

    @Test
    fun `a folder can go into the dock`() {
        val a = onPage("a", 0, 0, 0)
        val b = onPage("b", 0, 1, 0)
        val games = folder("games", a, b)
        apply(dock = listOf(entry("games", x = 1)))
        assertEquals("DOCK 0 1,0", place(games))
    }
}
