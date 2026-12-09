package io.github.lukas0923xcv.phonelauncher.settings

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import io.github.lukas0923xcv.phonelauncher.model.LayoutRules
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Random

/** The file the arrangement is saved to and loaded from, with the rules, focus times and switches next to it. */
class BackupFileTest {

    private class Switches : ClaudeSwitches {
        override var assistantEnabled = false
        override var autoSort = false
        override var cleanupEnabled = false
        override var askClaudeAboutUnknown = false
        override var localFilter = true

        fun all() = listOf(assistantEnabled, autoSort, cleanupEnabled, askClaudeAboutUnknown, localFilter)

        fun set(values: List<Boolean>) {
            assistantEnabled = values[0]
            autoSort = values[1]
            cleanupEnabled = values[2]
            askClaudeAboutUnknown = values[3]
            localFilter = values[4]
        }
    }

    private class Lists {
        var rules: List<NotificationRule>? = null
        var focus: List<FocusTime>? = null
    }

    private fun apply(json: JSONObject, switches: Switches, lists: Lists = Lists()): Lists {
        BackupFile.applyExtras(json, switches, { lists.rules = it }, { lists.focus = it })
        return lists
    }

    private fun rule(id: Long, pkg: String = "com.shop") =
        NotificationRule(id, NotificationRule.Action.REMOVE, pkg, "Shop", "sale", null, "note $id")

    private fun focus(id: Long, name: String = "School") = FocusTime(id, name, 480, 720, setOf(1, 2, 3), setOf("com.game"))

    private fun app(name: String) = AppItem("pkg.$name", "pkg.$name.Main", 0, name)

    private fun layout(): HomeLayout {
        val layout = HomeLayout(5, 6, 4)
        layout.place(app("a"), Container.DESKTOP, 0, 0, 0)
        layout.place(app("phone"), Container.DOCK, 0, 0, 0)
        val b = app("b")
        layout.place(b, Container.DESKTOP, 0, 2, 2)
        layout.createFolder(b, ShortcutItem("pkg.web", "bookmark", 0, "Bookmark"), "Reading")
        val widget = WidgetItem(12, "pkg.clock", "pkg.clock.Widget", 0)
        widget.spanX = 3
        widget.spanY = 2
        layout.place(widget, Container.DESKTOP, 0, 0, 4)
        return layout
    }

    /** The names in an object. Android's own JSON classes have no keySet(), only this iterator. */
    private fun keysOf(json: JSONObject): Set<String> = json.keys().asSequence().toSet()

    // Writing

    @Test
    fun `the file is the arrangement with one more entry next to it`() {
        val layout = layout()
        val file = JSONObject(BackupFile.write(layout, JSONObject().put("assistant", true)))
        val plain = JSONObject(LayoutJson.encode(layout))
        assertEquals(keysOf(plain) + BackupFile.EXTRAS, keysOf(file))
        for (key in keysOf(plain)) assertEquals(key, plain.get(key).toString(), file.get(key).toString())
        assertEquals(true, file.getJSONObject(BackupFile.EXTRAS).getBoolean("assistant"))
    }

    @Test
    fun `the file is written over several lines, so it can be read and compared by eye`() {
        val text = BackupFile.write(layout(), JSONObject())
        assertTrue(text.lines().size > 10)
        assertTrue(text.startsWith("{"))
    }

    @Test
    fun `what is saved next to the arrangement is exactly the rules, the focus times and five switches`() {
        val extras = BackupFile.extras(Switches(), listOf(rule(1)), listOf(focus(2)))
        assertEquals(setOf("rules", "focus", "assistant", "autoSort", "cleanup", "askClaude", "filter"), keysOf(extras))
    }

    @Test
    fun `nothing in the file looks like an API key`() {
        val switches = Switches().apply { set(listOf(true, true, true, true, true)) }
        val text = BackupFile.write(layout(), BackupFile.extras(switches, listOf(rule(1)), listOf(focus(2))))
        assertFalse("sk-ant" in text)
        assertFalse(text.lowercase().contains("apikey") || text.lowercase().contains("api_key") || text.lowercase().contains("api key"))
        assertFalse("secret" in text.lowercase())
    }

    @Test
    fun `every switch is written as it stands`() {
        for (bits in 0 until 32) {
            val values = (0 until 5).map { bits shr it and 1 == 1 }
            val extras = BackupFile.extras(Switches().apply { set(values) }, emptyList(), emptyList())
            assertEquals(values, listOf("assistant", "autoSort", "cleanup", "askClaude", "filter").map { extras.getBoolean(it) })
        }
    }

    // Reading

    @Test
    fun `a file that was written reads back as the same home screen`() {
        val layout = layout()
        val content = BackupFile.read(BackupFile.write(layout, JSONObject()))!!
        assertEquals(LayoutRules.describe(layout), LayoutRules.describe(content.layout))
        LayoutRules.check(content.layout, "read back")
    }

    @Test
    fun `the rules and focus times come back as they were saved`() {
        val rules = listOf(rule(1), rule(2, "com.news"))
        val times = listOf(focus(3), focus(4, "Sleep"))
        val content = BackupFile.read(BackupFile.write(layout(), BackupFile.extras(Switches(), rules, times)))!!
        val lists = apply(content.extras!!, Switches())
        assertEquals(NotificationRule.listToJson(rules).toString(), NotificationRule.listToJson(lists.rules!!).toString())
        assertEquals(FocusTime.listToJson(times).toString(), FocusTime.listToJson(lists.focus!!).toString())
    }

    @Test
    fun `every combination of switches survives saving and loading`() {
        for (bits in 0 until 32) {
            val values = (0 until 5).map { bits shr it and 1 == 1 }
            val saved = Switches().apply { set(values) }
            val content = BackupFile.read(BackupFile.write(layout(), BackupFile.extras(saved, emptyList(), emptyList())))!!
            // The phone that loads the file has every switch the other way round.
            val loaded = Switches().apply { set(values.map { !it }) }
            apply(content.extras!!, loaded)
            assertEquals(values, loaded.all())
        }
    }

    @Test
    fun `a file of an older version, with the arrangement alone, is read and changes no switch`() {
        val content = BackupFile.read(LayoutJson.encode(layout()))!!
        assertNull(content.extras)
        assertEquals(LayoutRules.describe(layout()), LayoutRules.describe(content.layout))
    }

    @Test
    fun `text that is no arrangement is refused`() {
        for (text in listOf("", " ", "hello", "[]", "{}", "null", "{\"columns\":4}", "{\"items\":[]}", "{\"claude\":{}}", "\u0000\u0001")) {
            assertNull("'$text' was taken for an arrangement", BackupFile.read(text))
        }
        assertNull(BackupFile.read(null))
    }

    @Test
    fun `a file cut off in the middle is refused`() {
        val text = BackupFile.write(layout(), BackupFile.extras(Switches(), listOf(rule(1)), emptyList()))
        for (cut in listOf(1, text.length / 4, text.length / 2, text.length - 2)) {
            assertNull("cut at $cut", BackupFile.read(text.substring(0, cut)))
        }
    }

    @Test
    fun `an entry next to the arrangement that is no object is left out, and the arrangement still loads`() {
        for (wrong in listOf<Any>(5, "yes", true, JSONArray().put(1))) {
            val text = JSONObject(LayoutJson.encode(layout())).put(BackupFile.EXTRAS, wrong).toString()
            val content = BackupFile.read(text)
            assertNotNull("$wrong", content)
            assertNull("$wrong", content!!.extras)
        }
    }

    @Test
    fun `entries the app does not know are ignored`() {
        val text = JSONObject(BackupFile.write(layout(), JSONObject().put("fromTheFuture", 7))).put("alsoNew", "x").toString()
        val content = BackupFile.read(text)!!
        val switches = Switches()
        val before = switches.all()
        val lists = apply(content.extras!!, switches)
        assertEquals(before, switches.all())
        assertNull(lists.rules)
        assertNull(lists.focus)
    }

    @Test
    fun `more items than any home screen holds are refused`() {
        val items = JSONArray()
        repeat(5000) { items.put(JSONObject().put("type", "app").put("package", "p$it").put("class", "c").put("page", it)) }
        val text = JSONObject().put("columns", 4).put("rows", 6).put("dockSlots", 4).put("items", items).toString()
        assertNull(BackupFile.read(text))
    }

    // Taking over the switches

    @Test
    fun `a switch the file does not name stays as it is`() {
        val switches = Switches().apply { set(listOf(true, false, true, false, false)) }
        apply(JSONObject().put("autoSort", true), switches)
        assertEquals(listOf(true, true, true, false, false), switches.all())
    }

    @Test
    fun `a switch with a value that is neither on nor off stays as it is`() {
        for (wrong in listOf<Any>("true", "yes", 1, 0, 1.0, JSONObject(), JSONArray(), JSONObject.NULL)) {
            val switches = Switches().apply { set(listOf(true, true, true, true, true)) }
            val json = JSONObject()
            for (key in listOf("assistant", "autoSort", "cleanup", "askClaude", "filter")) json.put(key, wrong)
            apply(json, switches)
            assertEquals("$wrong", listOf(true, true, true, true, true), switches.all())

            val off = Switches().apply { set(listOf(false, false, false, false, false)) }
            apply(json, off)
            assertEquals("$wrong", listOf(false, false, false, false, false), off.all())
        }
    }

    @Test
    fun `an empty entry changes nothing`() {
        val switches = Switches().apply { set(listOf(true, false, true, false, true)) }
        val lists = apply(JSONObject(), switches)
        assertEquals(listOf(true, false, true, false, true), switches.all())
        assertNull(lists.rules)
        assertNull(lists.focus)
    }

    @Test
    fun `a file without the filter switch, as older versions wrote it, leaves the filter alone`() {
        val old = JSONObject().put("assistant", true).put("autoSort", false).put("cleanup", true).put("askClaude", false)
        val on = Switches().apply { localFilter = true }
        apply(old, on)
        assertTrue(on.localFilter)
        val off = Switches().apply { localFilter = false }
        apply(old, off)
        assertFalse(off.localFilter)
        assertTrue(off.assistantEnabled && off.cleanupEnabled)
    }

    @Test
    fun `an empty list of rules in the file empties the rules, a missing one keeps them`() {
        val emptied = apply(JSONObject().put("rules", JSONArray()).put("focus", JSONArray()), Switches())
        assertEquals(emptyList<NotificationRule>(), emptied.rules)
        assertEquals(emptyList<FocusTime>(), emptied.focus)
        val kept = apply(JSONObject().put("assistant", true), Switches())
        assertNull(kept.rules)
        assertNull(kept.focus)
    }

    @Test
    fun `rules that are not a list are not taken over`() {
        val lists = apply(JSONObject().put("rules", "all of them").put("focus", 3), Switches())
        assertNull(lists.rules)
        assertNull(lists.focus)
    }

    @Test
    fun `broken rules in a file are dropped, sound ones next to them are kept`() {
        val rules = NotificationRule.listToJson(listOf(rule(1))).put("nonsense").put(JSONObject().put("id", "x"))
        val lists = apply(JSONObject().put("rules", rules), Switches())
        assertEquals(1, lists.rules!!.size)
        assertEquals(1L, lists.rules!![0].id)
    }

    // Reading a file of unknown size

    private fun bytes(size: Int) = ByteArray(size) { 'a'.code.toByte() }

    @Test
    fun `a small file is read whole`() {
        assertEquals("hello", BackupFile.readLimited(ByteArrayInputStream("hello".toByteArray())))
        assertEquals("", BackupFile.readLimited(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun `a file of exactly the largest size is read, one byte more is refused`() {
        assertEquals(1000, BackupFile.readLimited(ByteArrayInputStream(bytes(1000)), 1000)!!.length)
        assertNull(BackupFile.readLimited(ByteArrayInputStream(bytes(1001)), 1000))
    }

    @Test
    fun `the largest size is two megabytes`() {
        assertEquals(2 * 1024 * 1024, BackupFile.MAX_BYTES)
        assertNotNull(BackupFile.readLimited(ByteArrayInputStream(bytes(BackupFile.MAX_BYTES))))
        assertNull(BackupFile.readLimited(ByteArrayInputStream(bytes(BackupFile.MAX_BYTES + 1))))
    }

    @Test
    fun `a file without end is given up on, not read for ever`() {
        var served = 0L
        val endless = object : InputStream() {
            override fun read(): Int {
                served++
                return 'a'.code
            }

            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                served += length
                target.fill('a'.code.toByte(), offset, offset + length)
                return length
            }
        }
        assertNull(BackupFile.readLimited(endless, 100_000))
        assertTrue("read $served bytes of a file that may hold 100000", served < 200_000)
    }

    @Test
    fun `a file that arrives in small pieces is put together`() {
        val text = BackupFile.write(layout(), JSONObject())
        val source = text.toByteArray(Charsets.UTF_8)
        val trickle = object : InputStream() {
            var at = 0
            override fun read(): Int = if (at < source.size) source[at++].toInt() and 0xFF else -1
            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                if (at >= source.size) return -1
                val n = minOf(3, length, source.size - at)
                System.arraycopy(source, at, target, offset, n)
                at += n
                return n
            }
        }
        assertEquals(text, BackupFile.readLimited(trickle))
    }

    @Test
    fun `letters that take several bytes are not torn apart where two pieces meet`() {
        // 8191 plain letters, then a letter of two bytes across the end of the first piece.
        val text = "a".repeat(8191) + "ü" + "€".repeat(3000) + "😀"
        assertEquals(text, BackupFile.readLimited(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))))
    }

    @Test
    fun `names with umlauts, quotes and line breaks survive the file`() {
        val layout = HomeLayout(4, 6, 4)
        val odd = AppItem("pkg.odd", "pkg.odd.Main", 0, "Zürich \"Züri\"\n€ 😀 \\ </script>")
        layout.place(odd, Container.DESKTOP, 0, 1, 1)
        val rules = listOf(NotificationRule(1, NotificationRule.Action.KEEP, null, null, "Grüsse \"von\" Mama", "über\nzwei Zeilen", "né"))
        val text = BackupFile.write(layout, BackupFile.extras(Switches(), rules, emptyList()))
        val bytes = text.toByteArray(Charsets.UTF_8)
        val content = BackupFile.read(BackupFile.readLimited(ByteArrayInputStream(bytes)))!!
        assertEquals(odd.label, (content.layout.items.single() as AppItem).label)
        val lists = apply(content.extras!!, Switches())
        assertEquals("Grüsse \"von\" Mama", lists.rules!![0].titleContains)
        assertEquals("über\nzwei Zeilen", lists.rules!![0].textContains)
    }

    // At random

    @Test
    fun `whatever home screen and switches are saved, loading brings back the same`() {
        val random = Random(60606)
        repeat(300) { round ->
            val layout = HomeLayout(3 + random.nextInt(5), 4 + random.nextInt(6), 3 + random.nextInt(5))
            repeat(random.nextInt(3)) { layout.addPage() }
            var n = 0
            repeat(random.nextInt(20)) { layout.placeAnywhere(app("a${n++}"), random.nextInt(layout.pageCount)) }
            repeat(random.nextInt(3)) {
                val w = WidgetItem(n++, "pkg.w", "pkg.w.W$n", 0)
                w.spanX = 1 + random.nextInt(3)
                w.spanY = 1 + random.nextInt(3)
                layout.placeAnywhere(w, random.nextInt(layout.pageCount))
            }
            repeat(random.nextInt(3)) {
                val apps = layout.items.filterIsInstance<AppItem>()
                if (apps.isNotEmpty()) layout.createFolder(apps[random.nextInt(apps.size)], app("c${n++}"), "Folder $n")
            }
            layout.trimEmptyPages()
            val values = (0 until 5).map { random.nextBoolean() }
            val rules = (0 until random.nextInt(4)).map { rule(it + 1L, "com.app$it") }
            val times = (0 until random.nextInt(3)).map { focus(it + 10L, "Focus $it") }
            val text = BackupFile.write(layout, BackupFile.extras(Switches().apply { set(values) }, rules, times))

            val read = BackupFile.readLimited(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))
            val content = BackupFile.read(read)!!
            LayoutRules.check(content.layout, "round $round")
            assertEquals("round $round", LayoutRules.describe(layout), LayoutRules.describe(content.layout))
            val loaded = Switches().apply { set(values.map { !it }) }
            val lists = apply(content.extras!!, loaded)
            assertEquals("round $round", values, loaded.all())
            assertEquals("round $round", NotificationRule.listToJson(rules).toString(), NotificationRule.listToJson(lists.rules!!).toString())
            assertEquals("round $round", FocusTime.listToJson(times).toString(), FocusTime.listToJson(lists.focus!!).toString())
        }
    }

    @Test
    fun `a file damaged value by value is refused or read as a sound home screen, and never breaks the switches`() {
        val random = Random(31337)
        val base = BackupFile.write(layout(), BackupFile.extras(Switches(), listOf(rule(1)), listOf(focus(2))))
        val junk = listOf("null", "-1", "99999999999", "\"x\"", "[]", "{}", "true", "1e400", "\"\"")
        var refused = 0
        repeat(600) { round ->
            // One value of the file is replaced by something of another kind.
            val values = Regex(":\\s*(\"[^\"]*\"|-?\\d+|true|false)").findAll(base).toList()
            val hit = values[random.nextInt(values.size)]
            val text = base.substring(0, hit.groups[1]!!.range.first) + junk[random.nextInt(junk.size)] +
                base.substring(hit.groups[1]!!.range.last + 1)
            val content = BackupFile.read(text)
            if (content == null) {
                refused++
                return@repeat
            }
            LayoutRules.check(content.layout, "round $round")
            val switches = Switches()
            content.extras?.let { apply(it, switches) }
            assertEquals("round $round", 5, switches.all().size)
        }
        assertTrue("every damaged file was refused, so nothing was tried", refused < 600)
    }
}
