package io.github.lukas0923xcv.phonelauncher.settings

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.apps.IconTint
import io.github.lukas0923xcv.phonelauncher.ui.dp

/** The choice of single-colour icons in the settings, and how a choice is named. */
object IconColors {

    /** Colours offered in the list, as name and "#RRGGBB". */
    private val PRESETS = listOf(
        R.string.color_teal to "#26A69A",
        R.string.color_blue to "#42A5F5",
        R.string.color_green to "#66BB6A",
        R.string.color_purple to "#AB47BC",
        R.string.color_red to "#EF5350",
        R.string.color_orange to "#FFA726",
        R.string.color_grey to "#9E9E9E",
    )

    /** How a setting value reads in the settings and in Claude's preview. */
    fun describe(context: Context, value: String?): String = when {
        value.isNullOrEmpty() -> context.getString(R.string.settings_icon_color_off)
        value == IconTint.WALLPAPER -> context.getString(R.string.settings_icon_color_wallpaper)
        else -> PRESETS.firstOrNull { it.second.equals(value, ignoreCase = true) }?.let { context.getString(it.first) }
            ?: value.uppercase()
    }

    /** Shows the list of choices and stores the one picked. */
    fun choose(context: Context, prefs: Prefs, onChanged: () -> Unit) {
        val labels = ArrayList<String>()
        labels += context.getString(R.string.settings_icon_color_off)
        labels += context.getString(R.string.settings_icon_color_wallpaper)
        PRESETS.forEach { labels += context.getString(it.first) }
        labels += context.getString(R.string.settings_icon_color_custom)
        val values: List<String?> = listOf(null, IconTint.WALLPAPER) + PRESETS.map { it.second }
        val current = prefs.iconColor
        val checked = values.indexOfFirst { it.equals(current, ignoreCase = true) }
            .takeIf { it >= 0 } ?: (labels.size - 1)

        AlertDialog.Builder(context)
            .setTitle(R.string.settings_icon_color)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                if (which < values.size) {
                    prefs.iconColor = values[which]
                    onChanged()
                } else {
                    askForHex(context, prefs, onChanged)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askForHex(context: Context, prefs: Prefs, onChanged: () -> Unit) {
        val field = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHint(R.string.settings_icon_color_hint)
            prefs.iconColor?.takeIf { it.startsWith("#") }?.let { setText(it) }
        }
        val box = FrameLayout(context).apply {
            setPadding(context.dp(24), context.dp(8), context.dp(24), 0)
            addView(field)
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.settings_icon_color_custom)
            .setView(box)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val color = IconTint.parse(field.text.toString())
                if (color == null) {
                    Toast.makeText(context, R.string.settings_icon_color_invalid, Toast.LENGTH_LONG).show()
                } else {
                    prefs.iconColor = IconTint.format(color)
                    onChanged()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
