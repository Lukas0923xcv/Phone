package io.github.lukas0923xcv.phonelauncher.ui

import android.content.Context
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** A row with a label and a number that goes up and down in steps of [step], between [min] and [max]. */
fun stepperRow(
    context: Context,
    label: CharSequence,
    initial: Int,
    min: Int,
    max: Int,
    step: Int = 1,
    onChange: (Int) -> Unit,
): LinearLayout {
    var value = StepMath.start(initial, min, max)
    val row = LinearLayout(context)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    row.minimumHeight = context.dp(56)

    val name = TextView(context)
    name.text = label
    name.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
    row.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

    val number = TextView(context)
    number.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
    number.gravity = Gravity.CENTER
    number.text = value.toString()

    val minus = Button(context, null, android.R.attr.borderlessButtonStyle)
    val plus = Button(context, null, android.R.attr.borderlessButtonStyle)
    fun update() {
        number.text = value.toString()
        minus.isEnabled = value > min
        plus.isEnabled = value < max
    }
    minus.text = "−"
    minus.textSize = 20f
    minus.contentDescription = "$label −"
    minus.setOnClickListener {
        if (value > min) {
            value = StepMath.down(value, step, min)
            update()
            onChange(value)
        }
    }
    plus.text = "+"
    plus.textSize = 20f
    plus.contentDescription = "$label +"
    plus.setOnClickListener {
        if (value < max) {
            value = StepMath.up(value, step, max)
            update()
            onChange(value)
        }
    }
    update()

    row.addView(minus, LinearLayout.LayoutParams(context.dp(56), context.dp(48)))
    row.addView(number, LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.WRAP_CONTENT))
    row.addView(plus, LinearLayout.LayoutParams(context.dp(56), context.dp(48)))
    return row
}
