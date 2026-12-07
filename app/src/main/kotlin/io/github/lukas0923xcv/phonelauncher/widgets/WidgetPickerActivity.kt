package io.github.lukas0923xcv.phonelauncher.widgets

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.ui.SystemBars
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.isNightMode
import java.util.concurrent.Executors

/** Lists every widget the installed apps offer, grouped by app. A tap picks one and returns it to the home screen. */
class WidgetPickerActivity : Activity() {

    private class Entry(val info: AppWidgetProviderInfo, val user: UserHandle, val userSerial: Long, val label: String)

    private val previews = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBars.goEdgeToEdge(window, lightBars = !isNightMode())

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(16), dp(16), dp(16), dp(24))

        column.addView(TextView(this).apply {
            setText(R.string.widgets)
            textSize = 24f
            setTextColor(getColor(R.color.on_surface))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        })

        val groups = load()
        if (groups.isEmpty()) {
            column.addView(TextView(this).apply {
                setText(R.string.no_widgets)
                textSize = 15f
                setTextColor(getColor(R.color.on_surface_dim))
                setPadding(dp(8), dp(24), dp(8), dp(8))
            })
        }
        for ((appLabel, entries) in groups) {
            column.addView(TextView(this).apply {
                text = appLabel
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(getColor(R.color.on_surface_dim))
                setPadding(dp(8), dp(20), dp(8), dp(4))
            })
            for (entry in entries) column.addView(row(entry))
        }

        val scroll = ScrollView(this)
        scroll.clipToPadding = false
        scroll.addView(column, MATCH_PARENT, WRAP_CONTENT)
        SystemBars.padForSystemBars(scroll)
        setContentView(scroll)
    }

    override fun onDestroy() {
        previews.shutdownNow()
        super.onDestroy()
    }

    /** All widgets of all profiles, as (app name, widgets) sorted by app name. */
    private fun load(): List<Pair<String, List<Entry>>> {
        val manager = AppWidgetManager.getInstance(this)
        val apps = launcherApp.apps
        val profiles = try {
            getSystemService(LauncherApps::class.java)?.profiles ?: listOf(Process.myUserHandle())
        } catch (e: Exception) {
            listOf(Process.myUserHandle())
        }
        val byApp = LinkedHashMap<String, Pair<String, ArrayList<Entry>>>()
        for (user in profiles) {
            val serial = apps.serialOf(user)
            val providers = try {
                manager.getInstalledProvidersForProfile(user)
            } catch (e: Exception) {
                emptyList()
            }
            for (info in providers) {
                val pkg = info.provider.packageName
                val label = try {
                    info.loadLabel(packageManager)
                } catch (e: Exception) {
                    null
                } ?: info.provider.shortClassName
                val group = byApp.getOrPut("$pkg#$serial") { appLabel(pkg) to ArrayList() }
                group.second.add(Entry(info, user, serial, label))
            }
        }
        return byApp.values
            .map { (label, entries) -> label to entries.sortedBy { it.label.lowercase() } }
            .sortedBy { it.first.lowercase() }
    }

    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (e: Exception) {
        packageName
    }

    private fun row(entry: Entry): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(10), dp(8), dp(10))
        val ripple = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        row.setBackgroundResource(ripple.resourceId)

        val preview = ImageView(this)
        preview.scaleType = ImageView.ScaleType.FIT_CENTER
        row.addView(preview, LinearLayout.LayoutParams(dp(96), dp(72)))
        val density = resources.displayMetrics.densityDpi
        previews.execute {
            val drawable: Drawable? = try {
                entry.info.loadPreviewImage(this, density) ?: entry.info.loadIcon(this, density)
            } catch (e: Exception) {
                null
            }
            main.post { if (!isDestroyed) preview.setImageDrawable(drawable) }
        }

        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.setPadding(dp(16), 0, 0, 0)
        texts.addView(TextView(this).apply {
            text = entry.label
            textSize = 16f
            setTextColor(getColor(R.color.on_surface))
        })
        val columns = intent.getIntExtra(EXTRA_COLUMNS, 4)
        val rows = intent.getIntExtra(EXTRA_ROWS, 6)
        val (spanX, spanY) = WidgetController.spansFor(
            entry.info, intent.getIntExtra(EXTRA_CELL_WIDTH, 0), intent.getIntExtra(EXTRA_CELL_HEIGHT, 0), columns, rows,
        )
        texts.addView(TextView(this).apply {
            text = getString(R.string.widget_size, spanX, spanY)
            textSize = 13f
            setTextColor(getColor(R.color.on_surface_dim))
        })
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        row.setOnClickListener {
            setResult(
                RESULT_OK,
                Intent().putExtra(EXTRA_PROVIDER, entry.info.provider).putExtra(EXTRA_USER_SERIAL, entry.userSerial),
            )
            finish()
        }
        return row
    }

    companion object {
        const val EXTRA_PROVIDER = "provider"
        const val EXTRA_USER_SERIAL = "user_serial"
        const val EXTRA_CELL_WIDTH = "cell_width"
        const val EXTRA_CELL_HEIGHT = "cell_height"
        const val EXTRA_COLUMNS = "columns"
        const val EXTRA_ROWS = "rows"
    }
}
