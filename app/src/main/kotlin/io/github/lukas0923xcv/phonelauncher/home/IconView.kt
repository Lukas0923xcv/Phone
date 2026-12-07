package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import io.github.lukas0923xcv.phonelauncher.ui.dp
import kotlin.math.min

/** How icons look in one place (home screen, dock, app list, folder). */
class IconStyle(
    val iconSize: Int,
    val labelSizePx: Float,
    val labelColor: Int,
    val labelShadow: Boolean,
    val showLabel: Boolean,
    val folderColor: Int,
)

/**
 * One icon with its label, drawn directly. Used for apps, shortcuts and
 * folders alike: a folder shows up to four of its icons on a rounded tile.
 */
class IconView(context: Context) : View(context) {

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val folderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val iconRect = RectF()
    private val miniRect = RectF()
    private var fittedLabel: CharSequence? = null
    private var fittedWidth = -1

    /** The model object this view stands for. Set by whoever creates the view. */
    var item: Any? = null

    var style: IconStyle? = null
        set(value) {
            field = value
            if (value != null) {
                textPaint.textSize = value.labelSizePx
                textPaint.color = value.labelColor
                if (value.labelShadow) {
                    textPaint.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
                } else {
                    textPaint.clearShadowLayer()
                }
                folderPaint.color = value.folderColor
            }
            fittedLabel = null
            invalidate()
        }

    var label: String = ""
        set(value) {
            field = value
            fittedLabel = null
            contentDescription = value
            invalidate()
        }

    var icon: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Non-null turns the view into a folder icon. */
    var folderIcons: List<Bitmap>? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Grey and faint, for an app that cannot be started right now. */
    var dimmed: Boolean = false
        set(value) {
            field = value
            if (value) {
                iconPaint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                iconPaint.alpha = 120
            } else {
                iconPaint.colorFilter = null
                iconPaint.alpha = 255
            }
            invalidate()
        }

    init {
        isClickable = true
        isLongClickable = true
        isFocusable = true
        isHapticFeedbackEnabled = true
    }

    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
        val target = if (pressed) 0.92f else 1f
        animate().scaleX(target).scaleY(target).setDuration(90).start()
    }

    /** The icon's rectangle inside this view, for launch animations and popup placement. */
    fun iconBounds(out: RectF) {
        computeIconRect()
        out.set(iconRect)
    }

    private fun computeIconRect(): Float {
        val s = style ?: return 0f
        val gap = dp(6)
        val textHeight = if (s.showLabel) textPaint.descent() - textPaint.ascent() else 0f
        val contentHeight = s.iconSize + if (s.showLabel) gap + textHeight else 0f
        val top = ((height - contentHeight) / 2f).coerceAtLeast(0f)
        val centerX = width / 2f
        iconRect.set(centerX - s.iconSize / 2f, top, centerX + s.iconSize / 2f, top + s.iconSize)
        return top + s.iconSize + gap
    }

    /** Draws the icon without its label into a square of [size] pixels, for the picture that follows the finger. */
    fun drawIconOnly(canvas: Canvas, size: Int) {
        computeIconRect()
        if (iconRect.width() <= 0f) return
        val scale = size / iconRect.width()
        canvas.save()
        canvas.scale(scale, scale)
        canvas.translate(-iconRect.left, -iconRect.top)
        drawIcon(canvas)
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        val s = style ?: return
        val textTop = computeIconRect()
        drawIcon(canvas)

        if (s.showLabel && label.isNotEmpty()) {
            val available = width - dp(8)
            if (fittedLabel == null || fittedWidth != available) {
                fittedLabel = TextUtils.ellipsize(label, textPaint, available.toFloat(), TextUtils.TruncateAt.END)
                fittedWidth = available
            }
            val text = fittedLabel!!
            canvas.drawText(text, 0, text.length, width / 2f, textTop - textPaint.ascent(), textPaint)
        }
    }

    private fun drawIcon(canvas: Canvas) {
        val folder = folderIcons
        if (folder != null) {
            val radius = iconRect.width() * 0.28f
            canvas.drawRoundRect(iconRect, radius, radius, folderPaint)
            val pad = iconRect.width() * 0.14f
            val gap = iconRect.width() * 0.06f
            val mini = (iconRect.width() - 2 * pad - gap) / 2f
            for (i in 0 until min(4, folder.size)) {
                val left = iconRect.left + pad + (i % 2) * (mini + gap)
                val top = iconRect.top + pad + (i / 2) * (mini + gap)
                miniRect.set(left, top, left + mini, top + mini)
                canvas.drawBitmap(folder[i], null, miniRect, iconPaint)
            }
        } else {
            icon?.let { canvas.drawBitmap(it, null, iconRect, iconPaint) }
        }
    }
}
