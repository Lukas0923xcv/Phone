package io.github.lukas0923xcv.phonelauncher.notify

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusTimeEdgeTest {

    private val everyDay = (1..7).toSet()

    private fun focus(start: Int, end: Int, days: Set<Int> = everyDay, enabled: Boolean = true) =
        FocusTime(7, "Focus", start, end, days, setOf("com.game", "com.video"), enabled)

    @Test
    fun `the first minute counts and the last one does not`() {
        val f = focus(8 * 60, 12 * 60)
        assertFalse(f.isActive(1, 8 * 60 - 1))
        assertTrue(f.isActive(1, 8 * 60))
        assertTrue(f.isActive(1, 12 * 60 - 1))
        assertFalse(f.isActive(1, 12 * 60))
    }

    @Test
    fun `a focus time of no length never holds`() {
        val f = focus(600, 600)
        for (day in 1..7) for (minute in listOf(0, 599, 600, 601, 1439)) assertFalse(f.isActive(day, minute))
    }

    @Test
    fun `a focus time of one minute holds for that minute`() {
        val f = focus(600, 601)
        assertTrue(f.isActive(3, 600))
        assertFalse(f.isActive(3, 601))
        assertEquals(1, f.minutesLeft(600))
    }

    @Test
    fun `from midnight to the last minute covers the whole day but that minute`() {
        val f = focus(0, 1439)
        assertTrue(f.isActive(5, 0))
        assertTrue(f.isActive(5, 1438))
        assertFalse(f.isActive(5, 1439))
    }

    @Test
    fun `over midnight from Sunday into Monday`() {
        val f = focus(22 * 60, 6 * 60, setOf(7))
        assertTrue(f.isActive(7, 23 * 60))
        assertTrue(f.isActive(1, 5 * 60))
        // Monday evening is not chosen, and Sunday morning would belong to Saturday.
        assertFalse(f.isActive(1, 23 * 60))
        assertFalse(f.isActive(7, 5 * 60))
    }

    @Test
    fun `over midnight leaves the day in between free`() {
        val f = focus(22 * 60, 6 * 60)
        assertTrue(f.isActive(3, 0))
        assertTrue(f.isActive(3, 6 * 60 - 1))
        assertFalse(f.isActive(3, 6 * 60))
        assertFalse(f.isActive(3, 12 * 60))
        assertFalse(f.isActive(3, 22 * 60 - 1))
        assertTrue(f.isActive(3, 22 * 60))
        assertTrue(f.isActive(3, 1439))
    }

    @Test
    fun `only the chosen days hold`() {
        val f = focus(8 * 60, 12 * 60, setOf(2, 4))
        assertEquals(listOf(2, 4), (1..7).filter { f.isActive(it, 9 * 60) })
    }

    @Test
    fun `without days it never holds`() {
        val f = focus(8 * 60, 12 * 60, emptySet())
        assertTrue((1..7).none { f.isActive(it, 9 * 60) })
        val night = focus(22 * 60, 6 * 60, emptySet())
        assertTrue((1..7).none { night.isActive(it, 23 * 60) || night.isActive(it, 60) })
    }

    @Test
    fun `minutes left by day and over midnight`() {
        assertEquals(240, focus(8 * 60, 12 * 60).minutesLeft(8 * 60))
        assertEquals(1, focus(8 * 60, 12 * 60).minutesLeft(12 * 60 - 1))
        val night = focus(22 * 60, 6 * 60)
        assertEquals(8 * 60, night.minutesLeft(22 * 60))
        assertEquals(6 * 60 + 1, night.minutesLeft(1439))
        assertEquals(6 * 60, night.minutesLeft(0))
        assertEquals(1, night.minutesLeft(6 * 60 - 1))
    }

    @Test
    fun `the time is written with leading zeros`() {
        assertEquals("00:05-09:05", focus(5, 9 * 60 + 5).describeTime())
        assertEquals("22:00-06:00", focus(22 * 60, 6 * 60).describeTime())
        assertEquals("00:00-23:59", focus(0, 1439).describeTime())
    }

    @Test
    fun `switching off and on keeps everything else`() {
        val f = focus(8 * 60, 12 * 60, setOf(1, 2))
        val off = f.withEnabled(false)
        assertFalse(off.enabled)
        assertEquals(listOf(f.id, f.name, f.start, f.end, f.days, f.packages), listOf(off.id, off.name, off.start, off.end, off.days, off.packages))
        assertTrue(off.withEnabled(true).isActive(1, 9 * 60))
    }

    @Test
    fun `a focus time survives a round trip through its file`() {
        val f = FocusTime(42, "Schule", 7 * 60 + 45, 15 * 60 + 30, setOf(1, 2, 3, 4, 5), setOf("com.game", "org.video"), false)
        val back = FocusTime.fromJson(JSONObject(f.toJson().toString()))!!
        assertEquals(42L, back.id)
        assertEquals("Schule", back.name)
        assertEquals(7 * 60 + 45, back.start)
        assertEquals(15 * 60 + 30, back.end)
        assertEquals(setOf(1, 2, 3, 4, 5), back.days)
        assertEquals(setOf("com.game", "org.video"), back.packages)
        assertFalse(back.enabled)
    }

    @Test
    fun `days and packages are stored in order`() {
        val json = FocusTime(1, "x", 0, 60, setOf(5, 1, 3), setOf("org.b", "com.a")).toJson()
        assertEquals("[1,3,5]", json.getJSONArray("days").toString())
        assertEquals("[\"com.a\",\"org.b\"]", json.getJSONArray("packages").toString())
    }

    @Test
    fun `times outside the day are refused`() {
        fun read(start: Any?, end: Any?) = FocusTime.fromJson(JSONObject().apply { putOpt("start", start); putOpt("end", end) })
        assertNull(read(-1, 60))
        assertNull(read(60, 1440))
        assertNull(read(1440, 60))
        assertNull(read(null, 60))
        assertNull(read(60, null))
        assertNull(read("soon", 60))
        assertEquals(0, read(0, 1439)!!.start)
    }

    @Test
    fun `unknown days and empty packages are dropped`() {
        val json = JSONObject().put("start", 60).put("end", 120)
            .put("days", JSONArray(listOf(0, 1, 8, 7, -3, 1)))
            .put("packages", JSONArray(listOf("", "com.a", "  ", "com.a")))
        val f = FocusTime.fromJson(json)!!
        assertEquals(setOf(1, 7), f.days)
        assertEquals(setOf("com.a"), f.packages)
    }

    @Test
    fun `a file with only the times is read with nothing chosen and switched on`() {
        val f = FocusTime.fromJson(JSONObject().put("start", 60).put("end", 120))!!
        assertTrue(f.enabled)
        assertTrue(f.days.isEmpty())
        assertTrue(f.packages.isEmpty())
        assertEquals("", f.name)
        assertEquals(0L, f.id)
    }

    @Test
    fun `a list skips what cannot be read`() {
        val good = FocusTime(1, "a", 60, 120, everyDay, setOf("com.a"))
        val array = JSONArray().put(good.toJson()).put("rubbish").put(JSONObject().put("start", 99999)).put(7)
            .put(good.withEnabled(false).toJson())
        val list = FocusTime.listFromJson(array)
        assertEquals(2, list.size)
        assertEquals(listOf(true, false), list.map { it.enabled })
    }

    @Test
    fun `no list is an empty list`() {
        assertTrue(FocusTime.listFromJson(null).isEmpty())
        assertTrue(FocusTime.listFromJson(JSONArray()).isEmpty())
        assertEquals("[]", FocusTime.listToJson(emptyList()).toString())
    }

    @Test
    fun `a list survives a round trip in its order`() {
        val list = listOf(
            FocusTime(3, "c", 1, 2, setOf(1), setOf("p")), FocusTime(1, "a", 3, 4, setOf(2), setOf("q")),
            FocusTime(2, "b", 5, 6, setOf(3), setOf("r")),
        )
        val back = FocusTime.listFromJson(JSONArray(FocusTime.listToJson(list).toString()))
        assertEquals(listOf("c", "a", "b"), back.map { it.name })
    }

    @Test
    fun `times are read with one or two digits and a colon or a dot`() {
        assertEquals(8 * 60 + 5, FocusTime.parseTime("8:05"))
        assertEquals(0, FocusTime.parseTime("0:00"))
        assertEquals(0, FocusTime.parseTime("00:00"))
        assertEquals(1439, FocusTime.parseTime("23:59"))
        assertEquals(7 * 60 + 30, FocusTime.parseTime(" 7.30 "))
        assertEquals(7 * 60 + 5, FocusTime.parseTime("7:5"))
    }

    @Test
    fun `what is no time of day is refused`() {
        for (text in listOf("", " ", "8", "8:", ":30", "24:00", "12:60", "-1:30", "8:30:00", "eight", "8h30", "8:3o", "99:99", "8,30")) {
            assertNull("'$text' was read as a time", FocusTime.parseTime(text))
        }
    }

    @Test
    fun `every minute of the week is inside or outside, never both`() {
        // A day shift and a night shift on the same days never hold at the same minute.
        val day = focus(6 * 60, 22 * 60)
        val night = focus(22 * 60, 6 * 60)
        for (weekday in 1..7) {
            for (minute in 0 until FocusTime.MINUTES_PER_DAY) {
                assertTrue("day $weekday minute $minute", day.isActive(weekday, minute) != night.isActive(weekday, minute))
            }
        }
    }

    @Test
    fun `while a focus time holds the minutes left are between one and a day`() {
        for (f in listOf(focus(8 * 60, 12 * 60), focus(22 * 60, 6 * 60), focus(0, 1), focus(1439, 0), focus(1, 0))) {
            for (minute in 0 until FocusTime.MINUTES_PER_DAY) {
                if (!f.isActive(3, minute)) continue
                val left = f.minutesLeft(minute)
                assertTrue("${f.describeTime()} at $minute leaves $left", left in 1..FocusTime.MINUTES_PER_DAY)
                // That many minutes later it is over.
                val then = (minute + left) % FocusTime.MINUTES_PER_DAY
                assertEquals(f.end, then)
            }
        }
    }
}
