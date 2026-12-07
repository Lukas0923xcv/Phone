package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LayoutStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun layoutWith(vararg packages: String): String {
        val layout = HomeLayout(4, 6, 4)
        for (name in packages) layout.placeAnywhere(AppItem(name, "$name.Main", 0, name))
        return LayoutJson.encode(layout)
    }

    private fun packages(layout: HomeLayout?): List<String> =
        layout!!.items.map { (it as AppItem).packageName }.sorted()

    @Test
    fun `nothing saved yet loads as nothing`() {
        val result = LayoutStore(File(folder.root, "layout")).load()
        assertNull(result.layout)
        assertEquals(LayoutStore.Source.NONE, result.source)
    }

    @Test
    fun `the last save is what loads`() {
        val store = LayoutStore(File(folder.root, "layout"))
        store.save(layoutWith("a"))
        store.save(layoutWith("a", "b"))
        val result = store.load()
        assertEquals(LayoutStore.Source.MAIN, result.source)
        assertEquals(listOf("a", "b"), packages(result.layout))
    }

    @Test
    fun `a damaged file falls back to the previous save and is kept aside`() {
        val dir = File(folder.root, "layout")
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        store.save(layoutWith("a", "b"))
        File(dir, "layout.json").writeText("{ this is not json")

        val result = store.load()
        assertEquals(LayoutStore.Source.BACKUP, result.source)
        assertEquals(listOf("a"), packages(result.layout))
        assertNotNull(result.damagedCopy)
        assertEquals("{ this is not json", result.damagedCopy!!.readText())
    }

    @Test
    fun `a save interrupted before the swap is picked up`() {
        val dir = File(folder.root, "layout")
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        // The state between the two renames of a save: the old file is already the backup,
        // the new one still has its temporary name.
        assertTrue(File(dir, "layout.json").renameTo(File(dir, "layout.json.bak")))
        File(dir, "layout.json.tmp").writeText(layoutWith("a", "b"))

        val result = store.load()
        assertEquals(LayoutStore.Source.UNFINISHED_SAVE, result.source)
        assertEquals(listOf("a", "b"), packages(result.layout))

        // Loading finishes the swap. A next save that breaks off half way then costs nothing.
        File(dir, "layout.json.tmp").writeText("{\"columns\":4,\"it")
        val again = store.load()
        assertEquals(LayoutStore.Source.MAIN, again.source)
        assertEquals(listOf("a", "b"), packages(again.layout))
    }

    @Test
    fun `a half written temporary file does not hide the good one`() {
        val dir = File(folder.root, "layout")
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        File(dir, "layout.json.tmp").writeText("{\"columns\":4,\"it")
        val result = store.load()
        assertEquals(LayoutStore.Source.MAIN, result.source)
        assertEquals(listOf("a"), packages(result.layout))
    }

    @Test
    fun `only the newest damaged copies are kept`() {
        val dir = File(folder.root, "layout")
        val store = LayoutStore(dir)
        repeat(6) {
            store.save(layoutWith("a"))
            File(dir, "layout.json").writeText("broken $it")
            store.load()
            Thread.sleep(3)
        }
        val copies = dir.listFiles { f -> f.name.startsWith("layout.damaged-") }!!
        assertEquals(3, copies.size)
    }

    @Test
    fun `an arrangement set aside before a change can be read back`() {
        val store = LayoutStore(File(folder.root, "layout"))
        store.save(layoutWith("a"))
        assertTrue(store.previous().isEmpty())

        store.keepPrevious(layoutWith("a"), 1_700_000_000_000)
        store.save(layoutWith("b"))

        val previous = store.previous().single()
        assertEquals(1_700_000_000_000, previous.savedAt)
        assertEquals(listOf("a"), packages(LayoutJson.decode(previous.file.readText())))
        assertEquals(listOf("b"), packages(store.load().layout))
    }

    @Test
    fun `only the newest arrangements set aside are kept`() {
        val dir = File(folder.root, "layout")
        val store = LayoutStore(dir)
        for (time in 1L..8L) store.keepPrevious(layoutWith("p$time"), 1_700_000_000_000 + time)

        val kept = store.previous()
        assertEquals((8L downTo 4L).map { 1_700_000_000_000 + it }, kept.map { it.savedAt })
        assertEquals(listOf("p8"), packages(LayoutJson.decode(kept.first().file.readText())))
    }
}
