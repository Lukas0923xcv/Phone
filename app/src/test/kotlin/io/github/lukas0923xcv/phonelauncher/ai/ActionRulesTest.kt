package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.model.ArrangementSpec
import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import io.github.lukas0923xcv.phonelauncher.notify.NotificationRule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Calendar
import java.util.GregorianCalendar

/** The small decisions in carrying out what the user applied. */
class ActionRulesTest {

    private val rule = NotificationRule(1, NotificationRule.Action.REMOVE, note = "ads")

    private val focus = FocusTime(1, "Work", 8 * 60, 17 * 60, setOf(1, 2, 3, 4, 5), setOf("pkg.game"))

    // What the history keeps

    @Test
    fun `what changes the home screen, the settings, the rules or the focus times is recorded`() {
        val recorded = listOf(
            PlannedAction.ChangeSettings(columns = 5),
            PlannedAction.HideApps(emptyList(), true),
            PlannedAction.AddRule(rule),
            PlannedAction.DeleteRule(rule),
            PlannedAction.SetFocus(focus, null),
            PlannedAction.DeleteFocus(focus),
            PlannedAction.SetAutoSort(true),
            PlannedAction.SetAutoSort(false),
        )
        for (action in recorded) assertTrue(action.javaClass.simpleName, ActionRules.isRecorded(action))
    }

    @Test
    fun `a new arrangement is recorded`() {
        val spec = ArrangementSpec(emptyList(), emptyList())
        assertTrue(ActionRules.isRecorded(PlannedAction.Arrange(spec, "sorted", emptyMap())))
    }

    @Test
    fun `what other apps take over is not recorded`() {
        val handedOver = listOf(
            PlannedAction.OpenSettings("wifi", "android.settings.WIFI_SETTINGS"),
            PlannedAction.Timer(90, null),
            PlannedAction.Alarm(7, 30, "up", listOf(1)),
            PlannedAction.RequestPhotoAccess,
        )
        for (action in handedOver) assertFalse(action.javaClass.simpleName, ActionRules.isRecorded(action))
    }

    @Test
    fun `taking a change back is not itself a change to take back`() {
        assertFalse(ActionRules.isRecorded(PlannedAction.UndoLast))
    }

    @Test
    fun `every kind of action has been decided on`() {
        // A new kind of action must be put on one side here on purpose, not fall into "recorded" unseen.
        val known = setOf(
            "Arrange", "Launch", "OpenSettings", "Timer", "Alarm", "ChangeSettings", "HideApps", "Wallpaper",
            "RequestPhotoAccess", "AddRule", "DeleteRule", "SetFocus", "DeleteFocus", "SetAutoSort", "UndoLast",
        )
        val declared = Regex("""^    (?:class|object) (\w+)""", RegexOption.MULTILINE)
            .findAll(source("PlannedAction.kt")).map { it.groupValues[1] }.toSet()
        assertEquals(known, declared)
        val notRecorded = source("ActionRules.kt").substringAfter("fun isRecorded").substringBefore("-> false")
        for (name in listOf("Launch", "OpenSettings", "Timer", "Alarm", "Wallpaper", "RequestPhotoAccess", "UndoLast")) {
            assertTrue(name, notRecorded.contains("PlannedAction.$name"))
        }
        assertEquals(7, Regex("""PlannedAction\.\w+""").findAll(notRecorded).count())
    }

    // Alarm days

    @Test
    fun `Monday is the clock app's day 2 and Sunday its day 1`() {
        assertEquals(listOf(Calendar.MONDAY), ActionRules.calendarDays(listOf(1)))
        assertEquals(listOf(Calendar.TUESDAY), ActionRules.calendarDays(listOf(2)))
        assertEquals(listOf(Calendar.WEDNESDAY), ActionRules.calendarDays(listOf(3)))
        assertEquals(listOf(Calendar.THURSDAY), ActionRules.calendarDays(listOf(4)))
        assertEquals(listOf(Calendar.FRIDAY), ActionRules.calendarDays(listOf(5)))
        assertEquals(listOf(Calendar.SATURDAY), ActionRules.calendarDays(listOf(6)))
        assertEquals(listOf(Calendar.SUNDAY), ActionRules.calendarDays(listOf(7)))
    }

    @Test
    fun `the alarm day of every date is the day the calendar gives that date`() {
        var date = LocalDate.of(2026, 12, 1)
        repeat(60) {
            val calendar = GregorianCalendar(date.year, date.monthValue - 1, date.dayOfMonth)
            assertEquals(
                date.toString(),
                listOf(calendar.get(Calendar.DAY_OF_WEEK)),
                ActionRules.calendarDays(listOf(date.dayOfWeek.value)),
            )
            date = date.plusDays(1)
        }
    }

    @Test
    fun `a working week stays five different days in the same order`() {
        assertEquals(listOf(2, 3, 4, 5, 6), ActionRules.calendarDays(listOf(1, 2, 3, 4, 5)))
        assertEquals(listOf(7, 1), ActionRules.calendarDays(listOf(6, 7)))
    }

    @Test
    fun `all seven days stay seven different days between 1 and 7`() {
        val days = ActionRules.calendarDays((1..7).toList())
        assertEquals(7, days.toSet().size)
        assertTrue(days.all { it in 1..7 })
    }

    @Test
    fun `no days stay no days`() {
        assertTrue(ActionRules.calendarDays(emptyList()).isEmpty())
    }

    @Test
    fun `the days Claude may send all arrive as valid days`() {
        // ToolInput.days lets 1 to 7 through and nothing else.
        val days = ToolInput.days(org.json.JSONArray(listOf(0, 1, 7, 8, -1, 3, 3)))
        assertTrue(ActionRules.calendarDays(days).all { it in 1..7 })
    }

    // Wallpaper

    @Test
    fun `a wallpaper goes on the screens that were asked for`() {
        // Android's own numbers: 1 is the home screen, 2 the lock screen.
        assertEquals(1, ActionRules.wallpaperScreens("home"))
        assertEquals(2, ActionRules.wallpaperScreens("lock"))
        assertEquals(3, ActionRules.wallpaperScreens("both"))
    }

    @Test
    fun `an unknown target means the home screen and never the lock screen`() {
        for (target in listOf("", "Home", "LOCK", "Both", "screen", "lock ", "everything")) {
            assertEquals(target, 1, ActionRules.wallpaperScreens(target))
        }
    }

    @Test
    fun `the targets Claude is offered are the ones that are understood`() {
        val tools = source("AssistantTools.kt")
        assertTrue(tools.contains("""JSONArray(listOf("home", "lock", "both"))"""))
    }

    // Undo

    private fun change(time: Long) = ClaudeData.Change(time, "change $time", "{}", JSONObject())

    @Test
    fun `undo takes back the newest change`() {
        val history = listOf(change(30), change(20), change(10))
        assertSame(history[0], ActionRules.changeToUndo(history, null))
    }

    @Test
    fun `undo asked for together with a change takes back the one before`() {
        val history = listOf(change(30), change(20), change(10))
        assertSame(history[1], ActionRules.changeToUndo(history, 30))
    }

    @Test
    fun `with nothing in the history there is nothing to take back`() {
        assertNull(ActionRules.changeToUndo(emptyList(), null))
        assertNull(ActionRules.changeToUndo(emptyList(), 5))
    }

    @Test
    fun `when the only change is the one just made, nothing is taken back`() {
        assertNull(ActionRules.changeToUndo(listOf(change(30)), 30))
    }

    @Test
    fun `undone one after the other, the changes go from the newest to the oldest`() {
        var history = listOf(change(40), change(30), change(20), change(10))
        val order = ArrayList<Long>()
        while (true) {
            val next = ActionRules.changeToUndo(history, null) ?: break
            order += next.time
            history = history.filter { it.time != next.time }
        }
        assertEquals(listOf(40L, 30L, 20L, 10L), order)
    }

    // The screen uses these rules and no copy of them

    private fun source(name: String): String {
        val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        return File(module, "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/ai/$name").readText()
    }

    @Test
    fun `the runner asks these rules`() {
        val runner = source("ActionRunner.kt")
        assertTrue(runner.contains("ActionRules.isRecorded(it)"))
        assertTrue(runner.contains("ActionRules.calendarDays(action.days)"))
        assertTrue(runner.contains("ActionRules.wallpaperScreens(action.target)"))
        assertTrue(runner.contains("ActionRules.changeToUndo(app.claude.history(), recorded)"))
        assertFalse(runner.contains("% 7"))
        assertFalse(runner.contains("FLAG_LOCK"))
    }

    @Test
    fun `the record is made before anything is changed`() {
        val run = source("ActionRunner.kt").substringAfter("fun run(actions: List<PlannedAction>)").substringBefore("\n    }\n")
        val record = run.indexOf("app.claude.addChange(")
        val firstChange = run.indexOf("for (action in actions)")
        assertTrue(record in 0 until firstChange)
    }
}
