package io.github.lukas0923xcv.phonelauncher.model

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.IdentityHashMap
import kotlin.random.Random

/**
 * The home screen under everything a hand can do to it, in random order and with wrong cells
 * thrown in: dropping, moving, folders, removing, a new grid size, pages added and removed.
 * After every single step the rules hold and exactly the items that were not removed are there.
 * The file the arrangement is stored in is tried the same way, damaged values included.
 */
class HomeLayoutInvariantTest {

    internal class Session(seed: Int) {
        val random = Random(seed)
        val layout = HomeLayout(random.nextInt(3, 8), random.nextInt(4, 10), random.nextInt(3, 8))
        /** Everything that has to be on the home screen: placed and not removed since. */
        val present: MutableSet<HomeItem> = java.util.Collections.newSetFromMap(IdentityHashMap())
        var made = 0

        fun newLeaf(): HomeItem {
            made++
            return if (random.nextInt(4) == 0) {
                ShortcutItem("com.s$made", "id$made", random.nextLong(0, 3), "s$made")
            } else {
                AppItem("com.a${made % 40}", "com.a$made.Main", random.nextLong(0, 3), "a$made")
            }
        }

        fun newWidget(): WidgetItem = WidgetItem(++made, "com.w", "com.w.P$made", 0).apply {
            spanX = random.nextInt(1, 9)
            spanY = random.nextInt(1, 6)
        }

        fun anyTop(): HomeItem? = layout.items.randomOrNull(random)

        fun anyLeaf(): HomeItem? = layout.allItemsDeep().filter { it is AppItem || it is ShortcutItem }.randomOrNull(random)

        fun cell() = random.nextInt(-2, 10)

        fun step() {
            when (random.nextInt(14)) {
                0, 1 -> {
                    val item = if (random.nextInt(6) == 0) newWidget() else newLeaf()
                    val container = if (random.nextInt(4) == 0) Container.DOCK else Container.DESKTOP
                    if (layout.place(item, container, random.nextInt(-1, 15), cell(), cell())) present.add(item)
                }
                2 -> {
                    val item = if (random.nextInt(6) == 0) newWidget() else newLeaf()
                    layout.placeAnywhere(item, random.nextInt(0, layout.pageCount))
                    present.add(item)
                }
                3, 4 -> {
                    // Moving something that is there, out of a folder as well. A refused move changes nothing.
                    val item = layout.allItemsDeep().randomOrNull(random) ?: return
                    val before = LayoutRules.describe(layout)
                    val container = if (random.nextInt(4) == 0) Container.DOCK else Container.DESKTOP
                    if (!layout.place(item, container, random.nextInt(-1, 15), cell(), cell())) {
                        assertEquals("a refused move changed the home screen", before, LayoutRules.describe(layout))
                    }
                }
                5 -> {
                    val item = layout.allItemsDeep().randomOrNull(random) ?: return
                    layout.remove(item)
                    present.remove(item)
                    if (item is FolderItem) item.children.forEach { present.remove(it) }
                }
                6, 7 -> {
                    val target = anyTop() ?: return
                    val added = if (random.nextBoolean()) newLeaf() else (layout.allItemsDeep().randomOrNull(random) ?: return)
                    val folder = layout.createFolder(target, added, "F$made")
                    if (folder != null) present.add(added)
                }
                8 -> {
                    val folder = layout.items.filterIsInstance<FolderItem>().randomOrNull(random) ?: return
                    val item = if (random.nextBoolean()) newLeaf() else (layout.allItemsDeep().randomOrNull(random) ?: return)
                    if (layout.addToFolder(folder, item)) present.add(item)
                }
                9 -> layout.resize(random.nextInt(1, 10), random.nextInt(2, 12), random.nextInt(1, 10))
                10 -> {
                    val number = random.nextInt(0, 40)
                    val gone = layout.allItemsDeep().filter { it is AppItem && it.packageName == "com.a$number" }
                    val counted = layout.removeWhere { it is AppItem && it.packageName == "com.a$number" }
                    assertEquals(gone.size, counted)
                    gone.forEach { present.remove(it) }
                }
                11 -> if (random.nextBoolean()) layout.addPage() else layout.removePageIfEmpty(random.nextInt(-1, layout.pageCount + 1))
                12 -> layout.trimEmptyPages()
                else -> {
                    val folder = layout.items.filterIsInstance<FolderItem>().randomOrNull(random) ?: return
                    layout.dissolveIfSmall(folder)
                }
            }
        }

        fun check(label: String) {
            val where = LayoutRules.check(layout, label)
            val leavesAndWidgets = where.keys.filter { it !is FolderItem }
            val expected = present.filter { it !is FolderItem }
            for (item in expected) if (!where.containsKey(item)) fail("$label: an item is gone that nobody removed")
            for (item in leavesAndWidgets) if (item !in present) fail("$label: an item is there that was removed or never placed")
        }
    }

    @Test
    fun `whatever is done by hand, the rules hold and nothing is lost`() {
        for (seed in 1..400) {
            val session = Session(seed)
            repeat(120) { step ->
                session.step()
                session.check("seed $seed step $step")
            }
        }
    }

    @Test
    fun `every arrangement comes back from its file as it was`() {
        for (seed in 1..300) {
            val session = Session(seed)
            repeat(60) { session.step() }
            // Pages at the end that hold nothing are not worth a page in the file either way.
            val before = LayoutRules.describe(session.layout)
            val back = LayoutJson.decode(LayoutJson.encode(session.layout))
            LayoutRules.check(back, "seed $seed read back")
            assertEquals("seed $seed", before, LayoutRules.describe(back))
            // And a second trip changes nothing.
            assertEquals("seed $seed", LayoutJson.encode(session.layout), LayoutJson.encode(back))
        }
    }

    @Test
    fun `new ids after reading a file never repeat one from the file`() {
        for (seed in 1..100) {
            val session = Session(seed)
            repeat(40) { session.step() }
            val back = LayoutJson.decode(LayoutJson.encode(session.layout))
            val known = back.allItemsDeep().map { it.id }.toSet()
            repeat(20) { assertFalse(back.newId() in known) }
        }
    }

    /** Replaces values anywhere in the file by things a damaged or hostile file could hold. */
    private fun damage(random: Random, value: Any?): Any? {
        fun junk(): Any? = when (random.nextInt(12)) {
            0 -> JSONObject.NULL
            1 -> -1
            2 -> Int.MAX_VALUE
            3 -> Long.MAX_VALUE
            4 -> Long.MIN_VALUE
            5 -> 1e300
            6 -> ""
            7 -> "folder"
            8 -> JSONArray()
            9 -> JSONObject()
            10 -> true
            else -> random.nextInt(-5, 20)
        }
        return when (value) {
            is JSONObject -> {
                val copy = JSONObject()
                for (key in value.keys().asSequence().toList()) {
                    when (random.nextInt(25)) {
                        0 -> {}
                        1 -> copy.put(key, junk())
                        else -> copy.put(key, damage(random, value.get(key)))
                    }
                }
                copy
            }
            is JSONArray -> {
                val copy = JSONArray()
                for (i in 0 until value.length()) {
                    when (random.nextInt(25)) {
                        0 -> {}
                        1 -> copy.put(junk())
                        2 -> { copy.put(damage(random, value.get(i))); copy.put(damage(random, value.get(i))) }
                        else -> copy.put(damage(random, value.get(i)))
                    }
                }
                copy
            }
            else -> if (random.nextInt(12) == 0) junk() else value
        }
    }

    @Test
    fun `a damaged file is read as a sound home screen or refused, and never anything else`() {
        var read = 0
        var refused = 0
        for (seed in 1..1500) {
            val session = Session(seed)
            repeat(40) { session.step() }
            val random = Random(seed * 31)
            val damaged = damage(random, JSONObject(LayoutJson.encode(session.layout))).toString()
            val layout = try {
                LayoutJson.decode(damaged)
            } catch (e: JSONException) {
                refused++
                continue
            }
            read++
            LayoutRules.check(layout, "seed $seed, damaged file")
            // What was read can be stored and read again without another change.
            val again = LayoutJson.decode(LayoutJson.encode(layout))
            assertEquals("seed $seed", LayoutRules.describe(layout), LayoutRules.describe(again))
        }
        // Most damaged files still hold an arrangement worth reading.
        assertTrue("only $read of ${read + refused} damaged files were read", read > refused)
    }

    @Test
    fun `a file cut off anywhere is refused and never read as something else`() {
        val session = Session(5)
        repeat(60) { session.step() }
        val text = LayoutJson.encode(session.layout)
        val whole = LayoutRules.describe(LayoutJson.decode(text))
        var refused = 0
        for (length in 0 until text.length step 7) {
            try {
                val layout = LayoutJson.decode(text.substring(0, length))
                // A parser may accept a text whose end is missing only where nothing is lost by it.
                assertEquals("cut at $length", whole, LayoutRules.describe(layout))
            } catch (e: JSONException) {
                refused++
            }
        }
        assertTrue(refused > 0)
    }

    @Test
    fun `text that is no arrangement is refused with the one error the app expects`() {
        val texts = listOf(
            "", " ", "null", "[]", "{}", "42", "\"text\"", "{\"items\": []}", "{\"columns\": 4}", "{\"items\": 5, \"columns\": 4}",
            "{\"items\": {}, \"columns\": 4}", "{\"items\": \"none\", \"columns\": 4}", "<html></html>", "{\"items\": [}",
        )
        for (text in texts) {
            try {
                LayoutJson.decode(text)
                fail("'$text' was read as an arrangement")
            } catch (e: JSONException) {
                // expected
            }
        }
    }

    @Test
    fun `an arrangement without items is an empty home screen`() {
        val layout = LayoutJson.decode("{\"items\": [], \"columns\": 4}")
        assertTrue(layout.items.isEmpty())
        assertEquals(1, layout.pageCount)
        assertEquals(4, layout.columns)
        assertEquals(HomeLayout.DEFAULT_ROWS, layout.rows)
        assertEquals(HomeLayout.DEFAULT_DOCK, layout.dockSlots)
    }
}
