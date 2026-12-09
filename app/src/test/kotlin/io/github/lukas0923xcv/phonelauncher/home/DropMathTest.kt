package io.github.lukas0923xcv.phonelauncher.home

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import io.github.lukas0923xcv.phonelauncher.model.LayoutRules
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/** Which place lies under a held item, and what letting go there changes. */
class DropMathTest {

    private fun app(name: String) = AppItem("pkg.$name", "pkg.$name.Main", 0, name)

    private fun shortcut(name: String) = ShortcutItem("pkg.$name", "id", 0, name)

    private fun widget(id: Int, spanX: Int, spanY: Int) = WidgetItem(id, "pkg.w", "pkg.w.Provider", 0).also {
        it.spanX = spanX
        it.spanY = spanY
    }

    /** Four columns and five rows of cells 100 wide and 120 high, starting 20 in and 10 down. */
    private val grid = GridShape(20, 10, 100, 120, 4, 5)

    private val dock = GridShape(20, 0, 100, 120, 4, 1)

    private fun layout() = HomeLayout(4, 5, 4)

    private fun <T : HomeItem> placed(layout: HomeLayout, item: T, x: Int, y: Int, page: Int = 0): T {
        assertTrue(layout.place(item, Container.DESKTOP, page, x, y))
        return item
    }

    private fun centreX(cell: Int) = 20f + cell * 100 + 50

    private fun centreY(cell: Int) = 10f + cell * 120 + 60

    private fun target(layout: HomeLayout, item: HomeItem, x: Float, y: Float, page: Int = 0) =
        DropMath.targetOnGrid(layout, item, Container.DESKTOP, page, grid, x, y)

    private fun place(target: DropTarget) = (target as DropTarget.Place).let { it.x to it.y }

    // What goes into a folder

    @Test
    fun `apps and shortcuts go into a folder with an app, a shortcut or a folder`() {
        val folder = FolderItem("F")
        for (dragged in listOf<HomeItem>(app("a"), shortcut("s"))) {
            for (occupant in listOf<HomeItem>(app("b"), shortcut("t"), folder)) {
                assertTrue(DropMath.canCombine(dragged, occupant))
            }
        }
    }

    @Test
    fun `an icon a focus time hides is no folder to drop into, the item lands next to it`() {
        val layout = layout()
        val unseen = placed(layout, app("unseen"), 1, 1)
        val held = app("held")
        val found = DropMath.targetOnGrid(layout, held, Container.DESKTOP, 0, grid, centreX(1), centreY(1)) { it === unseen }
        val (x, y) = place(found)
        assertEquals(1, Math.abs(x - 1) + Math.abs(y - 1))
        assertTrue(DropMath.apply(layout, held, true, found) { })
        assertEquals(listOf(1, 1), listOf(unseen.x, unseen.y))
        assertTrue(layout.items.none { it is FolderItem })
        assertEquals(2, layout.items.size)
    }

    @Test
    fun `the same icon takes the item into a folder once nothing hides it`() {
        val layout = layout()
        val seen = placed(layout, app("seen"), 1, 1)
        val found = DropMath.targetOnGrid(layout, app("held"), Container.DESKTOP, 0, grid, centreX(1), centreY(1)) { false }
        assertSame(seen, (found as DropTarget.Folder).occupant)
    }

    @Test
    fun `a folder that a focus time hides whole takes nothing, one that still shows an app does`() {
        val layout = layout()
        val unseen = layout.createFolder(placed(layout, app("a"), 0, 0), placed(layout, app("b"), 1, 0), "Unseen")!!
        val half = layout.createFolder(placed(layout, app("c"), 2, 2), placed(layout, app("d"), 3, 2), "Half")!!
        val hidden: (HomeItem) -> Boolean = { it === unseen }
        val overUnseen = DropMath.targetOnGrid(layout, app("held"), Container.DESKTOP, 0, grid, centreX(unseen.x), centreY(unseen.y), hidden)
        assertTrue(overUnseen is DropTarget.Place)
        val overHalf = DropMath.targetOnGrid(layout, app("held"), Container.DESKTOP, 0, grid, centreX(half.x), centreY(half.y), hidden)
        assertSame(half, (overHalf as DropTarget.Folder).occupant)
    }

    @Test
    fun `over a hidden icon on a page without a free cell there is no room`() {
        val layout = layout()
        val all = (0 until 20).map { placed(layout, app("n$it"), it % 4, it / 4) }
        val found = DropMath.targetOnGrid(layout, app("held"), Container.DESKTOP, 0, grid, centreX(2), centreY(2)) { it === all[10] }
        assertSame(DropTarget.Full, found)
    }

    @Test
    fun `a hidden icon in the dock keeps its slot and the item takes the next one`() {
        val layout = layout()
        val unseen = app("unseen")
        assertTrue(layout.place(unseen, Container.DOCK, 0, 1, 0))
        val found = DropMath.targetOnGrid(layout, app("held"), Container.DOCK, 0, dock, 20f + 150, 60f) { it === unseen }
        val slot = (found as DropTarget.Place).x
        assertTrue(slot == 0 || slot == 2)
        assertEquals(Container.DOCK, found.container)
    }

    @Test
    fun `the drag asks the home screen which icons a focus time hides`() {
        val controller = source("DragController.kt")
        assertTrue("{ host.isHiddenNow(it) }" in controller.substringAfter("DropMath.targetOnGrid("))
        val activity = source("HomeActivity.kt")
        assertTrue("override fun isHiddenNow(item: HomeItem): Boolean = isHiddenByFocus(item)" in activity)
    }

    @Test
    fun `a widget goes into no folder and nothing goes into a widget`() {
        val widget = widget(1, 2, 2)
        assertFalse(DropMath.canCombine(widget, app("a")))
        assertFalse(DropMath.canCombine(widget, FolderItem("F")))
        assertFalse(DropMath.canCombine(app("a"), widget))
        assertFalse(DropMath.canCombine(shortcut("s"), widget))
    }

    @Test
    fun `a folder goes into no folder`() {
        assertFalse(DropMath.canCombine(FolderItem("F"), FolderItem("G")))
        assertFalse(DropMath.canCombine(FolderItem("F"), app("a")))
    }

    // The place under the finger

    @Test
    fun `over an empty cell the item lands in that cell`() {
        val layout = layout()
        val item = app("a")
        for (x in 0 until 4) {
            for (y in 0 until 5) {
                assertEquals(x to y, place(target(layout, item, centreX(x), centreY(y))))
            }
        }
    }

    @Test
    fun `the place is on the page and in the container that were asked about`() {
        val layout = layout()
        layout.addPage()
        val found = target(layout, app("a"), centreX(1), centreY(1), page = 1) as DropTarget.Place
        assertEquals(Container.DESKTOP, found.container)
        assertEquals(1, found.page)
        assertEquals(1, found.spanX)
        assertEquals(1, found.spanY)
    }

    @Test
    fun `over the middle of another app the item goes into a folder with it`() {
        val layout = layout()
        val other = placed(layout, app("b"), 2, 3)
        val found = target(layout, app("a"), centreX(2), centreY(3)) as DropTarget.Folder
        assertSame(other, found.occupant)
        assertEquals(0, found.page)
    }

    @Test
    fun `over the rim of another app the item lands next to it`() {
        val layout = layout()
        placed(layout, app("b"), 2, 3)
        // Ten pixels inside the cell's left side: its rim is a fifth of 100 wide.
        val found = target(layout, app("a"), 20f + 2 * 100 + 10, centreY(3))
        assertTrue(found is DropTarget.Place)
        assertTrue(place(found) != (2 to 3))
    }

    @Test
    fun `the rim is a fifth of the cell on every side`() {
        val layout = layout()
        placed(layout, app("b"), 1, 1)
        val item = app("a")
        val left = 20f + 100
        val top = 10f + 120
        assertTrue(target(layout, item, left + 21, top + 60) is DropTarget.Folder)
        assertTrue(target(layout, item, left + 19, top + 60) is DropTarget.Place)
        assertTrue(target(layout, item, left + 79, top + 60) is DropTarget.Folder)
        assertTrue(target(layout, item, left + 81, top + 60) is DropTarget.Place)
        assertTrue(target(layout, item, left + 50, top + 25) is DropTarget.Folder)
        assertTrue(target(layout, item, left + 50, top + 23) is DropTarget.Place)
        assertTrue(target(layout, item, left + 50, top + 95) is DropTarget.Folder)
        assertTrue(target(layout, item, left + 50, top + 97) is DropTarget.Place)
    }

    @Test
    fun `over a folder the item goes into that folder`() {
        val layout = layout()
        val first = placed(layout, app("b"), 0, 0)
        val folder = layout.createFolder(first, app("c"), "F")!!
        val found = target(layout, app("a"), centreX(0), centreY(0)) as DropTarget.Folder
        assertSame(folder, found.occupant)
    }

    @Test
    fun `held over its own place an item stays there and makes no folder with itself`() {
        val layout = layout()
        val item = placed(layout, app("a"), 2, 2)
        assertEquals(2 to 2, place(target(layout, item, centreX(2), centreY(2))))
    }

    @Test
    fun `a widget over an app lands beside it`() {
        val layout = layout()
        placed(layout, app("b"), 0, 0)
        val widget = widget(1, 2, 2)
        val found = target(layout, widget, centreX(0), centreY(0)) as DropTarget.Place
        assertEquals(2, found.spanX)
        assertEquals(2, found.spanY)
        assertTrue(layout.place(widget, found.container, found.page, found.x, found.y))
        LayoutRules.check(layout, "widget beside an app")
    }

    @Test
    fun `an app over a widget lands in the nearest free cell`() {
        val layout = layout()
        placed(layout, widget(1, 2, 2), 0, 0)
        val found = target(layout, app("a"), centreX(0), centreY(0))
        val (x, y) = place(found)
        assertFalse(x < 2 && y < 2)
    }

    @Test
    fun `a widget is centred on the finger`() {
        val layout = layout()
        val widget = widget(1, 2, 2)
        // The finger on the corner where four cells meet: the widget takes those four.
        val found = target(layout, widget, 20f + 2 * 100, 10f + 2 * 120) as DropTarget.Place
        assertEquals(1 to 1, found.x to found.y)
    }

    @Test
    fun `a widget never reaches over the side of the grid`() {
        val layout = layout()
        val widget = widget(1, 3, 2)
        for (x in listOf(-500f, 0f, 30f, 200f, 419f, 5000f)) {
            for (y in listOf(-500f, 0f, 300f, 609f, 5000f)) {
                val found = target(layout, widget, x, y) as DropTarget.Place
                assertTrue(found.x >= 0 && found.x + 3 <= 4)
                assertTrue(found.y >= 0 && found.y + 2 <= 5)
            }
        }
    }

    @Test
    fun `a widget wider than the grid is offered at the grid's width`() {
        val layout = layout()
        val found = target(layout, widget(1, 9, 9), centreX(1), centreY(1)) as DropTarget.Place
        assertEquals(4, found.spanX)
        assertEquals(5, found.spanY)
        assertEquals(0 to 0, found.x to found.y)
    }

    @Test
    fun `a finger beside the grid counts as the nearest cell`() {
        val layout = layout()
        val item = app("a")
        assertEquals(0 to 0, place(target(layout, item, -40f, -40f)))
        assertEquals(3 to 4, place(target(layout, item, 4000f, 4000f)))
    }

    @Test
    fun `a full page has no place`() {
        val layout = layout()
        for (x in 0 until 4) for (y in 0 until 5) placed(layout, widget(x * 10 + y, 1, 1), x, y)
        assertSame(DropTarget.Full, target(layout, app("a"), centreX(1), centreY(1)))
    }

    @Test
    fun `on a full page of apps the middle of an icon still means a folder`() {
        val layout = layout()
        for (x in 0 until 4) for (y in 0 until 5) placed(layout, app("$x$y"), x, y)
        assertTrue(target(layout, app("a"), centreX(1), centreY(1)) is DropTarget.Folder)
        assertSame(DropTarget.Full, target(layout, app("a"), 20f + 100 + 5, centreY(1)))
    }

    @Test
    fun `an item on a full page can still be moved to its own cell`() {
        val layout = layout()
        var held: AppItem? = null
        for (x in 0 until 4) for (y in 0 until 5) {
            val item = placed(layout, app("$x$y"), x, y)
            if (x == 3 && y == 4) held = item
        }
        assertEquals(3 to 4, place(target(layout, held!!, 20f + 3 * 100 + 5, centreY(4))))
    }

    @Test
    fun `a page that does not exist has no place`() {
        assertSame(DropTarget.Full, target(layout(), app("a"), centreX(0), centreY(0), page = 7))
    }

    @Test
    fun `a grid that has not been measured yet gives the first cell and does not fail`() {
        val unmeasured = GridShape(0, 0, 0, 0, 4, 5)
        val found = DropMath.targetOnGrid(layout(), app("a"), Container.DESKTOP, 0, unmeasured, 300f, 300f)
        assertEquals(0 to 0, place(found))
    }

    // The dock

    @Test
    fun `in the dock an item takes one cell whatever its size`() {
        val layout = layout()
        val found = DropMath.targetOnGrid(layout, widget(1, 3, 2), Container.DOCK, 0, dock, 20f + 250, 60f) as DropTarget.Place
        assertEquals(Container.DOCK, found.container)
        assertEquals(1, found.spanX)
        assertEquals(1, found.spanY)
        assertEquals(2 to 0, found.x to found.y)
    }

    @Test
    fun `a full dock has no place and its icons still take a folder`() {
        val layout = layout()
        for (x in 0 until 4) assertTrue(layout.place(app("d$x"), Container.DOCK, 0, x, 0))
        assertSame(DropTarget.Full, DropMath.targetOnGrid(layout, app("a"), Container.DOCK, 0, dock, 20f + 105, 60f))
        assertTrue(DropMath.targetOnGrid(layout, app("a"), Container.DOCK, 0, dock, 20f + 150, 60f) is DropTarget.Folder)
    }

    @Test
    fun `the dock starts halfway between the pages and the dock`() {
        assertFalse(DropMath.isOverDock(1049f, 1000, 1100))
        assertTrue(DropMath.isOverDock(1050f, 1000, 1100))
        assertTrue(DropMath.isOverDock(1300f, 1000, 1100))
        assertFalse(DropMath.isOverDock(0f, 1000, 1100))
    }

    @Test
    fun `where the pages end at the dock's top, the dock starts there`() {
        assertFalse(DropMath.isOverDock(999.5f, 1000, 1000))
        assertTrue(DropMath.isOverDock(1000f, 1000, 1000))
    }

    // Letting go

    private fun drop(layout: HomeLayout, item: HomeItem, target: DropTarget, isNew: Boolean = false): Pair<Boolean, List<HomeItem>> {
        val removed = ArrayList<HomeItem>()
        val changed = DropMath.apply(layout, item, isNew, target) { removed.add(it) }
        return changed to removed
    }

    @Test
    fun `a drop on a place moves the item there`() {
        val layout = layout()
        val item = placed(layout, app("a"), 0, 0)
        val (changed, removed) = drop(layout, item, target(layout, item, centreX(3), centreY(4)))
        assertTrue(changed)
        assertTrue(removed.isEmpty())
        assertSame(item, layout.itemAt(Container.DESKTOP, 0, 3, 4))
        assertNull(layout.itemAt(Container.DESKTOP, 0, 0, 0))
    }

    @Test
    fun `a new item dropped on a place is on the home screen afterwards`() {
        val layout = layout()
        val item = app("a")
        val (changed, _) = drop(layout, item, target(layout, item, centreX(1), centreY(2)), isNew = true)
        assertTrue(changed)
        assertSame(item, layout.items.single())
    }

    @Test
    fun `a drop on an app makes a folder in that app's cell`() {
        val layout = layout()
        val other = placed(layout, app("b"), 2, 1)
        val item = placed(layout, app("a"), 0, 0)
        val (changed, _) = drop(layout, item, target(layout, item, centreX(2), centreY(1)))
        assertTrue(changed)
        val folder = layout.itemAt(Container.DESKTOP, 0, 2, 1) as FolderItem
        assertEquals(listOf<HomeItem>(other, item), folder.children)
        assertNull(layout.itemAt(Container.DESKTOP, 0, 0, 0))
    }

    @Test
    fun `a drop on a folder adds the item at its end`() {
        val layout = layout()
        val first = placed(layout, app("b"), 1, 1)
        val folder = layout.createFolder(first, app("c"), "F")!!
        val item = placed(layout, shortcut("s"), 3, 3)
        val (changed, _) = drop(layout, item, target(layout, item, centreX(1), centreY(1)))
        assertTrue(changed)
        assertSame(item, folder.children.last())
        assertEquals(3, folder.children.size)
    }

    @Test
    fun `a drop on an icon that went away meanwhile changes nothing`() {
        val layout = layout()
        val other = placed(layout, app("b"), 2, 1)
        val item = placed(layout, app("a"), 0, 0)
        val held = target(layout, item, centreX(2), centreY(1))
        layout.remove(other)
        val before = LayoutJson.encode(layout)
        val (changed, removed) = drop(layout, item, held)
        assertFalse(changed)
        assertTrue(removed.isEmpty())
        assertEquals(before, LayoutJson.encode(layout))
    }

    @Test
    fun `a drop on the bar removes an item of the home screen`() {
        val layout = layout()
        val item = placed(layout, app("a"), 0, 0)
        val (changed, removed) = drop(layout, item, DropTarget.Bar)
        assertTrue(changed)
        assertEquals(listOf<HomeItem>(item), removed)
    }

    @Test
    fun `a new item let go over the bar changes nothing`() {
        val layout = layout()
        placed(layout, app("b"), 0, 0)
        val before = LayoutJson.encode(layout)
        val (changed, removed) = drop(layout, app("a"), DropTarget.Bar, isNew = true)
        assertFalse(changed)
        assertTrue(removed.isEmpty())
        assertEquals(before, LayoutJson.encode(layout))
    }

    @Test
    fun `letting go over nothing or over a full page changes nothing`() {
        val layout = layout()
        val item = placed(layout, app("a"), 1, 1)
        val before = LayoutJson.encode(layout)
        for (nowhere in listOf(DropTarget.None, DropTarget.Full)) {
            val (changed, removed) = drop(layout, item, nowhere)
            assertFalse(changed)
            assertTrue(removed.isEmpty())
        }
        assertEquals(before, LayoutJson.encode(layout))
    }

    @Test
    fun `a place that was taken meanwhile is refused and the item stays where it was`() {
        val layout = layout()
        val item = placed(layout, app("a"), 0, 0)
        val held = target(layout, item, centreX(3), centreY(3))
        placed(layout, app("late"), 3, 3)
        val (changed, _) = drop(layout, item, held)
        assertFalse(changed)
        assertSame(item, layout.itemAt(Container.DESKTOP, 0, 0, 0))
    }

    // Turning the page with a held item

    @Test
    fun `held at the left or right edge of the pages an item asks for the next page`() {
        assertEquals(-1, DropMath.edge(10f, 500f, 100, 900, 1080, 28))
        assertEquals(1, DropMath.edge(1070f, 500f, 100, 900, 1080, 28))
        assertEquals(0, DropMath.edge(540f, 500f, 100, 900, 1080, 28))
    }

    @Test
    fun `the edge is as wide as it is said to be`() {
        assertEquals(-1, DropMath.edge(27.9f, 500f, 100, 900, 1080, 28))
        assertEquals(0, DropMath.edge(28f, 500f, 100, 900, 1080, 28))
        assertEquals(0, DropMath.edge(1052f, 500f, 100, 900, 1080, 28))
        assertEquals(1, DropMath.edge(1052.1f, 500f, 100, 900, 1080, 28))
    }

    @Test
    fun `above the pages and over the dock the edge turns no page`() {
        assertEquals(0, DropMath.edge(5f, 99f, 100, 900, 1080, 28))
        assertEquals(0, DropMath.edge(5f, 900f, 100, 900, 1080, 28))
        assertEquals(0, DropMath.edge(1075f, 1000f, 100, 900, 1080, 28))
        assertEquals(-1, DropMath.edge(5f, 100f, 100, 900, 1080, 28))
        assertEquals(-1, DropMath.edge(5f, 899f, 100, 900, 1080, 28))
    }

    @Test
    fun `a new page is offered when the last page holds something else`() {
        val layout = layout()
        val item = placed(layout, app("a"), 0, 0)
        assertFalse(DropMath.lastPageHoldsOthers(layout, item))
        placed(layout, app("b"), 1, 0)
        assertTrue(DropMath.lastPageHoldsOthers(layout, item))
    }

    @Test
    fun `an empty last page gets no further page behind it`() {
        val layout = layout()
        placed(layout, app("b"), 0, 0)
        layout.addPage()
        assertFalse(DropMath.lastPageHoldsOthers(layout, app("new")))
    }

    @Test
    fun `an item from the app list gets a new page behind a used last page`() {
        val layout = layout()
        placed(layout, app("b"), 0, 0)
        assertTrue(DropMath.lastPageHoldsOthers(layout, app("new")))
    }

    // Everything together

    @Test
    fun `wherever the finger lets go, the arrangement stays sound and only the held item moves`() {
        val random = Random(4242)
        repeat(400) { round ->
            val layout = HomeLayout(4, 5, 4)
            layout.addPage()
            repeat(18) {
                val item: HomeItem = when (random.nextInt(6)) {
                    0 -> widget(random.nextInt(1000), 1 + random.nextInt(3), 1 + random.nextInt(2))
                    1 -> shortcut("s${random.nextInt(100)}")
                    else -> app("a${random.nextInt(100)}")
                }
                if (random.nextInt(5) == 0 && item !is WidgetItem) {
                    layout.place(item, Container.DOCK, 0, random.nextInt(4), 0)
                } else {
                    val page = random.nextInt(2)
                    val x = random.nextInt(4)
                    val y = random.nextInt(5)
                    val occupant = layout.itemAt(Container.DESKTOP, page, x, y)
                    when {
                        occupant is FolderItem && item !is WidgetItem -> layout.addToFolder(occupant, item)
                        occupant != null && occupant !is WidgetItem && item !is WidgetItem && random.nextBoolean() ->
                            layout.createFolder(occupant, item, "F")
                        else -> layout.place(item, Container.DESKTOP, page, x, y)
                    }
                }
            }
            LayoutRules.check(layout, "round $round before")
            val isNew = random.nextInt(3) == 0 || layout.items.isEmpty()
            val held: HomeItem = if (isNew) app("new") else layout.items[random.nextInt(layout.items.size)]
            // What a held folder carries moves with it and is not one of the others.
            val carried = (held as? FolderItem)?.children?.toList().orEmpty()
            val others = layout.allItemsDeep().filter { it !== held && it !is FolderItem && carried.none { c -> c === it } }
            val overDock = random.nextInt(4) == 0 && held !is WidgetItem
            val x = random.nextInt(520) - 40f
            val y = random.nextInt(700) - 40f
            // Some of what lies there is hidden by a focus time. The held item is not: it was on the screen to be held.
            val unseen = layout.items.filter { it !== held && it !is WidgetItem && random.nextInt(4) == 0 }
            val unseenAt = unseen.map { listOf(it.container.ordinal, it.page, it.x, it.y) }
            val hidden: (HomeItem) -> Boolean = { item -> unseen.any { it === item } }
            val found = when {
                random.nextInt(10) == 0 -> DropTarget.Bar
                overDock -> DropMath.targetOnGrid(layout, held, Container.DOCK, 0, dock, x, y, hidden)
                else -> DropMath.targetOnGrid(layout, held, Container.DESKTOP, random.nextInt(2), grid, x, y, hidden)
            }
            if (found is DropTarget.Folder) assertFalse("round $round: a folder with an icon nobody sees", hidden(found.occupant))
            if (found is DropTarget.Place) {
                // An offered place is free: nothing but the held item lies in it.
                for (cx in found.x until found.x + found.spanX) for (cy in found.y until found.y + found.spanY) {
                    val there = layout.itemAt(found.container, found.page, cx, cy)
                    assertTrue("round $round", there == null || there === held)
                }
            }
            if (found is DropTarget.Folder) assertTrue("round $round", found.occupant !== held && held !is WidgetItem)
            val removed = ArrayList<HomeItem>()
            val changed = DropMath.apply(layout, held, isNew, found) {
                removed.add(it)
                layout.remove(it)
            }
            LayoutRules.check(layout, "round $round after")
            // What a focus time hides lies where it lay, whatever was dropped on its cell.
            assertEquals("round $round", unseenAt, unseen.map { listOf(it.container.ordinal, it.page, it.x, it.y) })
            assertTrue("round $round", unseen.all { item -> layout.items.any { it === item } })
            val everything = layout.allItemsDeep()
            val after = everything.filter { it !== held && it !is FolderItem && carried.none { c -> c === it } }
            // Nobody else is lost or doubled by a drop.
            assertEquals("round $round", others.size, after.size)
            assertTrue("round $round", others.all { other -> after.any { it === other } })
            when (found) {
                is DropTarget.Place, is DropTarget.Folder -> {
                    assertTrue("round $round", changed)
                    assertEquals("round $round", 1, everything.count { it === held })
                    assertTrue("round $round", carried.all { c -> everything.count { it === c } == 1 })
                }
                is DropTarget.Bar -> {
                    assertEquals("round $round", !isNew, changed)
                    assertEquals("round $round", 0, everything.count { it === held })
                }
                else -> assertFalse("round $round", changed)
            }
        }
    }

    // The screen uses these rules and no copy of them

    private fun source(name: String): String {
        val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        return File(module, "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/home/$name").readText()
    }

    @Test
    fun `the drag controller asks these rules and keeps none of its own`() {
        val controller = source("DragController.kt")
        assertTrue(controller.contains("DropMath.targetOnGrid("))
        assertTrue(controller.contains("DropMath.apply("))
        assertTrue(controller.contains("DropMath.edge("))
        assertTrue(controller.contains("DropMath.isOverDock("))
        assertTrue(controller.contains("DropMath.lastPageHoldsOthers("))
        for (own in listOf("layout.place(", "createFolder(", "addToFolder(", "findFreeCell(", "inMiddle(")) {
            assertFalse("the drag controller has its own $own", controller.contains(own))
        }
    }

    @Test
    fun `the layout changes at one point of a drag, when it ends`() {
        val controller = source("DragController.kt")
        assertEquals(1, Regex("""\bapply\(current, """).findAll(controller).count())
        val finish = controller.substringAfter("private fun finish(current: DragPayload)").substringBefore("\n    }\n")
        assertTrue(finish.contains("apply(current, drop)"))
    }
}
