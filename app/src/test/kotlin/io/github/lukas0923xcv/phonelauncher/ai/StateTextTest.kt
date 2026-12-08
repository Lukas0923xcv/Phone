package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationFacts
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** The description of the phone that Claude reads. Claude answers with refs out of these lines. */
class StateTextTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun layout() = HomeLayout(4, 5, 4)

    private fun HomeLayout.app(name: String, page: Int, x: Int, y: Int, container: Container = Container.DESKTOP): AppItem {
        val item = AppItem("com.$name", "com.$name.Main", 0, name).also { it.id = newId() }
        if (container == Container.DESKTOP) ensurePageCount(page + 1)
        assertTrue(place(item, container, page, x, y))
        return item
    }

    private fun home(layout: HomeLayout, installed: Set<String> = emptySet(), refs: MutableMap<String, HomeItem> = HashMap()): String =
        StateText.home(layout, { if (it.label in installed) "a${installed.indexOf(it.label)}" else null }) { ref, item ->
            refs[ref] = item
        }

    // The grid

    @Test
    fun `the grid line names columns, rows and dock slots`() {
        assertEquals(
            "Grid: 4 columns x 5 rows per page, 4 dock slots. " +
                "A position is x,y: x is the column from 0 on the left, y the row from 0 at the top.\n",
            StateText.grid(layout()),
        )
    }

    @Test
    fun `the grid line follows a resize`() {
        val layout = layout()
        layout.resize(6, 8, 5)
        assertTrue(StateText.grid(layout).startsWith("Grid: 6 columns x 8 rows per page, 5 dock slots. "))
    }

    // The home screen

    @Test
    fun `an empty home screen has one empty page and an empty dock`() {
        assertEquals("\nHome screen:\nPage 1:\n  (empty)\nDock:\n", home(layout()))
    }

    @Test
    fun `an app is written with its refs and its place`() {
        val layout = layout()
        val item = layout.app("Camera", 0, 2, 3)
        assertEquals(
            "\nHome screen:\nPage 1:\n  i${item.id} app \"Camera\" (a0) at 2,3\nDock:\n",
            home(layout, setOf("Camera")),
        )
    }

    @Test
    fun `an app that was uninstalled says so`() {
        val layout = layout()
        val item = layout.app("Gone", 0, 0, 0)
        assertTrue(home(layout).contains("  i${item.id} app \"Gone\" (not installed) at 0,0\n"))
    }

    @Test
    fun `a page reads row by row from the top left`() {
        val layout = layout()
        layout.app("D", 0, 3, 2)
        layout.app("B", 0, 3, 0)
        layout.app("C", 0, 0, 2)
        layout.app("A", 0, 0, 0)
        val text = home(layout)
        val order = listOf("\"A\"", "\"B\"", "\"C\"", "\"D\"").map { text.indexOf(it) }
        assertEquals(order.sorted(), order)
        assertTrue(order.all { it >= 0 })
    }

    @Test
    fun `every page has its heading, and an empty one in between says so`() {
        val layout = layout()
        layout.app("First", 0, 0, 0)
        layout.app("Third", 2, 1, 1)
        val text = home(layout)
        assertTrue(text.contains("Page 1:\n  i"))
        assertTrue(text.contains("Page 2:\n  (empty)\nPage 3:\n  i"))
        assertFalse(text.contains("Page 4:"))
    }

    @Test
    fun `the dock reads from the left with slot numbers`() {
        val layout = layout()
        val right = layout.app("Right", 0, 3, 0, Container.DOCK)
        val left = layout.app("Left", 0, 0, 0, Container.DOCK)
        assertTrue(
            home(layout).endsWith(
                "Dock:\n  i${left.id} app \"Left\" (not installed) in slot 0\n  i${right.id} app \"Right\" (not installed) in slot 3\n",
            ),
        )
    }

    @Test
    fun `a folder lists its children with refs of their own`() {
        val layout = layout()
        val a = layout.app("Mail", 0, 1, 1)
        val b = AppItem("com.Chat", "com.Chat.Main", 0, "Chat").also { it.id = layout.newId() }
        val folder = layout.createFolder(a, b, "Talk")!!
        val refs = HashMap<String, HomeItem>()
        val text = home(layout, refs = refs)
        assertTrue(text, text.contains("  i${folder.id} folder \"Talk\" containing: i${a.id} \"Mail\", i${b.id} \"Chat\" at 1,1\n"))
        assertSame(folder, refs["i${folder.id}"])
        assertSame(a, refs["i${a.id}"])
        assertSame(b, refs["i${b.id}"])
    }

    @Test
    fun `a shortcut in a folder is named by its label`() {
        val layout = layout()
        val a = layout.app("Browser", 0, 0, 0)
        val shortcut = ShortcutItem("com.Browser", "bookmark-1", 0, "News page").also { it.id = layout.newId() }
        val folder = layout.createFolder(a, shortcut, "Web")!!
        assertTrue(home(layout).contains("i${folder.id} folder \"Web\" containing: i${a.id} \"Browser\", i${shortcut.id} \"News page\""))
    }

    @Test
    fun `a shortcut on a page is called a shortcut`() {
        val layout = layout()
        val shortcut = ShortcutItem("com.maps", "home", 0, "Way home").also { it.id = layout.newId() }
        assertTrue(layout.place(shortcut, Container.DESKTOP, 0, 1, 0))
        assertTrue(home(layout).contains("  i${shortcut.id} shortcut \"Way home\" at 1,0\n"))
    }

    @Test
    fun `a widget is written as fixed with its size`() {
        val layout = layout()
        val widget = WidgetItem(7, "com.weather", "com.weather.Widget", 0).also {
            it.id = layout.newId()
            it.spanX = 4
            it.spanY = 2
        }
        assertTrue(layout.place(widget, Container.DESKTOP, 0, 0, 1))
        assertTrue(home(layout).contains("  i${widget.id} widget of com.weather (fixed, takes 4x2 cells) at 0,1\n"))
    }

    @Test
    fun `every item on the home screen gets exactly one ref`() {
        val layout = layout()
        val items = ArrayList<HomeItem>()
        for (page in 0..2) for (x in 0..3) items += layout.app("p${page}x$x", page, x, page)
        for (slot in 0..3) items += layout.app("dock$slot", 0, slot, 0, Container.DOCK)
        val refs = HashMap<String, HomeItem>()
        val text = home(layout, refs = refs)
        assertEquals(items.size, refs.size)
        for (item in items) {
            assertSame(item, refs["i${item.id}"])
            assertEquals(1, Regex("""\bi${item.id}\b""").findAll(text).count())
        }
    }

    @Test
    fun `the refs in the text are the ones handed out`() {
        val layout = layout()
        val a = layout.app("One", 0, 0, 0)
        val b = AppItem("com.Two", "com.Two.Main", 0, "Two").also { it.id = layout.newId() }
        layout.createFolder(a, b, "Both")
        layout.app("Three", 1, 2, 2)
        layout.app("Four", 0, 1, 0, Container.DOCK)
        val refs = HashMap<String, HomeItem>()
        val text = home(layout, refs = refs)
        val written = Regex("""\bi\d+\b""").findAll(text).map { it.value }.toSet()
        assertEquals(refs.keys, written)
    }

    @Test
    fun `a name with quotes or a line break is written as it is`() {
        val layout = layout()
        val item = layout.app("My \"best\" app", 0, 0, 0)
        assertTrue(home(layout).contains("i${item.id} app \"My \"best\" app\" (not installed) at 0,0"))
    }

    // Rules

    @Test
    fun `no rules reads as none`() {
        assertEquals("Notification rules:\n  none\n", StateText.rules(emptyList()))
    }

    @Test
    fun `a full rule names everything it looks at`() {
        val rule = NotificationRule(3, NotificationRule.Action.REMOVE, "com.shop", "Shop", "sale", "% off", "no offers")
        assertEquals(
            "Notification rules:\n  r3 REMOVE app=Shop (com.shop) title contains \"sale\" text contains \"% off\" - \"no offers\"\n",
            StateText.rules(listOf(rule)),
        )
    }

    @Test
    fun `a rule for a text alone names no app`() {
        val rule = NotificationRule(9, NotificationRule.Action.KEEP, textContains = "parcel")
        assertEquals("Notification rules:\n  r9 KEEP text contains \"parcel\"\n", StateText.rules(listOf(rule)))
    }

    @Test
    fun `a rule whose app has no saved name shows the package`() {
        val rule = NotificationRule(4, NotificationRule.Action.REMOVE, "com.shop")
        assertEquals("Notification rules:\n  r4 REMOVE app=com.shop (com.shop)\n", StateText.rules(listOf(rule)))
    }

    @Test
    fun `a blank note is left out`() {
        val rule = NotificationRule(4, NotificationRule.Action.REMOVE, "com.shop", "Shop", note = "   ")
        assertEquals("Notification rules:\n  r4 REMOVE app=Shop (com.shop)\n", StateText.rules(listOf(rule)))
    }

    @Test
    fun `rules keep their order and each has a line`() {
        val rules = (1L..25L).map { NotificationRule(it * 7, NotificationRule.Action.REMOVE, "com.app$it") }
        val lines = StateText.rules(rules).trimEnd().lines()
        assertEquals(26, lines.size)
        rules.forEachIndexed { index, rule -> assertTrue(lines[index + 1].startsWith("  r${rule.id} REMOVE app=com.app")) }
    }

    @Test
    fun `the ref of a rule is found again by the reader of tool calls`() {
        val rule = NotificationRule(1765200000123, NotificationRule.Action.KEEP, "com.x")
        val ref = Regex("""^ {2}(r\d+) """, RegexOption.MULTILINE).find(StateText.rules(listOf(rule)))!!.groupValues[1]
        assertEquals(rule.id, ToolInput.id(ref, 'r'))
    }

    // Focus times

    @Test
    fun `no focus times reads as none`() {
        assertEquals("Focus times:\n  none\n", StateText.focusTimes(emptyList()))
    }

    @Test
    fun `a focus time is written with time, days, state and apps`() {
        val focus = FocusTime(5, "School", 8 * 60, 12 * 60 + 5, setOf(5, 1, 3, 2, 4), linkedSetOf("com.game", "com.video"))
        assertEquals(
            "Focus times:\n  f5 \"School\" 08:00-12:05 days [1, 2, 3, 4, 5] on, apps: com.game, com.video\n",
            StateText.focusTimes(listOf(focus)),
        )
    }

    @Test
    fun `a focus time that is switched off says off`() {
        val focus = FocusTime(5, "Night", 22 * 60, 6 * 60, setOf(7), setOf("com.game"), enabled = false)
        assertEquals("Focus times:\n  f5 \"Night\" 22:00-06:00 days [7] off, apps: com.game\n", StateText.focusTimes(listOf(focus)))
    }

    @Test
    fun `every day of the week is the form the emulator test reads`() {
        val focus = FocusTime(12, "Quiet", 600, 900, (1..7).toSet(), setOf("com.android.settings"))
        assertEquals(
            "  f12 \"Quiet\" 10:00-15:00 days [1, 2, 3, 4, 5, 6, 7] on, apps: com.android.settings",
            StateText.focusTimes(listOf(focus)).lines()[1],
        )
    }

    @Test
    fun `the ref of a focus time is found again by the reader of tool calls`() {
        val focus = FocusTime(1765200000456, "Quiet", 600, 900, setOf(1), setOf("com.x"))
        val ref = Regex("""^ {2}(f\d+) """, RegexOption.MULTILINE).find(StateText.focusTimes(listOf(focus)))!!.groupValues[1]
        assertEquals(focus.id, ToolInput.id(ref, 'f'))
    }

    @Test
    fun `several focus times each have a line`() {
        val list = (1L..6L).map { FocusTime(it, "F$it", 60 * it.toInt(), 60 * it.toInt() + 30, setOf(it.toInt()), setOf("com.a$it")) }
        val lines = StateText.focusTimes(list).trimEnd().lines()
        assertEquals(7, lines.size)
        assertEquals("  f3 \"F3\" 03:00-03:30 days [3] on, apps: com.a3", lines[3])
    }

    // What get_notifications answers

    private fun cleaned(time: Long, title: String = "Sale", text: String = "Now", reason: String = "rule") =
        ClaudeData.Cleaned(time, "key$time", "com.shop", "Shop", title, text, reason)

    @Test
    fun `without notification access the report says so and still lists what was removed`() {
        val report = StateText.notifications(null, listOf(cleaned(0)), utc)
        assertEquals(
            "Notification access is not granted, so the current notifications cannot be read.\n" +
                "Cleaned up in the last 24 hours (1):\n- 00:00 Shop: Sale - Now (by rule)\n",
            report,
        )
    }

    @Test
    fun `nothing there reads as two empty lists`() {
        assertEquals(
            "Current notifications (0):\nCleaned up in the last 24 hours (0):\n",
            StateText.notifications(emptyList(), emptyList(), utc),
        )
    }

    @Test
    fun `current notifications are listed with app, title and text`() {
        val active = listOf(NotificationFacts("com.mail", "Mail", "Invoice", "Your invoice for May"))
        assertTrue(
            StateText.notifications(active, emptyList(), utc)
                .startsWith("Current notifications (1):\n- Mail: Invoice - Your invoice for May\n"),
        )
    }

    @Test
    fun `at most sixty current notifications are listed but all are counted`() {
        val active = (1..75).map { NotificationFacts("com.a$it", "App$it", "T$it", "x") }
        val report = StateText.notifications(active, emptyList(), utc)
        assertTrue(report.startsWith("Current notifications (75):\n"))
        assertTrue(report.contains("- App60: T60 - x\n"))
        assertFalse(report.contains("- App61:"))
    }

    @Test
    fun `at most sixty removed notifications are listed but all are counted`() {
        val removed = (1..80).map { cleaned(it * 60_000L, title = "T$it") }
        val report = StateText.notifications(emptyList(), removed, utc)
        assertTrue(report.contains("Cleaned up in the last 24 hours (80):\n"))
        assertTrue(report.contains("Shop: T60 - "))
        assertFalse(report.contains("Shop: T61 - "))
    }

    @Test
    fun `long texts are cut`() {
        val active = listOf(NotificationFacts("com.a", "A", "T", "a".repeat(900)))
        val removed = listOf(cleaned(0, text = "b".repeat(900)))
        val report = StateText.notifications(active, removed, utc)
        assertTrue(report.contains("- A: T - " + "a".repeat(200) + "\n"))
        assertTrue(report.contains(" - " + "b".repeat(160) + " (by rule)\n"))
        assertFalse(report.contains("a".repeat(201)))
        assertFalse(report.contains("b".repeat(161)))
    }

    @Test
    fun `the time of a removed notification is written in the zone asked for`() {
        val time = 13 * 3_600_000L + 7 * 60_000L
        assertTrue(StateText.notifications(null, listOf(cleaned(time)), utc).contains("- 13:07 Shop"))
        val zurich = TimeZone.getTimeZone("Europe/Zurich")
        assertTrue(StateText.notifications(null, listOf(cleaned(time)), zurich).contains("- 14:07 Shop"))
    }

    @Test
    fun `the reason of a removal is named`() {
        for (reason in listOf("rule", "filter", "claude", "focus")) {
            assertTrue(StateText.notifications(null, listOf(cleaned(0, reason = reason)), utc).contains("(by $reason)\n"))
        }
    }

    @Test
    fun `the time is written in plain digits whatever the phone's language`() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertTrue(StateText.notifications(null, listOf(cleaned(13 * 3_600_000L)), utc).contains("- 13:00 Shop"))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test
    fun `on and off`() {
        assertEquals("on", StateText.onOff(true))
        assertEquals("off", StateText.onOff(false))
    }
}
