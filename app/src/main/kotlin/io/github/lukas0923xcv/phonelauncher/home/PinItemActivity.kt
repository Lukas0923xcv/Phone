package io.github.lukas0923xcv.phonelauncher.home

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.pm.LauncherApps
import android.os.Bundle
import android.util.Log
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.widgets.WidgetController

/**
 * Another app asked Android to put a shortcut or a widget on the home screen,
 * for example a browser with "Add to home screen". Android hands the request
 * to the current home app, and this screen asks the user before anything is added.
 */
class PinItemActivity : Activity() {

    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request: LauncherApps.PinItemRequest? = try {
            getSystemService(LauncherApps::class.java)?.getPinItemRequest(intent)
        } catch (e: Exception) {
            null
        }
        if (request == null || !request.isValid) {
            finish()
            return
        }
        when (request.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT -> askForShortcut(request)
            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> askForWidget(request)
            else -> finish()
        }
    }

    override fun onDestroy() {
        // Without its listener: closing the question here must not end a screen that Android is rebuilding.
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        super.onDestroy()
    }

    private fun askForShortcut(request: LauncherApps.PinItemRequest) {
        val info = request.shortcutInfo
        if (info == null) {
            finish()
            return
        }
        val label = (info.shortLabel ?: info.longLabel ?: info.id).toString()
        ask(getString(R.string.pin_shortcut_message, appLabel(info.`package`), label)) {
            if (!request.isValid || !request.accept()) return@ask
            val app = launcherApp
            val layout = app.layouts.layout
            val serial = app.apps.serialOf(info.userHandle)
            val alreadyThere = layout.allItemsDeep().any {
                it is ShortcutItem && it.packageName == info.`package` && it.shortcutId == info.id && it.userSerial == serial
            }
            if (!alreadyThere) {
                layout.placeAnywhere(ShortcutItem(info.`package`, info.id, serial, label))
                app.layouts.save()
                app.layouts.notifyChangedElsewhere()
            }
        }
    }

    private fun askForWidget(request: LauncherApps.PinItemRequest) {
        val info = request.getAppWidgetProviderInfo(this)
        if (info == null) {
            finish()
            return
        }
        val label = try {
            info.loadLabel(packageManager)
        } catch (e: Exception) {
            null
        } ?: info.provider.shortClassName
        ask(getString(R.string.pin_widget_message, appLabel(info.provider.packageName), label)) {
            // The same host id as the home screen, so the widget belongs to it from the start.
            val host = AppWidgetHost(applicationContext, WidgetController.HOST_ID)
            val id = host.allocateAppWidgetId()
            val options = Bundle()
            options.putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            if (!request.isValid || !request.accept(options)) {
                host.deleteAppWidgetId(id)
                return@ask
            }
            val app = launcherApp
            val layout = app.layouts.layout
            val item = WidgetItem(id, info.provider.packageName, info.provider.className, app.apps.serialOf(info.profile))
            val (cellWidth, cellHeight) = WidgetController.estimatedCell(this, layout.columns, layout.rows)
            val (spanX, spanY) = WidgetController.spansFor(info, cellWidth, cellHeight, layout.columns, layout.rows)
            item.spanX = spanX
            item.spanY = spanY
            layout.placeAnywhere(item)
            app.layouts.save()
            app.layouts.notifyChangedElsewhere()
        }
    }

    private fun ask(message: String, onAdd: () -> Unit) {
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.pin_title)
            .setMessage(message)
            .setPositiveButton(R.string.add) { _, _ ->
                try {
                    onAdd()
                } catch (e: Exception) {
                    // The request was withdrawn or the app behind it is gone. Nothing was added.
                    Log.w(TAG, "could not add the requested item", e)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { finish() }
            .show()
    }

    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (e: Exception) {
        packageName
    }

    private companion object {
        const val TAG = "PhoneLauncher"
    }
}
