package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** An item is taken off the home screen, and Undo brings back the home screen from before. */
class RemovalTest {

    private fun app(name: String) = AppItem("pkg.$name", "pkg.$name.Main", 0, name)

    private fun shortcut(name: String) = ShortcutItem("pkg.$name", "id-$name", 0, name)

    private fun widget(id: Int, spanX: Int, spanY: Int) = WidgetItem(id, "pkg.widgets", "pkg.widgets.W$id", 0).also {
        it.spanX = spanX
        it.spanY = spanY
    }

    private fun layout() = HomeLayout(4, 6, 4)

    private fun <T : HomeItem> placed(layout: HomeLayout, item: T, x: Int, y: Int, page: Int = 0): T {
        assertTrue(layout.place(item, Container.DESKTOP, page, x, y))
        return item
    }

    private fun docked(layout: HomeLayout, item: HomeItem, slot: Int): HomeItem {
        assertTrue(layout.place(item, Container.DOCK, 0, slot, 0))
        return item
    }

    private fun folderOf(layout: HomeLayout, title: String, x: Int, y: Int, vararg names: String): FolderItem {
        val first = placed(layout, app(names[0]), x, y)
        val folder = layout.createFolder(first, app(names[1]), title)!!
        for (name in names.drop(2)) assertTrue(layout.addToFolder(folder, app(name)))
        return folder
    }

    private fun labels(folder: FolderItem) = folder.children.map { (it as? AppItem)?.label ?: (it as ShortcutItem).label }

    private fun where(item: HomeItem) = "${item.container}:${item.page}:${item.x},${item.y} ${item.spanX}x${item.spanY}"

    // An icon on a page

    @Test
    fun `a removed icon is gone from the home screen`() {
        val layout = layout()
        val a = placed(layout, app("a"), 1, 2)
        val removal = Removal.of(layout, a)
        assertSame(a, removal.item)
        assertTrue(layout.items.isEmpty())
        assertNull(layout.itemAt(Container.DESKTOP, 0, 1, 2))
    }

    @Test
    fun `Undo puts the icon back into its cell`() {
        val layout = layout()
        val a = placed(layout, app("a"), 1, 2)
        val before = LayoutRules.describe(layout)
        Removal.of(layout, a).undo(layout, 0)
        assertEquals(before, LayoutRules.describe(layout))
        assertSame(a, layout.itemAt(Container.DESKTOP, 0, 1, 2))
    }

    @Test
    fun `Undo brings back the very same item with its id`() {
        val layout = layout()
        val a = placed(layout, app("a"), 0, 0)
        val id = a.id
        Removal.of(layout, a).undo(layout, 0)
        assertEquals(id, a.id)
        assertEquals(1, layout.items.count { it === a })
    }

    @Test
    fun `the other icons stay where they are, through removal and Undo`() {
        val layout = layout()
        val a = placed(layout, app("a"), 0, 0)
        val b = placed(layout, app("b"), 1, 0)
        val c = docked(layout, app("c"), 2)
        val removal = Removal.of(layout, a)
        assertEquals("DESKTOP:0:1,0 1x1", where(b))
        assertEquals("DOCK:0:2,0 1x1", where(c))
        removal.undo(layout, 0)
        assertEquals("DESKTOP:0:1,0 1x1", where(b))
        assertEquals("DOCK:0:2,0 1x1", where(c))
        LayoutRules.check(layout, "after undo")
    }

    @Test
    fun `when its cell was taken meanwhile, the icon goes to the first free cell of its page`() {
        val layout = layout()
        layout.addPage()
        val a = placed(layout, app("a"), 2, 3, page = 1)
        val removal = Removal.of(layout, a)
        placed(layout, app("b"), 2, 3, page = 1)
        removal.undo(layout, 0)
        assertEquals("DESKTOP:1:0,0 1x1", where(a))
        LayoutRules.check(layout, "cell taken")
    }

    @Test
    fun `when its whole page is full meanwhile, the icon goes to the next page`() {
        val layout = layout()
        val a = placed(layout, app("a"), 0, 0)
        val removal = Removal.of(layout, a)
        for (y in 0 until 6) for (x in 0 until 4) placed(layout, app("f$x$y"), x, y)
        removal.undo(layout, 0)
        assertEquals(1, a.page)
        assertEquals(2, layout.pageCount)
        LayoutRules.check(layout, "page full")
    }

    @Test
    fun `an icon whose page was dropped as empty gets its page back`() {
        val layout = layout()
        placed(layout, app("first"), 0, 0)
        layout.addPage()
        val a = placed(layout, app("a"), 3, 5, page = 1)
        val removal = Removal.of(layout, a)
        layout.trimEmptyPages()
        assertEquals(1, layout.pageCount)
        removal.undo(layout, 0)
        assertEquals("DESKTOP:1:3,5 1x1", where(a))
        assertEquals(2, layout.pageCount)
        LayoutRules.check(layout, "page back")
    }

    @Test
    fun `a second Undo does not put the icon there twice`() {
        val layout = layout()
        val a = placed(layout, app("a"), 1, 1)
        val removal = Removal.of(layout, a)
        removal.undo(layout, 0)
        removal.undo(layout, 0)
        assertEquals(1, layout.items.size)
        LayoutRules.check(layout, "undo twice")
    }

    @Test
    fun `Undo after the icon was put back by hand leaves it where the user put it`() {
        val layout = layout()
        val a = placed(layout, app("a"), 1, 1)
        val removal = Removal.of(layout, a)
        placed(layout, a, 3, 3)
        removal.undo(layout, 0)
        assertEquals("DESKTOP:0:3,3 1x1", where(a))
        assertEquals(1, layout.items.size)
    }

    // The dock

    @Test
    fun `an icon removed from the dock comes back to its slot`() {
        val layout = layout()
        docked(layout, app("phone"), 0)
        val b = docked(layout, app("browser"), 2)
        val before = LayoutRules.describe(layout)
        val removal = Removal.of(layout, b)
        assertNull(layout.itemAt(Container.DOCK, 0, 2, 0))
        removal.undo(layout, 0)
        assertEquals(before, LayoutRules.describe(layout))
    }

    @Test
    fun `when its dock slot was taken meanwhile, the icon goes onto a page`() {
        val layout = layout()
        val a = docked(layout, app("a"), 1)
        val removal = Removal.of(layout, a)
        docked(layout, app("b"), 1)
        removal.undo(layout, 0)
        assertEquals(Container.DESKTOP, a.container)
        assertEquals(2, layout.items.size)
        LayoutRules.check(layout, "slot taken")
    }

    // Widgets

    @Test
    fun `a widget comes back in its place with its size`() {
        val layout = layout()
        val w = placed(layout, widget(5, 3, 2), 1, 2)
        placed(layout, app("a"), 0, 0)
        val before = LayoutRules.describe(layout)
        Removal.of(layout, w).undo(layout, 0)
        assertEquals(before, LayoutRules.describe(layout))
        assertEquals(5, w.appWidgetId)
    }

    @Test
    fun `a widget whose place was partly taken moves, and keeps its size`() {
        val layout = layout()
        val w = placed(layout, widget(5, 3, 2), 1, 2)
        val removal = Removal.of(layout, w)
        placed(layout, app("a"), 3, 3)
        removal.undo(layout, 0)
        assertEquals(3, w.spanX)
        assertEquals(2, w.spanY)
        assertFalse(w.x == 1 && w.y == 2)
        LayoutRules.check(layout, "widget moved")
    }

    // A whole folder

    @Test
    fun `a removed folder takes its apps with it, and Undo brings all of them back in order`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 2, 1, "a", "b", "c")
        val before = LayoutRules.describe(layout)
        val removal = Removal.of(layout, folder)
        assertTrue(layout.allItemsDeep().isEmpty())
        removal.undo(layout, 0)
        assertEquals(before, LayoutRules.describe(layout))
        assertEquals(listOf("a", "b", "c"), labels(folder))
    }

    // An app out of a folder of three or more

    @Test
    fun `an app removed from a folder of three leaves a folder of two`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 0, 0, "a", "b", "c")
        Removal.of(layout, folder.children[1])
        assertEquals(listOf("a", "c"), labels(folder))
        assertSame(folder, layout.itemAt(Container.DESKTOP, 0, 0, 0))
        LayoutRules.check(layout, "folder of two")
    }

    @Test
    fun `Undo puts the first app of a folder back in front`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 0, 0, "a", "b", "c")
        val before = LayoutRules.describe(layout)
        Removal.of(layout, folder.children[0]).undo(layout, 0)
        assertEquals(listOf("a", "b", "c"), labels(folder))
        assertEquals(before, LayoutRules.describe(layout))
    }

    @Test
    fun `Undo puts the middle app of a folder back in the middle`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 0, 0, "a", "b", "c")
        Removal.of(layout, folder.children[1]).undo(layout, 0)
        assertEquals(listOf("a", "b", "c"), labels(folder))
    }

    @Test
    fun `Undo puts the last app of a folder back at the end`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 0, 0, "a", "b", "c", "d")
        Removal.of(layout, folder.children[3]).undo(layout, 0)
        assertEquals(listOf("a", "b", "c", "d"), labels(folder))
    }

    @Test
    fun `an app goes back into a folder that has lost other apps meanwhile`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 0, 0, "a", "b", "c", "d")
        val d = folder.children[3]
        val removal = Removal.of(layout, d)
        layout.remove(folder.children[0])
        removal.undo(layout, 0)
        // Its old place was the fourth. The folder is shorter now, so it is the last.
        assertEquals(listOf("b", "c", "d"), labels(folder))
        LayoutRules.check(layout, "shorter folder")
    }

    @Test
    fun `an app goes back into a folder that has gained apps meanwhile, at its old place`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 0, 0, "a", "b", "c")
        val removal = Removal.of(layout, folder.children[0])
        layout.addToFolder(folder, app("new"))
        removal.undo(layout, 0)
        assertEquals(listOf("a", "b", "c", "new"), labels(folder))
    }

    @Test
    fun `a folder that was moved meanwhile gets its app back where it is now`() {
        val layout = layout()
        val folder = folderOf(layout, "Games", 0, 0, "a", "b", "c")
        val removal = Removal.of(layout, folder.children[2])
        assertTrue(layout.place(folder, Container.DESKTOP, 0, 3, 5))
        removal.undo(layout, 0)
        assertEquals(listOf("a", "b", "c"), labels(folder))
        assertEquals("DESKTOP:0:3,5 1x1", where(folder))
        assertEquals(1, layout.items.size)
    }

    @Test
    fun `a pinned shortcut goes back into its folder too`() {
        val layout = layout()
        val a = placed(layout, app("a"), 0, 0)
        val s = shortcut("s")
        val folder = layout.createFolder(a, s, "Mixed")!!
        layout.addToFolder(folder, app("c"))
        Removal.of(layout, s).undo(layout, 0)
        assertEquals(listOf("a", "s", "c"), labels(folder))
    }

    // An app out of a folder of two

    @Test
    fun `removing one of two apps turns the folder back into the app that is left`() {
        val layout = layout()
        val folder = folderOf(layout, "Pair", 2, 3, "a", "b")
        val a = folder.children[0]
        val b = folder.children[1]
        Removal.of(layout, b)
        assertSame(a, layout.itemAt(Container.DESKTOP, 0, 2, 3))
        assertFalse(layout.items.any { it === folder })
        LayoutRules.check(layout, "folder dissolved")
    }

    @Test
    fun `Undo builds the folder of two again, with its name, in its cell`() {
        val layout = layout()
        val folder = folderOf(layout, "Pair", 2, 3, "a", "b")
        val before = LayoutRules.describe(layout)
        Removal.of(layout, folder.children[1]).undo(layout, 0)
        assertEquals(before, LayoutRules.describe(layout))
        val rebuilt = layout.itemAt(Container.DESKTOP, 0, 2, 3) as FolderItem
        assertEquals("Pair", rebuilt.title)
        assertEquals(listOf("a", "b"), labels(rebuilt))
    }

    @Test
    fun `the rebuilt folder keeps the order when the first app was the one removed`() {
        val layout = layout()
        val folder = folderOf(layout, "Pair", 2, 3, "a", "b")
        val before = LayoutRules.describe(layout)
        Removal.of(layout, folder.children[0]).undo(layout, 0)
        assertEquals(before, LayoutRules.describe(layout))
        assertEquals(listOf("a", "b"), labels(layout.itemAt(Container.DESKTOP, 0, 2, 3) as FolderItem))
    }

    @Test
    fun `the rebuilt folder has the id of the old one`() {
        val layout = layout()
        val folder = folderOf(layout, "Pair", 0, 0, "a", "b")
        val id = folder.id
        Removal.of(layout, folder.children[1]).undo(layout, 0)
        assertEquals(id, (layout.items.single() as FolderItem).id)
        LayoutRules.check(layout, "same id")
    }

    @Test
    fun `a folder of two in the dock is rebuilt in the dock`() {
        val layout = layout()
        val a = docked(layout, app("a"), 3)
        val folder = layout.createFolder(a, app("b"), "Dock pair")!!
        val before = LayoutRules.describe(layout)
        val removal = Removal.of(layout, folder.children[1])
        assertSame(a, layout.itemAt(Container.DOCK, 0, 3, 0))
        removal.undo(layout, 0)
        assertEquals(before, LayoutRules.describe(layout))
    }

    @Test
    fun `when the app that was left has moved, the folder is rebuilt where that app is now`() {
        val layout = layout()
        val folder = folderOf(layout, "Pair", 0, 0, "a", "b")
        val a = folder.children[0]
        val removal = Removal.of(layout, folder.children[1])
        assertTrue(layout.place(a, Container.DESKTOP, 0, 3, 4))
        removal.undo(layout, 0)
        val rebuilt = layout.itemAt(Container.DESKTOP, 0, 3, 4) as FolderItem
        assertEquals(listOf("a", "b"), labels(rebuilt))
        assertNull(layout.itemAt(Container.DESKTOP, 0, 0, 0))
    }

    @Test
    fun `when the app that was left is gone too, the removed app goes to a free cell of the page in view`() {
        val layout = layout()
        layout.addPage()
        val folder = folderOf(layout, "Pair", 0, 0, "a", "b")
        val a = folder.children[0]
        val b = folder.children[1]
        val removal = Removal.of(layout, b)
        layout.remove(a)
        placed(layout, app("keeps page two"), 0, 0, page = 1)
        removal.undo(layout, 1)
        assertEquals("DESKTOP:1:1,0 1x1", where(b))
        assertEquals(2, layout.items.size)
        LayoutRules.check(layout, "sibling gone")
    }

    @Test
    fun `when the app that was left went into another folder, the removed app does not follow it there`() {
        val layout = layout()
        val pair = folderOf(layout, "Pair", 0, 0, "a", "b")
        val other = folderOf(layout, "Other", 1, 0, "x", "y")
        val a = pair.children[0]
        val b = pair.children[1]
        val removal = Removal.of(layout, b)
        assertTrue(layout.addToFolder(other, a))
        removal.undo(layout, 0)
        assertEquals(listOf("x", "y", "a"), labels(other))
        assertEquals(Container.DESKTOP, b.container)
        assertNotNull(layout.items.firstOrNull { it === b })
        LayoutRules.check(layout, "sibling in another folder")
    }

    @Test
    fun `the page in view is only asked for when the folder is gone`() {
        val layout = layout()
        layout.addPage()
        val a = placed(layout, app("a"), 2, 2)
        placed(layout, app("other"), 0, 0, page = 1)
        Removal.of(layout, a).undo(layout, 1)
        assertEquals("DESKTOP:0:2,2 1x1", where(a))
    }

    // At random

    private fun randomLayout(random: Random): HomeLayout {
        val layout = HomeLayout(3 + random.nextInt(5), 4 + random.nextInt(6), 3 + random.nextInt(5))
        repeat(random.nextInt(3)) { layout.addPage() }
        var n = 0
        repeat(2 + random.nextInt(10)) { layout.placeAnywhere(app("a${n++}"), random.nextInt(layout.pageCount)) }
        repeat(random.nextInt(3)) { layout.placeAnywhere(widget(n++, 1 + random.nextInt(3), 1 + random.nextInt(3)), random.nextInt(layout.pageCount)) }
        repeat(random.nextInt(layout.dockSlots)) {
            layout.firstFreeDockSlot()?.let { slot -> layout.place(app("d${n++}"), Container.DOCK, 0, slot, 0) }
        }
        repeat(random.nextInt(4)) {
            val target = layout.items.filter { it is AppItem }.let { if (it.isEmpty()) null else it[random.nextInt(it.size)] } ?: return@repeat
            val folder = layout.createFolder(target, if (random.nextBoolean()) app("c${n++}") else shortcut("s${n++}"), "Folder ${n++}") ?: return@repeat
            repeat(random.nextInt(4)) { layout.addToFolder(folder, app("c${n++}")) }
        }
        // Pages left empty by the folders made above would be dropped by the home screen anyway.
        layout.trimEmptyPages()
        return layout
    }

    @Test
    fun `whatever is removed, Undo right away brings back the home screen from before`() {
        val random = Random(8128)
        var fromFolders = 0
        var pairs = 0
        repeat(1500) { round ->
            val layout = randomLayout(random)
            LayoutRules.check(layout, "round $round, start")
            val all = layout.allItemsDeep()
            val item = all[random.nextInt(all.size)]
            val folder = layout.folderOf(item)
            if (folder != null) fromFolders++
            if (folder != null && folder.children.size == 2) pairs++
            val before = LayoutRules.describe(layout)
            val count = all.size
            val removal = Removal.of(layout, item)
            LayoutRules.check(layout, "round $round, removed")
            val gone = if (item is FolderItem) 1 + item.children.size else 1
            // A folder of two that dissolves is one item less as well.
            val dissolved = if (folder != null && layout.items.none { it === folder }) 1 else 0
            assertEquals("round $round", count - gone - dissolved, layout.allItemsDeep().size)
            assertFalse("round $round", layout.allItemsDeep().any { it === item })
            removal.undo(layout, random.nextInt(layout.pageCount))
            LayoutRules.check(layout, "round $round, undone")
            assertEquals("round $round", before, LayoutRules.describe(layout))
        }
        // The cases that matter were among them.
        assertTrue("only $fromFolders removals out of a folder", fromFolders > 200)
        assertTrue("only $pairs removals out of a folder of two", pairs > 40)
    }

    @Test
    fun `whatever happens between a removal and its Undo, the rules of the home screen hold and nothing is doubled`() {
        val random = Random(1729)
        repeat(1200) { round ->
            val layout = randomLayout(random)
            val all = layout.allItemsDeep()
            val item = all[random.nextInt(all.size)]
            val removal = Removal.of(layout, item)
            repeat(random.nextInt(5)) {
                val now = layout.allItemsDeep()
                when (random.nextInt(5)) {
                    0 -> layout.placeAnywhere(app("late${random.nextInt(1000)}"), random.nextInt(layout.pageCount))
                    1 -> if (now.isNotEmpty()) layout.remove(now[random.nextInt(now.size)])
                    2 -> layout.items.filter { it.container == Container.DESKTOP }.let {
                        if (it.isNotEmpty()) {
                            val moved = it[random.nextInt(it.size)]
                            layout.place(moved, Container.DESKTOP, random.nextInt(layout.pageCount), random.nextInt(layout.columns), random.nextInt(layout.rows))
                        }
                    }
                    3 -> layout.resize(3 + random.nextInt(5), 4 + random.nextInt(6), 3 + random.nextInt(5))
                    else -> layout.trimEmptyPages()
                }
                LayoutRules.check(layout, "round $round, in between")
            }
            removal.undo(layout, random.nextInt(layout.pageCount))
            val where = LayoutRules.check(layout, "round $round, undone")
            assertTrue("round $round: the item did not come back", where.containsKey(item))
            if (item is FolderItem) for (child in item.children) assertTrue("round $round: a folder app is missing", where.containsKey(child))
            removal.undo(layout, 0)
            LayoutRules.check(layout, "round $round, undone twice")
            assertEquals("round $round", 1, layout.allItemsDeep().count { it === item })
        }
    }
}
