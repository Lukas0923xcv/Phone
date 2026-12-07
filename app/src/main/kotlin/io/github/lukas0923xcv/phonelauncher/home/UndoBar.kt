package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground

/**
 * A short message with an Undo button, shown after something was removed from
 * the home screen. The removal only becomes final when the bar goes away.
 */
class UndoBar(context: Context) : LinearLayout(context) {

    private val message = TextView(context)
    private val button = TextView(context)
    private var onUndo: (() -> Unit)? = null
    private var onFinal: (() -> Unit)? = null
    private val timeout = Runnable { finish() }

    val isShowing: Boolean
        get() = visibility == VISIBLE

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        elevation = dp(8).toFloat()
        background = roundedBackground(context.getColor(R.color.surface), dp(16).toFloat())
        isClickable = true
        setPadding(dp(20), 0, dp(8), 0)

        message.textSize = 14f
        message.setTextColor(context.getColor(R.color.on_surface))
        message.isSingleLine = true
        addView(message, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        button.setText(R.string.undo)
        button.textSize = 14f
        button.typeface = Typeface.DEFAULT_BOLD
        button.setTextColor(context.getColor(R.color.accent))
        button.gravity = Gravity.CENTER
        button.setPadding(dp(16), 0, dp(16), 0)
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        button.setBackgroundResource(ripple.resourceId)
        button.setOnClickListener {
            val undo = onUndo
            clear()
            undo?.invoke()
        }
        addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Shows the bar. [onUndo] runs when the button is tapped. Otherwise
     * [onFinal] runs once, when the bar times out or the next removal replaces it.
     */
    fun show(text: CharSequence, onUndo: () -> Unit, onFinal: () -> Unit) {
        finish()
        message.text = text
        this.onUndo = onUndo
        this.onFinal = onFinal
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(150).withEndAction(null).start()
        postDelayed(timeout, SHOW_MILLIS)
    }

    /** Makes a pending removal final and hides the bar. */
    fun finish() {
        val final = onFinal
        clear()
        final?.invoke()
    }

    private fun clear() {
        removeCallbacks(timeout)
        animate().cancel()
        onUndo = null
        onFinal = null
        visibility = GONE
    }

    private companion object {
        const val SHOW_MILLIS = 7000L
    }
}
