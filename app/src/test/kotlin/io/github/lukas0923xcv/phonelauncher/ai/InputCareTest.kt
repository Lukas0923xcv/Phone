package io.github.lukas0923xcv.phonelauncher.ai

import io.github.lukas0923xcv.phonelauncher.ai.InputCare.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputCareTest {

    /** An open panel in order: the field has the focus and the keyboard is connected to it. */
    private fun state(
        open: Boolean = true,
        attached: Boolean = true,
        refocusing: Boolean = false,
        fieldFocused: Boolean = true,
        focusOutsidePanel: Boolean = false,
        windowFocused: Boolean = true,
        keyboardOnField: Boolean = true,
    ) = InputCare.State(open, attached, refocusing, fieldFocused, focusOutsidePanel, windowFocused, keyboardOnField)

    @Test
    fun `a field in order is left alone`() {
        assertEquals(Step.NOTHING, InputCare.step(state()))
    }

    @Test
    fun `a field without the focus takes it`() {
        assertEquals(Step.TAKE_FOCUS, InputCare.step(state(fieldFocused = false)))
    }

    @Test
    fun `a field without the focus takes it also while the keyboard is still connected, which is the case from the phone`() {
        // Letters arrived, the delete key did not.
        assertEquals(Step.TAKE_FOCUS, InputCare.step(state(fieldFocused = false, keyboardOnField = true)))
    }

    @Test
    fun `the focus of something outside the panel is not taken away`() {
        assertEquals(Step.NOTHING, InputCare.step(state(fieldFocused = false, focusOutsidePanel = true)))
    }

    @Test
    fun `a focused field the keyboard is not connected to takes the focus anew`() {
        assertEquals(Step.TAKE_FOCUS_ANEW, InputCare.step(state(keyboardOnField = false)))
    }

    @Test
    fun `without the window in front the keyboard cannot connect, so nothing is tried`() {
        assertEquals(Step.NOTHING, InputCare.step(state(keyboardOnField = false, windowFocused = false)))
    }

    @Test
    fun `a closed panel does nothing, whatever else is the case`() {
        assertEquals(Step.NOTHING, InputCare.step(state(open = false, fieldFocused = false)))
        assertEquals(Step.NOTHING, InputCare.step(state(open = false, keyboardOnField = false)))
    }

    @Test
    fun `a panel that is not on screen does nothing`() {
        assertEquals(Step.NOTHING, InputCare.step(state(attached = false, fieldFocused = false)))
        assertEquals(Step.NOTHING, InputCare.step(state(attached = false, keyboardOnField = false)))
    }

    @Test
    fun `taking the focus anew does not start itself again`() {
        // Giving the focus up in the middle of it reports a field without focus.
        assertEquals(Step.NOTHING, InputCare.step(state(refocusing = true, fieldFocused = false)))
        assertEquals(Step.NOTHING, InputCare.step(state(refocusing = true, keyboardOnField = false)))
    }

    @Test
    fun `after the step the field is in order and the next look does nothing`() {
        val afterFocus = state(fieldFocused = true, keyboardOnField = true)
        assertEquals(Step.TAKE_FOCUS, InputCare.step(state(fieldFocused = false)))
        assertEquals(Step.NOTHING, InputCare.step(afterFocus))
    }

    private fun allStates(): List<InputCare.State> = (0 until 128).map { bits ->
        fun bit(n: Int) = bits shr n and 1 == 1
        InputCare.State(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6))
    }

    @Test
    fun `in every case, a closed or hidden panel and a running refocus do nothing`() {
        for (s in allStates()) {
            if (!s.open || !s.attached || s.refocusing) assertEquals(Step.NOTHING, InputCare.step(s))
        }
    }

    @Test
    fun `in every case, the focus is only taken when the field lacks it and nobody outside holds it`() {
        for (s in allStates()) {
            if (InputCare.step(s) == Step.TAKE_FOCUS) {
                assertFalse(s.fieldFocused)
                assertFalse(s.focusOutsidePanel)
            }
        }
    }

    @Test
    fun `in every case, the focus is only taken anew when the field has it, the window is in front and the keyboard is elsewhere`() {
        for (s in allStates()) {
            if (InputCare.step(s) == Step.TAKE_FOCUS_ANEW) {
                assertTrue(s.fieldFocused && s.windowFocused && !s.keyboardOnField)
            }
        }
    }

    @Test
    fun `in every case, an open panel on screen never leaves its field without focus unless someone outside holds it`() {
        for (s in allStates()) {
            if (s.open && s.attached && !s.refocusing && !s.fieldFocused && !s.focusOutsidePanel) {
                assertEquals(Step.TAKE_FOCUS, InputCare.step(s))
            }
        }
    }

    @Test
    fun `in every case, a broken connection to the keyboard is mended when it can be`() {
        for (s in allStates()) {
            if (s.open && s.attached && !s.refocusing && s.fieldFocused && s.windowFocused && !s.keyboardOnField) {
                assertEquals(Step.TAKE_FOCUS_ANEW, InputCare.step(s))
            }
        }
    }

    // A key press that found no focused view

    @Test
    fun `a stray key goes to the field of the open panel`() {
        assertTrue(InputCare.takesStrayKey(open = true, fieldFocused = false, systemKey = false, focusOutsidePanel = false))
    }

    @Test
    fun `a key the field already gets is not handed to it twice`() {
        assertFalse(InputCare.takesStrayKey(open = true, fieldFocused = true, systemKey = false, focusOutsidePanel = false))
    }

    @Test
    fun `the back and home keys are never taken`() {
        assertFalse(InputCare.takesStrayKey(open = true, fieldFocused = false, systemKey = true, focusOutsidePanel = false))
    }

    @Test
    fun `a closed panel takes no key`() {
        assertFalse(InputCare.takesStrayKey(open = false, fieldFocused = false, systemKey = false, focusOutsidePanel = false))
    }

    @Test
    fun `a key meant for a view outside the panel is not taken`() {
        assertFalse(InputCare.takesStrayKey(open = true, fieldFocused = false, systemKey = false, focusOutsidePanel = true))
    }

    @Test
    fun `a stray key is taken in exactly one of the sixteen cases`() {
        var taken = 0
        for (bits in 0 until 16) {
            if (InputCare.takesStrayKey(bits and 1 == 1, bits and 2 == 2, bits and 4 == 4, bits and 8 == 8)) taken++
        }
        assertEquals(1, taken)
    }
}
