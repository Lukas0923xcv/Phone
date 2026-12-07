package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import io.github.lukas0923xcv.phonelauncher.ui.dp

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
        val radius = dp(3).toFloat()
        val step = dp(14).toFloat()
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
