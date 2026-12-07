package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUtilTest {

    private fun rank(label: String, query: String) =
        SearchUtil.rank(SearchUtil.normalize(label), SearchUtil.normalize(query))

    @Test
    fun `accents and case do not matter`() {
        assertEquals("zurich", SearchUtil.normalize("Zürich"))
        assertEquals("strasse", SearchUtil.normalize("Straße"))
        assertEquals("cafe", SearchUtil.normalize("  Café "))
        assertEquals(0, rank("Zürich", "zur"))
    }

    @Test
    fun `a label that starts with the query ranks before one that only contains it`() {
        assertEquals(0, rank("Maps", "ma"))
        assertEquals(1, rank("Google Maps", "ma"))
        assertEquals(2, rank("Gmail", "ma"))
        assertTrue(rank("Maps", "ma") < rank("Google Maps", "ma"))
        assertTrue(rank("Google Maps", "ma") < rank("Gmail", "ma"))
    }

    @Test
    fun `initials find an app`() {
        assertEquals(3, rank("Google Play Store", "gps"))
        assertEquals(-1, rank("Google Play Store", "x"))
    }

    @Test
    fun `an empty query matches everything`() {
        assertEquals(0, rank("Anything", ""))
    }
}
