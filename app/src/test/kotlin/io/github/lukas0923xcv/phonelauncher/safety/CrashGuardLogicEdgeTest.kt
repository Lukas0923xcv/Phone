package io.github.lukas0923xcv.phonelauncher.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CrashGuardLogicEdgeTest {

    private val window = CrashGuardLogic.WINDOW_MS

    @Test
    fun `the limits are the ones the README names`() {
        assertEquals(2, CrashGuardLogic.MAX_CRASHES)
        assertEquals(5 * 60_000L, CrashGuardLogic.WINDOW_MS)
        assertEquals(3, CrashGuardLogic.MAX_STARTS_WITHOUT_FRAME)
        assertEquals(30_000L, CrashGuardLogic.SWITCH_ON_REQUEST_MS)
    }

    @Test
    fun `no crash on record does not switch off`() {
        assertFalse(CrashGuardLogic.shouldSwitchOff(emptyList(), 1_000_000))
    }

    @Test
    fun `a crash exactly five minutes ago still counts, one millisecond more does not`() {
        val times = CrashGuardLogic.recordCrash(listOf(1_000L), 1_000L + window)
        assertEquals(listOf(1_000L, 1_000L + window), times)
        assertTrue(CrashGuardLogic.shouldSwitchOff(times, 1_000L + window))
        assertEquals(listOf(1_001L + window), CrashGuardLogic.recordCrash(listOf(1_000L), 1_001L + window))
        assertFalse(CrashGuardLogic.shouldSwitchOff(listOf(1_000L, 1_001L + window), 1_001L + window))
    }

    @Test
    fun `two crashes in the same millisecond switch off`() {
        val times = CrashGuardLogic.recordCrash(CrashGuardLogic.recordCrash(emptyList(), 500), 500)
        assertEquals(listOf(500L, 500L), times)
        assertTrue(CrashGuardLogic.shouldSwitchOff(times, 500))
    }

    @Test
    fun `only the newest crashes are kept`() {
        var times = emptyList<Long>()
        for (now in listOf(1_000L, 2_000L, 3_000L, 4_000L)) times = CrashGuardLogic.recordCrash(times, now)
        assertEquals(listOf(3_000L, 4_000L), times)
    }

    @Test
    fun `crashes from a clock that ran ahead are forgotten`() {
        assertEquals(listOf(5_000L), CrashGuardLogic.recordCrash(listOf(10_000L, 20_000L), 5_000L))
        assertFalse(CrashGuardLogic.shouldSwitchOff(listOf(10_000L, 20_000L), 5_000L))
    }

    @Test
    fun `old crashes on record do not count when asked later`() {
        val times = listOf(1_000L, 2_000L)
        assertTrue(CrashGuardLogic.shouldSwitchOff(times, 3_000L))
        assertFalse(CrashGuardLogic.shouldSwitchOff(times, 2_001L + window))
        // One of the two is still inside the window, which is not enough.
        assertFalse(CrashGuardLogic.shouldSwitchOff(times, 1_500L + window))
    }

    @Test
    fun `a crash every six minutes never switches off`() {
        var times = emptyList<Long>()
        var now = 0L
        repeat(50) {
            now += 6 * 60_000L
            times = CrashGuardLogic.recordCrash(times, now)
            assertFalse(CrashGuardLogic.shouldSwitchOff(times, now))
        }
    }

    @Test
    fun `a crash every four minutes switches off at the second one`() {
        val first = CrashGuardLogic.recordCrash(emptyList(), 0)
        assertFalse(CrashGuardLogic.shouldSwitchOff(first, 0))
        val second = CrashGuardLogic.recordCrash(first, 4 * 60_000L)
        assertTrue(CrashGuardLogic.shouldSwitchOff(second, 4 * 60_000L))
    }

    @Test
    fun `whatever was on record, the list stays short, sorted and inside the window`() {
        val random = Random(11)
        repeat(2000) {
            val previous = List(random.nextInt(0, 8)) { random.nextLong(0, 2_000_000) }.sorted()
            val now = random.nextLong(0, 2_000_000)
            val times = CrashGuardLogic.recordCrash(previous, now)
            assertTrue(times.size in 1..CrashGuardLogic.MAX_CRASHES)
            assertEquals(now, times.last())
            assertEquals(times.sorted(), times)
            assertTrue(times.all { it <= now && now - it <= window })
            // Switching off needs a full list, and a full list switches off.
            assertEquals(times.size == CrashGuardLogic.MAX_CRASHES, CrashGuardLogic.shouldSwitchOff(times, now))
        }
    }

    @Test
    fun `no bad exits do not switch off`() {
        assertFalse(CrashGuardLogic.tooManyBadExits(emptyList(), 0, 1_000))
        assertFalse(CrashGuardLogic.tooManyBadExits(listOf(900L), 0, 1_000))
    }

    @Test
    fun `an exit at the very moment of switching on belongs to the time before`() {
        assertFalse(CrashGuardLogic.tooManyBadExits(listOf(1_000L, 2_000L), 1_000, 3_000))
        assertTrue(CrashGuardLogic.tooManyBadExits(listOf(1_001L, 2_000L), 1_000, 3_000))
    }

    @Test
    fun `exits from the future do not count`() {
        assertFalse(CrashGuardLogic.tooManyBadExits(listOf(5_000L, 6_000L), 0, 5_500))
        assertTrue(CrashGuardLogic.tooManyBadExits(listOf(5_000L, 6_000L), 0, 6_000))
    }

    @Test
    fun `bad exits at the edge of the window`() {
        val now = 10 * 60_000L
        assertTrue(CrashGuardLogic.tooManyBadExits(listOf(now - window, now), 0, now))
        assertFalse(CrashGuardLogic.tooManyBadExits(listOf(now - window - 1, now), 0, now))
    }

    @Test
    fun `three bad exits switch off as well, in any order`() {
        assertTrue(CrashGuardLogic.tooManyBadExits(listOf(3_000L, 1_000L, 2_000L), 0, 4_000))
    }

    @Test
    fun `a switch on in the future hides every exit`() {
        assertFalse(CrashGuardLogic.tooManyBadExits(listOf(1_000L, 2_000L), 9_000, 3_000))
    }

    @Test
    fun `a tap on the tile is fresh for thirty seconds, edges included`() {
        val now = 100_000L
        assertTrue(CrashGuardLogic.isRequestFresh(now, now))
        assertTrue(CrashGuardLogic.isRequestFresh(now - 30_000, now))
        assertFalse(CrashGuardLogic.isRequestFresh(now - 30_001, now))
        assertFalse(CrashGuardLogic.isRequestFresh(now + 1, now))
        assertFalse(CrashGuardLogic.isRequestFresh(0, now))
    }

    @Test
    fun `stored times are read whatever surrounds them`() {
        assertEquals(emptyList<Long>(), CrashGuardLogic.parseTimes(null))
        assertEquals(emptyList<Long>(), CrashGuardLogic.parseTimes(""))
        assertEquals(emptyList<Long>(), CrashGuardLogic.parseTimes(",,,"))
        assertEquals(listOf(1L, 2L, 3L), CrashGuardLogic.parseTimes("1,2,3"))
        assertEquals(listOf(1L, 3L), CrashGuardLogic.parseTimes(" 1 , x, 3 "))
        assertEquals(listOf(1L, 2L), CrashGuardLogic.parseTimes("1,,2,"))
        assertEquals(listOf(-5L), CrashGuardLogic.parseTimes("-5"))
        assertEquals(listOf(7L), CrashGuardLogic.parseTimes("99999999999999999999999,7,1.5"))
    }

    @Test
    fun `times survive being stored`() {
        assertEquals("", CrashGuardLogic.formatTimes(emptyList()))
        assertEquals("5", CrashGuardLogic.formatTimes(listOf(5L)))
        val random = Random(3)
        repeat(200) {
            val times = List(random.nextInt(0, 6)) { random.nextLong() }
            assertEquals(times, CrashGuardLogic.parseTimes(CrashGuardLogic.formatTimes(times)))
        }
    }

    @Test
    fun `a stored record that was tampered with cannot switch off by itself`() {
        // Rubbish in the file reads as no crashes, so the next crash is the first one again.
        val times = CrashGuardLogic.recordCrash(CrashGuardLogic.parseTimes("soon,later,never"), 1_000)
        assertEquals(listOf(1_000L), times)
        assertFalse(CrashGuardLogic.shouldSwitchOff(times, 1_000))
    }
}
