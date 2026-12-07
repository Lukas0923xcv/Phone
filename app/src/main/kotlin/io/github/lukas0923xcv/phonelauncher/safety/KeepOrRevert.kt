package io.github.lukas0923xcv.phonelauncher.safety

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.CountDownTimer
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ui.dp

/**
 * After the launcher is switched on, the home screen asks once whether to keep
 * it. Without an answer inside [SECONDS] seconds of screen time the previous
 * home screen comes back. This covers the case where the launcher runs but
 * cannot be used, which the crash guard cannot see.
 */
class KeepOrRevert(private val activity: Activity, private val onSwitchedOff: () -> Unit) {

    private val state = SafetyState(activity)
    private var dialog: AlertDialog? = null
    private var timer: CountDownTimer? = null

    fun onResume() {
        if (!state.homeSeenSinceSwitchOn) state.homeSeenSinceSwitchOn = true
        if (!state.pendingConfirmation || dialog != null) return
        val builder = AlertDialog.Builder(activity)
        val themed = builder.context
        val bar = TimeBar(themed)
        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(themed.dp(24), themed.dp(12), themed.dp(24), themed.dp(4))
            addView(TextView(themed).apply {
                setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
                text = themed.resources.getQuantityString(R.plurals.keep_message, SECONDS, SECONDS)
            })
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, themed.dp(4)).apply { topMargin = themed.dp(16) })
        }
        val shown = builder
            .setTitle(R.string.keep_title)
            .setView(content)
            .setCancelable(false)
            .setPositiveButton(R.string.keep_yes) { _, _ -> keep() }
            .setNegativeButton(R.string.keep_no) { _, _ -> switchOff(byUser = true) }
            .create()
        shown.setCanceledOnTouchOutside(false)
        shown.show()
        shown.window?.setLayout(MATCH_PARENT, WRAP_CONTENT)
        dialog = shown
        val total = SECONDS * 1000L
        timer = object : CountDownTimer(total, 50) {
            override fun onTick(millisLeft: Long) {
                bar.fraction = millisLeft.toFloat() / total
            }

            override fun onFinish() {
                switchOff(byUser = false)
            }
        }.start()
    }

    /** The countdown only runs while the home screen is in front. It starts over on the next resume. */
    fun onPause() {
        timer?.cancel()
        timer = null
        dialog?.dismiss()
        dialog = null
    }

    private fun keep() {
        state.pendingConfirmation = false
        onPause()
    }

    private fun switchOff(byUser: Boolean) {
        onPause()
        if (HomeSwitch.turnOff(activity)) {
            if (!byUser) state.markAutoOff(SafetyState.REASON_NOT_CONFIRMED, System.currentTimeMillis())
            Toast.makeText(activity, R.string.switched_back, Toast.LENGTH_LONG).show()
            onSwitchedOff()
        } else {
            // There is no other home screen to go back to, so there is nothing to confirm.
            state.pendingConfirmation = false
            Toast.makeText(activity, R.string.switch_no_other_home, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * The remaining time as a shrinking bar. A text that counts down would
     * make screen readers announce every second.
     */
    private class TimeBar(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        var fraction = 1f
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            val radius = height / 2f
            paint.color = context.getColor(R.color.surface_variant)
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            paint.color = context.getColor(R.color.accent)
            canvas.drawRoundRect(0f, 0f, width * fraction, height.toFloat(), radius, radius, paint)
        }
    }

    companion object {
        const val SECONDS = 30
    }
}
