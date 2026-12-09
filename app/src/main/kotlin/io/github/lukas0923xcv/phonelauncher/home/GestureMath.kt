package io.github.lukas0923xcv.phonelauncher.home

import kotlin.math.abs

/** What a finger's move on the home screen means, free of Android classes. */
internal object GestureMath {

    /** Nothing yet, the app list, or the notifications. */
    enum class Swipe { NONE, UP, DOWN }

    /**
     * Whether a move of ([dx], [dy]) from where the finger went down is a swipe up or down. It has
     * to leave the spot and to be clearly steeper than a diagonal, so that turning a page with a
     * slanted move opens nothing.
     */
    fun isVerticalSwipe(dx: Float, dy: Float, touchSlop: Int): Boolean =
        abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.5f

    /** Whether the same move turns the page: it has left the spot and goes more to the side than up or down. */
    fun isPageTurn(dx: Float, dy: Float, touchSlop: Int): Boolean =
        abs(dx) > touchSlop && abs(dx) > abs(dy)

    /** What a vertical swipe that has moved [dy] sets off, once it is longer than [triggerDistance]. */
    fun swipeAt(dy: Float, triggerDistance: Int): Swipe = when {
        dy < -triggerDistance -> Swipe.UP
        dy > triggerDistance -> Swipe.DOWN
        else -> Swipe.NONE
    }
}
