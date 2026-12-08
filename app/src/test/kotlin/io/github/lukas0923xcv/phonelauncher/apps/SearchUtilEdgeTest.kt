package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUtilEdgeTest {

    private fun rank(label: String, query: String) =
        SearchUtil.rank(SearchUtil.normalize(label), SearchUtil.normalize(query))

    @Test
    fun `marks of many languages are dropped`() {
        assertEquals("angstrom", SearchUtil.normalize("Ångström"))
        assertEquals("creme brulee", SearchUtil.normalize("Crème Brûlée"))
        assertEquals("ccsz", SearchUtil.normalize("ĆČŠŽ"))
        assertEquals("nandu", SearchUtil.normalize("Ñandú"))
        assertEquals("istanbul", SearchUtil.normalize("İstanbul"))
        assertEquals("uber", SearchUtil.normalize("Über"))
    }

    @Test
    fun `letters that are their own letters stay`() {
        // These are not a letter plus a mark, so there is nothing to take away.
        assertEquals("łodz", SearchUtil.normalize("Łódź"))
        assertEquals("ærø", SearchUtil.normalize("Ærø"))
    }

    @Test
    fun `a sharp s is two s, small or capital`() {
        assertEquals("strasse", SearchUtil.normalize("STRASSE"))
        assertEquals("gross", SearchUtil.normalize("groß"))
        assertEquals("gross", SearchUtil.normalize("GROẞ"))
        assertEquals(0, rank("Straßenbahn", "strasse"))
        assertEquals(0, rank("Strassenbahn", "straße"))
    }

    @Test
    fun `spaces around are dropped and those inside are kept`() {
        assertEquals("google   maps", SearchUtil.normalize("  Google   Maps \n"))
        assertEquals("", SearchUtil.normalize(""))
        assertEquals("", SearchUtil.normalize("   \t "))
    }

    @Test
    fun `normalizing twice changes nothing more`() {
        for (text in listOf("Zürich", "Straße", "  Café Crème ", "İstanbul", "GROẞ", "plain", "")) {
            val once = SearchUtil.normalize(text)
            assertEquals(once, SearchUtil.normalize(once))
        }
    }

    @Test
    fun `words split at spaces, hyphens, underscores and dots`() {
        assertEquals(1, rank("Wi-Fi Analyzer", "fi"))
        assertEquals(1, rank("my_notes", "notes"))
        assertEquals(1, rank("com.example.app", "ex"))
        assertEquals(1, rank("Mail   Box", "box"))
        assertEquals(1, rank("Threema. Work", "work"))
    }

    @Test
    fun `inside a word is weaker than the start of a word`() {
        assertEquals(2, rank("WhatsApp", "app"))
        assertEquals(2, rank("Snapchat", "chat"))
        assertTrue(rank("App Store", "app") < rank("My App", "app"))
        assertTrue(rank("My App", "app") < rank("WhatsApp", "app"))
    }

    @Test
    fun `initials count from the first word on and need two letters`() {
        assertEquals(3, rank("Google Play Store", "gp"))
        assertEquals(3, rank("Google Play Store", "gps"))
        assertEquals(-1, rank("Google Play Store", "ps"))
        assertEquals(-1, rank("Google Play Store", "gs"))
        assertEquals(-1, rank("Google Play Store", "gpsx"))
        // One letter that is an initial is also the start of a word, which ranks better.
        assertEquals(1, rank("Google Play Store", "p"))
    }

    @Test
    fun `a query longer than the label finds nothing`() {
        assertEquals(-1, rank("Maps", "mapsandmore"))
        assertEquals(-1, rank("", "a"))
    }

    @Test
    fun `the whole label is a match at the start`() {
        assertEquals(0, rank("Maps", "maps"))
        assertEquals(0, rank("Maps", "MAPS"))
        assertEquals(0, rank("", ""))
    }

    @Test
    fun `a query of several words has to appear as written`() {
        assertEquals(0, rank("Google Maps", "google m"))
        assertEquals(2, rank("My Google Maps", "google m"))
        assertEquals(-1, rank("Google Maps", "maps google"))
    }

    @Test
    fun `accents in the query are ignored as well`() {
        assertEquals(0, rank("Zurich", "zür"))
        assertEquals(1, rank("Café Crème", "creme"))
        assertEquals(0, rank("Uber", "Über"))
    }

    @Test
    fun `digits and signs are matched as they are`() {
        assertEquals(0, rank("1Password", "1p"))
        assertEquals(0, rank("C++ Compiler", "c++"))
        assertEquals(1, rank("Route 66", "66"))
        // A space typed after the query is dropped before the search.
        assertEquals(1, rank("Route 66", "66 "))
        assertEquals(-1, rank("Maps", "?"))
    }

    @Test
    fun `other scripts are found by their own letters`() {
        assertEquals(0, rank("Яндекс Карты", "янд"))
        assertEquals(1, rank("Яндекс Карты", "кар"))
        assertEquals(0, rank("微信", "微"))
        assertEquals(-1, rank("微信", "wei"))
    }

    @Test
    fun `a label never ranks worse for a shorter start of the same query`() {
        val labels = listOf("Google Maps", "Gmail", "WhatsApp", "Wi-Fi Analyzer", "Zürich ÖV", "com.example.app", "Play Store")
        for (label in labels) {
            val normal = SearchUtil.normalize(label)
            for (end in 1..normal.length) {
                // Whatever starts the label ranks best, at every length.
                assertEquals(0, SearchUtil.rank(normal, normal.substring(0, end)))
            }
        }
    }
}
