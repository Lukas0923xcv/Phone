package io.github.lukas0923xcv.phonelauncher.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashGuardLogicTest {

    private val minute = 60_000L
    private val now = 1_000_000_000L

    @Test
    fun `three crashes inside five minutes switch off`() {
        var times = emptyList<Long>()
        times = CrashGuardLogic.recordCrash(times, now)
        assertFalse(CrashGuardLogic.shouldSwitchOff(times, now))
        times = CrashGuardLogic.recordCrash(times, now + minute)
        assertFalse(CrashGuardLogic.shouldSwitchOff(times, now + minute))
        times = CrashGuardLogic.recordCrash(times, now + 2 * minute)
        assertTrue(CrashGuardLogic.shouldSwitchOff(times, now + 2 * minute))
    }

    @Test
    fun `crashes spread over a longer time do not switch off`() {
        var times = emptyList<Long>()
        for (i in 0 until 10) {
            val at = now + i * 3 * minute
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
    fun `three bad process exits after switching on switch off`() {
        val switchedOn = now
        val exits = listOf(now + 1000, now + 2000, now + 3000)
        assertTrue(CrashGuardLogic.tooManyBadExits(exits, switchedOn, now + 4000))
        assertFalse(CrashGuardLogic.tooManyBadExits(exits.take(2), switchedOn, now + 4000))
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
}
