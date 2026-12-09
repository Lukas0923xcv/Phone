package io.github.lukas0923xcv.phonelauncher.ai

/**
 * Decides what the Claude panel does to keep its input field usable, free of Android classes.
 *
 * On a phone the field once took letters but no delete key after a request was sent: the field
 * had the letters' connection to the keyboard without the focus, or the focus without the
 * keyboard. These rules name each case.
 */
internal object InputCare {

    enum class Step {
        NOTHING,

        /** The field has no focus and nothing else asked for it: take it. */
        TAKE_FOCUS,

        /** The field has the focus but the keyboard is attached to nothing: give the focus up and take it anew, as a tap does. */
        TAKE_FOCUS_ANEW,
    }

    class State(
        val open: Boolean,
        val attached: Boolean,
        /** The panel is in the middle of [Step.TAKE_FOCUS_ANEW], which itself moves the focus. */
        val refocusing: Boolean,
        val fieldFocused: Boolean,
        /** A view that is no part of the panel holds the focus. */
        val focusOutsidePanel: Boolean,
        val windowFocused: Boolean,
        /** The keyboard is connected to the field. */
        val keyboardOnField: Boolean,
    )

    fun step(state: State): Step = when {
        !state.open || !state.attached || state.refocusing -> Step.NOTHING
        // Something outside the panel that took the focus on purpose keeps it.
        !state.fieldFocused -> if (state.focusOutsidePanel) Step.NOTHING else Step.TAKE_FOCUS
        state.windowFocused && !state.keyboardOnField -> Step.TAKE_FOCUS_ANEW
        else -> Step.NOTHING
    }

    /** Whether a key press that found no focused view belongs to the input field. */
    fun takesStrayKey(open: Boolean, fieldFocused: Boolean, systemKey: Boolean, focusOutsidePanel: Boolean): Boolean =
        open && !fieldFocused && !systemKey && !focusOutsidePanel
}
