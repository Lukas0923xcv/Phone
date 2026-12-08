package io.github.lukas0923xcv.phonelauncher.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupLogicTest {

    private val remove = NotificationRule.Action.REMOVE
    private val keep = NotificationRule.Action.KEEP

    private fun offer(pkg: String = "com.shop", title: String = "Flash sale", text: String = "Up to 70% off") =
        NotificationFacts(pkg, "Shop", title, text)

    private val chat = NotificationFacts("com.chat", "Chat", "Anna", "See you at eight", "msg", true)
    private val code = NotificationFacts("com.mail", "Mail", "Your code", "Your login code is 482913")
    private val bank = NotificationFacts("ch.zkb.mobile", "ZKB", "Payment", "CHF 20.00 paid")

    /** Counts how often the filter and the budget were asked. */
    private class Probe(private val chance: Double?, private val claude: Boolean) {
        var filterAsked = 0
        var claudeAsked = 0
        fun decide(facts: NotificationFacts, rules: List<NotificationRule> = emptyList(), held: Boolean = false) =
            CleanupLogic.decide(
                facts, rules, held,
                filterChance = { filterAsked++; chance },
                mayAskClaude = { claudeAsked++; claude },
            )
    }

    // The order of the decisions

    @Test
    fun `a focus time holds the notification back before anything else is asked`() {
        val probe = Probe(0.99, true)
        assertEquals(CleanupStep.HOLD, probe.decide(offer(), listOf(NotificationRule(1, remove, "com.shop")), held = true))
        assertEquals(0, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `a focus time holds chat messages and kept apps back too`() {
        assertEquals(CleanupStep.HOLD, Probe(null, false).decide(chat, held = true))
        val kept = listOf(NotificationRule(1, keep, "com.shop"))
        assertEquals(CleanupStep.HOLD, Probe(null, false).decide(offer(), kept, held = true))
    }

    @Test
    fun `a login code passes a focus time`() {
        val probe = Probe(0.99, true)
        assertEquals(CleanupStep.LEAVE, probe.decide(code, held = true))
        assertEquals(0, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `a login code passes a focus time even with a rule that removes the app`() {
        val rules = listOf(NotificationRule(1, remove, "com.mail"))
        assertEquals(CleanupStep.LEAVE, Probe(0.99, true).decide(code, rules, held = true))
    }

    @Test
    fun `a bank in a focus time is held back, since nothing is lost by that`() {
        assertEquals(CleanupStep.HOLD, Probe(null, false).decide(bank, held = true))
    }

    @Test
    fun `a remove rule removes without asking the filter or Claude`() {
        val probe = Probe(0.0, true)
        assertEquals(CleanupStep.REMOVE_BY_RULE, probe.decide(offer(), listOf(NotificationRule(1, remove, "com.shop"))))
        assertEquals(0, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `a keep rule keeps whatever the filter thinks`() {
        val probe = Probe(1.0, true)
        assertEquals(CleanupStep.LEAVE, probe.decide(offer(), listOf(NotificationRule(1, keep, "com.shop"))))
        assertEquals(0, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `a keep rule wins over a remove rule for the same notification`() {
        val rules = listOf(NotificationRule(1, remove, "com.shop"), NotificationRule(2, keep, textContains = "70%"))
        assertEquals(CleanupStep.LEAVE, Probe(1.0, true).decide(offer(), rules))
    }

    @Test
    fun `login codes stay and are shown to nobody`() {
        val probe = Probe(1.0, true)
        assertEquals(CleanupStep.LEAVE, probe.decide(code, listOf(NotificationRule(1, remove, "com.mail"))))
        assertEquals(0, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `banking stays and is shown to nobody`() {
        val probe = Probe(1.0, true)
        assertEquals(CleanupStep.LEAVE, probe.decide(bank, listOf(NotificationRule(1, remove, "ch.zkb.mobile"))))
        assertEquals(0, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `a chat message without a rule stays and is shown to nobody`() {
        val probe = Probe(1.0, true)
        assertEquals(CleanupStep.LEAVE, probe.decide(chat))
        assertEquals(0, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `a rule of the user still removes a chat message`() {
        val rules = listOf(NotificationRule(1, remove, "com.chat", titleContains = "Anna"))
        assertEquals(CleanupStep.REMOVE_BY_RULE, Probe(null, false).decide(chat, rules))
    }

    @Test
    fun `calls, alarms and reminders stay without a rule`() {
        for (category in listOf("call", "missed_call", "alarm", "reminder", "event", "navigation", "sys", "err")) {
            val facts = NotificationFacts("com.any", "Any", "Title", "Text", category)
            val probe = Probe(1.0, true)
            assertEquals(category, CleanupStep.LEAVE, probe.decide(facts))
            assertEquals(category, 0, probe.claudeAsked)
        }
    }

    @Test
    fun `the filter removes at its threshold and above`() {
        assertEquals(CleanupStep.REMOVE_BY_FILTER, Probe(LocalFilter.THRESHOLD, true).decide(offer()))
        assertEquals(CleanupStep.REMOVE_BY_FILTER, Probe(1.0, true).decide(offer()))
    }

    @Test
    fun `the filter removing costs nothing of the budget for Claude`() {
        val probe = Probe(0.99, true)
        probe.decide(offer())
        assertEquals(1, probe.filterAsked)
        assertEquals(0, probe.claudeAsked)
    }

    @Test
    fun `just under the threshold the filter leaves it to Claude`() {
        val probe = Probe(LocalFilter.THRESHOLD - 0.0001, true)
        assertEquals(CleanupStep.ASK_CLAUDE, probe.decide(offer()))
        assertEquals(1, probe.filterAsked)
        assertEquals(1, probe.claudeAsked)
    }

    @Test
    fun `a filter that is off or has not learned enough leaves it to Claude`() {
        assertEquals(CleanupStep.ASK_CLAUDE, Probe(null, true).decide(offer()))
    }

    @Test
    fun `with the filter unsure and Claude off the notification stays`() {
        assertEquals(CleanupStep.LEAVE, Probe(0.5, false).decide(offer()))
        assertEquals(CleanupStep.LEAVE, Probe(null, false).decide(offer()))
    }

    @Test
    fun `a rule that does not match leaves the decision to the filter`() {
        val rules = listOf(NotificationRule(1, remove, "com.other"), NotificationRule(2, keep, titleContains = "invoice"))
        assertEquals(CleanupStep.REMOVE_BY_FILTER, Probe(0.95, false).decide(offer(), rules))
    }

    @Test
    fun `the filter and the budget are asked once at most`() {
        val probe = Probe(0.1, true)
        probe.decide(offer())
        assertEquals(1, probe.filterAsked)
        assertEquals(1, probe.claudeAsked)
    }

    @Test
    fun `an offer category is not personal and goes the normal way`() {
        val promo = NotificationFacts("com.shop", "Shop", "Sale", "Now", "promo")
        assertEquals(CleanupStep.REMOVE_BY_FILTER, Probe(0.95, false).decide(promo))
    }

    @Test
    fun `whatever the inputs, protected notifications are never removed`() {
        val random = java.util.Random(7)
        val all = listOf(code, bank)
        repeat(500) {
            val facts = all[random.nextInt(all.size)]
            val rules = listOf(
                NotificationRule(1, remove, facts.packageName),
                NotificationRule(2, remove, titleContains = facts.title.take(3)),
                NotificationRule(3, remove, textContains = facts.text.take(3)),
            ).shuffled(random).take(random.nextInt(4))
            val step = Probe(random.nextDouble(), random.nextBoolean()).decide(facts, rules, random.nextBoolean())
            assertTrue("$step", step == CleanupStep.LEAVE || step == CleanupStep.HOLD)
        }
    }

    @Test
    fun `whatever the inputs, a chat message is only removed by a rule`() {
        val random = java.util.Random(11)
        repeat(500) {
            val step = Probe(random.nextDouble(), random.nextBoolean()).decide(chat, emptyList(), false)
            assertEquals(CleanupStep.LEAVE, step)
        }
    }

    // The question to Claude

    @Test
    fun `without rules the question says so`() {
        val prompt = CleanupLogic.prompt(emptyList(), offer())
        assertTrue(prompt.startsWith("The user has not set any rules yet.\n\nA new notification arrived:\n"))
    }

    @Test
    fun `the question names the app, its package, the title and the text`() {
        val prompt = CleanupLogic.prompt(emptyList(), offer())
        assertTrue(prompt.contains("App: Shop (com.shop)\nTitle: Flash sale\nText: Up to 70% off\n"))
    }

    @Test
    fun `the question lists the rules in the user's words`() {
        val rules = listOf(
            NotificationRule(1, remove, "com.shop", note = "no offers from shops"),
            NotificationRule(2, keep, textContains = "parcel", note = "parcels matter"),
        )
        val prompt = CleanupLogic.prompt(rules, offer())
        assertTrue(prompt.startsWith("The user's rules, in their words:\n- REMOVE: no offers from shops\n- KEEP: parcels matter\n\n"))
    }

    @Test
    fun `a long text is cut for the question`() {
        val long = "x".repeat(5000)
        val prompt = CleanupLogic.prompt(emptyList(), offer(text = long))
        assertTrue(prompt.contains("Text: " + "x".repeat(CleanupLogic.MAX_TEXT) + "\n"))
        assertFalse(prompt.contains("x".repeat(CleanupLogic.MAX_TEXT + 1)))
    }

    @Test
    fun `a text of exactly the limit is not cut`() {
        val text = "y".repeat(CleanupLogic.MAX_TEXT)
        assertTrue(CleanupLogic.prompt(emptyList(), offer(text = text)).contains("Text: $text\n"))
    }

    @Test
    fun `the question ends by asking for one word and keeping in doubt`() {
        val prompt = CleanupLogic.prompt(emptyList(), offer())
        assertTrue(prompt.contains("When in doubt, keep it."))
        assertTrue(prompt.endsWith("Answer with REMOVE or KEEP on the first line."))
    }

    @Test
    fun `an empty notification still makes a whole question`() {
        val prompt = CleanupLogic.prompt(emptyList(), NotificationFacts("com.x", "X", "", ""))
        assertTrue(prompt.contains("App: X (com.x)\nTitle: \nText: \n\n"))
    }

    // Claude's answer

    @Test
    fun `a clear remove removes`() {
        for (answer in listOf("REMOVE", "remove", "Remove", "  REMOVE", "\n\nREMOVE\nIt is an offer.", "REMOVE. An ad.")) {
            assertTrue(answer, CleanupLogic.saysRemove(answer))
        }
    }

    @Test
    fun `everything else keeps`() {
        val answers = listOf(
            "KEEP", "keep", "", "   ", "\n", "I would REMOVE it", "KEEP, do not REMOVE", "Not sure. REMOVE?",
            "The notification should be removed", "**REMOVE**", "- REMOVE", "\"REMOVE\"",
        )
        for (answer in answers) assertFalse(answer, CleanupLogic.saysRemove(answer))
    }

    // Notification access

    private val pkg = "io.github.lukas0923xcv.phonelauncher"
    private val cls = "io.github.lukas0923xcv.phonelauncher.notify.CleanupService"

    @Test
    fun `no list means no access`() {
        assertFalse(CleanupLogic.hasAccess(null, pkg, cls))
        assertFalse(CleanupLogic.hasAccess("", pkg, cls))
    }

    @Test
    fun `the app alone in the list has access`() {
        assertTrue(CleanupLogic.hasAccess("$pkg/$cls", pkg, cls))
    }

    @Test
    fun `the short form of the class counts`() {
        assertTrue(CleanupLogic.hasAccess("$pkg/.notify.CleanupService", pkg, cls))
    }

    @Test
    fun `the app among others has access`() {
        val list = "com.google.android.projection.gearhead/.notification.Listener:$pkg/$cls:com.nothing.x/com.nothing.x.N"
        assertTrue(CleanupLogic.hasAccess(list, pkg, cls))
    }

    @Test
    fun `other apps in the list give no access`() {
        assertFalse(CleanupLogic.hasAccess("com.other/com.other.Listener:com.more/.L", pkg, cls))
    }

    @Test
    fun `another service of the same app gives no access`() {
        assertFalse(CleanupLogic.hasAccess("$pkg/$pkg.home.LockService", pkg, cls))
        assertFalse(CleanupLogic.hasAccess("$pkg/.notify.CleanupServiceOld", pkg, cls))
    }

    @Test
    fun `the same class in another package gives no access`() {
        assertFalse(CleanupLogic.hasAccess("$pkg.debug/$cls", pkg, cls))
        assertFalse(CleanupLogic.hasAccess("com.other/$cls", pkg, cls))
    }

    @Test
    fun `a debug build with its own package is found by the full class name`() {
        assertTrue(CleanupLogic.hasAccess("$pkg.debug/$cls", "$pkg.debug", cls))
    }

    @Test
    fun `broken entries are skipped`() {
        assertFalse(CleanupLogic.hasAccess(":::", pkg, cls))
        assertFalse(CleanupLogic.hasAccess(pkg, pkg, cls))
        assertFalse(CleanupLogic.hasAccess("$pkg/", pkg, cls))
        assertFalse(CleanupLogic.hasAccess("/$cls", pkg, cls))
        assertTrue(CleanupLogic.hasAccess("::garbage:$pkg/$cls:", pkg, cls))
    }

    @Test
    fun `upper and lower case matter, as they do for Android`() {
        assertFalse(CleanupLogic.hasAccess("$pkg/${cls.lowercase()}", pkg, cls))
        assertFalse(CleanupLogic.hasAccess("${pkg.uppercase()}/$cls", pkg, cls))
    }

    // The hourly budget

    private val hour = 3_600_000L

    @Test
    fun `the budget allows as many questions as it holds`() {
        val budget = AskBudget(3)
        assertTrue(budget.take(1000))
        assertTrue(budget.take(1001))
        assertTrue(budget.take(1002))
        assertFalse(budget.take(1003))
        assertEquals(3, budget.used())
    }

    @Test
    fun `a refused question uses nothing up`() {
        val budget = AskBudget(1)
        assertTrue(budget.take(0))
        repeat(50) { assertFalse(budget.take(10L + it)) }
        assertEquals(1, budget.used())
        assertTrue(budget.take(hour + 1))
    }

    @Test
    fun `a question counts for one hour and not longer`() {
        val budget = AskBudget(1)
        assertTrue(budget.take(5000))
        assertFalse(budget.take(5000 + hour))
        assertTrue(budget.take(5000 + hour + 1))
    }

    @Test
    fun `the hour slides with the clock`() {
        val budget = AskBudget(2)
        assertTrue(budget.take(0))
        assertTrue(budget.take(hour / 2))
        assertFalse(budget.take(hour))
        // The first question is older than an hour now, the second is not.
        assertTrue(budget.take(hour + 1))
        assertFalse(budget.take(hour + 2))
        assertTrue(budget.take(hour + hour / 2 + 1))
    }

    @Test
    fun `a budget of nothing never allows`() {
        val budget = AskBudget(0)
        assertFalse(budget.take(0))
        assertFalse(budget.take(10 * hour))
        assertEquals(0, budget.used())
    }

    @Test
    fun `a clock that was set back does not block the budget`() {
        val budget = AskBudget(2)
        assertTrue(budget.take(10 * hour))
        assertTrue(budget.take(10 * hour + 1))
        assertFalse(budget.take(10 * hour + 2))
        // The phone's clock jumps back by a day.
        assertTrue(budget.take(10 * hour - 24 * hour))
        assertEquals(1, budget.used())
    }

    @Test
    fun `over a whole day never more than the budget goes out in any hour`() {
        val random = java.util.Random(3)
        val budget = AskBudget(40)
        val granted = ArrayList<Long>()
        var now = 0L
        repeat(20_000) {
            now += random.nextInt(9_000)
            if (budget.take(now)) granted.add(now)
        }
        assertTrue(granted.size > 40)
        for ((index, time) in granted.withIndex()) {
            val inHour = granted.subList(0, index + 1).count { time - it <= hour }
            assertTrue("$inHour at $time", inHour <= 40)
        }
    }

    @Test
    fun `the budget holds with many threads asking at once`() {
        val budget = AskBudget(40)
        val granted = java.util.concurrent.atomic.AtomicInteger()
        val threads = (1..8).map {
            Thread { repeat(500) { if (budget.take(1000)) granted.incrementAndGet() } }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(40, granted.get())
    }
}
