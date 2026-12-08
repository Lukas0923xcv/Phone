package io.github.lukas0923xcv.phonelauncher.notify

/**
 * Turns what Android reports when a notification goes away into what the filter learns from it.
 * Swiped away means unwanted, opened means wanted. Everything else says nothing: the app took
 * its notification back, the user cleared all at once, the launcher removed it itself.
 *
 * One exception: a chat app takes its message back by itself once the chat was opened or read
 * elsewhere, and Android then reports no tap. For a message from a person that counts as wanted.
 *
 * A swipe over a bundle of notifications arrives as a swipe of the bundle's summary followed by
 * its members with their own reason. Those members count as swiped too.
 */
class LearnSignal(private val windowMs: Long = 3_000L) {

    enum class Lesson { UNWANTED, WANTED }

    /** Group key to the time its summary was swiped away. */
    private val swipedGroups = HashMap<String, Long>()

    @Synchronized
    fun lessonFor(reason: Int, isSummary: Boolean, groupKey: String?, now: Long, personal: Boolean = false): Lesson? {
        swipedGroups.values.removeAll { now - it > windowMs }
        return when (reason) {
            REASON_CANCEL -> {
                if (!isSummary) return Lesson.UNWANTED
                // The summary itself has no content to learn from.
                if (groupKey != null) swipedGroups[groupKey] = now
                null
            }
            REASON_GROUP_SUMMARY_CANCELED ->
                if (!isSummary && groupKey != null && swipedGroups.containsKey(groupKey)) Lesson.UNWANTED else null
            REASON_CLICK -> if (isSummary) null else Lesson.WANTED
            REASON_APP_CANCEL -> if (personal && !isSummary) Lesson.WANTED else null
            else -> null
        }
    }

    companion object {
        // The values of NotificationListenerService.REASON_CLICK and so on, repeated so this class needs no Android.
        const val REASON_CLICK = 1
        const val REASON_CANCEL = 2
        const val REASON_CANCEL_ALL = 3
        const val REASON_APP_CANCEL = 8
        const val REASON_LISTENER_CANCEL = 10
        const val REASON_GROUP_SUMMARY_CANCELED = 12
    }
}
