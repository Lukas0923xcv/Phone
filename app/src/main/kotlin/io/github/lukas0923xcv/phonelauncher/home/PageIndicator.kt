package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import io.github.lukas0923xcv.phonelauncher.ui.dp
import kotlin.math.min

/** One dot per home screen page, the current one brighter. Hidden while there is a single page. */
class PageIndicator(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pages = 1
    private var current = 0

    var color: Int = 0xFFFFFFFF.toInt()
        set(value) {
            field = value
            invalidate()
        }

    fun set(pages: Int, current: Int) {
        if (pages == this.pages && current == this.current) return
        this.pages = pages
        this.current = current
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (pages < 2) return
        // Pages can outnumber what fits side by side: after a smaller grid was chosen, or with
        // a loaded arrangement. The dots then move together and shrink, and stay on the screen.
        val step = min(dp(14).toFloat(), width.toFloat() / pages)
        val radius = min(dp(3).toFloat(), step * 0.3f)
        var x = width / 2f - step * (pages - 1) / 2f
        val y = height / 2f
        for (i in 0 until pages) {
            paint.color = color
            paint.alpha = if (i == current) 255 else 90
            canvas.drawCircle(x, y, if (i == current) radius * 1.25f else radius, paint)
            x += step
        }
    }
}
