package io.github.lukas0923xcv.phonelauncher.home

import io.github.lukas0923xcv.phonelauncher.home.GestureMath.Swipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class GestureMathTest {

    private val slop = 21
    private val trigger = 105

    // Up and down

    @Test
    fun `a straight move up or down is a vertical swipe`() {
        assertTrue(GestureMath.isVerticalSwipe(0f, -60f, slop))
        assertTrue(GestureMath.isVerticalSwipe(0f, 60f, slop))
    }

    @Test
    fun `a finger that stays on its spot is no swipe`() {
        assertFalse(GestureMath.isVerticalSwipe(0f, 0f, slop))
        assertFalse(GestureMath.isVerticalSwipe(3f, -8f, slop))
    }

    @Test
    fun `a move of exactly the slop is still a wobble`() {
        assertFalse(GestureMath.isVerticalSwipe(0f, slop.toFloat(), slop))
        assertTrue(GestureMath.isVerticalSwipe(0f, slop + 1f, slop))
    }

    @Test
    fun `a slightly slanted move up still counts`() {
        assertTrue(GestureMath.isVerticalSwipe(30f, -60f, slop))
        assertTrue(GestureMath.isVerticalSwipe(-30f, -60f, slop))
    }

    @Test
    fun `a diagonal move is no vertical swipe`() {
        assertFalse(GestureMath.isVerticalSwipe(60f, -60f, slop))
        assertFalse(GestureMath.isVerticalSwipe(-50f, 60f, slop))
    }

    @Test
    fun `a move to the side is no vertical swipe however long it is`() {
        assertFalse(GestureMath.isVerticalSwipe(500f, 30f, slop))
        assertFalse(GestureMath.isVerticalSwipe(-500f, -30f, slop))
    }

    // To the side

    @Test
    fun `a move to the side turns the page`() {
        assertTrue(GestureMath.isPageTurn(60f, 0f, slop))
        assertTrue(GestureMath.isPageTurn(-60f, 10f, slop))
    }

    @Test
    fun `a wobble turns no page`() {
        assertFalse(GestureMath.isPageTurn(slop.toFloat(), 0f, slop))
        assertFalse(GestureMath.isPageTurn(5f, 5f, slop))
    }

    @Test
    fun `a move up or down turns no page`() {
        assertFalse(GestureMath.isPageTurn(10f, -200f, slop))
        assertFalse(GestureMath.isPageTurn(40f, 41f, slop))
    }

    @Test
    fun `an exact diagonal is neither a page turn nor a swipe`() {
        assertFalse(GestureMath.isPageTurn(80f, 80f, slop))
        assertFalse(GestureMath.isVerticalSwipe(80f, 80f, slop))
    }

    @Test
    fun `no move is a page turn and a vertical swipe at once`() {
        val random = Random(4)
        repeat(20000) {
            val dx = (random.nextFloat() - 0.5f) * 600
            val dy = (random.nextFloat() - 0.5f) * 600
            val both = GestureMath.isPageTurn(dx, dy, slop) && GestureMath.isVerticalSwipe(dx, dy, slop)
            assertFalse("dx=$dx dy=$dy", both)
        }
    }

    @Test
    fun `a move that is neither stays undecided only in the narrow band next to the diagonal`() {
        val random = Random(5)
        repeat(20000) {
            val dx = (random.nextFloat() - 0.5f) * 600
            val dy = (random.nextFloat() - 0.5f) * 600
            if (abs(dx) <= slop * 2 && abs(dy) <= slop * 2) return@repeat
            val decided = GestureMath.isPageTurn(dx, dy, slop) || GestureMath.isVerticalSwipe(dx, dy, slop)
            val nearDiagonal = abs(dy) >= abs(dx) && abs(dy) <= abs(dx) * 1.5f
            // Outside of that band every clear move means something.
            if (!nearDiagonal && abs(dx) > slop && abs(dy) > slop) assertTrue("dx=$dx dy=$dy", decided)
            if (nearDiagonal) assertFalse("dx=$dx dy=$dy", decided)
        }
    }

    @Test
    fun `mirrored moves mean the same`() {
        val random = Random(6)
        repeat(2000) {
            val dx = (random.nextFloat() - 0.5f) * 400
            val dy = (random.nextFloat() - 0.5f) * 400
            assertEquals(GestureMath.isVerticalSwipe(dx, dy, slop), GestureMath.isVerticalSwipe(-dx, dy, slop))
            assertEquals(GestureMath.isVerticalSwipe(dx, dy, slop), GestureMath.isVerticalSwipe(dx, -dy, slop))
            assertEquals(GestureMath.isPageTurn(dx, dy, slop), GestureMath.isPageTurn(-dx, dy, slop))
            assertEquals(GestureMath.isPageTurn(dx, dy, slop), GestureMath.isPageTurn(dx, -dy, slop))
        }
    }

    // How far

    @Test
    fun `a swipe up opens the app list once it is long enough`() {
        assertEquals(Swipe.NONE, GestureMath.swipeAt(-50f, trigger))
        assertEquals(Swipe.NONE, GestureMath.swipeAt(-trigger.toFloat(), trigger))
        assertEquals(Swipe.UP, GestureMath.swipeAt(-trigger - 1f, trigger))
    }

    @Test
    fun `a swipe down opens the notifications once it is long enough`() {
        assertEquals(Swipe.NONE, GestureMath.swipeAt(50f, trigger))
        assertEquals(Swipe.NONE, GestureMath.swipeAt(trigger.toFloat(), trigger))
        assertEquals(Swipe.DOWN, GestureMath.swipeAt(trigger + 1f, trigger))
    }

    @Test
    fun `a finger that has not moved sets off nothing`() {
        assertEquals(Swipe.NONE, GestureMath.swipeAt(0f, trigger))
    }

    @Test
    fun `up is towards the top of the screen, where the numbers get smaller`() {
        assertEquals(Swipe.UP, GestureMath.swipeAt(-1000f, trigger))
        assertEquals(Swipe.DOWN, GestureMath.swipeAt(1000f, trigger))
    }

    @Test
    fun `a swipe long enough to open something is long enough to count as a swipe`() {
        // The trigger of 40 dp lies well beyond the slop of 8 dp on every screen.
        for (density in listOf(1f, 1.5f, 2f, 2.625f, 3f, 3.5f, 4f)) {
            val slopPx = (8 * density).toInt()
            val triggerPx = (40 * density).toInt()
            assertTrue(GestureMath.isVerticalSwipe(0f, -(triggerPx + 1f), slopPx))
            assertEquals(Swipe.UP, GestureMath.swipeAt(-(triggerPx + 1f), triggerPx))
        }
    }
}
