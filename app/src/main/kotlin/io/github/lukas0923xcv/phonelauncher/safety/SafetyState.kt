package io.github.lukas0923xcv.phonelauncher.safety

import android.annotation.SuppressLint
import android.content.Context

/**
 * What the safety net remembers between process starts. Every write is
 * synchronous: most of them happen while the process is going down.
 */
@SuppressLint("ApplySharedPref")
class SafetyState(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    val crashTimes: List<Long>
        get() = CrashGuardLogic.parseTimes(prefs.getString(KEY_CRASH_TIMES, null))

    val lastCrashTrace: String?
        get() = prefs.getString(KEY_LAST_TRACE, null)

    val lastCrashAt: Long
        get() = prefs.getLong(KEY_LAST_CRASH_AT, 0)

    fun recordCrash(times: List<Long>, trace: String, now: Long) {
        prefs.edit()
            .putString(KEY_CRASH_TIMES, CrashGuardLogic.formatTimes(times))
            .putString(KEY_LAST_TRACE, trace.take(MAX_TRACE_LENGTH))
            .putLong(KEY_LAST_CRASH_AT, now)
            .commit()
    }

    var startsWithoutFrame: Int
        get() = prefs.getInt(KEY_STARTS, 0)
        set(value) {
            prefs.edit().putInt(KEY_STARTS, value).commit()
        }

    /** True from the moment the launcher is switched on until the user confirms that it works. */
    var pendingConfirmation: Boolean
        get() = prefs.getBoolean(KEY_PENDING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PENDING, value).commit()
        }

    /**
     * True once the home screen has been in front since the launcher was last
     * switched on. The switch screen uses it to tell a switch-on that still has
     * to show the home screen from a later visit by the user.
     */
    var homeSeenSinceSwitchOn: Boolean
        get() = prefs.getBoolean(KEY_HOME_SEEN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HOME_SEEN, value).commit()
        }

    /**
     * The Quick Settings tile asks for the launcher to be switched on. Android's question can
     * only be shown by an activity, so the tile leaves the request here and opens the switch
     * screen, which takes it. The request sits in this app's private storage, where no other
     * app can put one.
     */
    fun requestSwitchOn(now: Long) {
        prefs.edit().putLong(KEY_SWITCH_ON_REQUEST, now).commit()
    }

    fun cancelSwitchOnRequest() {
        if (prefs.contains(KEY_SWITCH_ON_REQUEST)) prefs.edit().remove(KEY_SWITCH_ON_REQUEST).commit()
    }

    /** Whether the tile has just asked. The request is used up by this call, whatever the answer. */
    fun takeSwitchOnRequest(now: Long): Boolean {
        val askedAt = prefs.getLong(KEY_SWITCH_ON_REQUEST, 0)
        if (askedAt == 0L) return false
        prefs.edit().remove(KEY_SWITCH_ON_REQUEST).commit()
        return CrashGuardLogic.isRequestFresh(askedAt, now)
    }

    /** When the user last switched the launcher on. Failures before that moment no longer count. */
    val switchedOnAt: Long
        get() = prefs.getLong(KEY_SWITCHED_ON_AT, 0)

    /** Why the launcher last switched itself off: one of the REASON constants, or null. */
    val autoOffReason: String?
        get() = prefs.getString(KEY_AUTO_OFF_REASON, null)

    val autoOffAt: Long
        get() = prefs.getLong(KEY_AUTO_OFF_AT, 0)

    fun markAutoOff(reason: String, now: Long) {
        prefs.edit()
            .putString(KEY_AUTO_OFF_REASON, reason)
            .putLong(KEY_AUTO_OFF_AT, now)
            .putBoolean(KEY_PENDING, false)
            .putInt(KEY_STARTS, 0)
            .commit()
    }

    /** Called when the user switches the launcher on by hand: old incidents no longer count. */
    fun resetForSwitchOn(now: Long) {
        prefs.edit()
            .putLong(KEY_SWITCHED_ON_AT, now)
            .remove(KEY_AUTO_OFF_REASON)
            .remove(KEY_AUTO_OFF_AT)
            .remove(KEY_CRASH_TIMES)
            .putInt(KEY_STARTS, 0)
            .putBoolean(KEY_PENDING, true)
            .putBoolean(KEY_HOME_SEEN, false)
            .commit()
    }

    companion object {
        const val FILE = "safety"

        const val REASON_CRASHES = "crashes"
        const val REASON_STARTUP = "startup"
        const val REASON_NOT_CONFIRMED = "not_confirmed"

        private const val KEY_CRASH_TIMES = "crash_times"
        private const val KEY_LAST_TRACE = "last_trace"
        private const val KEY_LAST_CRASH_AT = "last_crash_at"
        private const val KEY_STARTS = "starts_without_frame"
        private const val KEY_PENDING = "pending_confirmation"
        private const val KEY_HOME_SEEN = "home_seen_since_switch_on"
        private const val KEY_AUTO_OFF_REASON = "auto_off_reason"
        private const val KEY_AUTO_OFF_AT = "auto_off_at"
        private const val KEY_SWITCHED_ON_AT = "switched_on_at"
        private const val KEY_SWITCH_ON_REQUEST = "switch_on_request"
        private const val MAX_TRACE_LENGTH = 12_000
    }
}
