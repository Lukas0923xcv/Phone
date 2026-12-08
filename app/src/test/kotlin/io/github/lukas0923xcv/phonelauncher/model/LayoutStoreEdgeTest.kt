package io.github.lukas0923xcv.phonelauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class LayoutStoreEdgeTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dir: File get() = File(folder.root, "layout")
    private val main: File get() = File(dir, "layout.json")
    private val backup: File get() = File(dir, "layout.json.bak")
    private val temp: File get() = File(dir, "layout.json.tmp")

    private fun layoutWith(vararg packages: String): String {
        val layout = HomeLayout(4, 6, 4)
        for (name in packages) layout.placeAnywhere(AppItem(name, "$name.Main", 0, name))
        return LayoutJson.encode(layout)
    }

    private fun packages(layout: HomeLayout?): List<String> = layout!!.items.map { (it as AppItem).packageName }.sorted()

    private fun damaged() = dir.listFiles { f -> f.name.startsWith("layout.damaged-") }.orEmpty()

    @Test
    fun `saving makes the folder it needs`() {
        assertFalse(dir.exists())
        LayoutStore(dir).save(layoutWith("a"))
        assertTrue(main.isFile)
    }

    @Test
    fun `the first save leaves no backup and no temporary file`() {
        LayoutStore(dir).save(layoutWith("a"))
        assertFalse(backup.exists())
        assertFalse(temp.exists())
    }

    @Test
    fun `each save keeps the one before it as the backup`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        store.save(layoutWith("b"))
        assertEquals(listOf("a"), packages(LayoutJson.decode(backup.readText())))
        store.save(layoutWith("c"))
        assertEquals(listOf("b"), packages(LayoutJson.decode(backup.readText())))
        assertEquals(listOf("c"), packages(LayoutJson.decode(main.readText())))
        assertFalse(temp.exists())
    }

    @Test
    fun `loading changes no file`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        store.save(layoutWith("b"))
        val before = dir.listFiles()!!.associate { it.name to it.readText() }
        repeat(3) { assertEquals(listOf("b"), packages(store.load().layout)) }
        assertEquals(before, dir.listFiles()!!.associate { it.name to it.readText() })
    }

    @Test
    fun `a damaged file without a backup loads as nothing and is kept aside`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        main.writeText("garbage")
        val result = store.load()
        assertNull(result.layout)
        assertEquals(LayoutStore.Source.NONE, result.source)
        assertEquals("garbage", result.damagedCopy!!.readText())
        assertTrue(result.damagedCopy!!.name.matches(Regex("layout\\.damaged-\\d+\\.json")))
        assertFalse(main.exists())
    }

    @Test
    fun `after a damaged file the next save is the one that loads`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        main.writeText("garbage")
        store.load()
        store.save(layoutWith("fresh"))
        val result = store.load()
        assertEquals(LayoutStore.Source.MAIN, result.source)
        assertEquals(listOf("fresh"), packages(result.layout))
        assertNull(result.damagedCopy)
        assertEquals(1, damaged().size)
    }

    @Test
    fun `a damaged file and a damaged backup load as nothing, and the backup is left alone`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        store.save(layoutWith("b"))
        main.writeText("garbage one")
        backup.writeText("garbage two")
        val result = store.load()
        assertEquals(LayoutStore.Source.NONE, result.source)
        assertEquals("garbage one", result.damagedCopy!!.readText())
        assertEquals("garbage two", backup.readText())
    }

    @Test
    fun `an empty file counts as damaged`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        store.save(layoutWith("b"))
        main.writeText("")
        val result = store.load()
        assertEquals(LayoutStore.Source.BACKUP, result.source)
        assertEquals(listOf("a"), packages(result.layout))
        assertNotNull(result.damagedCopy)
    }

    @Test
    fun `a file that is json but no arrangement counts as damaged`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        store.save(layoutWith("b"))
        for (text in listOf("{}", "[]", "{\"columns\": 4}", "null", "{\"items\": 7, \"columns\": 4}")) {
            main.writeText(text)
            val result = store.load()
            assertEquals("for $text", LayoutStore.Source.BACKUP, result.source)
            assertEquals(text, result.damagedCopy!!.readText())
            Thread.sleep(2)
        }
    }

    @Test
    fun `an unfinished save wins over the backup and becomes the file`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("old"))
        store.save(layoutWith("current"))
        // The app died between the two renames of a save: the file is the backup now, the new version waits.
        assertTrue(main.renameTo(backup))
        temp.writeText(layoutWith("newest"))
        val result = store.load()
        assertEquals(LayoutStore.Source.UNFINISHED_SAVE, result.source)
        assertEquals(listOf("newest"), packages(result.layout))
        assertFalse(temp.exists())
        // The next start finds an ordinary file.
        assertEquals(LayoutStore.Source.MAIN, store.load().source)
        assertEquals(listOf("current"), packages(LayoutJson.decode(backup.readText())))
    }

    @Test
    fun `an unfinished save next to a damaged file is picked up, and the damaged one kept aside`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        main.writeText("garbage")
        temp.writeText(layoutWith("waiting"))
        val result = store.load()
        assertEquals(LayoutStore.Source.UNFINISHED_SAVE, result.source)
        assertEquals(listOf("waiting"), packages(result.layout))
        assertEquals("garbage", result.damagedCopy!!.readText())
        assertEquals(listOf("waiting"), packages(LayoutJson.decode(main.readText())))
    }

    @Test
    fun `a save after an unfinished one loses neither`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("current"))
        assertTrue(main.renameTo(backup))
        temp.writeText(layoutWith("newest"))
        store.load()
        store.save(layoutWith("after"))
        assertEquals(listOf("after"), packages(store.load().layout))
        assertEquals(listOf("newest"), packages(LayoutJson.decode(backup.readText())))
    }

    @Test
    fun `names in any script survive the file`() {
        val layout = HomeLayout(4, 6, 4)
        val labels = listOf("Zürich ÖV", "Straße", "日本語", "Привет", "🙂 smile", "tab\there", "quote \" and \\ slash", "line\nbreak")
        labels.forEachIndexed { index, label -> layout.placeAnywhere(AppItem("com.p$index", "com.p$index.Main", 0, label)) }
        val store = LayoutStore(dir)
        store.save(LayoutJson.encode(layout))
        val back = LayoutStore(dir).load().layout!!
        assertEquals(labels.sorted(), back.items.map { (it as AppItem).label }.sorted())
    }

    @Test
    fun `a full home screen survives the file`() {
        val layout = HomeLayout(7, 9, 7)
        repeat(700) { layout.placeAnywhere(AppItem("com.p$it", "com.p$it.Main", 0, "p$it")) }
        val store = LayoutStore(dir)
        store.save(LayoutJson.encode(layout))
        val back = store.load().layout!!
        assertEquals(LayoutRules.describe(layout), LayoutRules.describe(back))
    }

    @Test
    fun `two stores on one folder see each other's saves`() {
        LayoutStore(dir).save(layoutWith("a"))
        assertEquals(listOf("a"), packages(LayoutStore(dir).load().layout))
    }

    @Test
    fun `saves from several threads at once leave a file that loads`() {
        val store = LayoutStore(dir)
        val start = CountDownLatch(1)
        val failures = AtomicInteger()
        val threads = (0 until 8).map { thread ->
            Thread {
                start.await()
                repeat(25) { round ->
                    try {
                        store.save(layoutWith("t${thread}r$round"))
                        if (store.load().layout == null) failures.incrementAndGet()
                    } catch (e: Exception) {
                        failures.incrementAndGet()
                    }
                }
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join(30_000) }
        assertEquals(0, failures.get())
        val result = store.load()
        assertEquals(LayoutStore.Source.MAIN, result.source)
        assertEquals(1, result.layout!!.items.size)
        assertTrue(damaged().isEmpty())
    }

    @Test
    fun `keeping an arrangement aside does not touch the current one`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("current"))
        store.keepPrevious(layoutWith("earlier"), 1_700_000_000_000)
        assertEquals(listOf("current"), packages(store.load().layout))
        assertFalse(backup.exists())
    }

    @Test
    fun `an arrangement can be kept aside before anything was saved`() {
        val store = LayoutStore(dir)
        val file = store.keepPrevious(layoutWith("earlier"), 5)
        assertNotNull(file)
        assertEquals(listOf(5L), store.previous().map { it.savedAt })
        assertNull(store.load().layout)
    }

    @Test
    fun `arrangements kept aside are listed newest first, whatever order they came in`() {
        val store = LayoutStore(dir)
        for (time in listOf(500L, 300L, 900L, 100L)) store.keepPrevious(layoutWith("p$time"), time)
        assertEquals(listOf(900L, 500L, 300L, 100L), store.previous().map { it.savedAt })
    }

    @Test
    fun `the newest five stay even when their times have different lengths`() {
        val store = LayoutStore(dir)
        for (time in 1L..12L) store.keepPrevious(layoutWith("p$time"), time)
        assertEquals(listOf(12L, 11L, 10L, 9L, 8L), store.previous().map { it.savedAt })
    }

    @Test
    fun `keeping the same moment twice keeps the later content`() {
        val store = LayoutStore(dir)
        store.keepPrevious(layoutWith("first"), 77)
        store.keepPrevious(layoutWith("second"), 77)
        val only = store.previous().single()
        assertEquals(listOf("second"), packages(LayoutJson.decode(only.file.readText())))
    }

    @Test
    fun `other files in the folder are not listed as arrangements kept aside`() {
        val store = LayoutStore(dir)
        store.save(layoutWith("a"))
        store.keepPrevious(layoutWith("b"), 42)
        File(dir, "layout.previous-abc.json").writeText("x")
        File(dir, "layout.previous-12.txt").writeText("x")
        File(dir, "notes.json").writeText("x")
        File(dir, "layout.damaged-9.json").writeText("x")
        assertEquals(listOf(42L), store.previous().map { it.savedAt })
    }

    @Test
    fun `a folder that does not exist has no arrangements kept aside`() {
        assertTrue(LayoutStore(File(folder.root, "nowhere")).previous().isEmpty())
    }

    @Test
    fun `damaged copies and arrangements kept aside are counted apart`() {
        val store = LayoutStore(dir)
        for (time in 1L..7L) store.keepPrevious(layoutWith("p$time"), time)
        repeat(5) {
            store.save(layoutWith("a"))
            main.writeText("broken $it")
            store.load()
            Thread.sleep(3)
        }
        assertEquals(5, store.previous().size)
        assertEquals(3, damaged().size)
        // The newest damaged copies are the ones that stay.
        assertEquals(setOf("broken 2", "broken 3", "broken 4"), damaged().map { it.readText() }.toSet())
    }
}
