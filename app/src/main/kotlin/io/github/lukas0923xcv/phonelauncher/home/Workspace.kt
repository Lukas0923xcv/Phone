package io.github.lukas0923xcv.phonelauncher.home

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The home screen pages side by side, moved with a horizontal swipe. It also
 * reports long presses and double taps that land on empty space.
 */
class Workspace(context: Context) : ViewGroup(context) {

    interface Listener {
        fun onPageChanged(page: Int)

        /** Screen coordinates of a long press on empty space. */
        fun onEmptyLongPress(rawX: Float, rawY: Float)

        fun onEmptyDoubleTap()
    }

    var listener: Listener? = null

    var currentPage = 0
        private set

    private val scroller = OverScroller(context)
    private val config = ViewConfiguration.get(context)
    private val touchSlop = config.scaledTouchSlop
    private val minFlingVelocity = config.scaledMinimumFlingVelocity * 6
    private val maxFlingVelocity = config.scaledMaximumFlingVelocity

    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var paging = false

    /** True while the current touch started on empty space, so it may become a long press or double tap. */
    private var emptyTouch = false

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onLongPress(e: MotionEvent) {
            if (emptyTouch && !paging) listener?.onEmptyLongPress(e.rawX, e.rawY)
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            listener?.onEmptyDoubleTap()
            return true
        }
    })

    val pageCount: Int
        get() = childCount

    fun pageAt(index: Int): CellLayout = getChildAt(index) as CellLayout

    fun currentPageView(): CellLayout? = if (currentPage in 0 until childCount) pageAt(currentPage) else null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val childWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
        val childHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(childWidth, childHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        val height = b - t
        for (i in 0 until childCount) getChildAt(i).layout(i * width, 0, (i + 1) * width, height)
        if (currentPage >= childCount) currentPage = (childCount - 1).coerceAtLeast(0)
        if (!paging && scroller.isFinished) scrollTo(currentPage * width, 0)
    }

    /** Shows a page. Call with animate = false when the pages were just rebuilt. */
    fun snapToPage(page: Int, animate: Boolean = true) {
        val target = page.coerceIn(0, (childCount - 1).coerceAtLeast(0))
        val changed = target != currentPage
        currentPage = target
        val distance = target * width - scrollX
        if (animate && width > 0 && distance != 0) {
            scroller.startScroll(scrollX, 0, distance, 0, SNAP_MILLIS)
            postInvalidateOnAnimation()
        } else {
            scroller.abortAnimation()
            scrollTo(target * width, 0)
        }
        if (changed) listener?.onPageChanged(target)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            postInvalidateOnAnimation()
        }
    }

    /** The child of the current page under a point given in this view's coordinates. */
    fun itemViewAt(x: Float, y: Float): View? {
        val page = currentPageView() ?: return null
        val px = x + scrollX - page.left
        val py = y - page.top
        for (i in page.childCount - 1 downTo 0) {
            val child = page.getChildAt(i)
            if (px >= child.left && px < child.right && py >= child.top && py < child.bottom) return child
        }
        return null
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                emptyTouch = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                if (!scroller.isFinished) {
                    // A page is still gliding: take hold of it.
                    scroller.abortAnimation()
                    paging = true
                    return true
                }
                paging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (paging) return true
                velocityTracker?.addMovement(ev)
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                    startPaging(ev)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        velocityTracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // No icon or widget took this touch.
                emptyTouch = !paging
                if (emptyTouch) detector.onTouchEvent(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!paging) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy)) startPaging(ev)
                }
                if (paging) {
                    dragBy(lastX - ev.x)
                    lastX = ev.x
                } else if (emptyTouch) {
                    detector.onTouchEvent(ev)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (paging) {
                    val tracker = velocityTracker
                    tracker?.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                    settle(tracker?.xVelocity ?: 0f)
                } else if (emptyTouch) {
                    detector.onTouchEvent(ev)
                }
                endTouch()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (paging) settle(0f) else if (emptyTouch) detector.onTouchEvent(ev)
                endTouch()
            }
        }
        return true
    }

    private fun startPaging(ev: MotionEvent) {
        paging = true
        lastX = ev.x
        parent?.requestDisallowInterceptTouchEvent(true)
        if (emptyTouch) {
            // Stops the pending long press.
            val cancel = MotionEvent.obtain(ev)
            cancel.action = MotionEvent.ACTION_CANCEL
            detector.onTouchEvent(cancel)
            cancel.recycle()
        }
    }

    private fun dragBy(delta: Float) {
        if (width <= 0) return
        val max = ((childCount - 1) * width).coerceAtLeast(0)
        var target = scrollX + delta
        // Past the first or last page the content follows the finger at a third of the speed.
        if (target < 0 || target > max) target = scrollX + delta / 3f
        val limit = width / 3f
        scrollTo(target.coerceIn(-limit, max + limit).roundToInt(), 0)
    }

    private fun settle(velocityX: Float) {
        if (width <= 0) {
            paging = false
            return
        }
        val position = scrollX.toFloat() / width
        val target = when {
            velocityX < -minFlingVelocity -> floor(position).toInt() + 1
            velocityX > minFlingVelocity -> floor(position).toInt()
            else -> position.roundToInt()
        }
        paging = false
        snapToPage(target)
    }

    private fun endTouch() {
        paging = false
        emptyTouch = false
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private companion object {
        const val SNAP_MILLIS = 280
    }
}
