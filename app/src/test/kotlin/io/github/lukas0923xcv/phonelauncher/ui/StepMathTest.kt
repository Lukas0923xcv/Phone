package io.github.lukas0923xcv.phonelauncher.ui

import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.settings.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The plus and minus rows in the settings: columns, rows, dock, icon size, and the size of a widget. */
class StepMathTest {

    @Test
    fun `a row starts with the value it is given`() {
        assertEquals(4, StepMath.start(4, 3, 6))
        assertEquals(3, StepMath.start(3, 3, 6))
        assertEquals(6, StepMath.start(6, 3, 6))
    }

    @Test
    fun `a value outside the limits starts at the nearest limit`() {
        assertEquals(3, StepMath.start(-7, 3, 6))
        assertEquals(6, StepMath.start(99, 3, 6))
    }

    @Test
    fun `limits the wrong way round do not stop the settings from opening`() {
        assertEquals(5, StepMath.start(4, 5, 2))
    }

    @Test
    fun `plus and minus move by one step`() {
        assertEquals(5, StepMath.up(4, 1, 6))
        assertEquals(3, StepMath.down(4, 1, 3))
        assertEquals(52, StepMath.up(48, 4, 72))
        assertEquals(44, StepMath.down(48, 4, 40))
    }

    @Test
    fun `plus stops at the upper limit and minus at the lower one`() {
        assertEquals(6, StepMath.up(6, 1, 6))
        assertEquals(3, StepMath.down(3, 1, 3))
        assertEquals(72, StepMath.up(70, 4, 72))
        assertEquals(40, StepMath.down(42, 4, 40))
    }

    @Test
    fun `a step of nothing or less still moves by one`() {
        assertEquals(5, StepMath.up(4, 0, 6))
        assertEquals(3, StepMath.down(4, -3, 1))
    }

    @Test
    fun `every value between the limits can be reached and left again`() {
        for (step in 1..5) {
            var value = StepMath.start(0, 0, 23)
            val seen = ArrayList<Int>()
            while (value < 23) {
                seen += value
                val next = StepMath.up(value, step, 23)
                assertTrue(next > value)
                value = next
            }
            assertEquals(23, value)
            while (value > 0) {
                val next = StepMath.down(value, step, 0)
                assertTrue(next < value)
                value = next
            }
            assertEquals(0, value)
            assertEquals(seen.size, seen.toSet().size)
        }
    }

    @Test
    fun `the icon size reaches both of its limits in whole steps`() {
        val source = File(
            File(System.getProperty("phone.app.dir") ?: ".").canonicalFile,
            "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/settings/SettingsActivity.kt",
        ).readText()
        val step = Regex("""ICON_SIZE_STEP = (\d+)""").find(source)!!.groupValues[1].toInt()
        assertEquals("the steps do not land on the largest icon size", 0, (Prefs.MAX_ICON_SIZE - Prefs.MIN_ICON_SIZE) % step)
        var size = Prefs.MIN_ICON_SIZE
        var taps = 0
        while (size < Prefs.MAX_ICON_SIZE) {
            size = StepMath.up(size, step, Prefs.MAX_ICON_SIZE)
            taps++
        }
        assertEquals((Prefs.MAX_ICON_SIZE - Prefs.MIN_ICON_SIZE) / step, taps)
    }

    @Test
    fun `the limits of the grid are the right way round`() {
        assertTrue(HomeLayout.MIN_COLUMNS in 1..HomeLayout.MAX_COLUMNS)
        assertTrue(HomeLayout.MIN_ROWS in 1..HomeLayout.MAX_ROWS)
        assertTrue(HomeLayout.MIN_DOCK in 1..HomeLayout.MAX_DOCK)
        assertTrue(Prefs.MIN_ICON_SIZE in 1..Prefs.MAX_ICON_SIZE)
        assertTrue(HomeLayout.DEFAULT_COLUMNS in HomeLayout.MIN_COLUMNS..HomeLayout.MAX_COLUMNS)
        assertTrue(HomeLayout.DEFAULT_ROWS in HomeLayout.MIN_ROWS..HomeLayout.MAX_ROWS)
        assertTrue(HomeLayout.DEFAULT_DOCK in HomeLayout.MIN_DOCK..HomeLayout.MAX_DOCK)
    }

    @Test
    fun `the row asks these rules`() {
        val row = File(
            File(System.getProperty("phone.app.dir") ?: ".").canonicalFile,
            "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/ui/Stepper.kt",
        ).readText()
        assertTrue(row.contains("StepMath.start(initial, min, max)"))
        assertTrue(row.contains("StepMath.down(value, step, min)"))
        assertTrue(row.contains("StepMath.up(value, step, max)"))
    }
}
