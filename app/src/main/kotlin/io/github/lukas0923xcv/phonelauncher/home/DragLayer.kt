package io.github.lukas0923xcv.phonelauncher.home

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import io.github.lukas0923xcv.phonelauncher.ui.dp

/**
 * The root of the home screen. It sees every touch first, which is what the
 * vertical swipes (up for the app list, down for the notifications) need, and
 * it closes an open popup when a touch lands outside of it.
 */
class DragLayer(context: Context) : FrameLayout(context) {

    interface Host {
        /** Whether a vertical swipe starting at this point may open the app list or the notifications. */
        fun canSwipeFrom(x: Float, y: Float): Boolean

        fun onSwipeUp()

        fun onSwipeDown()

        /** A touch began at this point. Return true when it was used up, for example to close a popup. */
        fun onTouchDown(x: Float, y: Float): Boolean

        /** A finger went down anywhere on the home screen. */
        fun onFingerDown()

        /** The finger lifted, or Android took the touch away. Told before the views learn of it. */
        fun onFingerUp()

        /** The touch is over and what it set off has run. */
        fun onTouchOver()
    }

    var host: Host? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val triggerDistance = dp(40)
    /** Where the finger was last seen, in this view's coordinates. A drag starts from here. */
    var lastTouchX = 0f
        private set
    var lastTouchY = 0f
        private set

    private var downX = 0f
    private var downY = 0f
    private var swipeAllowed = false
    private var swiping = false
    private var fired = false
    private var swallowing = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val action = ev.actionMasked
        val ends = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
        if (action == MotionEvent.ACTION_DOWN) host?.onFingerDown()
        // Before the views see the end: what a tap sets off may change the screen at once.
        if (ends) host?.onFingerUp()
        val handled = super.dispatchTouchEvent(ev)
        // Queued behind the click this touch may have been, which has to reach the view it was made on.
        if (ends) post { host?.onTouchOver() }
        return handled
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        lastTouchX = ev.x
        lastTouchY = ev.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                swiping = false
                fired = false
                swallowing = host?.onTouchDown(ev.x, ev.y) == true
                if (swallowing) return true
                swipeAllowed = host?.canSwipeFrom(ev.x, ev.y) == true
            }
            MotionEvent.ACTION_MOVE -> {
                if (swallowing || swiping) return true
                if (swipeAllowed && isVerticalSwipe(ev)) {
                    swiping = true
                    return true
                }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            // Reached only when no child wanted the touch, for example on the gap around the dock.
            MotionEvent.ACTION_DOWN -> return swallowing || swipeAllowed
            MotionEvent.ACTION_MOVE -> {
                if (swallowing) return true
                if (!swiping && swipeAllowed && isVerticalSwipe(ev)) swiping = true
                if (swiping && !fired) {
                    when (GestureMath.swipeAt(ev.y - downY, triggerDistance)) {
                        GestureMath.Swipe.UP -> {
                            fired = true
                            host?.onSwipeUp()
                        }
                        GestureMath.Swipe.DOWN -> {
                            fired = true
                            host?.onSwipeDown()
                        }
                        GestureMath.Swipe.NONE -> Unit
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                swiping = false
                swallowing = false
                swipeAllowed = false
            }
        }
        return true
    }

    private fun isVerticalSwipe(ev: MotionEvent): Boolean =
        GestureMath.isVerticalSwipe(ev.x - downX, ev.y - downY, touchSlop)
}
