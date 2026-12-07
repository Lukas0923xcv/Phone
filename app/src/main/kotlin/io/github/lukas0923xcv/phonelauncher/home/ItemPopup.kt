package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground

/**
 * The small menu next to a long-pressed item. It is a plain view inside the
 * home screen instead of a separate window, so a drag that starts with the
 * same long press keeps working underneath it.
 */
class ItemPopup(context: Context) : LinearLayout(context) {

    class Action(
        val label: CharSequence,
        val icon: Drawable? = null,
        /** Optional second meaning for a long press on the row. */
        val onLongPress: (() -> Unit)? = null,
        val run: () -> Unit,
    )

    val isShowing: Boolean
        get() = visibility == VISIBLE

    init {
        orientation = VERTICAL
        visibility = GONE
        elevation = dp(10).toFloat()
        background = roundedBackground(context.getColor(R.color.surface), dp(20).toFloat())
        clipToOutline = true
        // Touches on the menu must not fall through to the icons below.
        isClickable = true
    }

    /**
     * Shows the actions next to [anchor], which is given in the parent's
     * coordinates. [safe] is the part of the parent that system bars leave free.
     */
    fun show(actions: List<Action>, anchor: Rect, parentWidth: Int, safe: Rect) {
        removeAllViews()
        if (actions.isEmpty()) {
            dismiss()
            return
        }
        for (action in actions) addView(row(action), LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))

        val margin = dp(8)
        val maxWidth = (parentWidth - 2 * margin).coerceAtMost(dp(280))
        measure(
            MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val width = measuredWidth.coerceAtLeast(dp(180)).coerceAtMost(maxWidth)
        val height = measuredHeight

        val left = (anchor.centerX() - width / 2).coerceIn(safe.left + margin, (safe.right - margin - width).coerceAtLeast(safe.left + margin))
        val above = anchor.top - margin - height
        val top = if (above >= safe.top + margin) {
            above
        } else {
            (anchor.bottom + margin).coerceAtMost((safe.bottom - margin - height).coerceAtLeast(safe.top + margin))
        }

        val params = (layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(width, LayoutParams.WRAP_CONTENT)
        params.width = width
        params.height = LayoutParams.WRAP_CONTENT
        params.gravity = Gravity.TOP or Gravity.START
        params.leftMargin = left
        params.topMargin = top
        layoutParams = params

        visibility = VISIBLE
        alpha = 0f
        scaleX = 0.9f
        scaleY = 0.9f
        animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(120).withEndAction(null).start()
    }

    fun dismiss() {
        if (!isShowing) return
        animate().cancel()
        visibility = GONE
        removeAllViews()
    }

    /** Whether a point in the parent's coordinates lies on the menu. */
    fun contains(x: Float, y: Float): Boolean =
        isShowing && x >= left && x < right && y >= top && y < bottom

    private fun row(action: Action): View {
        val view = TextView(context)
        view.text = action.label
        view.textSize = 15f
        view.setTextColor(context.getColor(R.color.on_surface))
        view.gravity = Gravity.CENTER_VERTICAL
        view.isSingleLine = true
        view.ellipsize = TextUtils.TruncateAt.END
        view.setPadding(dp(18), 0, dp(18), 0)
        val icon = action.icon
        if (icon != null) {
            val size = dp(24)
            icon.setBounds(0, 0, size, size)
            view.setCompoundDrawablesRelative(icon, null, null, null)
            view.compoundDrawablePadding = dp(14)
        }
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        view.setBackgroundResource(ripple.resourceId)
        view.setOnClickListener {
            dismiss()
            action.run()
        }
        val onLongPress = action.onLongPress
        if (onLongPress != null) {
            view.setOnLongClickListener {
                dismiss()
                onLongPress()
                true
            }
        }
        return view
    }
}
