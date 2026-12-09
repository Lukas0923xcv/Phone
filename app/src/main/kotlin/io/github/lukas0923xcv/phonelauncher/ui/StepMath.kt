package io.github.lukas0923xcv.phonelauncher.ui

/** The arithmetic of a row with a number that goes up and down in steps. */
internal object StepMath {

    /** The value a row starts with: the given one, brought inside the limits. */
    fun start(initial: Int, min: Int, max: Int): Int = if (max < min) min else initial.coerceIn(min, max)

    /** One step down, never below [min]. */
    fun down(value: Int, step: Int, min: Int): Int = (value - step.coerceAtLeast(1)).coerceAtLeast(min)

    /** One step up, never above [max]. */
    fun up(value: Int, step: Int, max: Int): Int = (value + step.coerceAtLeast(1)).coerceAtMost(max)
}
