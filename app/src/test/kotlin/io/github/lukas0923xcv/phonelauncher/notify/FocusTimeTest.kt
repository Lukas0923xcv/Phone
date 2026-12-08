package io.github.lukas0923xcv.phonelauncher.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusTimeTest {

    private val workdays = FocusTime(1, "Work", 8 * 60, 17 * 60, setOf(1, 2, 3, 4, 5), setOf("com.game"))
    private val night = FocusTime(2, "Night", 22 * 60, 6 * 60, setOf(1, 2, 3, 4, 5, 6, 7), setOf("com.game"))

    @Test
    fun `a daytime focus time holds on its days only`() {
        assertTrue(workdays.isActive(1, 9 * 60))
        assertFalse(workdays.isActive(6, 9 * 60))
        assertFalse(workdays.isActive(1, 17 * 60))
        assertEquals(8 * 60, workdays.minutesLeft(9 * 60))
    }

    @Test
    fun `a focus time over midnight belongs to the day it started`() {
        assertTrue(night.isActive(3, 23 * 60))
        assertTrue(night.isActive(4, 5 * 60))
        assertFalse(night.isActive(4, 7 * 60))
        assertEquals(7 * 60, night.minutesLeft(23 * 60))
    }

    @Test
    fun `a switched off focus time never holds`() {
        assertFalse(workdays.withEnabled(false).isActive(1, 9 * 60))
    }

    @Test
    fun `times are read in the usual ways`() {
        assertEquals(8 * 60 + 30, FocusTime.parseTime("08:30"))
        assertEquals(17 * 60, FocusTime.parseTime("17.00"))
        assertEquals(null, FocusTime.parseTime("25:00"))
    }
}
