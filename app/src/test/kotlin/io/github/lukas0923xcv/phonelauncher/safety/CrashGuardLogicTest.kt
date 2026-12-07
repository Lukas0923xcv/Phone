package io.github.lukas0923xcv.phonelauncher.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashGuardLogicTest {

    private val minute = 60_000L
    private val now = 1_000_000_000L

    @Test
    fun `one crash alone does not switch off`() {
        val times = CrashGuardLogic.recordCrash(emptyList(), now)
        assertFalse(CrashGuardLogic.shouldSwitchOff(times, now))
    }

    @Test
    fun `two crashes inside five minutes switch off`() {
        var times = CrashGuardLogic.recordCrash(emptyList(), now)
        times = CrashGuardLogic.recordCrash(times, now + 4 * minute)
        assertTrue(CrashGuardLogic.shouldSwitchOff(times, now + 4 * minute))
    }

    @Test
    fun `a crash right after the first one switches off`() {
        // Android starts a crashed home screen again at once, so the second crash can follow within a fraction of a second.
        var times = CrashGuardLogic.recordCrash(emptyList(), now)
        times = CrashGuardLogic.recordCrash(times, now + 150)
        assertTrue(CrashGuardLogic.shouldSwitchOff(times, now + 150))
    }

    @Test
    fun `crashes spread over a longer time do not switch off`() {
        var times = emptyList<Long>()
        for (i in 0 until 10) {
            val at = now + i * 6 * minute
            times = CrashGuardLogic.recordCrash(times, at)
            assertFalse("crash $i", CrashGuardLogic.shouldSwitchOff(times, at))
        }
    }

    @Test
    fun `a clock that jumped back does not count future crashes`() {
        val times = CrashGuardLogic.recordCrash(listOf(now + 10 * minute, now + 11 * minute), now)
        assertEquals(listOf(now), times)
        assertFalse(CrashGuardLogic.shouldSwitchOff(times, now))
    }

    @Test
    fun `the stored text survives a round trip and tolerates rubbish`() {
        val times = listOf(1L, 22L, 333L)
        assertEquals(times, CrashGuardLogic.parseTimes(CrashGuardLogic.formatTimes(times)))
        assertEquals(emptyList<Long>(), CrashGuardLogic.parseTimes(null))
        assertEquals(emptyList<Long>(), CrashGuardLogic.parseTimes(""))
        assertEquals(listOf(5L, 7L), CrashGuardLogic.parseTimes("5,x, 7,,"))
    }

    @Test
    fun `two bad process exits after switching on switch off`() {
        val switchedOn = now
        val exits = listOf(now + 1000, now + 2000)
        assertTrue(CrashGuardLogic.tooManyBadExits(exits, switchedOn, now + 4000))
        assertFalse(CrashGuardLogic.tooManyBadExits(exits.take(1), switchedOn, now + 4000))
    }

    @Test
    fun `exits from before the last switch on do not count`() {
        val exits = listOf(now - 3000, now - 2000, now - 1000)
        assertFalse(CrashGuardLogic.tooManyBadExits(exits, now, now + 1000))
    }

    @Test
    fun `old exits do not count`() {
        val exits = listOf(now, now + 1000, now + 2000)
        assertFalse(CrashGuardLogic.tooManyBadExits(exits, now - 1, now + 6 * minute))
    }

    @Test
    fun `a tap on the tile counts for a short while`() {
        assertTrue(CrashGuardLogic.isRequestFresh(now, now))
        assertTrue(CrashGuardLogic.isRequestFresh(now, now + CrashGuardLogic.SWITCH_ON_REQUEST_MS))
        assertFalse(CrashGuardLogic.isRequestFresh(now, now + CrashGuardLogic.SWITCH_ON_REQUEST_MS + 1))
        assertFalse(CrashGuardLogic.isRequestFresh(now, now + minute))
    }

    @Test
    fun `a tap on the tile from the future does not count`() {
        assertFalse(CrashGuardLogic.isRequestFresh(now + 1, now))
        assertFalse(CrashGuardLogic.isRequestFresh(Long.MAX_VALUE, now))
    }
}
