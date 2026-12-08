package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Taking over a whole arrangement, which is what Undo and an import do: the home screen has to be
 * exactly the one that was saved, whatever it looked like in between.
 */
class ReplaceLayoutTest {

    private fun session(seed: Int, steps: Int = 60): HomeLayoutInvariantTest.Session {
        val session = HomeLayoutInvariantTest.Session(seed)
        repeat(steps) { session.step() }
        session.layout.trimEmptyPages()
        return session
    }

    private fun app(name: String) = AppItem("com.$name", "com.$name.Main", 0, name)

    @Test
    fun `undo brings back the home screen from before, whatever happened since`() {
        for (seed in 1..300) {
            val session = session(seed)
            val layout = session.layout
            val before = LayoutRules.describe(layout)
            val saved = LayoutJson.encode(layout)
            repeat(40) { session.step() }
            layout.replaceWith(LayoutJson.decode(saved))
            LayoutRules.check(layout, "seed $seed")
            assertEquals("seed $seed", before, LayoutRules.describe(layout))
            assertEquals("seed $seed", saved, LayoutJson.encode(layout))
        }
    }

    @Test
    fun `an import replaces one home screen by another one entirely`() {
        for (seed in 1..200) {
            val mine = session(seed).layout
            val other = session(seed + 1000).layout
            val expected = LayoutRules.describe(other)
            mine.replaceWith(LayoutJson.decode(LayoutJson.encode(other)))
            LayoutRules.check(mine, "seed $seed")
            assertEquals("seed $seed", expected, LayoutRules.describe(mine))
        }
    }

    @Test
    fun `nothing of the old home screen is left after it was replaced`() {
        val mine = HomeLayout(4, 6, 4)
        val old = app("old")
        mine.placeAnywhere(old)
        mine.place(app("dock"), Container.DOCK, 0, 1, 0)
        val other = HomeLayout(4, 6, 4)
        other.placeAnywhere(app("new"))
        mine.replaceWith(other)
        assertEquals(listOf("com.new"), mine.allItemsDeep().map { (it as AppItem).packageName })
        assertFalse(mine.items.any { it === old })
        assertTrue(mine.itemsOn(Container.DOCK, 0).isEmpty())
    }

    @Test
    fun `the grid size comes over too`() {
        val mine = HomeLayout(4, 6, 4)
        val other = HomeLayout(6, 8, 5)
        other.place(app("far"), Container.DESKTOP, 0, 5, 7)
        other.place(app("dock"), Container.DOCK, 0, 4, 0)
        mine.replaceWith(other)
        assertEquals(6, mine.columns)
        assertEquals(8, mine.rows)
        assertEquals(5, mine.dockSlots)
        assertEquals("com.far", (mine.itemAt(Container.DESKTOP, 0, 5, 7) as AppItem).packageName)
        assertEquals("com.dock", (mine.itemAt(Container.DOCK, 0, 4, 0) as AppItem).packageName)
    }

    @Test
    fun `pages the old home screen had more are gone`() {
        val mine = HomeLayout(4, 6, 4)
        mine.place(app("a"), Container.DESKTOP, 0, 0, 0)
        mine.place(app("b"), Container.DESKTOP, 4, 0, 0)
        assertEquals(5, mine.pageCount)
        val other = HomeLayout(4, 6, 4)
        other.place(app("c"), Container.DESKTOP, 0, 0, 0)
        other.place(app("d"), Container.DESKTOP, 1, 0, 0)
        mine.replaceWith(other)
        assertEquals(2, mine.pageCount)
    }

    @Test
    fun `an empty page between two used ones stays where it was`() {
        val mine = HomeLayout(4, 6, 4)
        val other = HomeLayout(4, 6, 4)
        other.place(app("first"), Container.DESKTOP, 0, 0, 0)
        other.place(app("third"), Container.DESKTOP, 2, 1, 1)
        mine.replaceWith(other)
        assertEquals(3, mine.pageCount)
        assertTrue(mine.itemsOn(Container.DESKTOP, 1).isEmpty())
        assertEquals("com.third", (mine.itemAt(Container.DESKTOP, 2, 1, 1) as AppItem).packageName)
    }

    @Test
    fun `an empty home screen replaces a full one`() {
        val mine = session(3).layout
        mine.replaceWith(HomeLayout(4, 6, 4))
        assertTrue(mine.items.isEmpty())
        assertEquals(1, mine.pageCount)
        LayoutRules.check(mine, "emptied")
    }

    @Test
    fun `folders come over with their apps in order`() {
        val other = HomeLayout(4, 6, 4)
        val a = app("a")
        other.place(a, Container.DESKTOP, 0, 2, 3)
        val folder = other.createFolder(a, app("b"), "Games")!!
        other.addToFolder(folder, app("c"))
        val mine = HomeLayout(4, 6, 4)
        mine.replaceWith(other)
        val back = mine.itemAt(Container.DESKTOP, 0, 2, 3) as FolderItem
        assertEquals("Games", back.title)
        assertEquals(listOf("com.a", "com.b", "com.c"), back.children.map { (it as AppItem).packageName })
    }

    @Test
    fun `the layout object stays the same one`() {
        val mine = HomeLayout(4, 6, 4)
        val items = mine.items
        mine.replaceWith(session(5).layout)
        assertSame(items, mine.items)
    }

    @Test
    fun `replacing a home screen by itself changes nothing`() {
        val session = session(8)
        val before = LayoutRules.describe(session.layout)
        session.layout.replaceWith(session.layout)
        assertEquals(before, LayoutRules.describe(session.layout))
        assertTrue(session.layout.items.isNotEmpty())
    }

    @Test
    fun `items added after an undo get ids that no item from before has`() {
        for (seed in 1..100) {
            val session = session(seed)
            val layout = session.layout
            val saved = LayoutJson.encode(layout)
            repeat(30) { session.step() }
            layout.replaceWith(LayoutJson.decode(saved))
            val known = layout.allItemsDeep().map { it.id }.toSet()
            repeat(20) {
                val item = app("late$it")
                layout.placeAnywhere(item)
                assertFalse("seed $seed", item.id in known)
            }
            LayoutRules.check(layout, "seed $seed")
        }
    }

    @Test
    fun `undo after undo walks back through each state`() {
        val session = HomeLayoutInvariantTest.Session(77)
        val layout = session.layout
        val states = ArrayList<Pair<String, String>>()
        repeat(8) {
            repeat(15) { session.step() }
            layout.trimEmptyPages()
            states += LayoutJson.encode(layout) to LayoutRules.describe(layout)
        }
        for ((saved, described) in states.reversed()) {
            layout.replaceWith(LayoutJson.decode(saved))
            assertEquals(described, LayoutRules.describe(layout))
        }
    }

    @Test
    fun `a saved home screen whose widget no longer fits the page still loses nothing`() {
        // Two items claim the same cell, as a damaged or hand-edited file could say.
        val other = HomeLayout(4, 6, 4)
        val first = app("first")
        val second = app("second")
        other.place(first, Container.DESKTOP, 0, 1, 1)
        other.items.add(second.apply { container = Container.DESKTOP; page = 0; x = 1; y = 1; id = 99 })
        val mine = HomeLayout(4, 6, 4)
        mine.replaceWith(other)
        LayoutRules.check(mine, "overlap in the source")
        assertEquals(setOf("com.first", "com.second"), mine.items.map { (it as AppItem).packageName }.toSet())
    }
}
