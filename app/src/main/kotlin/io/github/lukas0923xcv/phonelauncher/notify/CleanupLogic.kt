package io.github.lukas0923xcv.phonelauncher.notify

/** What the cleanup does with a notification that just arrived. */
enum class CleanupStep { HOLD, REMOVE_BY_RULE, REMOVE_BY_FILTER, ASK_CLAUDE, LEAVE }

/** The decisions of the cleanup without any Android class, so they run in unit tests. */
internal object CleanupLogic {

    const val SYSTEM = "You sort phone notifications for one user."

    /** Claude sees at most this much of a notification's text. */
    const val MAX_TEXT = 600

    /**
     * The order matters: a focus time holds everything of its apps back except login codes, which
     * the user is waiting for right now. Then the rules decide, then the filter on the phone, and
     * Claude is only asked about what is left.
     *
     * [filterChance] gives the filter's chance that the notification is unwanted, or null while
     * the filter is switched off or has not learned enough. [mayAskClaude] is only called when
     * nothing else decided, because asking uses up the hourly budget.
     */
    fun decide(
        facts: NotificationFacts,
        rules: List<NotificationRule>,
        heldByFocus: Boolean,
        filterChance: () -> Double?,
        mayAskClaude: () -> Boolean,
    ): CleanupStep {
        if (heldByFocus && !NotificationJudge.isCode(facts)) return CleanupStep.HOLD
        return when (NotificationJudge.judge(facts, rules)) {
            Verdict.REMOVE -> CleanupStep.REMOVE_BY_RULE
            Verdict.KEEP, Verdict.PROTECTED -> CleanupStep.LEAVE
            Verdict.UNDECIDED -> {
                // A message from a person is never removed on a guess, and never shown to Claude.
                if (NotificationJudge.isPersonal(facts)) return CleanupStep.LEAVE
                val chance = filterChance()
                when {
                    chance != null && chance >= LocalFilter.THRESHOLD -> CleanupStep.REMOVE_BY_FILTER
                    mayAskClaude() -> CleanupStep.ASK_CLAUDE
                    else -> CleanupStep.LEAVE
                }
            }
        }
    }

    /** The question to Claude about one notification. */
    fun prompt(rules: List<NotificationRule>, facts: NotificationFacts): String {
        val guidance = if (rules.isEmpty()) {
            "The user has not set any rules yet."
        } else {
            "The user's rules, in their words:\n" + rules.joinToString("\n") { "- ${it.action}: ${it.note}" }
        }
        return "$guidance\n\nA new notification arrived:\nApp: ${facts.appLabel} (${facts.packageName})\n" +
            "Title: ${facts.title}\nText: ${facts.text.take(MAX_TEXT)}\n\n" +
            "Should it be removed as something the user does not care about (ads, offers, promotions, " +
            "engagement bait, routine noise), or kept? When in doubt, keep it. " +
            "Answer with REMOVE or KEEP on the first line."
    }

    /** Only a clear REMOVE at the start of the answer removes. Anything else keeps. */
    fun saysRemove(answer: String): Boolean = answer.trimStart().uppercase().startsWith("REMOVE")

    /**
     * Whether this app is in Android's list of apps with notification access. The list holds
     * components as "package/class", joined by colons; a class in the app's own package may be
     * shortened to ".Class".
     */
    fun hasAccess(enabledListeners: String?, packageName: String, className: String): Boolean {
        if (enabledListeners.isNullOrEmpty()) return false
        return enabledListeners.split(':').any { entry ->
            val slash = entry.indexOf('/')
            if (slash < 0 || slash + 1 >= entry.length) return@any false
            val entryPackage = entry.substring(0, slash)
            var entryClass = entry.substring(slash + 1)
            if (entryClass.startsWith('.')) entryClass = entryPackage + entryClass
            entryPackage == packageName && entryClass == className
        }
    }
}

/** At most [perHour] questions go to Claude in any hour, which bounds the cost. */
internal class AskBudget(private val perHour: Int) {

    private val asked = ArrayList<Long>()

    /** True when one more question fits, and counts it. [now] is in milliseconds. */
    @Synchronized
    fun take(now: Long): Boolean {
        // Entries from the future come from a clock that was set back. They would block for as long as the jump was.
        asked.removeAll { now - it > HOUR || it > now }
        if (asked.size >= perHour) return false
        asked.add(now)
        return true
    }

    @Synchronized
    fun used(): Int = asked.size

    private companion object {
        const val HOUR = 3_600_000L
    }
}
