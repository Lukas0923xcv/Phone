package io.github.lukas0923xcv.phonelauncher.home

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent

/**
 * Lets a double tap on the home screen switch the display off.
 *
 * Android only allows an accessibility service to lock the screen in a way
 * that keeps fingerprint and face unlock working. This service does nothing
 * else: it asks for no events and cannot read the screen.
 */
class LockService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        @Volatile
        private var instance: LockService? = null

        /** Whether the user has switched the service on in Android's accessibility settings. */
        val isRunning: Boolean
            get() = instance != null

        /** Locking through this route exists from Android 9 on. */
        val isSupported: Boolean
            get() = Build.VERSION.SDK_INT >= 28

        fun lock(): Boolean {
            if (Build.VERSION.SDK_INT < 28) return false
            return instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
        }

        /** A second way to open the notifications, for phones that refuse the direct call. */
        fun showNotifications(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true
    }
}
