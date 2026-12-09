package io.github.lukas0923xcv.phonelauncher.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeClient
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeData
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeEndpoint
import io.github.lukas0923xcv.phonelauncher.launcherApp
import org.json.JSONArray
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cleans up notifications by the user's rules. Android starts this service once the user has
 * granted notification access; it does nothing while the cleanup is switched off in the launcher
 * settings. Notifications that cannot be swiped away (calls, music, navigation, downloads) are
 * never touched, and neither are login codes and banking.
 */
class CleanupService : NotificationListenerService() {

    /** For calls to Claude, which can take seconds. */
    private val worker = Executors.newSingleThreadExecutor()

    /**
     * Android calls this service on the main thread, which the home screen shares. Reading the
     * rules and writing the list of removed notifications happen here instead.
     */
    private val local = Executors.newSingleThreadExecutor()

    private val signal = LearnSignal()

    override fun onListenerConnected() {
        current = WeakReference(this)
    }

    override fun onListenerDisconnected() {
        if (current?.get() === this) current = null
        // Android cut the connection, for example after an update of the app. Ask for it back.
        try {
            requestRebind(ComponentName(this, CleanupService::class.java))
        } catch (e: Exception) {
            Log.w(TAG, "cannot ask for the notification connection again", e)
        }
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        worker.shutdownNow()
        local.shutdownNow()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != packageName && sbn.isClearable) seen.incrementAndGet()
        if (!launcherApp.prefs.cleanupEnabled) return
        try {
            local.execute { handle(sbn) }
        } catch (e: Exception) {
            // The service is shutting down.
        }
    }

    /**
     * Learns from what the user does with a notification: swiped away means unwanted, opened
     * means wanted. Clearing all at once says nothing about a single one and is not used.
     */
    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        if (sbn.packageName == packageName || !sbn.isClearable) return
        val isSummary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        val now = SystemClock.elapsedRealtime()
        // Reading the notification costs little, and whether it is a message decides what its going means.
        val personal = isMessage(sbn.notification)
        val lesson = signal.lessonFor(reason, isSummary, sbn.groupKey, now, personal) ?: return
        if (lesson == LearnSignal.Lesson.UNWANTED) swiped.incrementAndGet() else opened.incrementAndGet()
        val app = launcherApp
        if (!app.prefs.cleanupEnabled || !app.prefs.localFilter) return
        try {
            local.execute {
                val facts = factsOf(this, sbn)
                val unwanted = lesson == LearnSignal.Lesson.UNWANTED
                if (NotificationJudge.teaches(facts, unwanted)) app.localFilter.learn(facts, unwanted)
            }
        } catch (e: Exception) {
            // The service is shutting down.
        }
    }

    private fun handle(sbn: StatusBarNotification) {
        val app = launcherApp
        if (sbn.packageName == packageName || !sbn.isClearable) return
        // A group summary goes away by itself with its last child.
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val facts = factsOf(this, sbn)

        val held = activeFocus(app.claude.focusTimes(), sbn.packageName)
        val step = CleanupLogic.decide(
            facts, app.claude.rules(), heldByFocus = held != null,
            filterChance = {
                if (app.prefs.localFilter && app.localFilter.isReady()) app.localFilter.unwantedChance(facts) else null
            },
            mayAskClaude = { app.prefs.askClaudeAboutUnknown && budget.take(System.currentTimeMillis()) },
        )
        when (step) {
            CleanupStep.HOLD -> hold(sbn, facts, held ?: return)
            CleanupStep.REMOVE_BY_RULE -> remove(sbn, facts, "rule")
            CleanupStep.REMOVE_BY_FILTER -> remove(sbn, facts, "filter")
            CleanupStep.ASK_CLAUDE -> askClaude(sbn, facts)
            CleanupStep.LEAVE -> {}
        }
    }

    private fun hold(sbn: StatusBarNotification, facts: NotificationFacts, minutes: Int) {
        try {
            snoozeNotification(sbn.key, minutes.toLong() * 60_000L)
            log(launcherApp.claude, sbn, facts, "focus")
        } catch (e: Exception) {
            Log.w(TAG, "cannot hold back ${sbn.key}", e)
        }
    }

    private fun remove(sbn: StatusBarNotification, facts: NotificationFacts, reason: String) {
        try {
            sbn.notification.contentIntent?.let { intents[sbn.key] = it }
            cancelNotification(sbn.key)
            log(launcherApp.claude, sbn, facts, reason)
        } catch (e: Exception) {
            Log.w(TAG, "cannot remove ${sbn.key}", e)
        }
    }

    private fun askClaude(sbn: StatusBarNotification, facts: NotificationFacts) {
        val app = launcherApp
        val key = app.apiKey.read() ?: return
        worker.execute {
            try {
                val prompt = CleanupLogic.prompt(app.claude.rules(), facts)
                val messages = JSONArray().put(ClaudeClient.userText(prompt))
                val answer = ClaudeClient.textOf(
                    ClaudeClient(key, ClaudeEndpoint.of(this))
                        .send(ClaudeClient.Model.FAST, CleanupLogic.SYSTEM, messages),
                )
                if (CleanupLogic.saysRemove(answer)) {
                    val still = activeNotifications?.firstOrNull { it.key == sbn.key } ?: return@execute
                    remove(still, facts, "claude")
                }
            } catch (e: Exception) {
                // No connection or no credit: the notification simply stays.
                Log.w(TAG, "Claude could not sort a notification", e)
            }
        }
    }

    private fun log(data: ClaudeData, sbn: StatusBarNotification, facts: NotificationFacts, reason: String) {
        data.addCleaned(
            ClaudeData.Cleaned(
                System.currentTimeMillis(), sbn.key, sbn.packageName, facts.appLabel, facts.title, facts.text, reason,
            ),
        )
    }

    companion object {
        private const val TAG = "PhoneLauncher"
        private const val MESSAGING_TEMPLATE = "android.app.Notification\$MessagingStyle"

        /** At most this many notifications go to Claude per hour, which bounds the cost. */
        private const val MAX_ASKED_PER_HOUR = 40

        @Volatile
        private var current: WeakReference<CleanupService>? = null
        private val budget = AskBudget(MAX_ASKED_PER_HOUR)

        /**
         * Tap targets of cleaned-up notifications, for as long as this process lives. As many as
         * the list of removed notifications holds, so every one listed there keeps its own.
         */
        val intents = RecentMap<PendingIntent>(ClaudeData.MAX_CLEANED)

        val isConnected: Boolean get() = current?.get() != null

        /** Counted since the app started, for the status line in the settings. */
        val seen = AtomicInteger()
        val swiped = AtomicInteger()
        val opened = AtomicInteger()

        /**
         * Asks Android to connect the service when notification access is granted but the service is
         * not running, which can happen after an update of the app.
         */
        fun ensureConnected(context: Context) {
            if (isConnected || !hasAccess(context)) return
            try {
                requestRebind(ComponentName(context, CleanupService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "cannot ask for the notification connection", e)
            }
        }

        /** The notifications showing right now, or null without notification access. */
        fun activeFacts(): List<NotificationFacts>? {
            val service = current?.get() ?: return null
            return try {
                service.activeNotifications.orEmpty()
                    .filter { it.packageName != service.packageName }
                    .map { factsOf(service, it) }
            } catch (e: Exception) {
                null
            }
        }

        fun hasAccess(context: Context): Boolean = CleanupLogic.hasAccess(
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners"),
            context.packageName, CleanupService::class.java.name,
        )

        /** Minutes until the focus time that holds this app back ends, or null. */
        fun activeFocus(list: List<FocusTime>, packageName: String): Int? {
            val (day, minute) = FocusClock.dayMinute()
            return FocusClock.activeFocus(list, packageName, day, minute)
        }

        /** Packages that active focus times hide right now. */
        fun hiddenByFocus(list: List<FocusTime>): Set<String> {
            val (day, minute) = FocusClock.dayMinute()
            return FocusClock.hidden(list, day, minute)
        }

        /** Minutes until the next start or end of a focus time, or null when there are none. */
        fun minutesToNextFocusChange(list: List<FocusTime>): Int? =
            FocusClock.minutesToNextChange(list, FocusClock.dayMinute().second)

        private fun factsOf(context: Context, sbn: StatusBarNotification): NotificationFacts {
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString().orEmpty()
            val label = try {
                context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(sbn.packageName, 0))
                    .toString()
            } catch (e: Exception) {
                sbn.packageName
            }
            return NotificationFacts(
                sbn.packageName, label, title, text, sbn.notification.category, hasMessages(sbn.notification),
            )
        }

        private fun hasMessages(notification: Notification): Boolean {
            val extras = notification.extras
            return extras.getString(Notification.EXTRA_TEMPLATE) == MESSAGING_TEMPLATE ||
                extras.containsKey(Notification.EXTRA_MESSAGES)
        }

        /** A message from a person, by what the app says about its notification. */
        private fun isMessage(notification: Notification): Boolean =
            hasMessages(notification) || notification.category == Notification.CATEGORY_MESSAGE
    }
}
