package io.github.lukas0923xcv.phonelauncher.safety

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.system.exitProcess

/**
 * Switches the launcher off when it keeps failing, so that a broken build can
 * never leave the phone without a working home screen.
 *
 * Three cases are covered. Crashes with an exception are counted in the
 * handler below. Starts that die before the first frame without an exception
 * (a native crash, the system killing a hung start) are counted in
 * [onHomeStarting]. On Android 11 and newer the system's own record of why
 * the process died is read as well, which also catches native crashes and
 * "not responding" kills that happen after the first frame.
 */
object CrashGuard {

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                onCrash(appContext, error)
            } catch (ignored: Throwable) {
                // The guard must never be the reason the original crash goes unreported.
            }
            if (previous != null) previous.uncaughtException(thread, error) else exitProcess(2)
        }
    }

    private fun onCrash(context: Context, error: Throwable) {
        val state = SafetyState(context)
        val now = System.currentTimeMillis()
        val times = CrashGuardLogic.recordCrash(state.crashTimes, now)
        state.recordCrash(times, stackTraceOf(error), now)
        if (HomeSwitch.isAliasEnabled(context) && CrashGuardLogic.shouldSwitchOff(times, now)) {
            if (HomeSwitch.turnOff(context)) state.markAutoOff(SafetyState.REASON_CRASHES, now)
        }
    }

    /**
     * Call first thing when the home screen starts. Returns false when the
     * launcher has just switched itself off and the caller must finish.
     */
    fun onHomeStarting(context: Context): Boolean {
        val state = SafetyState(context)
        val starts = state.startsWithoutFrame
        val now = System.currentTimeMillis()
        if (HomeSwitch.isAliasEnabled(context)) {
            val reason = when {
                starts >= CrashGuardLogic.MAX_STARTS_WITHOUT_FRAME -> SafetyState.REASON_STARTUP
                CrashGuardLogic.tooManyBadExits(badExitTimes(context), state.switchedOnAt, now) ->
                    SafetyState.REASON_CRASHES
                else -> null
            }
            if (reason != null && HomeSwitch.turnOff(context)) {
                state.markAutoOff(reason, now)
                return false
            }
        }
        state.startsWithoutFrame = starts + 1
        return true
    }

    /** When this app's process recently died from a crash, a native crash or for not responding. */
    private fun badExitTimes(context: Context): List<Long> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return try {
            val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
                .filter {
                    it.reason == ApplicationExitInfo.REASON_CRASH ||
                        it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        it.reason == ApplicationExitInfo.REASON_ANR
                }
                .map { it.timestamp }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Call once the home screen has drawn: this start counts as good. */
    fun onHomeDrawn(context: Context) {
        val state = SafetyState(context)
        if (state.startsWithoutFrame != 0) state.startsWithoutFrame = 0
    }

    private fun stackTraceOf(error: Throwable): String {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        return writer.toString()
    }
}
