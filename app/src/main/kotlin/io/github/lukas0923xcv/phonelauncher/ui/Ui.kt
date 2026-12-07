package io.github.lukas0923xcv.phonelauncher.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

fun Context.dp(value: Int): Int = dp(value.toFloat())

fun View.dp(value: Float): Int = context.dp(value)

fun View.dp(value: Int): Int = context.dp(value)

fun Context.isNightMode(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

fun roundedBackground(color: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = radius
    setColor(color)
}

object SystemBars {

    /** Lets the window draw behind transparent status and navigation bars. */
    @Suppress("DEPRECATION")
    fun goEdgeToEdge(window: Window, lightBars: Boolean) {
        val decor = window.decorView
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            decor.systemUiVisibility = decor.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= 28) {
            val attributes = window.attributes
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attributes
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        setLightBars(window, lightBars)
    }

    /** Dark bar icons for a light background, light icons otherwise. */
    @Suppress("DEPRECATION")
    fun setLightBars(window: Window, light: Boolean) {
        val decor = window.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else {
            val mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val current = decor.systemUiVisibility
            decor.systemUiVisibility = if (light) current or mask else current and mask.inv()
        }
    }

    /**
     * The insets as the window received them. Before Android 11 the top view of a window takes
     * the stable insets out of what it hands to its children, so a listener further down reads
     * zeros there. The root insets of an attached view still have them.
     */
    private fun asReceived(view: View, insets: WindowInsets): WindowInsets =
        if (Build.VERSION.SDK_INT >= 30) insets else view.rootWindowInsets ?: insets

    /**
     * The space taken by status bar, navigation bar and display cutout on each side.
     * [insets] are the ones a listener on [view] was called with.
     */
    @Suppress("DEPRECATION")
    fun systemInsets(view: View, insets: WindowInsets): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Rect(i.left, i.top, i.right, i.bottom)
        }
        // The stable insets leave out the keyboard, which older versions fold into the bottom inset.
        val all = asReceived(view, insets)
        val bars = Rect(all.stableInsetLeft, all.stableInsetTop, all.stableInsetRight, all.stableInsetBottom)
        if (Build.VERSION.SDK_INT >= 28) {
            val cutout = all.displayCutout
            if (cutout != null) {
                bars.left = maxOf(bars.left, cutout.safeInsetLeft)
                bars.top = maxOf(bars.top, cutout.safeInsetTop)
                bars.right = maxOf(bars.right, cutout.safeInsetRight)
                bars.bottom = maxOf(bars.bottom, cutout.safeInsetBottom)
            }
        }
        return bars
    }

    /** How far the on-screen keyboard reaches up from the bottom of the window, 0 when hidden. */
    @Suppress("DEPRECATION")
    fun keyboardHeight(view: View, insets: WindowInsets): Int {
        if (Build.VERSION.SDK_INT >= 30) return insets.getInsets(WindowInsets.Type.ime()).bottom
        val all = asReceived(view, insets)
        return if (all.systemWindowInsetBottom > all.stableInsetBottom) all.systemWindowInsetBottom else 0
    }

    /**
     * Keeps the view's content clear of the system bars by adding them to its padding. A list
     * padded this way keeps clipping to its padding: scrolled under the bars, its text would run
     * through the clock and through the buttons of a three-button navigation bar.
     */
    fun padForSystemBars(view: View) {
        val left = view.paddingLeft
        val top = view.paddingTop
        val right = view.paddingRight
        val bottom = view.paddingBottom
        view.setOnApplyWindowInsetsListener { v, insets ->
            val bars = systemInsets(v, insets)
            v.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
            insets
        }
        view.requestApplyInsets()
    }
}
