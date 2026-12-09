package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** An app is uninstalled: its icons leave the home screen, and nothing else does. */
class UninstallTest {

    private fun app(pkg: String, user: Long = 0, name: String = pkg) = AppItem(pkg, "$pkg.Main", user, name)

    private fun shortcut(pkg: String, id: String, user: Long = 0) = ShortcutItem(pkg, id, user, id)

    private fun layout() = HomeLayout(4, 6, 4)

    private fun <T : HomeItem> placed(layout: HomeLayout, item: T, x: Int, y: Int, page: Int = 0): T {
        assertTrue(layout.place(item, Container.DESKTOP, page, x, y))
        return item
    }

    @Test
    fun `the icon of the uninstalled app goes`() {
        val layout = layout()
        placed(layout, app("mail"), 0, 0)
        val maps = placed(layout, app("maps"), 1, 0)
        assertEquals(1, layout.removeApp("mail", 0))
        assertEquals(listOf<HomeItem>(maps), layout.items)
    }

    @Test
    fun `every icon of the app goes, on pages and in the dock`() {
        val layout = layout()
        placed(layout, app("mail"), 0, 0)
        placed(layout, app("mail"), 2, 3, page = 0)
        assertTrue(layout.place(app("mail"), Container.DOCK, 0, 1, 0))
        assertEquals(3, layout.removeApp("mail", 0))
        assertTrue(layout.items.isEmpty())
    }

    @Test
    fun `its shortcuts go with it`() {
        val layout = layout()
        placed(layout, shortcut("mail", "compose"), 0, 0)
        placed(layout, shortcut("maps", "home"), 1, 0)
        assertEquals(1, layout.removeApp("mail", 0))
        assertEquals("maps", (layout.items.single() as ShortcutItem).packageName)
    }

    @Test
    fun `the same app of the work profile stays`() {
        val layout = layout()
        placed(layout, app("mail", user = 0), 0, 0)
        val work = placed(layout, app("mail", user = 10), 1, 0)
        placed(layout, shortcut("mail", "compose", user = 0), 2, 0)
        val workShortcut = placed(layout, shortcut("mail", "compose", user = 10), 3, 0)
        assertEquals(2, layout.removeApp("mail", 0))
        assertEquals(listOf<HomeItem>(work, workShortcut), layout.items)
    }

    @Test
    fun `an app whose name only starts the same stays`() {
        val layout = layout()
        val other = placed(layout, app("mail.pro"), 0, 0)
        placed(layout, app("mail"), 1, 0)
        assertEquals(1, layout.removeApp("mail", 0))
        assertSame(other, layout.items.single())
    }

    @Test
    fun `an app that is not on the home screen changes nothing`() {
        val layout = layout()
        placed(layout, app("maps"), 0, 0)
        val before = LayoutJson.encode(layout)
        assertEquals(0, layout.removeApp("mail", 0))
        assertEquals(before, LayoutJson.encode(layout))
    }

    @Test
    fun `inside a folder the app goes and the others keep their order`() {
        val layout = layout()
        val first = placed(layout, app("a"), 0, 0)
        val folder = layout.createFolder(first, app("mail"), "Tools")!!
        assertTrue(layout.addToFolder(folder, app("c")))
        assertEquals(1, layout.removeApp("mail", 0))
        assertEquals(listOf("a", "c"), folder.children.map { (it as AppItem).packageName })
        assertSame(folder, layout.itemAt(Container.DESKTOP, 0, 0, 0))
    }

    @Test
    fun `a folder left with one app turns back into that app, in the folder's cell`() {
        val layout = layout()
        val first = placed(layout, app("keep"), 2, 3)
        layout.createFolder(first, app("mail"), "Tools")!!
        assertEquals(1, layout.removeApp("mail", 0))
        val left = layout.itemAt(Container.DESKTOP, 0, 2, 3)
        assertEquals("keep", (left as AppItem).packageName)
        assertTrue(layout.items.none { it is FolderItem })
    }

    @Test
    fun `a folder that only held the uninstalled app is gone`() {
        val layout = layout()
        val first = placed(layout, app("mail"), 1, 1)
        layout.createFolder(first, shortcut("mail", "compose"), "Mail")!!
        assertEquals(2, layout.removeApp("mail", 0))
        assertTrue(layout.items.isEmpty())
        assertNull(layout.itemAt(Container.DESKTOP, 0, 1, 1))
    }

    @Test
    fun `a widget of the app keeps its place`() {
        val layout = layout()
        val widget = WidgetItem(7, "mail", "mail.Widget", 0).also {
            it.spanX = 2
            it.spanY = 2
        }
        placed(layout, widget, 0, 0)
        placed(layout, app("mail"), 3, 0)
        assertEquals(1, layout.removeApp("mail", 0))
        assertSame(widget, layout.items.single())
    }

    @Test
    fun `the cell of the removed icon is free for the next one`() {
        val layout = layout()
        placed(layout, app("mail"), 1, 1)
        layout.removeApp("mail", 0)
        assertTrue(layout.place(app("maps"), Container.DESKTOP, 0, 1, 1))
    }

    @Test
    fun `whatever is on the home screen, an uninstall takes exactly that app's icons and leaves the rest in place`() {
        val random = Random(909)
        repeat(300) { round ->
            val layout = HomeLayout(4, 5, 4)
            val packages = listOf("a", "b", "c", "d")
            repeat(25) {
                val pkg = packages[random.nextInt(packages.size)]
                val user = if (random.nextInt(4) == 0) 10L else 0L
                val item: HomeItem = if (random.nextInt(4) == 0) shortcut(pkg, "s${random.nextInt(3)}", user) else app(pkg, user)
                when (random.nextInt(5)) {
                    0 -> layout.place(item, Container.DOCK, 0, random.nextInt(4), 0)
                    1 -> {
                        val occupant = layout.items.filter { it !is WidgetItem && it.container == Container.DESKTOP }.randomOrNull(kotlin.random.Random(random.nextInt()))
                        when (occupant) {
                            is FolderItem -> layout.addToFolder(occupant, item)
                            null -> layout.placeAnywhere(item, 0)
                            else -> layout.createFolder(occupant, item, "F")
                        }
                    }
                    else -> layout.place(item, Container.DESKTOP, random.nextInt(2), random.nextInt(4), random.nextInt(5))
                }
            }
            fun owner(item: HomeItem): Pair<String, Long>? = when (item) {
                is AppItem -> item.packageName to item.userSerial
                is ShortcutItem -> item.packageName to item.userSerial
                else -> null
            }
            val target = packages[random.nextInt(packages.size)] to (if (random.nextBoolean()) 0L else 10L)
            val before = layout.allItemsDeep().filter { it !is FolderItem }
            val expectedGone = before.count { owner(it) == target }
            val keep = before.filter { owner(it) != target }

            val removed = layout.removeApp(target.first, target.second)

            assertEquals("round $round", expectedGone, removed)
            val after = layout.allItemsDeep().filter { it !is FolderItem }
            assertEquals("round $round", keep.size, after.size)
            assertTrue("round $round", after.all { kept -> keep.any { it === kept } })
            assertTrue("round $round", after.none { owner(it) == target })
            // No folder is left with fewer than two items, and the layout still holds together.
            assertTrue("round $round", layout.items.filterIsInstance<FolderItem>().all { it.children.size >= 2 })
            LayoutRules.check(layout, "round $round")
        }
    }
}
