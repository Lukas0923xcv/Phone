package io.github.lukas0923xcv.phonelauncher.safety

/** The counting and timing rules of the safety net, free of Android classes so they can be unit tested. */
object CrashGuardLogic {

    /**
     * This many crashes inside [WINDOW_MS] switch the launcher off.
     *
     * Two, because Android steps in after the first one: it forgets that the
     * crashed launcher was the chosen home app and asks again which one to
     * use. A launcher that crashes on every start never gets a third try.
     */
    const val MAX_CRASHES = 2
    const val WINDOW_MS = 5 * 60_000L

    /** This many starts in a row that never got a first frame on screen switch the launcher off. */
    const val MAX_STARTS_WITHOUT_FRAME = 3

    /** Adds a crash at [now] and forgets crashes outside the window. */
    fun recordCrash(previous: List<Long>, now: Long): List<Long> =
        (previous + now).filter { it <= now && now - it <= WINDOW_MS }.takeLast(MAX_CRASHES)

    fun shouldSwitchOff(times: List<Long>, now: Long): Boolean =
        times.count { it <= now && now - it <= WINDOW_MS } >= MAX_CRASHES

    /**
     * Whether the process exits Android reports are reason to switch off:
     * [MAX_CRASHES] bad ones (crash, native crash, not responding) inside the
     * window, all of them after the launcher was last switched on.
     */
    fun tooManyBadExits(badExitTimes: List<Long>, switchedOnAt: Long, now: Long): Boolean =
        badExitTimes.count { it > switchedOnAt && it <= now && now - it <= WINDOW_MS } >= MAX_CRASHES

    /**
     * How long a tap on the Quick Settings tile stays valid. The switch screen normally takes
     * the request within a second. If it never comes up, a later visit to it must not switch
     * the launcher on out of the blue.
     */
    const val SWITCH_ON_REQUEST_MS = 30_000L

    /** A request from the future does not count: the clock was set back, and its real age is unknown. */
    fun isRequestFresh(askedAt: Long, now: Long): Boolean = askedAt in (now - SWITCH_ON_REQUEST_MS)..now

    fun parseTimes(text: String?): List<Long> =
        text.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }

    fun formatTimes(times: List<Long>): String = times.joinToString(",")
}
