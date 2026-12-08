package io.github.lukas0923xcv.phonelauncher.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

class RebuildGateTest {

    private val gate = RebuildGate<String>()

    @Test
    fun `a free screen is rebuilt at once`() {
        assertTrue(gate.ask("screen", dragging = false))
        assertFalse(gate.isWaiting("screen"))
        assertEquals(emptyList<String>(), gate.due(dragging = false))
    }

    @Test
    fun `a new gate has no finger on it`() {
        assertFalse(gate.fingerDown)
        assertEquals(emptyList<String>(), gate.due(dragging = false))
    }

    @Test
    fun `under a finger the rebuild waits`() {
        gate.fingerWentDown()
        assertFalse(gate.ask("screen", dragging = false))
        assertTrue(gate.isWaiting("screen"))
    }

    @Test
    fun `nothing is due while the finger is down`() {
        gate.fingerWentDown()
        gate.ask("screen", dragging = false)
        assertEquals(emptyList<String>(), gate.due(dragging = false))
    }

    @Test
    fun `what waited is due when the finger lifts`() {
        gate.fingerWentDown()
        gate.ask("screen", dragging = false)
        gate.fingerLifted()
        assertEquals(listOf("screen"), gate.due(dragging = false))
    }

    @Test
    fun `asking again on the free screen ends the wait`() {
        gate.fingerWentDown()
        gate.ask("screen", dragging = false)
        gate.fingerLifted()
        assertTrue(gate.ask("screen", dragging = false))
        assertFalse(gate.isWaiting("screen"))
        assertEquals(emptyList<String>(), gate.due(dragging = false))
    }

    @Test
    fun `during a drag the rebuild waits`() {
        assertFalse(gate.ask("screen", dragging = true))
        assertTrue(gate.isWaiting("screen"))
        assertEquals(emptyList<String>(), gate.due(dragging = true))
    }

    @Test
    fun `a drag keeps the rebuild waiting after Android took the touch away`() {
        gate.fingerWentDown()
        gate.ask("screen", dragging = false)
        // The long press began a drag, and Android ended the touch for it.
        gate.fingerLifted()
        assertEquals(emptyList<String>(), gate.due(dragging = true))
        assertEquals(listOf("screen"), gate.due(dragging = false))
    }

    @Test
    fun `asked for many times, a part is due once`() {
        gate.fingerWentDown()
        repeat(5) { gate.ask("screen", dragging = false) }
        gate.fingerLifted()
        assertEquals(listOf("screen"), gate.due(dragging = false))
    }

    @Test
    fun `parts are due in the order they were first asked for`() {
        gate.fingerWentDown()
        gate.ask("app list", dragging = false)
        gate.ask("screen", dragging = false)
        gate.ask("app list", dragging = false)
        gate.fingerLifted()
        assertEquals(listOf("app list", "screen"), gate.due(dragging = false))
    }

    @Test
    fun `one part waiting does not hold back another one later`() {
        gate.fingerWentDown()
        gate.ask("screen", dragging = false)
        gate.fingerLifted()
        assertTrue(gate.ask("app list", dragging = false))
        assertTrue(gate.isWaiting("screen"))
        assertFalse(gate.isWaiting("app list"))
    }

    @Test
    fun `a second finger before the rebuild ran makes it wait again`() {
        gate.fingerWentDown()
        gate.ask("screen", dragging = false)
        gate.fingerLifted()
        gate.fingerWentDown()
        assertEquals(emptyList<String>(), gate.due(dragging = false))
        assertTrue(gate.isWaiting("screen"))
        gate.fingerLifted()
        assertEquals(listOf("screen"), gate.due(dragging = false))
    }

    @Test
    fun `a finger that lifts twice or was never seen going down does no harm`() {
        gate.fingerLifted()
        gate.fingerLifted()
        assertFalse(gate.fingerDown)
        assertTrue(gate.ask("screen", dragging = false))
    }

    @Test
    fun `a touch that only taps holds nothing back afterwards`() {
        gate.fingerWentDown()
        gate.fingerLifted()
        assertTrue(gate.ask("screen", dragging = false))
        assertEquals(emptyList<String>(), gate.due(dragging = false))
    }

    @Test
    fun `reading what is due changes nothing`() {
        gate.fingerWentDown()
        gate.ask("screen", dragging = false)
        gate.fingerLifted()
        repeat(3) { assertEquals(listOf("screen"), gate.due(dragging = false)) }
        assertTrue(gate.isWaiting("screen"))
    }

    // How the home screen uses the gate, read from its source

    private val sources = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        .resolve("src/main/kotlin/io/github/lukas0923xcv/phonelauncher/home")

    /** The first statement of a function of the home screen, without comments. */
    private fun firstStatementOf(function: String): String {
        val lines = sources.resolve("HomeActivity.kt").readLines()
        val start = lines.indexOfFirst { it.trim().startsWith("private fun $function(") }
        assertTrue("HomeActivity has no function $function", start >= 0)
        return lines.drop(start + 1).map { it.trim() }.first { it.isNotEmpty() && !it.startsWith("//") }
    }

    private fun count(text: String, part: String): Int = text.split(part).size - 1

    @Test
    fun `the pages and the dock are only rebuilt when the gate allows it`() {
        assertEquals("if (!rebuildGate.ask(Part.SCREEN, drag.isDragging)) return", firstStatementOf("bindLayout"))
    }

    @Test
    fun `the app list is only rebuilt when the gate allows it`() {
        assertEquals("if (!rebuildGate.ask(Part.APP_LIST, drag.isDragging)) return", firstStatementOf("refreshDrawerApps"))
    }

    @Test
    fun `an open folder is rebuilt together with the screen and not before`() {
        assertEquals("if (rebuildGate.isWaiting(Part.SCREEN)) return", firstStatementOf("reopenFolderIfShowing"))
    }

    @Test
    fun `no other place replaces the views of the pages, the dock or the app list`() {
        val text = sources.resolve("HomeActivity.kt").readText()
        assertEquals(1, count(text, "workspace.removeAllViews()"))
        assertEquals(1, count(text, "hotseat.removeAllViews()"))
        assertEquals(1, count(text, "drawer.setApps("))
    }

    @Test
    fun `the root of the home screen reports where every touch begins and ends`() {
        val text = sources.resolve("DragLayer.kt").readText()
        val body = text.substringAfter("override fun dispatchTouchEvent(ev: MotionEvent): Boolean {").substringBefore("\n    }\n")
        assertTrue(body, "if (action == MotionEvent.ACTION_DOWN) host?.onFingerDown()" in body)
        assertTrue(body, "action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL" in body)
        // The end is told before the views see it, and the catch-up is queued after them.
        val up = body.indexOf("host?.onFingerUp()")
        val views = body.indexOf("super.dispatchTouchEvent(ev)")
        val over = body.indexOf("post { host?.onTouchOver() }")
        assertTrue(body, up in 0 until views && views < over)
    }

    /** The home screen as far as the gate is concerned: it uses the gate the way HomeActivity does. */
    private class Screen {
        val gate = RebuildGate<Int>()
        var dragging = false
        val stale = HashSet<Int>()
        var rebuilds = 0
        var rebuildsUnderHand = 0

        /** Something changed that this part shows. */
        fun change(part: Int) {
            stale.add(part)
            show(part)
        }

        private fun show(part: Int) {
            if (!gate.ask(part, dragging)) return
            if (gate.fingerDown || dragging) rebuildsUnderHand++
            rebuilds++
            stale.remove(part)
        }

        fun catchUp(): Int {
            val before = rebuilds
            for (part in gate.due(dragging)) show(part)
            return rebuilds - before
        }
    }

    @Test
    fun `whatever happens, no view is replaced under a hand and a free screen is up to date`() {
        val random = Random(20261208)
        repeat(400) { round ->
            val screen = Screen()
            repeat(120) { step ->
                val where = "round $round, step $step"
                when (random.nextInt(8)) {
                    0, 1, 2 -> screen.change(random.nextInt(3))
                    3 -> screen.gate.fingerWentDown()
                    4 -> {
                        screen.gate.fingerLifted()
                        val waiting = (0..2).count { screen.gate.isWaiting(it) }
                        val rebuilt = screen.catchUp()
                        if (!screen.dragging) assertEquals(where, waiting, rebuilt)
                    }
                    5 -> if (screen.gate.fingerDown && !screen.dragging) {
                        // A long press begins a drag, and Android ends the touch for it.
                        screen.dragging = true
                        screen.gate.fingerLifted()
                        assertEquals(where, 0, screen.catchUp())
                    }
                    6 -> if (screen.dragging) {
                        screen.dragging = false
                        screen.gate.fingerLifted()
                        screen.catchUp()
                    }
                    else -> screen.catchUp()
                }
                assertEquals(where, 0, screen.rebuildsUnderHand)
                val busy = screen.gate.fingerDown || screen.dragging
                for (part in 0..2) {
                    // What is out of date is waiting, so it cannot be forgotten.
                    assertEquals("$where, part $part", part in screen.stale, screen.gate.isWaiting(part))
                }
                if (!busy) assertTrue(where, screen.stale.isEmpty())
            }
            // Hands off: one catch-up brings everything up to date.
            screen.dragging = false
            screen.gate.fingerLifted()
            screen.catchUp()
            assertTrue("round $round", screen.stale.isEmpty())
            assertEquals("round $round", 0, screen.catchUp())
        }
    }
}
