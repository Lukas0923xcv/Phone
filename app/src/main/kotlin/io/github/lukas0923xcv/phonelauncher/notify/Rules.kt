package io.github.lukas0923xcv.phonelauncher.notify

import org.json.JSONArray
import org.json.JSONObject

/** What a notification looks like to the rules: plain text, no Android classes, so the rules run in unit tests. */
class NotificationFacts(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    /** What the app says the notification is, in Android's words: "msg", "promo", "email" and so on. */
    val category: String? = null,
    /** True for a chat notification with senders and messages. */
    val messaging: Boolean = false,
)

/**
 * One rule the user set up by chatting with Claude, for example "remove Temu's offers" or "never
 * touch messages from my mother". Every condition that is set has to match. Text conditions
 * ignore case.
 */
class NotificationRule(
    val id: Long,
    val action: Action,
    val packageName: String? = null,
    val appLabel: String? = null,
    val titleContains: String? = null,
    val textContains: String? = null,
    /** The user's own words, shown in the list of rules and given to Claude as guidance. */
    val note: String = "",
) {
    enum class Action { REMOVE, KEEP }

    fun matches(facts: NotificationFacts): Boolean {
        if (packageName == null && titleContains.isNullOrBlank() && textContains.isNullOrBlank()) return false
        if (packageName != null && packageName != facts.packageName) return false
        if (!titleContains.isNullOrBlank() && !facts.title.contains(titleContains, ignoreCase = true)) return false
        if (!textContains.isNullOrBlank() &&
            !facts.text.contains(textContains, ignoreCase = true) &&
            !facts.title.contains(textContains, ignoreCase = true)
        ) {
            return false
        }
        return true
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("action", action.name)
        .putOpt("package", packageName)
        .putOpt("app", appLabel)
        .putOpt("title", titleContains)
        .putOpt("text", textContains)
        .put("note", note)

    companion object {
        fun fromJson(json: JSONObject): NotificationRule? {
            val action = runCatching { Action.valueOf(json.optString("action")) }.getOrNull() ?: return null
            fun opt(name: String) = json.optString(name, "").takeIf { it.isNotBlank() }
            return NotificationRule(
                json.optLong("id"), action, opt("package"), opt("app"), opt("title"), opt("text"), json.optString("note"),
            )
        }

        fun listToJson(rules: List<NotificationRule>): JSONArray = JSONArray().apply { rules.forEach { put(it.toJson()) } }

        fun listFromJson(array: JSONArray?): List<NotificationRule> {
            if (array == null) return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
        }
    }
}

/** The outcome of the rules for one notification. */
enum class Verdict { PROTECTED, KEEP, REMOVE, UNDECIDED }

object NotificationJudge {

    private val CODE_WORDS = Regex(
        """\b(code|codes|otp|tan|pin|2fa|passcode|verification|verify|login|log in|sign in|sign-in|""" +
            """bestätigungscode|sicherheitscode|einmalcode|einmalpasswort|anmeldecode|anmeldung|anmelden|""" +
            """bestätigen|verifizierung)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val CODE_NUMBER = Regex("""(?<![\d.,])\d{4,8}(?![\d.,])|(?<![\d])\d{3}[ -]\d{3}(?![\d])""")

    /** Parts of a package name that mark a bank or a payment app. */
    private val BANK_PARTS = setOf(
        "bank", "banking", "raiffeisen", "ubs", "postfinance", "twint", "revolut", "paypal", "neon", "yuh",
        "zkb", "bcv", "bekb", "lukb", "cler", "migrosbank", "valiant", "n26", "ing", "wise", "transferwise",
        "creditsuisse", "credit_suisse", "sparkasse", "comdirect", "dkb", "klarna", "sumup", "swissquote", "cembra",
        "viseca", "cornercard", "mastercard", "visa", "amex", "zak", "radicant", "bancomat", "acrevis", "wir",
    )

    /**
     * What the apps mark as coming from a person or as something to act on in time. The cleanup
     * never removes these by guessing, neither with the filter on the phone nor by asking Claude,
     * and their text is never sent to Claude. A rule of the user still applies to them.
     */
    private val PERSONAL_CATEGORIES = setOf(
        "msg", "call", "missed_call", "voicemail", "alarm", "reminder", "event", "navigation", "transport",
        "stopwatch", "workout", "location_sharing", "car_emergency", "car_warning", "sys", "err",
    )

    fun isPersonal(facts: NotificationFacts): Boolean =
        facts.messaging || facts.category?.lowercase() in PERSONAL_CATEGORIES

    /**
     * Whether the filter on the phone learns from a swipe ([unwanted]) or a tap on this notification.
     * Login codes and banking teach nothing. A chat message that was swiped away was most likely
     * read, not unwanted, so for those only opening counts.
     */
    fun teaches(facts: NotificationFacts, unwanted: Boolean): Boolean {
        if (isProtected(facts)) return false
        if (unwanted && isPersonal(facts)) return false
        return true
    }

    /** Login codes and banking are never removed, whatever a rule says. */
    fun isProtected(facts: NotificationFacts): Boolean = isCode(facts) || isBanking(facts)

    fun isCode(facts: NotificationFacts): Boolean {
        val all = "${facts.title} ${facts.text}"
        if (!CODE_NUMBER.containsMatchIn(all)) return false
        return CODE_WORDS.containsMatchIn(all)
    }

    fun isBanking(facts: NotificationFacts): Boolean {
        // Whole segments first ("credit_suisse"), then their parts ("my_bank").
        val segments = facts.packageName.lowercase().split('.')
        if (segments.any { it in BANK_PARTS }) return true
        if (segments.any { segment -> segment.split('_').any { it in BANK_PARTS } }) return true
        val label = facts.appLabel.lowercase()
        return label.contains("bank") || label.contains("twint") || label.contains("postfinance")
    }

    /** Keep rules win over remove rules, so "never touch X" always holds. */
    fun judge(facts: NotificationFacts, rules: List<NotificationRule>): Verdict {
        if (isProtected(facts)) return Verdict.PROTECTED
        if (rules.any { it.action == NotificationRule.Action.KEEP && it.matches(facts) }) return Verdict.KEEP
        if (rules.any { it.action == NotificationRule.Action.REMOVE && it.matches(facts) }) return Verdict.REMOVE
        return Verdict.UNDECIDED
    }
}
