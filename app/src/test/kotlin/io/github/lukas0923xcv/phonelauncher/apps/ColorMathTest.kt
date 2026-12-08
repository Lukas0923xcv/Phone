package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMathTest {

    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val yellow = 0xFFFFFF00.toInt()
    private val navy = 0xFF102040.toInt()

    private fun hex(color: Int) = String.format("%08X", color)

    @Test
    fun `a colour splits into its parts and goes back together`() {
        val color = 0xFF123456.toInt()
        assertEquals(0x12, ColorMath.red(color))
        assertEquals(0x34, ColorMath.green(color))
        assertEquals(0x56, ColorMath.blue(color))
        assertEquals(color, ColorMath.rgb(0x12, 0x34, 0x56))
    }

    @Test
    fun `transparency in the input does not leak into the parts`() {
        assertEquals(0xFF, ColorMath.red(0x00FF0000))
        assertEquals(0xFFFF0000.toInt(), ColorMath.blend(0x00FF0000, 0x00FF0000, 0.5f))
    }

    @Test
    fun `blending by nothing gives the first colour and by all the second`() {
        assertEquals(hex(red), hex(ColorMath.blend(red, blue, 0f)))
        assertEquals(hex(blue), hex(ColorMath.blend(red, blue, 1f)))
    }

    @Test
    fun `blending half way lands in the middle`() {
        assertEquals("FF7F007F", hex(ColorMath.blend(red, blue, 0.5f)))
        assertEquals("FF7F7F7F", hex(ColorMath.blend(ColorMath.BLACK, ColorMath.WHITE, 0.5f)))
    }

    @Test
    fun `blending too far stays a colour`() {
        assertEquals(hex(ColorMath.WHITE), hex(ColorMath.blend(ColorMath.BLACK, ColorMath.WHITE, 3f)))
        assertEquals(hex(ColorMath.BLACK), hex(ColorMath.blend(ColorMath.BLACK, ColorMath.WHITE, -3f)))
    }

    @Test
    fun `the result of a blend is always opaque and between its ends`() {
        val random = java.util.Random(4)
        repeat(2000) {
            val a = random.nextInt()
            val b = random.nextInt()
            val amount = random.nextFloat()
            val mixed = ColorMath.blend(a, b, amount)
            assertEquals(0xFF, mixed ushr 24)
            for (part in listOf(ColorMath::red, ColorMath::green, ColorMath::blue)) {
                val low = minOf(part(a), part(b))
                val high = maxOf(part(a), part(b))
                assertTrue(part(mixed) in low..high)
            }
        }
    }

    @Test
    fun `black is dark and white is bright`() {
        assertEquals(0f, ColorMath.luminance(ColorMath.BLACK), 0f)
        assertEquals(1f, ColorMath.luminance(ColorMath.WHITE), 0.0001f)
    }

    @Test
    fun `green looks brighter than red and red brighter than blue`() {
        val green = 0xFF00FF00.toInt()
        assertTrue(ColorMath.luminance(green) > ColorMath.luminance(red))
        assertTrue(ColorMath.luminance(red) > ColorMath.luminance(blue))
    }

    @Test
    fun `the plate is the colour itself`() {
        assertEquals(navy, ColorMath.shades(navy).plate)
        assertEquals(yellow, ColorMath.shades(yellow).plate)
    }

    @Test
    fun `the dark shade is darker and the light shade lighter than the colour`() {
        for (color in listOf(red, blue, yellow, navy, 0xFF808080.toInt())) {
            val shades = ColorMath.shades(color)
            assertTrue(ColorMath.luminance(shades.dark) < ColorMath.luminance(color))
            assertTrue(ColorMath.luminance(shades.light) > ColorMath.luminance(color))
        }
    }

    @Test
    fun `a bright plate gets a dark symbol`() {
        val shades = ColorMath.shades(yellow)
        assertTrue(ColorMath.luminance(shades.mark) < 0.4f)
    }

    @Test
    fun `a dark plate gets a light symbol`() {
        val shades = ColorMath.shades(navy)
        assertEquals(shades.light, shades.mark)
        assertTrue(ColorMath.luminance(shades.mark) > 0.8f)
    }

    @Test
    fun `the symbol stands out from the plate for any colour`() {
        val random = java.util.Random(8)
        repeat(3000) {
            val color = random.nextInt() or ColorMath.BLACK
            val shades = ColorMath.shades(color)
            val gap = kotlin.math.abs(ColorMath.luminance(shades.mark) - ColorMath.luminance(shades.plate))
            assertTrue("${hex(color)} gap $gap", gap >= 0.3f)
        }
    }

    @Test
    fun `black and white as icon colours still give a visible symbol`() {
        val onBlack = ColorMath.shades(ColorMath.BLACK)
        assertTrue(ColorMath.luminance(onBlack.mark) > 0.8f)
        val onWhite = ColorMath.shades(ColorMath.WHITE)
        assertTrue(ColorMath.luminance(onWhite.mark) < 0.35f)
    }

    private fun apply(matrix: FloatArray, r: Int, g: Int, b: Int, a: Int): List<Int> = (0 until 4).map { row ->
        val base = row * 5
        (matrix[base] * r + matrix[base + 1] * g + matrix[base + 2] * b + matrix[base + 3] * a + matrix[base + 4])
            .let { Math.round(it) }.coerceIn(0, 255)
    }

    @Test
    fun `the colour matrix has four rows of five`() {
        assertEquals(20, ColorMath.duotone(navy, yellow).size)
    }

    @Test
    fun `the matrix maps black to the dark colour and white to the light one`() {
        val matrix = ColorMath.duotone(navy, yellow)
        assertEquals(listOf(0x10, 0x20, 0x40, 255), apply(matrix, 0, 0, 0, 255))
        assertEquals(listOf(0xFF, 0xFF, 0x00, 255), apply(matrix, 255, 255, 255, 255))
    }

    @Test
    fun `the matrix leaves transparency alone`() {
        val matrix = ColorMath.duotone(navy, yellow)
        assertEquals(0, apply(matrix, 200, 100, 50, 0)[3])
        assertEquals(128, apply(matrix, 200, 100, 50, 128)[3])
    }

    @Test
    fun `a grey in between lands between the two colours`() {
        val matrix = ColorMath.duotone(ColorMath.BLACK, ColorMath.WHITE)
        val mid = apply(matrix, 128, 128, 128, 255)
        assertEquals(listOf(128, 128, 128, 255), mid)
    }

    @Test
    fun `brighter pixels never come out darker`() {
        val matrix = ColorMath.duotone(navy, yellow)
        var last = apply(matrix, 0, 0, 0, 255)
        for (level in 1..255) {
            val now = apply(matrix, level, level, level, 255)
            assertTrue(now[0] >= last[0] && now[1] >= last[1])
            // Blue falls, since the light colour has less blue than the dark one.
            assertTrue(now[2] <= last[2])
            last = now
        }
    }

    @Test
    fun `the icon memory is a sixth of what the app may use`() {
        assertEquals(32 * 1024 * 1024, ColorMath.cacheBytes(192L * 1024 * 1024))
    }

    @Test
    fun `the icon memory never falls under eight megabytes`() {
        assertEquals(8 * 1024 * 1024, ColorMath.cacheBytes(16L * 1024 * 1024))
        assertEquals(8 * 1024 * 1024, ColorMath.cacheBytes(0))
    }

    @Test
    fun `the icon memory never goes over forty-eight megabytes`() {
        assertEquals(48 * 1024 * 1024, ColorMath.cacheBytes(512L * 1024 * 1024))
        assertEquals(48 * 1024 * 1024, ColorMath.cacheBytes(Long.MAX_VALUE))
    }
}
