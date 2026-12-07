package io.github.lukas0923xcv.phonelauncher.home

import android.annotation.SuppressLint
import android.content.Context

/** Pulls down the notification panel, as a swipe down on the home screen should. */
object NotificationShade {

    /**
     * Android has no public call for this. The method below has been stable
     * since Android 4.2 and is what launchers use. If a phone refuses it, the
     * swipe simply does nothing.
     */
    @SuppressLint("WrongConstant", "PrivateApi")
    fun expand(context: Context): Boolean = try {
        val service = context.getSystemService("statusbar")
        Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(service)
        true
    } catch (e: Throwable) {
        false
    }
}
