package io.github.lukas0923xcv.phonelauncher.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Colours as the settings and Claude write them: #RRGGBB. */
class PrefsColorTest {

    @Test
    fun `a colour with its sign in front is read`() {
        assertEquals(0xFF1A2B3C.toInt(), Prefs.parseColor("#1A2B3C"))
    }

    @Test
    fun `a colour without the sign in front is read`() {
        assertEquals(0xFF1A2B3C.toInt(), Prefs.parseColor("1A2B3C"))
    }

    @Test
    fun `small and capital letters mean the same colour`() {
        assertEquals(Prefs.parseColor("#ABCDEF"), Prefs.parseColor("#abcdef"))
        assertEquals(Prefs.parseColor("#ABCDEF"), Prefs.parseColor("#AbCdEf"))
    }

    @Test
    fun `spaces around a colour do not matter`() {
        assertEquals(0xFF000000.toInt(), Prefs.parseColor("  #000000\n"))
    }

    @Test
    fun `a colour is always opaque`() {
        for (text in listOf("#000000", "#FFFFFF", "#123456", "#800000")) {
            assertEquals(text, 0xFF, Prefs.parseColor(text)!! ushr 24)
        }
    }

    @Test
    fun `black and white are read`() {
        assertEquals(0xFF000000.toInt(), Prefs.parseColor("#000000"))
        assertEquals(0xFFFFFFFF.toInt(), Prefs.parseColor("#FFFFFF"))
    }

    @Test
    fun `too few or too many digits are no colour`() {
        for (text in listOf("", "#", "#1", "#12345", "#1234567", "#FFF", "#FF00FF00")) assertNull(text, Prefs.parseColor(text))
    }

    @Test
    fun `other signs than hex digits are no colour`() {
        for (text in listOf("#GGGGGG", "#12345Z", "#12 345", "#12.345", "##12345", "#１２３４５６", "yellow")) {
            assertNull(text, Prefs.parseColor(text))
        }
    }

    @Test
    fun `a plus or a minus in front of five digits is no colour`() {
        assertNull(Prefs.parseColor("#+12345"))
        assertNull(Prefs.parseColor("#-12345"))
        assertNull(Prefs.parseColor("-12345"))
        assertNull(Prefs.parseColor("+FFFFF"))
    }

    @Test
    fun `a colour is written with six capital digits`() {
        assertEquals("#1A2B3C", Prefs.formatColor(0xFF1A2B3C.toInt()))
        assertEquals("#000000", Prefs.formatColor(0xFF000000.toInt()))
        assertEquals("#00000F", Prefs.formatColor(0xF))
        assertEquals("#FFFFFF", Prefs.formatColor(-1))
    }

    @Test
    fun `writing a colour leaves out how see-through it is`() {
        assertEquals("#123456", Prefs.formatColor(0x00123456))
        assertEquals("#123456", Prefs.formatColor(0x80123456.toInt()))
    }

    @Test
    fun `every colour comes back the same after writing and reading`() {
        val random = java.util.Random(11)
        repeat(2000) {
            val color = random.nextInt() or 0xFF000000.toInt()
            assertEquals(color, Prefs.parseColor(Prefs.formatColor(color)))
        }
    }

    @Test
    fun `writing a colour does not depend on the phone's language`() {
        val before = java.util.Locale.getDefault()
        try {
            // Arabic and Persian locales have their own digits, which must not get into a colour.
            for (tag in listOf("ar-SA", "fa-IR", "hi-IN", "de-CH", "tr-TR")) {
                java.util.Locale.setDefault(java.util.Locale.forLanguageTag(tag))
                assertEquals(tag, "#0A1B2C", Prefs.formatColor(0xFF0A1B2C.toInt()))
            }
        } finally {
            java.util.Locale.setDefault(before)
        }
    }
}
