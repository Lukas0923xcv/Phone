package io.github.lukas0923xcv.phonelauncher.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class PhotoChoiceTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val zurich = TimeZone.getTimeZone("Europe/Zurich")

    private fun day(text: String) = PhotoChoice.parseDate(text, utc)!!

    /** An upright camera photo unless told otherwise. */
    private fun photo(
        id: Long,
        taken: String? = "2026-06-15",
        album: String = "Camera",
        width: Int = 3000,
        height: Int = 4000,
        orientation: Int = 0,
        modified: Long = 0,
        added: Long = 0,
    ) = PhotoChoice.Row(id, taken?.let { day(it) + 12 * 3600_000L } ?: 0, modified, added, album, width, height, orientation)

    private fun ids(list: List<PhotoChoice.Picked>) = list.map { it.id }

    // Dates

    @Test
    fun `a date is the start of that day`() {
        assertEquals(1_781_481_600_000L, PhotoChoice.parseDate("2026-06-15", utc))
    }

    @Test
    fun `a date is read in the phone's time zone`() {
        // Midnight in Zurich in summer is 22:00 the evening before in UTC.
        assertEquals(day("2026-06-15") - 2 * 3600_000L, PhotoChoice.parseDate("2026-06-15", zurich))
        assertEquals(day("2026-12-15") - 1 * 3600_000L, PhotoChoice.parseDate("2026-12-15", zurich))
    }

    @Test
    fun `spaces around a date do not matter`() {
        assertEquals(day("2026-06-15"), PhotoChoice.parseDate("  2026-06-15 ", utc))
    }

    @Test
    fun `anything that is not a date is no date`() {
        for (text in listOf(null, "", "   ", "yesterday", "15.06.2026", "2026-6-15", "2026-06", "2026-06-15T10:00", "abcd-ef-gh")) {
            assertNull("\"$text\"", PhotoChoice.parseDate(text, utc))
        }
    }

    @Test
    fun `a day that does not exist is no date`() {
        assertNull(PhotoChoice.parseDate("2026-02-30", utc))
        assertNull(PhotoChoice.parseDate("2026-13-01", utc))
    }

    @Test
    fun `the date taken wins when the gallery knows it`() {
        assertEquals(5000L, PhotoChoice.takenAt(PhotoChoice.Row(1, 5000, 7, 9, "a", 1, 2, 0)))
    }

    @Test
    fun `without a date taken the date changed counts, then the date added`() {
        assertEquals(7000L, PhotoChoice.takenAt(PhotoChoice.Row(1, 0, 7, 9, "a", 1, 2, 0)))
        assertEquals(9000L, PhotoChoice.takenAt(PhotoChoice.Row(1, 0, 0, 9, "a", 1, 2, 0)))
        assertEquals(0L, PhotoChoice.takenAt(PhotoChoice.Row(1, 0, 0, 0, "a", 1, 2, 0)))
    }

    // Upright or not

    @Test
    fun `a photo taller than wide is upright`() {
        assertTrue(PhotoChoice.isUpright(3000, 4000, 0))
        assertFalse(PhotoChoice.isUpright(4000, 3000, 0))
        assertFalse(PhotoChoice.isUpright(3000, 3000, 0))
    }

    @Test
    fun `a photo stored on its side is upright when it is wider than tall`() {
        assertTrue(PhotoChoice.isUpright(4000, 3000, 90))
        assertTrue(PhotoChoice.isUpright(4000, 3000, 270))
        assertFalse(PhotoChoice.isUpright(3000, 4000, 90))
    }

    @Test
    fun `a photo stored upside down keeps its shape`() {
        assertTrue(PhotoChoice.isUpright(3000, 4000, 180))
        assertTrue(PhotoChoice.isUpright(3000, 4000, 360))
        assertFalse(PhotoChoice.isUpright(4000, 3000, 180))
    }

    @Test
    fun `odd turn values do not break it`() {
        assertTrue(PhotoChoice.isUpright(4000, 3000, -90))
        assertTrue(PhotoChoice.isUpright(4000, 3000, 450))
    }

    // Choosing

    @Test
    fun `an empty gallery gives nothing`() {
        assertTrue(PhotoChoice.choose(emptyList(), null, null, null, 20).isEmpty())
    }

    @Test
    fun `the newest photos come first`() {
        val rows = listOf(photo(1, "2026-01-01"), photo(2, "2026-03-01"), photo(3, "2026-02-01"))
        assertEquals(listOf(2L, 3L, 1L), ids(PhotoChoice.choose(rows, null, null, null, 20)))
    }

    @Test
    fun `upright photos come before wide ones`() {
        val rows = listOf(photo(1, "2026-03-01", width = 4000, height = 3000), photo(2, "2026-02-01"), photo(3, "2026-01-01"))
        assertEquals(listOf(2L, 3L, 1L), ids(PhotoChoice.choose(rows, null, null, null, 20)))
    }

    @Test
    fun `no more than the limit are chosen`() {
        val rows = (1..50L).map { photo(it, "2026-01-%02d".format(1 + it % 28)) }
        assertEquals(20, PhotoChoice.choose(rows, null, null, null, 20).size)
    }

    @Test
    fun `wide photos fill the sheet when there are too few upright ones`() {
        val rows = listOf(photo(1), photo(2, width = 4000, height = 3000), photo(3, width = 4000, height = 3000))
        val chosen = PhotoChoice.choose(rows, null, null, null, 2)
        assertEquals(2, chosen.size)
        assertTrue(chosen[0].upright)
        assertFalse(chosen[1].upright)
    }

    @Test
    fun `a start date leaves out older photos`() {
        val rows = listOf(photo(1, "2026-06-14"), photo(2, "2026-06-15"), photo(3, "2026-06-16"))
        assertEquals(listOf(3L, 2L), ids(PhotoChoice.choose(rows, day("2026-06-15"), null, null, 20)))
    }

    @Test
    fun `an end date counts as a whole day`() {
        val rows = listOf(photo(1, "2026-06-14"), photo(2, "2026-06-15"), photo(3, "2026-06-16"))
        assertEquals(listOf(2L, 1L), ids(PhotoChoice.choose(rows, null, day("2026-06-15"), null, 20)))
    }

    @Test
    fun `one day as start and end finds the photos of that day`() {
        val rows = listOf(photo(1, "2026-06-14"), photo(2, "2026-06-15"), photo(3, "2026-06-16"))
        assertEquals(listOf(2L), ids(PhotoChoice.choose(rows, day("2026-06-15"), day("2026-06-15"), null, 20)))
    }

    @Test
    fun `a range with nothing in it gives nothing`() {
        val rows = listOf(photo(1, "2026-06-14"))
        assertTrue(PhotoChoice.choose(rows, day("2027-01-01"), day("2027-12-31"), null, 20).isEmpty())
    }

    @Test
    fun `a photo without a date taken is found by the date it was saved`() {
        // Pictures from chats and downloads have no date taken. Before, they all counted as 1970.
        val saved = day("2026-06-15") / 1000 + 3600
        val rows = listOf(photo(1, taken = null, modified = saved), photo(2, taken = null, added = saved))
        val chosen = PhotoChoice.choose(rows, day("2026-06-15"), day("2026-06-15"), null, 20)
        assertEquals(setOf(1L, 2L), ids(chosen).toSet())
        assertEquals(saved * 1000, chosen[0].takenAt)
    }

    @Test
    fun `an album is matched whatever the case`() {
        val rows = listOf(photo(1, album = "Ferien 2026"), photo(2, album = "Camera"))
        assertEquals(listOf(1L), ids(PhotoChoice.choose(rows, null, null, "ferien 2026", 20)))
        assertEquals(listOf(1L), ids(PhotoChoice.choose(rows, null, null, " Ferien 2026 ", 20)))
    }

    @Test
    fun `an album that does not exist gives nothing`() {
        assertTrue(PhotoChoice.choose(listOf(photo(1)), null, null, "Nope", 20).isEmpty())
    }

    @Test
    fun `an album name is not matched by a part of it`() {
        assertTrue(PhotoChoice.choose(listOf(photo(1, album = "Ferien 2026")), null, null, "Ferien", 20).isEmpty())
    }

    @Test
    fun `a blank album is no album`() {
        assertEquals(listOf(1L), ids(PhotoChoice.choose(listOf(photo(1)), null, null, "  ", 20)))
    }

    @Test
    fun `screenshots are left out`() {
        val rows = listOf(photo(1, album = "Screenshots"), photo(2, album = "Camera"), photo(3, album = "screenshot"))
        assertEquals(listOf(2L), ids(PhotoChoice.choose(rows, null, null, null, 20)))
    }

    @Test
    fun `screenshots are found when their album is asked for`() {
        val rows = listOf(photo(1, album = "Screenshots"), photo(2, album = "Camera"))
        assertEquals(listOf(1L), ids(PhotoChoice.choose(rows, null, null, "Screenshots", 20)))
    }

    @Test
    fun `dates and album narrow together`() {
        val rows = listOf(
            photo(1, "2026-06-15", album = "Ferien"), photo(2, "2026-06-15", album = "Camera"), photo(3, "2026-01-01", album = "Ferien"),
        )
        assertEquals(listOf(1L), ids(PhotoChoice.choose(rows, day("2026-06-01"), day("2026-06-30"), "Ferien", 20)))
    }

    @Test
    fun `what is chosen carries its date, album and shape`() {
        val chosen = PhotoChoice.choose(listOf(photo(7, "2026-06-15", album = "Ferien")), null, null, null, 20).single()
        assertEquals(7L, chosen.id)
        assertEquals("Ferien", chosen.album)
        assertEquals(day("2026-06-15") + 12 * 3600_000L, chosen.takenAt)
        assertTrue(chosen.upright)
    }

    @Test
    fun `the order of the gallery does not matter`() {
        val rows = listOf(photo(1, "2026-01-01"), photo(2, "2026-03-01"), photo(3, "2026-02-01"))
        assertEquals(ids(PhotoChoice.choose(rows, null, null, null, 20)), ids(PhotoChoice.choose(rows.reversed(), null, null, null, 20)))
    }

    @Test
    fun `a large gallery is handled`() {
        val rows = (1..5000L).map { photo(it, "2026-%02d-%02d".format(1 + it % 12, 1 + it % 28)) }
        val chosen = PhotoChoice.choose(rows, null, null, null, 20)
        assertEquals(20, chosen.size)
        assertTrue(chosen.zipWithNext().all { (a, b) -> a.takenAt >= b.takenAt })
    }

    // Claude's answer

    @Test
    fun `a number names its photo`() {
        assertEquals(0, PhotoChoice.parseAnswer("1", 20))
        assertEquals(2, PhotoChoice.parseAnswer("3", 20))
        assertEquals(19, PhotoChoice.parseAnswer("20", 20))
    }

    @Test
    fun `words around the number do not matter`() {
        assertEquals(6, PhotoChoice.parseAnswer("Photo 7 fits best.", 20))
        assertEquals(6, PhotoChoice.parseAnswer("**7**", 20))
        assertEquals(6, PhotoChoice.parseAnswer("\n 7\n", 20))
    }

    @Test
    fun `zero means none fits`() {
        assertNull(PhotoChoice.parseAnswer("0", 20))
    }

    @Test
    fun `a number outside the sheet is no choice`() {
        assertNull(PhotoChoice.parseAnswer("21", 20))
        assertNull(PhotoChoice.parseAnswer("4", 3))
        assertNull(PhotoChoice.parseAnswer("999999999999999999999", 20))
    }

    @Test
    fun `an answer without a number is no choice`() {
        assertNull(PhotoChoice.parseAnswer("", 20))
        assertNull(PhotoChoice.parseAnswer("None of them.", 20))
    }

    @Test
    fun `the first number counts when there are several`() {
        assertEquals(2, PhotoChoice.parseAnswer("3, or maybe 5", 20))
    }

    @Test
    fun `nothing can be chosen from an empty sheet`() {
        assertNull(PhotoChoice.parseAnswer("1", 0))
    }
}
