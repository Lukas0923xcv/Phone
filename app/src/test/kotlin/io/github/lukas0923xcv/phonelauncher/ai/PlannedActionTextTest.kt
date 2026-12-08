package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.notify.FocusTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The times in the preview of what Claude wants to do, and in what Claude is told about the phone. */
class PlannedActionTextTest {

    private val before: Locale = Locale.getDefault()

    @After
    fun restoreLanguage() {
        Locale.setDefault(before)
    }

    // Timer

    @Test
    fun `a timer under a minute shows zero minutes`() {
        assertEquals("0:01", PlannedAction.clock(1))
        assertEquals("0:45", PlannedAction.clock(45))
        assertEquals("0:59", PlannedAction.clock(59))
    }

    @Test
    fun `a timer of minutes shows minutes and seconds`() {
        assertEquals("1:00", PlannedAction.clock(60))
        assertEquals("1:30", PlannedAction.clock(90))
        assertEquals("10:05", PlannedAction.clock(605))
        assertEquals("59:59", PlannedAction.clock(3599))
    }

    @Test
    fun `a timer of an hour or more shows hours too`() {
        assertEquals("1:00:00", PlannedAction.clock(3600))
        assertEquals("1:01:01", PlannedAction.clock(3661))
        assertEquals("2:30:00", PlannedAction.clock(9000))
        assertEquals("24:00:00", PlannedAction.clock(86_400))
    }

    @Test
    fun `a timer of no length or less shows zero`() {
        assertEquals("0:00", PlannedAction.clock(0))
        assertEquals("0:00", PlannedAction.clock(-5))
    }

    @Test
    fun `the parts of a timer add up to its seconds`() {
        for (seconds in 0..90_000 step 7) {
            val parts = PlannedAction.clock(seconds).split(':').map { it.toInt() }
            val total = parts.fold(0) { sum, part -> sum * 60 + part }
            assertEquals(seconds, total)
            assertTrue(parts.drop(1).all { it in 0..59 })
        }
    }

    @Test
    fun `a timer is written in plain digits in every language`() {
        for (tag in listOf("ar-EG", "fa-IR", "hi-IN", "bn-BD", "de-CH")) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            assertEquals(tag, "1:01:01", PlannedAction.clock(3661))
        }
    }

    // Alarm

    @Test
    fun `an alarm time has two digits for the hour and two for the minute`() {
        assertEquals("07:05", PlannedAction.timeOfDay(7, 5))
        assertEquals("00:00", PlannedAction.timeOfDay(0, 0))
        assertEquals("23:59", PlannedAction.timeOfDay(23, 59))
        assertEquals("12:30", PlannedAction.timeOfDay(12, 30))
    }

    @Test
    fun `an alarm time is written in plain digits in every language`() {
        for (tag in listOf("ar-EG", "fa-IR", "hi-IN", "bn-BD")) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            assertEquals(tag, "07:05", PlannedAction.timeOfDay(7, 5))
        }
    }

    // Focus times, as the preview and Claude read them

    @Test
    fun `a focus time reads as start and end`() {
        assertEquals("08:00-12:00", FocusTime(1, "School", 480, 720, setOf(1), setOf("a")).describeTime())
        assertEquals("22:30-06:15", FocusTime(1, "Night", 22 * 60 + 30, 6 * 60 + 15, setOf(1), setOf("a")).describeTime())
        assertEquals("00:00-23:59", FocusTime(1, "Day", 0, 1439, setOf(1), setOf("a")).describeTime())
    }

    @Test
    fun `a focus time is written in plain digits in every language, because Claude reads it too`() {
        for (tag in listOf("ar-EG", "fa-IR", "hi-IN", "bn-BD")) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            assertEquals(tag, "08:00-12:00", FocusTime(1, "School", 480, 720, setOf(1), setOf("a")).describeTime())
        }
    }

    @Test
    fun `what a focus time reads as can be read back as times`() {
        for (start in 0 until FocusTime.MINUTES_PER_DAY step 37) {
            for (end in 0 until FocusTime.MINUTES_PER_DAY step 53) {
                val (a, b) = FocusTime(1, "f", start, end, setOf(1), setOf("a")).describeTime().split('-')
                assertEquals(start, FocusTime.parseTime(a))
                assertEquals(end, FocusTime.parseTime(b))
            }
        }
    }

    // A change of settings that changes nothing

    @Test
    fun `a change of settings with nothing in it is empty`() {
        assertTrue(PlannedAction.ChangeSettings().isEmpty)
    }

    @Test
    fun `a change of settings with any one value is not empty`() {
        assertFalse(PlannedAction.ChangeSettings(columns = 5).isEmpty)
        assertFalse(PlannedAction.ChangeSettings(rows = 5).isEmpty)
        assertFalse(PlannedAction.ChangeSettings(dockSlots = 5).isEmpty)
        assertFalse(PlannedAction.ChangeSettings(iconSize = 50).isEmpty)
        assertFalse(PlannedAction.ChangeSettings(showLabels = false).isEmpty)
        assertFalse(PlannedAction.ChangeSettings(iconPack = "").isEmpty)
        assertFalse(PlannedAction.ChangeSettings(iconTint = "").isEmpty)
        assertFalse(PlannedAction.ChangeSettings(swipeDown = true).isEmpty)
        assertFalse(PlannedAction.ChangeSettings(keyboard = false).isEmpty)
    }

    @Test
    fun `the name of an icon pack alone changes nothing`() {
        assertTrue(PlannedAction.ChangeSettings(iconPackLabel = "Some pack").isEmpty)
    }

    @Test
    fun `only opening an app or a settings page happens without Apply`() {
        assertTrue(PlannedAction.OpenSettings("wifi", "android.settings.WIFI_SETTINGS").instant)
        assertFalse(PlannedAction.Timer(60, null).instant)
        assertFalse(PlannedAction.Alarm(7, 0, null, emptyList()).instant)
        assertFalse(PlannedAction.ChangeSettings(columns = 5).instant)
        assertFalse(PlannedAction.SetAutoSort(true).instant)
        assertFalse(PlannedAction.UndoLast.instant)
        assertFalse(PlannedAction.RequestPhotoAccess.instant)
    }
}
