package io.github.lukas0923xcv.phonelauncher.widgets

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.util.SizeF
import android.view.View
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import kotlin.math.ceil

/**
 * Everything about widgets: asking Android for them, the permission and
 * set-up screens a new widget goes through, and the views that show them.
 */
class WidgetController(
    private val activity: Activity,
    private val app: LauncherApp,
    private val listener: Listener,
) {

    interface Listener {
        /** A new widget went through permission and set-up and can be put on the home screen. */
        fun onWidgetReady(appWidgetId: Int, info: AppWidgetProviderInfo, userSerial: Long)

        /** A widget that had stopped working got a fresh id. */
        fun onWidgetRestored(itemId: Long, appWidgetId: Int)

        fun onWidgetFailed()
    }

    /** A widget on its way through the permission and set-up screens. */
    private class Pending(val appWidgetId: Int, val provider: ComponentName, val userSerial: Long, val restoreItemId: Long)

    private val manager: AppWidgetManager = AppWidgetManager.getInstance(activity)
    private val host = Host(activity)
    private val views = HashMap<Int, WidgetHostView>()
    private val lastSizes = HashMap<Int, Long>()
    private var pending: Pending? = null

    private class Host(context: Context) : AppWidgetHost(context, HOST_ID) {
        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo?): AppWidgetHostView =
            WidgetHostView(context)
    }

    fun start() {
        try {
            host.startListening()
        } catch (e: Exception) {
            // Seen on some phones when many widgets update at once. The widgets then show their last content.
            Log.w(TAG, "cannot listen for widget updates", e)
        }
    }

    fun stop() {
        try {
            host.stopListening()
        } catch (e: Exception) {
            Log.w(TAG, "cannot stop listening for widget updates", e)
        }
    }

    fun infoFor(appWidgetId: Int): AppWidgetProviderInfo? = try {
        manager.getAppWidgetInfo(appWidgetId)
    } catch (e: Exception) {
        null
    }

    /**
     * Whether Android knows the item's widget id as a widget of the provider the
     * item names. An id from a restored or imported arrangement can be unknown
     * here, or stand for a different widget.
     */
    fun owns(item: WidgetItem): Boolean {
        val provider = infoFor(item.appWidgetId)?.provider ?: return false
        return provider.packageName == item.providerPackage && provider.className == item.providerClass
    }

    /** The live view for a widget, or null when Android no longer knows the widget. */
    fun viewFor(item: WidgetItem): WidgetHostView? {
        if (!owns(item)) return null
        val cached = views[item.appWidgetId]
        if (cached != null) return cached
        val info = infoFor(item.appWidgetId) ?: return null
        val created = try {
            host.createView(activity, item.appWidgetId, info) as? WidgetHostView
        } catch (e: Exception) {
            Log.w(TAG, "cannot create the view of widget ${item.appWidgetId}", e)
            null
        } ?: return null
        val id = item.appWidgetId
        created.onSized = { width, height -> reportSize(id, width, height) }
        views[id] = created
        return created
    }

    /** Tells the widget how much room it has, which is what lets it pick a fitting layout. */
    private fun reportSize(appWidgetId: Int, widthPx: Int, heightPx: Int) {
        val key = widthPx.toLong() shl 32 or heightPx.toLong()
        if (lastSizes[appWidgetId] == key) return
        lastSizes[appWidgetId] = key
        val density = activity.resources.displayMetrics.density
        val width = (widthPx / density).toInt()
        val height = (heightPx / density).toInt()
        val options = Bundle()
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
        if (Build.VERSION.SDK_INT >= 31) {
            options.putParcelableArrayList(
                AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(width.toFloat(), height.toFloat())),
            )
        }
        try {
            manager.updateAppWidgetOptions(appWidgetId, options)
        } catch (e: Exception) {
            Log.w(TAG, "cannot report the size of widget $appWidgetId", e)
        }
    }

    /** Takes a widget's view out of whatever page it sits in, before the pages are rebuilt. */
    fun detachViews() {
        for (view in views.values) (view.parent as? android.view.ViewGroup)?.removeView(view)
    }

    /** Forgets the views of widgets that are no longer on the home screen. */
    fun keepOnly(appWidgetIds: Set<Int>) {
        views.keys.retainAll(appWidgetIds)
        lastSizes.keys.retainAll(appWidgetIds)
    }

    /** Gives a removed widget back to Android. The widget's own settings are gone after this. */
    fun delete(appWidgetId: Int) {
        views.remove(appWidgetId)
        lastSizes.remove(appWidgetId)
        try {
            host.deleteAppWidgetId(appWidgetId)
        } catch (e: Exception) {
            Log.w(TAG, "cannot delete widget $appWidgetId", e)
        }
    }

    // Adding a widget

    fun add(provider: ComponentName, userSerial: Long) = begin(provider, userSerial, restoreItemId = 0)

    /** Runs the add flow again for a widget whose id Android no longer knows, for example after a restore. */
    fun restore(item: WidgetItem) =
        begin(ComponentName(item.providerPackage, item.providerClass), item.userSerial, restoreItemId = item.id)

    private fun begin(provider: ComponentName, userSerial: Long, restoreItemId: Long) {
        val id = try {
            host.allocateAppWidgetId()
        } catch (e: Exception) {
            listener.onWidgetFailed()
            return
        }
        pending = Pending(id, provider, userSerial, restoreItemId)
        bind()
    }

    private fun bind() {
        val current = pending ?: return
        val user = app.apps.userOf(current.userSerial) ?: Process.myUserHandle()
        val bound = try {
            manager.bindAppWidgetIdIfAllowed(current.appWidgetId, user, current.provider, null)
        } catch (e: Exception) {
            false
        }
        if (bound) {
            configure()
            return
        }
        // Android asks the user once whether this launcher may show widgets.
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, current.appWidgetId)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, current.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, user)
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQUEST_BIND)
        } catch (e: Exception) {
            abandon()
        }
    }

    private fun configure() {
        val current = pending ?: return
        val info = infoFor(current.appWidgetId)
        if (info == null) {
            abandon()
            return
        }
        if (info.configure != null && mustConfigure(info)) {
            try {
                host.startAppWidgetConfigureActivityForResult(activity, current.appWidgetId, 0, REQUEST_CONFIGURE, null)
                return
            } catch (e: Exception) {
                Log.w(TAG, "the set-up screen of ${current.provider} did not open", e)
                abandon()
                return
            }
        }
        complete(info)
    }

    private fun mustConfigure(info: AppWidgetProviderInfo): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val optional = info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        val reconfigurable = info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
        return !(optional && reconfigurable)
    }

    private fun complete(info: AppWidgetProviderInfo) {
        val current = pending ?: return
        pending = null
        if (current.restoreItemId != 0L) {
            listener.onWidgetRestored(current.restoreItemId, current.appWidgetId)
        } else {
            listener.onWidgetReady(current.appWidgetId, info, current.userSerial)
        }
    }

    private fun abandon() {
        val current = pending ?: return
        pending = null
        try {
            host.deleteAppWidgetId(current.appWidgetId)
        } catch (e: Exception) {
            // The id was never bound, so nothing is left behind either way.
        }
        listener.onWidgetFailed()
    }

    /** Returns true when the result belonged to a widget being added. */
    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean {
        when (requestCode) {
            REQUEST_BIND -> if (resultCode == Activity.RESULT_OK) configure() else abandon()
            REQUEST_CONFIGURE -> {
                val info = pending?.let { infoFor(it.appWidgetId) }
                if (resultCode == Activity.RESULT_OK && info != null) complete(info) else abandon()
            }
            else -> return false
        }
        return true
    }

    // The add flow passes through other apps' screens, during which Android may recreate the home screen.

    fun saveState(out: Bundle) {
        val current = pending ?: return
        out.putInt(STATE_ID, current.appWidgetId)
        out.putParcelable(STATE_PROVIDER, current.provider)
        out.putLong(STATE_USER, current.userSerial)
        out.putLong(STATE_RESTORE, current.restoreItemId)
    }

    fun restoreState(state: Bundle?) {
        if (state == null || !state.containsKey(STATE_ID)) return
        @Suppress("DEPRECATION")
        val provider = state.getParcelable<ComponentName>(STATE_PROVIDER) ?: return
        pending = Pending(state.getInt(STATE_ID), provider, state.getLong(STATE_USER), state.getLong(STATE_RESTORE))
    }

    companion object {
        const val HOST_ID = 1024
        const val REQUEST_BIND = 201
        const val REQUEST_CONFIGURE = 202
        private const val STATE_ID = "widget_pending_id"
        private const val STATE_PROVIDER = "widget_pending_provider"
        private const val STATE_USER = "widget_pending_user"
        private const val STATE_RESTORE = "widget_pending_restore"
        private const val TAG = "PhoneLauncher"

        /** How many cells a widget wants, from what its developer declared. */
        fun spansFor(info: AppWidgetProviderInfo, cellWidth: Int, cellHeight: Int, columns: Int, rows: Int): Pair<Int, Int> {
            if (Build.VERSION.SDK_INT >= 31 && info.targetCellWidth > 0 && info.targetCellHeight > 0) {
                return info.targetCellWidth.coerceIn(1, columns) to info.targetCellHeight.coerceIn(1, rows)
            }
            val x = if (cellWidth > 0) ceil(info.minWidth / cellWidth.toFloat()).toInt() else 2
            val y = if (cellHeight > 0) ceil(info.minHeight / cellHeight.toFloat()).toInt() else 1
            return x.coerceIn(1, columns) to y.coerceIn(1, rows)
        }

        /** A cell's size in pixels when no page is at hand to measure. Close enough to choose a widget's span. */
        fun estimatedCell(context: Context, columns: Int, rows: Int): Pair<Int, Int> {
            val metrics = context.resources.displayMetrics
            val width = metrics.widthPixels - (16 * metrics.density).toInt()
            // Status bar, navigation bar, dock and page dots together take about this much.
            val height = metrics.heightPixels - (190 * metrics.density).toInt()
            return (width / columns).coerceAtLeast(1) to (height / rows).coerceAtLeast(1)
        }
    }
}

/** Stands in for a widget that Android no longer knows, with a tap to set it up again. */
fun widgetPlaceholder(context: Context, text: CharSequence): View {
    val view = android.widget.TextView(context)
    view.text = text
    view.textSize = 13f
    view.gravity = android.view.Gravity.CENTER
    view.setTextColor(0xFFFFFFFF.toInt())
    val pad = (12 * context.resources.displayMetrics.density).toInt()
    view.setPadding(pad, pad, pad, pad)
    val shape = android.graphics.drawable.GradientDrawable()
    shape.cornerRadius = 20 * context.resources.displayMetrics.density
    shape.setColor(0x55000000)
    val inset = (6 * context.resources.displayMetrics.density).toInt()
    view.background = android.graphics.drawable.InsetDrawable(shape, inset)
    return view
}
