package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** The files behind the Claude features: rules, focus times, the list of removed notifications, the undo history. */
class ClaudeDataTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dir: File get() = File(folder.root, "claude")

    /** What was handed to the main thread and has not run yet. */
    private val posted = ArrayList<Runnable>()

    private fun data(dir: File = this.dir) = ClaudeData(dir) { posted.add(it) }

    private fun runPosted() {
        val now = posted.toList()
        posted.clear()
        now.forEach { it.run() }
    }

    private fun rule(id: Long, note: String = "rule $id") =
        NotificationRule(id, NotificationRule.Action.REMOVE, "com.shop", "Shop", "Offer", "today only", note)

    private fun focus(id: Long, name: String = "School") =
        FocusTime(id, name, 8 * 60, 12 * 60, setOf(1, 2, 3, 4, 5), setOf("com.game", "com.video"))

    private fun cleaned(time: Long, title: String = "t$time", reason: String = "rule") =
        ClaudeData.Cleaned(time, "key$time", "com.shop", "Shop", title, "text of $title", reason)

    private fun change(time: Long, description: String = "change $time") =
        ClaudeData.Change(time, description, "{\"layout\":$time}", JSONObject().put("columns", 4))

    // Rules

    @Test
    fun `there are no rules before one was saved`() {
        assertTrue(data().rules().isEmpty())
        assertFalse("reading must not create files", dir.exists())
    }

    @Test
    fun `rules are still there after a restart, with every field`() {
        data().setRules(listOf(rule(1), NotificationRule(2, NotificationRule.Action.KEEP, note = "from mum")))
        val read = data().rules()
        assertEquals(2, read.size)
        val first = read[0]
        assertEquals(1L, first.id)
        assertEquals(NotificationRule.Action.REMOVE, first.action)
        assertEquals("com.shop", first.packageName)
        assertEquals("Shop", first.appLabel)
        assertEquals("Offer", first.titleContains)
        assertEquals("today only", first.textContains)
        assertEquals("rule 1", first.note)
        val second = read[1]
        assertEquals(NotificationRule.Action.KEEP, second.action)
        assertNull(second.packageName)
        assertNull(second.appLabel)
        assertNull(second.titleContains)
        assertNull(second.textContains)
        assertEquals("from mum", second.note)
    }

    @Test
    fun `rules keep their order`() {
        data().setRules(listOf(rule(5), rule(1), rule(9), rule(3)))
        assertEquals(listOf(5L, 1L, 9L, 3L), data().rules().map { it.id })
    }

    @Test
    fun `saving rules replaces the ones from before`() {
        val data = data()
        data.setRules(listOf(rule(1), rule(2)))
        data.setRules(listOf(rule(3)))
        assertEquals(listOf(3L), data.rules().map { it.id })
        assertEquals(listOf(3L), data().rules().map { it.id })
    }

    @Test
    fun `saving no rules empties the list`() {
        val data = data()
        data.setRules(listOf(rule(1)))
        data.setRules(emptyList())
        assertTrue(data.rules().isEmpty())
        assertTrue(data().rules().isEmpty())
    }

    @Test
    fun `a list that is changed after saving does not change the rules`() {
        val list = arrayListOf(rule(1))
        val data = data()
        data.setRules(list)
        list.add(rule(2))
        list.removeAt(0)
        assertEquals(listOf(1L), data.rules().map { it.id })
    }

    @Test
    fun `a damaged rules file reads as no rules`() {
        dir.mkdirs()
        File(dir, "rules.json").writeText("[{\"id\":1,\"action\":\"REM")
        assertTrue(data().rules().isEmpty())
    }

    @Test
    fun `rules can be saved again over a damaged file`() {
        dir.mkdirs()
        File(dir, "rules.json").writeText("not json at all")
        val data = data()
        assertTrue(data.rules().isEmpty())
        data.setRules(listOf(rule(7)))
        assertEquals(listOf(7L), data().rules().map { it.id })
    }

    @Test
    fun `an empty rules file reads as no rules`() {
        dir.mkdirs()
        File(dir, "rules.json").writeText("")
        assertTrue(data().rules().isEmpty())
    }

    @Test
    fun `a rules file that holds something other than a list reads as no rules`() {
        dir.mkdirs()
        for (text in listOf("{\"id\":1}", "12", "\"rules\"", "null", "true")) {
            File(dir, "rules.json").writeText(text)
            assertTrue(text, data().rules().isEmpty())
        }
    }

    @Test
    fun `entries that are no rules are left out, the others are kept`() {
        dir.mkdirs()
        val array = JSONArray()
            .put(12)
            .put("text")
            .put(JSONObject().put("id", 1).put("action", "EXPLODE"))
            .put(JSONObject().put("id", 2))
            .put(JSONArray().put(1))
            .put(JSONObject.NULL)
            .put(rule(3).toJson())
        File(dir, "rules.json").writeText(array.toString())
        assertEquals(listOf(3L), data().rules().map { it.id })
    }

    @Test
    fun `rules are read from the file once and then kept in memory`() {
        data().setRules(listOf(rule(1)))
        val data = data()
        assertEquals(listOf(1L), data.rules().map { it.id })
        File(dir, "rules.json").writeText(NotificationRule.listToJson(listOf(rule(2))).toString())
        assertEquals(listOf(1L), data.rules().map { it.id })
        assertEquals(listOf(2L), data().rules().map { it.id })
    }

    @Test
    fun `the rules file is a list that the backup can read`() {
        data().setRules(listOf(rule(1), rule(2)))
        val array = JSONArray(File(dir, "rules.json").readText())
        assertEquals(2, array.length())
        assertEquals("REMOVE", array.getJSONObject(0).getString("action"))
        assertEquals(listOf(1L, 2L), NotificationRule.listFromJson(array).map { it.id })
    }

    @Test
    fun `a rule with signs, line breaks and other alphabets comes back as it was`() {
        val note = "Zeile 1\nZeile 2 \"mit\" \\ Zeichen, Grüsse, 你好, 😀, \u0000 Ende"
        data().setRules(listOf(NotificationRule(1, NotificationRule.Action.REMOVE, "com.a", note = note)))
        assertEquals(note, data().rules().single().note)
    }

    @Test
    fun `a thousand rules are saved and read`() {
        data().setRules((1..1000L).map { rule(it) })
        assertEquals((1..1000L).toList(), data().rules().map { it.id })
    }

    // Focus times

    @Test
    fun `there are no focus times before one was saved`() {
        assertTrue(data().focusTimes().isEmpty())
    }

    @Test
    fun `focus times are still there after a restart, with every field`() {
        data().setFocusTimes(listOf(focus(1), FocusTime(2, "Night", 22 * 60, 6 * 60, setOf(7), emptySet(), enabled = false)))
        val read = data().focusTimes()
        assertEquals(2, read.size)
        assertEquals(1L, read[0].id)
        assertEquals("School", read[0].name)
        assertEquals(480, read[0].start)
        assertEquals(720, read[0].end)
        assertEquals(setOf(1, 2, 3, 4, 5), read[0].days)
        assertEquals(setOf("com.game", "com.video"), read[0].packages)
        assertTrue(read[0].enabled)
        assertEquals("Night", read[1].name)
        assertEquals(setOf(7), read[1].days)
        assertTrue(read[1].packages.isEmpty())
        assertFalse(read[1].enabled)
    }

    @Test
    fun `saving focus times replaces the ones from before`() {
        val data = data()
        data.setFocusTimes(listOf(focus(1), focus(2)))
        data.setFocusTimes(listOf(focus(3)))
        assertEquals(listOf(3L), data.focusTimes().map { it.id })
        assertEquals(listOf(3L), data().focusTimes().map { it.id })
    }

    @Test
    fun `a damaged focus file reads as no focus times`() {
        dir.mkdirs()
        File(dir, "focus.json").writeText("[{\"id\":")
        assertTrue(data().focusTimes().isEmpty())
    }

    @Test
    fun `focus times with impossible times are left out`() {
        dir.mkdirs()
        val array = JSONArray()
            .put(focus(1).toJson().put("start", 24 * 60))
            .put(focus(2).toJson().put("end", -5))
            .put(focus(3).toJson())
            .put(JSONObject().put("id", 4).put("name", "no times"))
        File(dir, "focus.json").writeText(array.toString())
        assertEquals(listOf(3L), data().focusTimes().map { it.id })
    }

    @Test
    fun `focus times are read from the file once and then kept in memory`() {
        data().setFocusTimes(listOf(focus(1)))
        val data = data()
        assertEquals(listOf(1L), data.focusTimes().map { it.id })
        File(dir, "focus.json").delete()
        assertEquals(listOf(1L), data.focusTimes().map { it.id })
        assertTrue(data().focusTimes().isEmpty())
    }

    @Test
    fun `rules and focus times do not get into each other's files`() {
        val data = data()
        data.setRules(listOf(rule(1)))
        data.setFocusTimes(listOf(focus(2)))
        val again = data()
        assertEquals(listOf(1L), again.rules().map { it.id })
        assertEquals(listOf(2L), again.focusTimes().map { it.id })
    }

    // Telling the home screen

    @Test
    fun `saving rules tells the listeners on the main thread`() {
        val data = data()
        val calls = AtomicInteger()
        data.listeners.add { calls.incrementAndGet() }
        data.setRules(listOf(rule(1)))
        assertEquals("not before the main thread gets to it", 0, calls.get())
        runPosted()
        assertEquals(1, calls.get())
    }

    @Test
    fun `saving focus times tells the listeners`() {
        val data = data()
        val calls = AtomicInteger()
        data.listeners.add { calls.incrementAndGet() }
        data.setFocusTimes(listOf(focus(1)))
        runPosted()
        assertEquals(1, calls.get())
    }

    @Test
    fun `every listener is told`() {
        val data = data()
        val calls = ArrayList<String>()
        data.listeners.add { calls.add("home") }
        data.listeners.add { calls.add("settings") }
        data.setRules(emptyList())
        runPosted()
        assertEquals(listOf("home", "settings"), calls)
    }

    @Test
    fun `a listener that was taken off before the main thread ran is not told`() {
        val data = data()
        val calls = AtomicInteger()
        val listener: () -> Unit = { calls.incrementAndGet() }
        data.listeners.add(listener)
        data.setRules(emptyList())
        data.listeners.remove(listener)
        runPosted()
        assertEquals(0, calls.get())
    }

    @Test
    fun `a listener can take itself off while it is told`() {
        val data = data()
        val calls = AtomicInteger()
        lateinit var once: () -> Unit
        once = {
            calls.incrementAndGet()
            data.listeners.remove(once)
        }
        data.listeners.add(once)
        data.listeners.add { calls.addAndGet(10) }
        data.setRules(emptyList())
        runPosted()
        data.setRules(emptyList())
        runPosted()
        assertEquals(21, calls.get())
    }

    @Test
    fun `removed notifications and the history tell nobody`() {
        val data = data()
        data.listeners.add { throw AssertionError("nothing on the home screen depends on these lists") }
        data.addCleaned(cleaned(System.currentTimeMillis()))
        data.addChange(change(1))
        data.removeChange(1)
        runPosted()
        assertTrue(posted.isEmpty())
    }

    @Test
    fun `reading tells nobody`() {
        val data = data()
        data.rules()
        data.focusTimes()
        data.cleaned()
        data.history()
        assertTrue(posted.isEmpty())
    }

    // Removed notifications

    @Test
    fun `the list of removed notifications starts empty`() {
        assertTrue(data().cleaned().isEmpty())
    }

    @Test
    fun `a removed notification comes back with every field`() {
        val now = System.currentTimeMillis()
        data().addCleaned(ClaudeData.Cleaned(now, "0|com.shop|7|null|10123", "com.shop", "Shop", "50% off", "Only today", "claude"))
        val read = data().cleaned().single()
        assertEquals(now, read.time)
        assertEquals("0|com.shop|7|null|10123", read.key)
        assertEquals("com.shop", read.packageName)
        assertEquals("Shop", read.appLabel)
        assertEquals("50% off", read.title)
        assertEquals("Only today", read.text)
        assertEquals("claude", read.reason)
    }

    @Test
    fun `removed notifications are listed newest first, whatever the order they came in`() {
        val now = System.currentTimeMillis()
        val data = data()
        for (age in listOf(30L, 10L, 50L, 20L, 40L)) data.addCleaned(cleaned(now - age))
        assertEquals(listOf(10L, 20L, 30L, 40L, 50L), data.cleaned(now).map { now - it.time })
    }

    @Test
    fun `a removed notification is listed for 24 hours and not longer`() {
        val now = 1_000_000_000_000L
        dir.mkdirs()
        val array = JSONArray()
        for (age in listOf(0L, ClaudeData.DAY_MS - 1, ClaudeData.DAY_MS, ClaudeData.DAY_MS + 1, 3 * ClaudeData.DAY_MS)) {
            array.put(JSONObject().put("time", now - age).put("title", "age $age"))
        }
        File(dir, "cleaned.json").writeText(array.toString())
        assertEquals(listOf("age 0", "age ${ClaudeData.DAY_MS - 1}"), data().cleaned(now).map { it.title })
    }

    @Test
    fun `old entries leave the file when the next notification is removed`() {
        val now = System.currentTimeMillis()
        dir.mkdirs()
        val array = JSONArray()
        for (i in 1..50) array.put(JSONObject().put("time", now - 2 * ClaudeData.DAY_MS - i).put("title", "old $i"))
        File(dir, "cleaned.json").writeText(array.toString())
        data().addCleaned(cleaned(now, "new"))
        val file = JSONArray(File(dir, "cleaned.json").readText())
        assertEquals(1, file.length())
        assertEquals("new", file.getJSONObject(0).getString("title"))
    }

    @Test
    fun `the list of removed notifications stops at 400 and keeps the newest`() {
        val now = System.currentTimeMillis()
        val data = data()
        for (i in 1..(ClaudeData.MAX_CLEANED + 25)) data.addCleaned(cleaned(now - 100_000 + i))
        val read = data.cleaned()
        assertEquals(ClaudeData.MAX_CLEANED, read.size)
        assertEquals(now - 100_000 + ClaudeData.MAX_CLEANED + 25, read.first().time)
        assertEquals(now - 100_000 + 26, read.last().time)
    }

    @Test
    fun `a damaged list of removed notifications reads as empty and takes new entries`() {
        dir.mkdirs()
        File(dir, "cleaned.json").writeText("[{\"time\":12,")
        val data = data()
        assertTrue(data.cleaned().isEmpty())
        val now = System.currentTimeMillis()
        data.addCleaned(cleaned(now))
        assertEquals(listOf(now), data().cleaned().map { it.time })
    }

    @Test
    fun `entries in the list of removed notifications that are no entries are left out`() {
        val now = 1_000_000_000_000L
        dir.mkdirs()
        val array = JSONArray().put(5).put("x").put(JSONObject.NULL).put(JSONArray())
            .put(JSONObject().put("time", now).put("title", "real"))
        File(dir, "cleaned.json").writeText(array.toString())
        assertEquals(listOf("real"), data().cleaned(now).map { it.title })
    }

    @Test
    fun `an entry without a time counts as long gone`() {
        dir.mkdirs()
        File(dir, "cleaned.json").writeText(JSONArray().put(JSONObject().put("title", "no time")).toString())
        assertTrue(data().cleaned().isEmpty())
    }

    @Test
    fun `an entry with missing texts is listed with empty ones`() {
        val now = 1_000_000_000_000L
        dir.mkdirs()
        File(dir, "cleaned.json").writeText(JSONArray().put(JSONObject().put("time", now)).toString())
        val read = data().cleaned(now).single()
        assertEquals("", read.key)
        assertEquals("", read.packageName)
        assertEquals("", read.appLabel)
        assertEquals("", read.title)
        assertEquals("", read.text)
        assertEquals("", read.reason)
    }

    @Test
    fun `the texts of a removed notification come back as they were`() {
        val now = System.currentTimeMillis()
        val title = "Titel mit \"Zeichen\" \\ und\nUmbruch"
        val text = "Grüsse aus Zürich, 你好, 😀, <b>fett</b>, {\"json\":1}, \t Tab"
        data().addCleaned(ClaudeData.Cleaned(now, "k", "com.a", "A", title, text, "rule"))
        val read = data().cleaned().single()
        assertEquals(title, read.title)
        assertEquals(text, read.text)
    }

    @Test
    fun `a very long text of a removed notification is kept whole`() {
        val now = System.currentTimeMillis()
        val text = "lang ".repeat(20_000)
        data().addCleaned(ClaudeData.Cleaned(now, "k", "com.a", "A", "t", text, "rule"))
        assertEquals(text, data().cleaned().single().text)
    }

    @Test
    fun `two notifications removed in the same millisecond are both listed`() {
        val now = System.currentTimeMillis()
        val data = data()
        data.addCleaned(cleaned(now, "first"))
        data.addCleaned(cleaned(now, "second"))
        assertEquals(setOf("first", "second"), data.cleaned().map { it.title }.toSet())
    }

    @Test
    fun `an entry from after a clock change into the past is still listed`() {
        val now = 1_000_000_000_000L
        val data = data()
        data.addCleaned(cleaned(now + 3_600_000, "from the future"))
        assertEquals(listOf("from the future"), data.cleaned(now).map { it.title })
    }

    @Test
    fun `removed notifications are still there after a restart`() {
        val now = System.currentTimeMillis()
        data().addCleaned(cleaned(now - 5))
        data().addCleaned(cleaned(now - 3))
        assertEquals(listOf(now - 3, now - 5), data().cleaned().map { it.time })
    }

    @Test
    fun `notifications removed from eight threads at once are all listed`() {
        val now = System.currentTimeMillis()
        val data = data()
        val start = CountDownLatch(1)
        val threads = (0 until 8).map { t ->
            Thread {
                start.await()
                for (i in 0 until 25) data.addCleaned(cleaned(now - (t * 100 + i), "t$t-$i"))
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join(30_000) }
        val read = data.cleaned()
        assertEquals(200, read.size)
        assertEquals(200, read.map { it.title }.toSet().size)
        assertEquals(read.map { it.time }.sortedDescending(), read.map { it.time })
    }

    // History of changes

    @Test
    fun `the history starts empty`() {
        assertTrue(data().history().isEmpty())
    }

    @Test
    fun `a change comes back with what it takes to undo it`() {
        val settings = JSONObject().put("columns", 5).put("labels", false).put("tint", "#112233")
            .put("hidden", JSONArray().put("com.a/.Main#0"))
        val layout = "{\"version\":3,\"items\":[{\"type\":\"app\",\"label\":\"A \\\"quoted\\\" name\"}]}"
        data().addChange(ClaudeData.Change(42, "Moved Maps to the dock", layout, settings))
        val read = data().history().single()
        assertEquals(42L, read.time)
        assertEquals("Moved Maps to the dock", read.description)
        assertEquals(layout, read.layoutBefore)
        assertEquals(5, read.settingsBefore.getInt("columns"))
        assertFalse(read.settingsBefore.getBoolean("labels"))
        assertEquals("#112233", read.settingsBefore.getString("tint"))
        assertEquals("com.a/.Main#0", read.settingsBefore.getJSONArray("hidden").getString(0))
    }

    @Test
    fun `the history lists the newest change first`() {
        val data = data()
        for (time in listOf(30L, 10L, 50L, 20L, 40L)) data.addChange(change(time))
        assertEquals(listOf(50L, 40L, 30L, 20L, 10L), data.history().map { it.time })
        assertEquals(listOf(50L, 40L, 30L, 20L, 10L), data().history().map { it.time })
    }

    @Test
    fun `the history stops at 20 changes and lets the oldest go`() {
        val data = data()
        for (time in 1..(ClaudeData.MAX_HISTORY + 5L)) data.addChange(change(time))
        val read = data.history()
        assertEquals(ClaudeData.MAX_HISTORY, read.size)
        assertEquals(25L, read.first().time)
        assertEquals(6L, read.last().time)
    }

    @Test
    fun `taking a change out of the history leaves the others`() {
        val data = data()
        for (time in 1..5L) data.addChange(change(time))
        data.removeChange(3)
        assertEquals(listOf(5L, 4L, 2L, 1L), data.history().map { it.time })
        assertEquals(listOf(5L, 4L, 2L, 1L), data().history().map { it.time })
    }

    @Test
    fun `taking out a change that is not in the history changes nothing`() {
        val data = data()
        for (time in 1..3L) data.addChange(change(time))
        data.removeChange(99)
        assertEquals(listOf(3L, 2L, 1L), data.history().map { it.time })
    }

    @Test
    fun `taking a change out of an empty history is harmless`() {
        val data = data()
        data.removeChange(1)
        assertTrue(data.history().isEmpty())
    }

    @Test
    fun `the last change can be taken out and the history is empty again`() {
        val data = data()
        data.addChange(change(1))
        data.removeChange(1)
        assertTrue(data.history().isEmpty())
        assertTrue(data().history().isEmpty())
    }

    @Test
    fun `a change keeps its own time when no other change has it`() {
        val data = data()
        assertEquals(7L, data.addChange(change(7)))
        assertEquals(9L, data.addChange(change(9)))
        assertEquals(listOf(9L, 7L), data.history().map { it.time })
    }

    @Test
    fun `two changes in the same millisecond are kept apart`() {
        val data = data()
        val first = data.addChange(change(7, "first"))
        val second = data.addChange(change(7, "second"))
        assertEquals(7L, first)
        assertEquals(8L, second)
        assertEquals(listOf("second", "first"), data.history().map { it.description })
        assertEquals(listOf("second", "first"), data().history().map { it.description })
    }

    @Test
    fun `undoing the newer of two changes from the same millisecond leaves the older one`() {
        val data = data()
        val first = data.addChange(change(7, "first"))
        val second = data.addChange(change(7, "second"))
        data.removeChange(second)
        assertEquals(listOf("first"), data.history().map { it.description })
        data.removeChange(first)
        assertTrue(data.history().isEmpty())
    }

    @Test
    fun `a change in a taken millisecond moves on to the next free one`() {
        val data = data()
        data.addChange(change(7))
        data.addChange(change(8))
        assertEquals(9L, data.addChange(change(7, "late")))
        assertEquals(10L, data.addChange(change(7, "later")))
        assertEquals(listOf(10L, 9L, 8L, 7L), data.history().map { it.time })
        assertEquals("later", data.history().first().description)
    }

    @Test
    fun `a change that moves to another millisecond keeps everything else`() {
        val data = data()
        data.addChange(change(7))
        val moved = data.addChange(change(7, "moved"))
        val read = data().history().first { it.time == moved }
        assertEquals("moved", read.description)
        assertEquals("{\"layout\":7}", read.layoutBefore)
        assertEquals(4, read.settingsBefore.getInt("columns"))
    }

    @Test
    fun `many changes in one millisecond each get their own entry and undo one by one`() {
        val data = data()
        val times = (1..ClaudeData.MAX_HISTORY).map { data.addChange(change(1000, "n$it")) }
        assertEquals(ClaudeData.MAX_HISTORY, times.toSet().size)
        assertEquals(ClaudeData.MAX_HISTORY, data.history().size)
        val undone = ArrayList<String>()
        while (true) {
            val last = data.history().firstOrNull() ?: break
            undone += last.description
            data.removeChange(last.time)
        }
        assertEquals((ClaudeData.MAX_HISTORY downTo 1).map { "n$it" }, undone)
    }

    @Test
    fun `changes in the same millisecond from several threads are all kept apart`() {
        val data = data()
        val start = CountDownLatch(1)
        val returned = java.util.Collections.synchronizedList(ArrayList<Long>())
        val threads = (0 until 4).map { t ->
            Thread {
                start.await()
                for (i in 0 until 5) returned += data.addChange(change(500, "t$t-$i"))
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join(30_000) }
        assertEquals((500L until 520L).toSet(), returned.toSet())
        assertEquals((519L downTo 500L).toList(), data.history().map { it.time })
    }

    @Test
    fun `whoever records a change keeps the time the history gives back`() {
        val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        val sources = File(module, "src/main/kotlin").walkTopDown().filter { it.name.endsWith(".kt") }.toList()
        val calls = sources.flatMap { file ->
            Regex("""([^\n]*)app\.claude\.addChange\(""").findAll(file.readText()).map { file.name to it.groupValues[1] }.toList()
        }
        assertTrue(calls.map { it.first }.containsAll(listOf("ActionRunner.kt", "AssistantController.kt")))
        for ((name, before) in calls) {
            assertTrue("$name drops the time of the change it records: $before", before.trimEnd().endsWith("="))
        }
        // Nobody finds the entry it just made as the newest one, which may be another.
        val controller = sources.first { it.name == "AssistantController.kt" }.readText()
        assertTrue(controller.contains("app.claude.removeChange(recorded)"))
        assertTrue(!controller.contains("history().firstOrNull()?.let { app.claude.removeChange"))
    }

    @Test
    fun `undoing change after change walks back through the history`() {
        val data = data()
        for (time in 1..4L) data.addChange(change(time))
        val seen = ArrayList<Long>()
        while (true) {
            val last = data.history().firstOrNull() ?: break
            seen += last.time
            data.removeChange(last.time)
        }
        assertEquals(listOf(4L, 3L, 2L, 1L), seen)
    }

    @Test
    fun `a change without settings comes back with empty ones`() {
        dir.mkdirs()
        File(dir, "history.json").writeText(
            JSONArray().put(JSONObject().put("time", 5).put("description", "d").put("layout", "{}")).toString(),
        )
        val read = data().history().single()
        assertEquals(0, read.settingsBefore.length())
    }

    @Test
    fun `a change whose settings are no settings comes back with empty ones`() {
        dir.mkdirs()
        File(dir, "history.json").writeText(
            JSONArray().put(JSONObject().put("time", 5).put("settings", "text")).toString(),
        )
        val read = data().history().single()
        assertEquals(0, read.settingsBefore.length())
        assertEquals("", read.layoutBefore)
        assertEquals("", read.description)
    }

    @Test
    fun `a damaged history reads as empty and takes new changes`() {
        dir.mkdirs()
        File(dir, "history.json").writeText("[[[[")
        val data = data()
        assertTrue(data.history().isEmpty())
        data.addChange(change(8))
        assertEquals(listOf(8L), data().history().map { it.time })
    }

    @Test
    fun `entries in the history that are no changes are left out`() {
        dir.mkdirs()
        val array = JSONArray().put(1).put("x").put(JSONObject.NULL)
            .put(JSONObject().put("time", 9).put("description", "real").put("layout", "{}").put("settings", JSONObject()))
        File(dir, "history.json").writeText(array.toString())
        assertEquals(listOf("real"), data().history().map { it.description })
    }

    @Test
    fun `a large home screen fits into the history`() {
        val layout = "{\"items\":[" + (1..3000).joinToString(",") { "{\"package\":\"com.app$it\",\"cell\":$it}" } + "]}"
        data().addChange(ClaudeData.Change(1, "big", layout, JSONObject()))
        assertEquals(layout, data().history().single().layoutBefore)
    }

    @Test
    fun `changes added from several threads at once are all in the history`() {
        val data = data()
        val start = CountDownLatch(1)
        val threads = (0 until 4).map { t ->
            Thread {
                start.await()
                for (i in 0 until 5) data.addChange(change((t * 5 + i + 1).toLong()))
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join(30_000) }
        assertEquals((20L downTo 1L).toList(), data.history().map { it.time })
    }

    // Files

    @Test
    fun `the folder is made with the first thing that is saved`() {
        assertFalse(dir.exists())
        data().setRules(listOf(rule(1)))
        assertTrue(File(dir, "rules.json").isFile)
    }

    @Test
    fun `each list has its own file`() {
        val data = data()
        data.setRules(listOf(rule(1)))
        data.setFocusTimes(listOf(focus(1)))
        data.addCleaned(cleaned(System.currentTimeMillis()))
        data.addChange(change(1))
        assertEquals(
            listOf("cleaned.json", "focus.json", "history.json", "rules.json"),
            dir.list().orEmpty().sorted(),
        )
    }

    @Test
    fun `no half-written file is left after saving`() {
        val data = data()
        repeat(10) {
            data.setRules(listOf(rule(it.toLong())))
            data.addChange(change(it.toLong()))
        }
        assertTrue(dir.list().orEmpty().none { it.endsWith(".tmp") })
    }

    @Test
    fun `a half-written file left by a crash does no harm`() {
        dir.mkdirs()
        File(dir, "rules.json").writeText(NotificationRule.listToJson(listOf(rule(1))).toString())
        File(dir, "rules.json.tmp").writeText("[{\"id\":2,\"act")
        val data = data()
        assertEquals(listOf(1L), data.rules().map { it.id })
        data.setRules(listOf(rule(3)))
        assertEquals(listOf(3L), data().rules().map { it.id })
        assertFalse(File(dir, "rules.json.tmp").exists())
    }

    @Test
    fun `when nothing can be written, nothing crashes and the launcher keeps what it has in memory`() {
        // A plain file stands where the folder should be, so no file can be made in it.
        folder.root.mkdirs()
        dir.writeText("in the way")
        val data = data()
        assertTrue(data.rules().isEmpty())
        data.setRules(listOf(rule(1)))
        data.setFocusTimes(listOf(focus(1)))
        data.addCleaned(cleaned(System.currentTimeMillis()))
        data.addChange(change(1))
        data.removeChange(1)
        assertEquals(listOf(1L), data.rules().map { it.id })
        assertEquals(listOf(1L), data.focusTimes().map { it.id })
        assertTrue(data.cleaned().isEmpty())
        assertTrue(data.history().isEmpty())
        assertEquals("in the way", dir.readText())
    }

    @Test
    fun `a folder where a file should be reads as nothing`() {
        File(dir, "rules.json").mkdirs()
        File(dir, "history.json").mkdirs()
        val data = data()
        assertTrue(data.rules().isEmpty())
        assertTrue(data.history().isEmpty())
    }

    @Test
    fun `files in other writing than UTF-8 with broken bytes read as nothing or as text, never as a crash`() {
        dir.mkdirs()
        File(dir, "rules.json").writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x5B, 0x00, 0x5D))
        File(dir, "cleaned.json").writeBytes(ByteArray(2048) { (it * 31).toByte() })
        File(dir, "history.json").writeBytes(byteArrayOf(0xC3.toByte()))
        val data = data()
        data.rules()
        data.cleaned()
        data.history()
    }

    @Test
    fun `two launchers' worth of data in two folders stay apart`() {
        val other = File(folder.root, "other")
        data().setRules(listOf(rule(1)))
        data(other).setRules(listOf(rule(2)))
        assertEquals(listOf(1L), data().rules().map { it.id })
        assertEquals(listOf(2L), data(other).rules().map { it.id })
    }

    // Ids

    @Test
    fun `ids for new rules are the time, so later ones are never smaller`() {
        val data = data()
        val before = System.currentTimeMillis()
        val first = data.nextId()
        val second = data.nextId()
        assertTrue(first >= before)
        assertTrue(second >= first)
        assertTrue(second <= System.currentTimeMillis())
    }
}
