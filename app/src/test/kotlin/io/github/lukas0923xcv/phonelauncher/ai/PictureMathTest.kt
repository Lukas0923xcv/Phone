package io.github.lukas0923xcv.phonelauncher.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** The size a picture from the user is sent to Claude at. */
class PictureMathTest {

    private fun pixels(size: Pair<Int, Int>) = size.first.toLong() * size.second

    @Test
    fun `a small picture keeps its size`() {
        assertEquals(800 to 600, PictureMath.fit(800, 600))
        assertEquals(1 to 1, PictureMath.fit(1, 1))
    }

    @Test
    fun `a picture is never scaled up`() {
        assertEquals(640 to 480, PictureMath.fit(640, 480))
        assertEquals(100 to 1500, PictureMath.fit(100, 1500))
        assertEquals(1500 to 100, PictureMath.fit(1500, 100))
    }

    @Test
    fun `a phone photo fits both limits and keeps its shape`() {
        val (width, height) = PictureMath.fit(4000, 3000)
        assertTrue(width <= PictureMath.MAX_EDGE && height <= PictureMath.MAX_EDGE)
        assertTrue(width.toLong() * height <= PictureMath.MAX_PIXELS)
        assertEquals(4.0 / 3.0, width.toDouble() / height, 0.01)
        // As large as the limits allow: one pixel more on each side would break one of them.
        assertTrue((width + 1).toLong() * (height + 1) > PictureMath.MAX_PIXELS)
    }

    @Test
    fun `a long panorama is held by its longest edge`() {
        val (width, height) = PictureMath.fit(12000, 1000)
        assertEquals(PictureMath.MAX_EDGE, width)
        assertEquals(130, height)
    }

    @Test
    fun `a tall screenshot is held by its longest edge too`() {
        val (width, height) = PictureMath.fit(1080, 2400)
        assertTrue(height <= PictureMath.MAX_EDGE)
        assertTrue(width.toLong() * height <= PictureMath.MAX_PIXELS)
        assertEquals(1080.0 / 2400.0, width.toDouble() / height, 0.01)
    }

    @Test
    fun `a large square is held by its number of pixels`() {
        val (width, height) = PictureMath.fit(3000, 3000)
        assertEquals(width, height)
        assertTrue(width.toLong() * height <= PictureMath.MAX_PIXELS)
        assertTrue(width >= 1070)
    }

    @Test
    fun `a picture exactly at the limits stays as it is`() {
        assertEquals(1568 to 700, PictureMath.fit(1568, 700))
    }

    @Test
    fun `sizes Android cannot report give a picture of at least one pixel`() {
        assertEquals(1 to 1, PictureMath.fit(0, 0))
        assertEquals(1 to 5, PictureMath.fit(-3, 5))
        assertEquals(7 to 1, PictureMath.fit(7, -1))
    }

    @Test
    fun `a line of one pixel stays at least one pixel wide`() {
        val (width, height) = PictureMath.fit(50000, 1)
        assertEquals(PictureMath.MAX_EDGE, width)
        assertEquals(1, height)
    }

    @Test
    fun `random sizes always fit, never grow, and keep their shape`() {
        val random = Random(1568)
        repeat(20_000) {
            val w = 1 + random.nextInt(20_000)
            val h = 1 + random.nextInt(20_000)
            val fit = PictureMath.fit(w, h)
            val (fw, fh) = fit
            assertTrue("$w x $h -> $fit", fw in 1..w && fh in 1..h)
            assertTrue("$w x $h -> $fit", fw <= PictureMath.MAX_EDGE && fh <= PictureMath.MAX_EDGE)
            assertTrue("$w x $h -> $fit", pixels(fit) <= PictureMath.MAX_PIXELS || (fw == 1 || fh == 1))
            if (fw > 20 && fh > 20) assertEquals("$w x $h -> $fit", w.toDouble() / h, fw.toDouble() / fh, 0.05 * w / h + 0.05)
            if (w <= PictureMath.MAX_EDGE && h <= PictureMath.MAX_EDGE && w.toLong() * h <= PictureMath.MAX_PIXELS) {
                assertEquals(w to h, fit)
            }
        }
    }

    @Test
    fun `the largest size of every shape comes close to a limit`() {
        val random = Random(4)
        repeat(2_000) {
            val w = 1600 + random.nextInt(10_000)
            val h = 1600 + random.nextInt(10_000)
            val (fw, fh) = PictureMath.fit(w, h)
            val nearEdge = abs(maxOf(fw, fh) - PictureMath.MAX_EDGE) <= 1
            val nearPixels = fw.toLong() * fh >= PictureMath.MAX_PIXELS * 0.99
            assertTrue("$w x $h -> $fw x $fh", nearEdge || nearPixels)
        }
    }

    @Test
    fun `a JPEG may go to the API up to the limit and not beyond`() {
        assertTrue(PictureMath.small(1))
        assertTrue(PictureMath.small(PictureMath.MAX_BYTES))
        assertFalse(PictureMath.small(PictureMath.MAX_BYTES + 1))
        assertFalse(PictureMath.small(0))
        // Base64 makes four bytes of three. The API takes at most 5 MB per picture.
        assertTrue((PictureMath.MAX_BYTES + 2) / 3 * 4 <= 5 * 1024 * 1024)
    }

    @Test
    fun `the qualities get lower and stay usable`() {
        assertEquals(PictureMath.QUALITIES.sortedDescending(), PictureMath.QUALITIES)
        assertTrue(PictureMath.QUALITIES.all { it in 30..95 })
        assertEquals(PictureMath.QUALITIES.size, PictureMath.QUALITIES.toSet().size)
    }
}
