package io.github.lukas0923xcv.phonelauncher.home

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.notify.FocusClock
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/** What a running focus time takes out of sight on the home screen. */
class FocusHideTest {

    private fun app(pkg: String, user: Long = 0) = AppItem(pkg, "$pkg.Main", user, pkg)

    private fun shortcut(pkg: String) = ShortcutItem(pkg, "id", 0, pkg)

    private fun folder(vararg children: HomeItem): FolderItem {
        val layout = HomeLayout(4, 5, 4)
        assertTrue(layout.place(children[0], Container.DESKTOP, 0, 0, 0))
        val folder = layout.createFolder(children[0], children[1], "F")!!
        for (child in children.drop(2)) assertTrue(layout.addToFolder(folder, child))
        return folder
    }

    private val games = setOf("game", "chess")

    @Test
    fun `an app of the focus time is out of sight`() {
        assertTrue(FocusHide.hides(app("game"), games))
        assertTrue(FocusHide.hides(app("chess"), games))
    }

    @Test
    fun `other apps stay`() {
        assertFalse(FocusHide.hides(app("mail"), games))
        assertFalse(FocusHide.hides(app("game.editor"), games))
        assertFalse(FocusHide.hides(app("gam"), games))
    }

    @Test
    fun `the work copy of a hidden app is hidden with it`() {
        assertTrue(FocusHide.hides(app("game", user = 10), games))
    }

    @Test
    fun `a shortcut into a hidden app is out of sight too`() {
        assertTrue(FocusHide.hides(shortcut("game"), games))
        assertFalse(FocusHide.hides(shortcut("mail"), games))
    }

    @Test
    fun `a widget stays, also one of a hidden app`() {
        assertFalse(FocusHide.hides(WidgetItem(1, "game", "game.Widget", 0), games))
    }

    @Test
    fun `with no focus time running nothing is hidden`() {
        val none = emptySet<String>()
        assertFalse(FocusHide.hides(app("game"), none))
        assertFalse(FocusHide.hides(shortcut("game"), none))
        assertFalse(FocusHide.hides(folder(app("game"), app("chess")), none))
    }

    // Folders

    @Test
    fun `a folder with one app that stays is still there`() {
        assertFalse(FocusHide.hides(folder(app("game"), app("mail")), games))
    }

    @Test
    fun `a folder of nothing but hidden apps goes as a whole`() {
        assertTrue(FocusHide.hides(folder(app("game"), app("chess")), games))
        assertTrue(FocusHide.hides(folder(app("game"), shortcut("chess"), app("game", user = 10)), games))
    }

    @Test
    fun `an empty folder is not hidden by a focus time`() {
        assertFalse(FocusHide.hides(FolderItem("empty"), games))
    }

    @Test
    fun `an open folder shows what stays, in the folder's order`() {
        val mail = app("mail")
        val maps = app("maps")
        val folder = folder(app("game"), mail, app("chess"), maps, shortcut("game"))
        assertEquals(listOf<HomeItem>(mail, maps), FocusHide.shownIn(folder, games))
    }

    @Test
    fun `an open folder shows everything while no focus time runs`() {
        val folder = folder(app("game"), app("mail"), app("chess"))
        assertEquals(folder.children, FocusHide.shownIn(folder, emptySet()))
    }

    @Test
    fun `what a folder shows is a list of its own that later changes do not reach`() {
        val folder = folder(app("game"), app("mail"))
        val shown = FocusHide.shownIn(folder, emptySet())
        folder.children.clear()
        assertEquals(2, shown.size)
    }

    @Test
    fun `a folder is hidden exactly when it has nothing to show`() {
        val random = Random(31)
        val packages = listOf("game", "chess", "mail", "maps", "bank")
        repeat(300) {
            val children = Array<HomeItem>(2 + random.nextInt(5)) {
                val pkg = packages[random.nextInt(packages.size)]
                if (random.nextInt(4) == 0) shortcut(pkg) else app(pkg)
            }
            val folder = folder(*children)
            val hidden = packages.filter { random.nextBoolean() }.toSet()
            val shown = FocusHide.shownIn(folder, hidden)
            assertEquals(shown.isEmpty(), FocusHide.hides(folder, hidden))
            // Shown and hidden together are the folder, nothing twice and nothing lost.
            val gone = folder.children.filter { FocusHide.hides(it, hidden) }
            assertEquals(folder.children.size, shown.size + gone.size)
            assertTrue(shown.none { s -> gone.any { it === s } })
        }
    }

    // The arrangement is never touched

    @Test
    fun `hiding changes nothing in the arrangement`() {
        val layout = HomeLayout(4, 5, 4)
        assertTrue(layout.place(app("game"), Container.DESKTOP, 0, 0, 0))
        val first = app("chess")
        assertTrue(layout.place(first, Container.DESKTOP, 0, 1, 0))
        val folder = layout.createFolder(first, app("mail"), "F")!!
        val before = LayoutJson.encode(layout)
        for (item in layout.items) FocusHide.hides(item, games)
        FocusHide.shownIn(folder, games)
        assertEquals(before, LayoutJson.encode(layout))
        assertSame(first, folder.children[0])
    }

    // Together with the clock of the focus times

    @Test
    fun `during its hours a focus time hides its apps in folders too, and gives them back afterwards`() {
        // Monday to Friday, 08:00 to 17:00.
        val work = FocusTime(1, "Work", 8 * 60, 17 * 60, setOf(1, 2, 3, 4, 5), setOf("game"))
        val folder = folder(app("game"), app("mail"))
        val gamesOnly = folder(app("game"), shortcut("game"))

        val atTen = FocusClock.hidden(listOf(work), 1, 10 * 60)
        assertEquals(1, FocusHide.shownIn(folder, atTen).size)
        assertTrue(FocusHide.hides(gamesOnly, atTen))

        val atSix = FocusClock.hidden(listOf(work), 1, 18 * 60)
        assertEquals(2, FocusHide.shownIn(folder, atSix).size)
        assertFalse(FocusHide.hides(gamesOnly, atSix))

        val onSunday = FocusClock.hidden(listOf(work), 7, 10 * 60)
        assertFalse(FocusHide.hides(gamesOnly, onSunday))
    }

    // The home screen uses these rules everywhere an icon is shown

    private fun source(name: String): String {
        val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        return File(module, "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/home/$name").readText()
    }

    @Test
    fun `the pages, the dock, the folder preview and the open folder all leave out what is hidden`() {
        val home = source("HomeActivity.kt")
        assertTrue(home.contains("private fun isHiddenByFocus(item: HomeItem): Boolean = FocusHide.hides(item, hiddenByFocus)"))
        val bind = home.substringAfter("private fun bindLayout()").substringBefore("\n    }\n")
        assertTrue(bind.contains("if (isHiddenByFocus(item)) continue"))
        val preview = home.substringAfter("private fun bindFolderPreview(").substringBefore("\n    }\n")
        assertTrue(preview.contains("FocusHide.shownIn(folder, hiddenByFocus)"))
        assertFalse("the preview draws from the whole folder", preview.contains("folder.children"))
        val open = home.substringAfter("private fun openFolder(folder: FolderItem)").substringBefore("\n    }\n")
        assertTrue(open.contains("FocusHide.shownIn(folder, hiddenByFocus)"))
        assertTrue(open.contains("folderPopup.open(folder, shown, panelStyle)"))
    }

    @Test
    fun `the folder popup shows the list it is given and does not read the folder's own`() {
        val popup = source("FolderPopup.kt")
        val open = popup.substringAfter("fun open(folder: FolderItem, children: List<HomeItem>").substringBefore("\n    }\n")
        assertFalse(open.contains("folder.children"))
        assertTrue(open.contains("children.forEachIndexed"))
    }

    @Test
    fun `a change of the focus times redraws the pages and the open folder`() {
        val home = source("HomeActivity.kt")
        val changed = home.substringAfter("private fun focusChanged()").substringBefore("\n    }\n")
        assertTrue(changed.contains("bindLayout()"))
        assertTrue(changed.contains("reopenFolderIfShowing()"))
        assertTrue(changed.contains("refreshDrawerApps()"))
    }
}
