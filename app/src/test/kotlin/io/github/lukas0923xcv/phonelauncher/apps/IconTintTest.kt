package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconTintTest {

    @Test
    fun parsesHexWithAndWithoutHash() {
        assertEquals(0xFF2E7D6B.toInt(), IconTint.parse("#2e7d6b"))
        assertEquals(0xFF2E7D6B.toInt(), IconTint.parse("2E7D6B"))
        assertNull(IconTint.parse("#2E7D6"))
        assertNull(IconTint.parse("teal"))
        assertNull(IconTint.parse(null))
        assertEquals("#2E7D6B", IconTint.format(0xFF2E7D6B.toInt()))
    }

    @Test
    fun darkWallpaperGetsDarkTilesWithLightSymbols() {
        val p = IconTint.palette(0xFF2E7D6B.toInt(), lightWallpaper = false)
        assertTrue(IconTint.luminance(p.background) < 0.3f)
        assertTrue(IconTint.luminance(p.foreground) > 0.7f)
    }

    @Test
    fun lightWallpaperGetsLightTilesWithDarkSymbols() {
        val p = IconTint.palette(0xFF2E7D6B.toInt(), lightWallpaper = true)
        assertTrue(IconTint.luminance(p.background) > 0.8f)
        assertTrue(IconTint.luminance(p.foreground) < 0.4f)
    }

    @Test
    fun paletteKeepsTheHue() {
        val p = IconTint.palette(0xFFD32F2F.toInt(), lightWallpaper = false)
        val r = (p.foreground shr 16) and 0xFF
        val b = p.foreground and 0xFF
        assertTrue(r > b)
    }

    @Test
    fun tileTakesTheBackgroundAndTheSymbolTheForeground() {
        val palette = IconTint.Palette(0xFF101010.toInt(), 0xFFF0F0F0.toInt())
        // A white tile with a black symbol in a quarter of it.
        val pixels = IntArray(100) { if (it < 25) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        assertTrue(IconTint.recolour(pixels, palette))
        assertEquals(palette.foreground, pixels[0])
        assertEquals(palette.background, pixels[99])
    }

    @Test
    fun bareSymbolIsAllForegroundAndKeepsItsTransparency() {
        val palette = IconTint.Palette(0xFF101010.toInt(), 0xFFF0F0F0.toInt())
        val pixels = IntArray(100) { if (it < 20) 0xFF3366CC.toInt() else 0 }
        assertFalse(IconTint.recolour(pixels, palette))
        assertEquals(palette.foreground, pixels[5])
        assertEquals(0, pixels[50])
    }
}
