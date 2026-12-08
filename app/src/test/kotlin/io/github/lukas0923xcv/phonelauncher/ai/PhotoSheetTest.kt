package io.github.lukas0923xcv.phonelauncher.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** The sheet of previews for a wallpaper, the question that goes with it, and days when the clocks change. */
class PhotoSheetTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val zurich = TimeZone.getTimeZone("Europe/Zurich")
    private val hour = 3_600_000L

    private fun photoAt(id: Long, time: Long) = PhotoChoice.Row(id, time, 0, 0, "Camera", 3000, 4000, 0)

    // Days

    @Test
    fun `the next day starts 24 hours later on a normal day`() {
        val start = PhotoChoice.parseDate("2026-06-15", zurich)!!
        assertEquals(start + 24 * hour, PhotoChoice.nextDay(start, zurich))
    }

    @Test
    fun `the day the clocks go back has 25 hours`() {
        val start = PhotoChoice.parseDate("2026-10-25", zurich)!!
        assertEquals(start + 25 * hour, PhotoChoice.nextDay(start, zurich))
        assertEquals(PhotoChoice.parseDate("2026-10-26", zurich), PhotoChoice.nextDay(start, zurich))
    }

    @Test
    fun `the day the clocks go forward has 23 hours`() {
        val start = PhotoChoice.parseDate("2026-03-29", zurich)!!
        assertEquals(start + 23 * hour, PhotoChoice.nextDay(start, zurich))
        assertEquals(PhotoChoice.parseDate("2026-03-30", zurich), PhotoChoice.nextDay(start, zurich))
    }

    @Test
    fun `the next day follows the calendar over a month and a year`() {
        assertEquals(PhotoChoice.parseDate("2026-03-01", utc), PhotoChoice.nextDay(PhotoChoice.parseDate("2026-02-28", utc)!!, utc))
        assertEquals(PhotoChoice.parseDate("2028-02-29", utc), PhotoChoice.nextDay(PhotoChoice.parseDate("2028-02-28", utc)!!, utc))
        assertEquals(PhotoChoice.parseDate("2027-01-01", utc), PhotoChoice.nextDay(PhotoChoice.parseDate("2026-12-31", utc)!!, utc))
    }

    @Test
    fun `a photo from the last hour of the long day still belongs to it`() {
        val day = PhotoChoice.parseDate("2026-10-25", zurich)!!
        // 23:30 local time on the day with 25 hours is 24.5 hours after its start.
        val late = photoAt(1, day + 24 * hour + hour / 2)
        val picked = PhotoChoice.choose(listOf(late), day, day, null, 20, zurich)
        assertEquals(listOf(1L), picked.map { it.id })
    }

    @Test
    fun `a photo from the first hour after the short day does not belong to it`() {
        val day = PhotoChoice.parseDate("2026-03-29", zurich)!!
        // 00:30 local time on the next day is 23.5 hours after the start of the day with 23 hours.
        val next = photoAt(1, day + 23 * hour + hour / 2)
        assertTrue(PhotoChoice.choose(listOf(next), day, day, null, 20, zurich).isEmpty())
        val nextDay = PhotoChoice.parseDate("2026-03-30", zurich)!!
        assertEquals(1, PhotoChoice.choose(listOf(next), nextDay, nextDay, null, 20, zurich).size)
    }

    @Test
    fun `every photo of a year belongs to exactly one day`() {
        val random = java.util.Random(31)
        val newYear = PhotoChoice.parseDate("2026-01-01", zurich)!!
        val days = ArrayList<Long>()
        var day = newYear
        repeat(365) {
            days += day
            day = PhotoChoice.nextDay(day, zurich)
        }
        assertEquals(PhotoChoice.parseDate("2027-01-01", zurich), day)
        repeat(400) {
            val time = newYear + (random.nextDouble() * (day - newYear)).toLong()
            val photo = photoAt(1, time)
            val matching = days.count { PhotoChoice.choose(listOf(photo), it, it, null, 20, zurich).isNotEmpty() }
            assertEquals(1, matching)
        }
    }

    // The question

    @Test
    fun `the question names the number of photos and the user's words`() {
        val prompt = PhotoChoice.prompt(7, "the beach at sunset")
        assertTrue(prompt.startsWith("These are 7 photos, numbered in their top left corners. "))
        assertTrue(prompt.contains("\"the beach at sunset\"?"))
    }

    @Test
    fun `the question asks for a number alone and for 0 when nothing fits`() {
        assertTrue(PhotoChoice.prompt(3, "x").endsWith("Answer with the number only, or 0 if none of them fits."))
    }

    @Test
    fun `the answer to the question is read back as a place on the sheet`() {
        assertEquals(2, PhotoChoice.parseAnswer("3", 7))
        assertNull(PhotoChoice.parseAnswer("0", 7))
        assertNull(PhotoChoice.parseAnswer("8", 7))
    }

    // The sheet

    @Test
    fun `the sheet has as many rows as the photos need`() {
        assertEquals(listOf(0, 1, 1, 1, 2, 2, 4), listOf(0, 1, 4, 5, 6, 10, 20).map { PhotoChoice.sheetRows(it) })
    }

    @Test
    fun `the cells run from left to right and then down`() {
        assertEquals(0 to 0, PhotoChoice.sheetCell(0, 256))
        assertEquals(1024 to 0, PhotoChoice.sheetCell(4, 256))
        assertEquals(0 to 256, PhotoChoice.sheetCell(5, 256))
        assertEquals(1024 to 768, PhotoChoice.sheetCell(19, 256))
    }

    @Test
    fun `no two photos share a cell and every cell lies on the sheet`() {
        for (count in 1..20) {
            val cells = (0 until count).map { PhotoChoice.sheetCell(it, 256) }
            assertEquals(count, cells.toSet().size)
            val width = PhotoChoice.SHEET_COLUMNS * 256
            val height = PhotoChoice.sheetRows(count) * 256
            for ((left, top) in cells) {
                assertTrue(left >= 0 && left + 256 <= width)
                assertTrue(top >= 0 && top + 256 <= height)
            }
        }
    }

    @Test
    fun `a square preview fills its cell`() {
        assertArrayEquals(intArrayOf(0, 0, 256, 256), PhotoChoice.fitInCell(512, 512, 256))
        assertArrayEquals(intArrayOf(0, 0, 256, 256), PhotoChoice.fitInCell(100, 100, 256))
    }

    @Test
    fun `an upright preview is as tall as the cell and sits in the middle`() {
        assertArrayEquals(intArrayOf(32, 0, 224, 256), PhotoChoice.fitInCell(384, 512, 256))
    }

    @Test
    fun `a wide preview is as wide as the cell and sits in the middle`() {
        assertArrayEquals(intArrayOf(0, 56, 256, 200), PhotoChoice.fitInCell(512, 288, 256))
    }

    @Test
    fun `a preview without a size is left out`() {
        assertNull(PhotoChoice.fitInCell(0, 100, 256))
        assertNull(PhotoChoice.fitInCell(100, 0, 256))
        assertNull(PhotoChoice.fitInCell(-5, -5, 256))
        assertNull(PhotoChoice.fitInCell(100, 100, 0))
    }

    @Test
    fun `a panorama still shows as a line of at least one pixel`() {
        val fit = PhotoChoice.fitInCell(20_000, 10, 256)!!
        assertEquals(256, fit[2] - fit[0])
        assertTrue(fit[3] - fit[1] >= 1)
    }

    @Test
    fun `any preview stays inside its cell and keeps its proportions`() {
        val random = java.util.Random(17)
        repeat(3000) {
            val width = 1 + random.nextInt(6000)
            val height = 1 + random.nextInt(6000)
            val fit = PhotoChoice.fitInCell(width, height, 256)!!
            val w = fit[2] - fit[0]
            val h = fit[3] - fit[1]
            assertTrue(fit[0] >= 0 && fit[1] >= 0 && fit[2] <= 256 && fit[3] <= 256)
            assertTrue(w >= 1 && h >= 1)
            // One side touches the cell's edges, give or take a pixel of rounding.
            assertTrue(w >= 255 || h >= 255)
            if (w > 8 && h > 8) {
                val wanted = width.toDouble() / height
                val got = w.toDouble() / h
                assertTrue("$width x $height became $w x $h", Math.abs(wanted - got) / wanted < 0.15)
            }
        }
    }
}
