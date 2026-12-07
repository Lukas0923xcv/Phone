package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground

/** The target at the top of the screen that appears while something is dragged: drop here to remove it. */
class DropBar(context: Context) : TextView(context) {

    /** True while the dragged item hovers over the bar. */
    var active = false
        set(value) {
            if (field == value) return
            field = value
            applyColors()
        }

    init {
        gravity = Gravity.CENTER
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(28), 0, dp(28), 0)
        elevation = dp(6).toFloat()
        visibility = GONE
        applyColors()
    }

    private fun applyColors() {
        val background = context.getColor(if (active) R.color.accent else R.color.surface)
        val text = context.getColor(if (active) R.color.on_accent else R.color.on_surface)
        this.background = roundedBackground(background, dp(24).toFloat())
        setTextColor(text)
    }

    fun show(textRes: Int) {
        setText(textRes)
        active = false
        visibility = VISIBLE
    }

    fun hide() {
        visibility = GONE
    }

    /**
     * The whole strip above the bar's lower edge counts, so the target is easy
     * to hit. The pages are drawn smaller during a drag and start below it.
     */
    fun isOver(y: Float): Boolean = visibility == VISIBLE && y < bottom + dp(4)
}
