package io.github.lukas0923xcv.phonelauncher.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/** Which apps the focus times hide at a given moment, and when the home screen has to look again. */
class FocusClockTest {

    private val weekdays = setOf(1, 2, 3, 4, 5)
    private val everyDay = (1..7).toSet()

    private fun focus(
        start: String, end: String, days: Set<Int> = everyDay, vararg packages: String, id: Long = 1, enabled: Boolean = true,
    ) = FocusTime(id, "f$id", FocusTime.parseTime(start)!!, FocusTime.parseTime(end)!!, days, packages.toSet(), enabled)

    private fun at(time: String) = FocusTime.parseTime(time)!!

    private fun calendar(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: String = "Europe/Zurich") =
        GregorianCalendar(TimeZone.getTimeZone(zone)).apply {
            clear()
            set(year, month - 1, day, hour, minute, 30)
        }

    // The day and the minute

    @Test
    fun `Monday is day 1 and Sunday is day 7`() {
        // 7 December 2026 is a Monday.
        val expected = listOf(1, 2, 3, 4, 5, 6, 7)
        assertEquals(expected, (7..13).map { FocusClock.dayMinute(calendar(2026, 12, it, 12, 0)).first })
    }

    @Test
    fun `the minute counts from midnight`() {
        assertEquals(0, FocusClock.dayMinute(calendar(2026, 12, 8, 0, 0)).second)
        assertEquals(1, FocusClock.dayMinute(calendar(2026, 12, 8, 0, 1)).second)
        assertEquals(8 * 60 + 30, FocusClock.dayMinute(calendar(2026, 12, 8, 8, 30)).second)
        assertEquals(23 * 60 + 59, FocusClock.dayMinute(calendar(2026, 12, 8, 23, 59)).second)
    }

    @Test
    fun `seconds do not push the minute on`() {
        val c = calendar(2026, 12, 8, 8, 30)
        c.set(Calendar.SECOND, 59)
        c.set(Calendar.MILLISECOND, 999)
        assertEquals(8 * 60 + 30, FocusClock.dayMinute(c).second)
    }

    @Test
    fun `the day is the day where the phone is, not in London`() {
        // 23:30 on Monday in Zurich is already Tuesday in Tokyo.
        val zurich = calendar(2026, 12, 7, 23, 30, "Europe/Zurich")
        val tokyo = GregorianCalendar(TimeZone.getTimeZone("Asia/Tokyo")).apply { timeInMillis = zurich.timeInMillis }
        assertEquals(1, FocusClock.dayMinute(zurich).first)
        assertEquals(2, FocusClock.dayMinute(tokyo).first)
        assertEquals(7 * 60 + 30, FocusClock.dayMinute(tokyo).second)
    }

    @Test
    fun `the day of a leap day and of new year's eve is right`() {
        // 29 February 2028 is a Tuesday, 31 December 2027 a Friday, 1 January 2028 a Saturday.
        assertEquals(2, FocusClock.dayMinute(calendar(2028, 2, 29, 9, 0)).first)
        assertEquals(5, FocusClock.dayMinute(calendar(2027, 12, 31, 23, 59)).first)
        assertEquals(6, FocusClock.dayMinute(calendar(2028, 1, 1, 0, 0)).first)
    }

    @Test
    fun `the hour that the clock skips in spring is never reported`() {
        // On 28 March 2027 the clocks in Zurich go from 02:00 to 03:00.
        val before = calendar(2027, 3, 28, 1, 59)
        val after = GregorianCalendar(TimeZone.getTimeZone("Europe/Zurich")).apply { timeInMillis = before.timeInMillis + 60_000 }
        assertEquals(1 * 60 + 59, FocusClock.dayMinute(before).second)
        assertEquals(3 * 60, FocusClock.dayMinute(after).second)
    }

    @Test
    fun `now gives a day of the week and a minute of the day`() {
        val (day, minute) = FocusClock.dayMinute()
        assertTrue(day in 1..7)
        assertTrue(minute in 0 until FocusTime.MINUTES_PER_DAY)
    }

    // Hidden apps

    @Test
    fun `without focus times nothing is hidden`() {
        assertTrue(FocusClock.hidden(emptyList(), 1, at("09:00")).isEmpty())
    }

    @Test
    fun `a running focus time hides its apps`() {
        val school = focus("08:00", "12:00", weekdays, "com.game", "com.video")
        assertEquals(setOf("com.game", "com.video"), FocusClock.hidden(listOf(school), 2, at("09:00")))
    }

    @Test
    fun `before its start and from its end on a focus time hides nothing`() {
        val school = focus("08:00", "12:00", weekdays, "com.game")
        assertTrue(FocusClock.hidden(listOf(school), 2, at("07:59")).isEmpty())
        assertEquals(setOf("com.game"), FocusClock.hidden(listOf(school), 2, at("08:00")))
        assertEquals(setOf("com.game"), FocusClock.hidden(listOf(school), 2, at("11:59")))
        assertTrue(FocusClock.hidden(listOf(school), 2, at("12:00")).isEmpty())
    }

    @Test
    fun `on a day that is not one of its days a focus time hides nothing`() {
        val school = focus("08:00", "12:00", weekdays, "com.game")
        assertTrue(FocusClock.hidden(listOf(school), 6, at("09:00")).isEmpty())
        assertTrue(FocusClock.hidden(listOf(school), 7, at("09:00")).isEmpty())
    }

    @Test
    fun `a focus time that is switched off hides nothing`() {
        val school = focus("08:00", "12:00", weekdays, "com.game", enabled = false)
        assertTrue(FocusClock.hidden(listOf(school), 2, at("09:00")).isEmpty())
    }

    @Test
    fun `two focus times that run at once hide the apps of both`() {
        val school = focus("08:00", "12:00", weekdays, "com.game", "com.video", id = 1)
        val work = focus("09:00", "17:00", weekdays, "com.video", "com.chat", id = 2)
        assertEquals(setOf("com.game", "com.video"), FocusClock.hidden(listOf(school, work), 2, at("08:30")))
        assertEquals(setOf("com.game", "com.video", "com.chat"), FocusClock.hidden(listOf(school, work), 2, at("09:30")))
        assertEquals(setOf("com.video", "com.chat"), FocusClock.hidden(listOf(school, work), 2, at("13:00")))
    }

    @Test
    fun `a focus time over midnight hides its apps in the evening and in the morning after`() {
        val night = focus("22:00", "06:00", setOf(7), "com.game")
        assertEquals(setOf("com.game"), FocusClock.hidden(listOf(night), 7, at("23:00")))
        assertEquals(setOf("com.game"), FocusClock.hidden(listOf(night), 1, at("05:59")))
        assertTrue(FocusClock.hidden(listOf(night), 1, at("06:00")).isEmpty())
        assertTrue(FocusClock.hidden(listOf(night), 1, at("23:00")).isEmpty())
        assertTrue(FocusClock.hidden(listOf(night), 7, at("05:00")).isEmpty())
    }

    @Test
    fun `a focus time without apps hides nothing`() {
        assertTrue(FocusClock.hidden(listOf(focus("08:00", "12:00")), 2, at("09:00")).isEmpty())
    }

    // Holding back notifications

    @Test
    fun `an app in a running focus time is held back until its end`() {
        val school = focus("08:00", "12:00", weekdays, "com.game")
        assertEquals(180, FocusClock.activeFocus(listOf(school), "com.game", 2, at("09:00")))
        assertEquals(1, FocusClock.activeFocus(listOf(school), "com.game", 2, at("11:59")))
        assertEquals(240, FocusClock.activeFocus(listOf(school), "com.game", 2, at("08:00")))
    }

    @Test
    fun `an app that is in no running focus time is not held back`() {
        val school = focus("08:00", "12:00", weekdays, "com.game")
        assertNull(FocusClock.activeFocus(listOf(school), "com.mail", 2, at("09:00")))
        assertNull(FocusClock.activeFocus(listOf(school), "com.game", 2, at("12:00")))
        assertNull(FocusClock.activeFocus(listOf(school), "com.game", 6, at("09:00")))
        assertNull(FocusClock.activeFocus(emptyList(), "com.game", 2, at("09:00")))
    }

    @Test
    fun `an app in two running focus times is held back until the later end`() {
        val school = focus("08:00", "12:00", weekdays, "com.video", id = 1)
        val work = focus("09:00", "17:00", weekdays, "com.video", id = 2)
        assertEquals(7 * 60, FocusClock.activeFocus(listOf(school, work), "com.video", 2, at("10:00")))
        assertEquals(7 * 60, FocusClock.activeFocus(listOf(work, school), "com.video", 2, at("10:00")))
    }

    @Test
    fun `over midnight the time left runs into the next day`() {
        val night = focus("22:00", "06:00", everyDay, "com.game")
        assertEquals(8 * 60, FocusClock.activeFocus(listOf(night), "com.game", 3, at("22:00")))
        assertEquals(6 * 60 + 1, FocusClock.activeFocus(listOf(night), "com.game", 3, at("23:59")))
        assertEquals(6 * 60, FocusClock.activeFocus(listOf(night), "com.game", 4, at("00:00")))
        assertEquals(1, FocusClock.activeFocus(listOf(night), "com.game", 4, at("05:59")))
        assertNull(FocusClock.activeFocus(listOf(night), "com.game", 4, at("06:00")))
    }

    @Test
    fun `a package name has to match exactly`() {
        val school = focus("08:00", "12:00", weekdays, "com.game")
        assertNull(FocusClock.activeFocus(listOf(school), "com.game.pro", 2, at("09:00")))
        assertNull(FocusClock.activeFocus(listOf(school), "com.gam", 2, at("09:00")))
        assertNull(FocusClock.activeFocus(listOf(school), "COM.GAME", 2, at("09:00")))
    }

    @Test
    fun `the time left is never nothing and never more than a day`() {
        val random = java.util.Random(5)
        repeat(5000) {
            val start = random.nextInt(FocusTime.MINUTES_PER_DAY)
            val end = random.nextInt(FocusTime.MINUTES_PER_DAY)
            val f = FocusTime(1, "f", start, end, everyDay, setOf("p"))
            val minute = random.nextInt(FocusTime.MINUTES_PER_DAY)
            val left = FocusClock.activeFocus(listOf(f), "p", 1 + random.nextInt(7), minute) ?: return@repeat
            assertTrue("$start-$end at $minute: $left", left in 1 until FocusTime.MINUTES_PER_DAY)
        }
    }

    @Test
    fun `holding back and hiding always agree`() {
        val random = java.util.Random(6)
        repeat(5000) {
            val days = (1..7).filter { random.nextBoolean() }.toSet()
            val f = FocusTime(
                1, "f", random.nextInt(FocusTime.MINUTES_PER_DAY), random.nextInt(FocusTime.MINUTES_PER_DAY), days, setOf("p"),
                random.nextInt(5) != 0,
            )
            val day = 1 + random.nextInt(7)
            val minute = random.nextInt(FocusTime.MINUTES_PER_DAY)
            assertEquals("p" in FocusClock.hidden(listOf(f), day, minute), FocusClock.activeFocus(listOf(f), "p", day, minute) != null)
        }
    }

    @Test
    fun `when the time left has passed, the focus time is over`() {
        val random = java.util.Random(7)
        repeat(5000) {
            val start = random.nextInt(FocusTime.MINUTES_PER_DAY)
            val end = random.nextInt(FocusTime.MINUTES_PER_DAY)
            val f = FocusTime(1, "f", start, end, everyDay, setOf("p"))
            val day = 1 + random.nextInt(7)
            val minute = random.nextInt(FocusTime.MINUTES_PER_DAY)
            val left = FocusClock.activeFocus(listOf(f), "p", day, minute) ?: return@repeat
            val then = minute + left
            val dayThen = (day - 1 + then / FocusTime.MINUTES_PER_DAY) % 7 + 1
            val minuteThen = then % FocusTime.MINUTES_PER_DAY
            assertEquals("$start-$end at $minute", end, minuteThen)
            // One minute before that it still ran.
            val before = then - 1
            assertTrue(f.isActive((day - 1 + before / FocusTime.MINUTES_PER_DAY) % 7 + 1, before % FocusTime.MINUTES_PER_DAY))
            // With every day chosen, an end is only the start of the next run when both are the same minute.
            if (start != end) assertTrue(!f.isActive(dayThen, minuteThen) || start == minuteThen)
        }
    }

    // When to look again

    @Test
    fun `without focus times there is nothing to wait for`() {
        assertNull(FocusClock.minutesToNextChange(emptyList(), at("09:00")))
    }

    @Test
    fun `the next change is the nearest start or end`() {
        val school = focus("08:00", "12:00")
        assertEquals(60, FocusClock.minutesToNextChange(listOf(school), at("07:00")))
        assertEquals(180, FocusClock.minutesToNextChange(listOf(school), at("09:00")))
        assertEquals(20 * 60, FocusClock.minutesToNextChange(listOf(school), at("12:00")))
    }

    @Test
    fun `at the very minute of a change the next look is the one after`() {
        val school = focus("08:00", "12:00")
        assertEquals(240, FocusClock.minutesToNextChange(listOf(school), at("08:00")))
    }

    @Test
    fun `a single moment that is both start and end waits a whole day`() {
        val odd = focus("08:00", "08:00")
        assertEquals(FocusTime.MINUTES_PER_DAY, FocusClock.minutesToNextChange(listOf(odd), at("08:00")))
        assertEquals(1, FocusClock.minutesToNextChange(listOf(odd), at("07:59")))
    }

    @Test
    fun `the next change can be after midnight`() {
        val night = focus("22:00", "06:00")
        assertEquals(7 * 60, FocusClock.minutesToNextChange(listOf(night), at("23:00")))
        assertEquals(60, FocusClock.minutesToNextChange(listOf(night), at("05:00")))
    }

    @Test
    fun `the nearest change of several focus times counts`() {
        val school = focus("08:00", "12:00", id = 1)
        val work = focus("09:00", "17:00", id = 2)
        assertEquals(30, FocusClock.minutesToNextChange(listOf(school, work), at("08:30")))
        assertEquals(150, FocusClock.minutesToNextChange(listOf(school, work), at("09:30")))
        assertEquals(60, FocusClock.minutesToNextChange(listOf(school, work), at("16:00")))
    }

    @Test
    fun `focus times that are switched off are not waited for`() {
        val off = focus("08:00", "12:00", enabled = false)
        assertNull(FocusClock.minutesToNextChange(listOf(off), at("07:00")))
        val on = focus("14:00", "15:00", id = 2)
        assertEquals(7 * 60, FocusClock.minutesToNextChange(listOf(off, on), at("07:00")))
    }

    @Test
    fun `the wait is between one minute and a whole day`() {
        val random = java.util.Random(8)
        repeat(5000) {
            val list = (0..random.nextInt(4)).map {
                FocusTime(it.toLong(), "f", random.nextInt(FocusTime.MINUTES_PER_DAY), random.nextInt(FocusTime.MINUTES_PER_DAY), everyDay, setOf("p"))
            }
            val wait = FocusClock.minutesToNextChange(list, random.nextInt(FocusTime.MINUTES_PER_DAY))!!
            assertTrue("$wait", wait in 1..FocusTime.MINUTES_PER_DAY)
        }
    }

    @Test
    fun `nothing changes between now and the next look`() {
        val random = java.util.Random(9)
        repeat(1500) {
            val list = (0..random.nextInt(3)).map {
                val days = (1..7).filter { random.nextInt(3) != 0 }.toSet()
                FocusTime(
                    it.toLong(), "f", random.nextInt(FocusTime.MINUTES_PER_DAY), random.nextInt(FocusTime.MINUTES_PER_DAY),
                    days, setOf("p$it"),
                )
            }
            val day = 1 + random.nextInt(7)
            val minute = random.nextInt(FocusTime.MINUTES_PER_DAY)
            val wait = FocusClock.minutesToNextChange(list, minute)!!
            val now = FocusClock.hidden(list, day, minute)
            for (step in 1 until wait) {
                val m = minute + step
                val d = (day - 1 + m / FocusTime.MINUTES_PER_DAY) % 7 + 1
                assertEquals("after $step of $wait minutes", now, FocusClock.hidden(list, d, m % FocusTime.MINUTES_PER_DAY))
            }
        }
    }
}
