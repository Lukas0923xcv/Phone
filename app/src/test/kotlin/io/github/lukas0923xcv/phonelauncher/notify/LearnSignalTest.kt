package io.github.lukas0923xcv.phonelauncher.notify

import io.github.lukas0923xcv.phonelauncher.notify.LearnSignal.Lesson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LearnSignalTest {

    private val click = LearnSignal.REASON_CLICK
    private val swipe = LearnSignal.REASON_CANCEL
    private val withGroup = LearnSignal.REASON_GROUP_SUMMARY_CANCELED

    @Test
    fun `the reasons are Android's own numbers`() {
        // NotificationListenerService.REASON_CLICK and so on. They are part of Android's public API.
        assertEquals(1, LearnSignal.REASON_CLICK)
        assertEquals(2, LearnSignal.REASON_CANCEL)
        assertEquals(3, LearnSignal.REASON_CANCEL_ALL)
        assertEquals(8, LearnSignal.REASON_APP_CANCEL)
        assertEquals(10, LearnSignal.REASON_LISTENER_CANCEL)
        assertEquals(12, LearnSignal.REASON_GROUP_SUMMARY_CANCELED)
    }

    @Test
    fun `a notification swiped away is unwanted`() {
        assertEquals(Lesson.UNWANTED, LearnSignal().lessonFor(swipe, false, null, 0))
        assertEquals(Lesson.UNWANTED, LearnSignal().lessonFor(swipe, false, "g", 0))
    }

    @Test
    fun `a notification that was opened is wanted`() {
        assertEquals(Lesson.WANTED, LearnSignal().lessonFor(click, false, null, 0))
    }

    @Test
    fun `clearing all at once teaches nothing`() {
        assertNull(LearnSignal().lessonFor(LearnSignal.REASON_CANCEL_ALL, false, null, 0))
    }

    @Test
    fun `an app taking its own notification back teaches nothing`() {
        assertNull(LearnSignal().lessonFor(LearnSignal.REASON_APP_CANCEL, false, null, 0))
    }

    @Test
    fun `a chat message its app takes back was read and is wanted`() {
        val taken = LearnSignal.REASON_APP_CANCEL
        assertEquals(Lesson.WANTED, LearnSignal().lessonFor(taken, false, null, 0, personal = true))
        assertEquals(Lesson.WANTED, LearnSignal().lessonFor(taken, false, "g", 0, personal = true))
    }

    @Test
    fun `the summary of a chat bundle taken back teaches nothing`() {
        assertNull(LearnSignal().lessonFor(LearnSignal.REASON_APP_CANCEL, true, "g", 0, personal = true))
    }

    @Test
    fun `a chat message swiped away is still reported as swiped`() {
        // Whether the filter learns from it is decided by NotificationJudge.teaches.
        assertEquals(Lesson.UNWANTED, LearnSignal().lessonFor(swipe, false, null, 0, personal = true))
    }

    @Test
    fun `a chat message cleared with all the others teaches nothing`() {
        assertNull(LearnSignal().lessonFor(LearnSignal.REASON_CANCEL_ALL, false, null, 0, personal = true))
        assertNull(LearnSignal().lessonFor(LearnSignal.REASON_LISTENER_CANCEL, false, null, 0, personal = true))
    }

    @Test
    fun `what the cleanup removed itself teaches nothing`() {
        assertNull(LearnSignal().lessonFor(LearnSignal.REASON_LISTENER_CANCEL, false, null, 0))
    }

    @Test
    fun `no other reason teaches anything`() {
        val signal = LearnSignal()
        for (reason in listOf(0, 4, 5, 6, 7, 9, 11, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 99, -1)) {
            assertNull("reason $reason", signal.lessonFor(reason, false, "g", 0))
        }
    }

    @Test
    fun `the summary of a bundle teaches nothing by itself`() {
        val signal = LearnSignal()
        assertNull(signal.lessonFor(swipe, true, "g", 0))
        assertNull(signal.lessonFor(click, true, "g", 0))
        assertNull(signal.lessonFor(withGroup, true, "g", 0))
    }

    @Test
    fun `the members of a bundle that was swiped away are unwanted`() {
        val signal = LearnSignal()
        signal.lessonFor(swipe, true, "g", 1000)
        assertEquals(Lesson.UNWANTED, signal.lessonFor(withGroup, false, "g", 1010))
        assertEquals(Lesson.UNWANTED, signal.lessonFor(withGroup, false, "g", 1020))
        assertEquals(Lesson.UNWANTED, signal.lessonFor(withGroup, false, "g", 1030))
    }

    @Test
    fun `members that go with their bundle for another reason teach nothing`() {
        // An app that takes back its summary takes the members with it. Nobody swiped anything.
        val signal = LearnSignal()
        signal.lessonFor(LearnSignal.REASON_APP_CANCEL, true, "g", 1000)
        assertNull(signal.lessonFor(withGroup, false, "g", 1010))
    }

    @Test
    fun `members of another bundle are not counted`() {
        val signal = LearnSignal()
        signal.lessonFor(swipe, true, "g1", 1000)
        assertNull(signal.lessonFor(withGroup, false, "g2", 1010))
    }

    @Test
    fun `a member without a bundle key is not counted`() {
        val signal = LearnSignal()
        signal.lessonFor(swipe, true, "g", 1000)
        assertNull(signal.lessonFor(withGroup, false, null, 1010))
    }

    @Test
    fun `a swiped summary without a key does not count for anything else`() {
        val signal = LearnSignal()
        assertNull(signal.lessonFor(swipe, true, null, 1000))
        assertNull(signal.lessonFor(withGroup, false, "g", 1010))
    }

    @Test
    fun `a swipe of a bundle only counts for the moments after it`() {
        val signal = LearnSignal(windowMs = 3000)
        signal.lessonFor(swipe, true, "g", 1000)
        assertEquals(Lesson.UNWANTED, signal.lessonFor(withGroup, false, "g", 4000))
        assertNull(signal.lessonFor(withGroup, false, "g", 4001))
    }

    @Test
    fun `a later swipe of the same bundle counts again`() {
        val signal = LearnSignal(windowMs = 3000)
        signal.lessonFor(swipe, true, "g", 1000)
        assertNull(signal.lessonFor(withGroup, false, "g", 10_000))
        signal.lessonFor(swipe, true, "g", 20_000)
        assertEquals(Lesson.UNWANTED, signal.lessonFor(withGroup, false, "g", 20_500))
    }

    @Test
    fun `two bundles swiped one after the other both count`() {
        val signal = LearnSignal()
        signal.lessonFor(swipe, true, "g1", 1000)
        signal.lessonFor(swipe, true, "g2", 1100)
        assertEquals(Lesson.UNWANTED, signal.lessonFor(withGroup, false, "g1", 1200))
        assertEquals(Lesson.UNWANTED, signal.lessonFor(withGroup, false, "g2", 1300))
    }

    @Test
    fun `a member swiped by itself inside a bundle is unwanted`() {
        assertEquals(Lesson.UNWANTED, LearnSignal().lessonFor(swipe, false, "g", 0))
    }

    @Test
    fun `a member opened from inside a bundle is wanted`() {
        assertEquals(Lesson.WANTED, LearnSignal().lessonFor(click, false, "g", 0))
    }

    @Test
    fun `many swipes over a long time do not pile up`() {
        val signal = LearnSignal(windowMs = 10)
        for (i in 0 until 10_000) signal.lessonFor(swipe, true, "g$i", i * 100L)
        // Only the last one is still inside its moment.
        assertNull(signal.lessonFor(withGroup, false, "g0", 1_000_000))
        assertNull(signal.lessonFor(withGroup, false, "g9999", 1_000_000))
    }
}
