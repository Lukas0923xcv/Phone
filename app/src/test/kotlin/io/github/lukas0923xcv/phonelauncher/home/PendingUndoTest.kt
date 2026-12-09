package io.github.lukas0923xcv.phonelauncher.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PendingUndoTest {

    private val log = ArrayList<String>()
    private val pending = PendingUndo()

    private fun remove(name: String) = pending.set({ log += "undo $name" }, { log += "final $name" })

    @Test
    fun `nothing is pending at the start`() {
        assertFalse(pending.isPending)
    }

    @Test
    fun `undo and finish without a change do nothing`() {
        pending.undo()
        pending.finish()
        assertTrue(log.isEmpty())
        assertFalse(pending.isPending)
    }

    @Test
    fun `a change is pending until it ends`() {
        remove("Maps")
        assertTrue(pending.isPending)
        assertTrue(log.isEmpty())
    }

    @Test
    fun `undo takes the change back and nothing becomes final`() {
        remove("Maps")
        pending.undo()
        assertEquals(listOf("undo Maps"), log)
        assertFalse(pending.isPending)
    }

    @Test
    fun `finish makes the change final and nothing is undone`() {
        remove("Maps")
        pending.finish()
        assertEquals(listOf("final Maps"), log)
        assertFalse(pending.isPending)
    }

    @Test
    fun `a second tap on Undo does nothing`() {
        remove("Maps")
        pending.undo()
        pending.undo()
        assertEquals(listOf("undo Maps"), log)
    }

    @Test
    fun `a change that became final cannot be undone any more`() {
        remove("Maps")
        pending.finish()
        pending.undo()
        assertEquals(listOf("final Maps"), log)
    }

    @Test
    fun `a change that was undone does not become final later`() {
        remove("Maps")
        pending.undo()
        pending.finish()
        assertEquals(listOf("undo Maps"), log)
    }

    @Test
    fun `the next removal makes the one before final`() {
        remove("Maps")
        remove("Clock")
        assertEquals(listOf("final Maps"), log)
        assertTrue(pending.isPending)
        pending.undo()
        assertEquals(listOf("final Maps", "undo Clock"), log)
    }

    @Test
    fun `the earlier change is final before the new one is pending`() {
        var pendingWhenFinal = true
        pending.set({}, { pendingWhenFinal = pending.isPending })
        remove("Clock")
        assertFalse(pendingWhenFinal)
        assertTrue(pending.isPending)
    }

    @Test
    fun `a final step that removes the next item does not run twice`() {
        var finals = 0
        pending.set({}, {
            finals++
            remove("Clock")
        })
        pending.finish()
        assertEquals(1, finals)
        assertTrue(pending.isPending)
        pending.finish()
        assertEquals(1, finals)
        assertEquals(listOf("final Clock"), log)
    }

    @Test
    fun `an undo that asks to finish finds nothing left`() {
        pending.set({
            log += "undo"
            pending.finish()
        }, { log += "final" })
        pending.undo()
        assertEquals(listOf("undo"), log)
    }

    @Test
    fun `a final step that asks for undo finds nothing left`() {
        pending.set({ log += "undo" }, {
            log += "final"
            pending.undo()
        })
        pending.finish()
        assertEquals(listOf("final"), log)
    }

    @Test
    fun `a step that fails is still gone afterwards`() {
        pending.set({ throw IllegalStateException("the item is no longer there") }, { log += "final" })
        try {
            pending.undo()
        } catch (expected: IllegalStateException) {
            log += "failed"
        }
        pending.undo()
        pending.finish()
        assertEquals(listOf("failed"), log)
        assertFalse(pending.isPending)
    }

    @Test
    fun `whatever is tapped and removed, every change ends once and in one way`() {
        val random = Random(1209)
        repeat(300) { round ->
            val bar = PendingUndo()
            val undone = HashMap<Int, Int>()
            val final = HashMap<Int, Int>()
            var made = 0
            repeat(80) {
                when (random.nextInt(4)) {
                    0, 1 -> {
                        val id = made++
                        bar.set({ undone.merge(id, 1, Int::plus) }, { final.merge(id, 1, Int::plus) })
                    }
                    2 -> bar.undo()
                    else -> bar.finish()
                }
                // Only the newest change can still be open.
                for (id in 0 until made - 1) {
                    assertEquals("round $round, change $id", 1, (undone[id] ?: 0) + (final[id] ?: 0))
                }
            }
            bar.finish()
            for (id in 0 until made) {
                assertEquals("round $round, change $id", 1, (undone[id] ?: 0) + (final[id] ?: 0))
            }
            assertFalse(bar.isPending)
        }
    }
}
