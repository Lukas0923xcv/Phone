package io.github.lukas0923xcv.phonelauncher.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationJudgeTest {

    private fun facts(pkg: String, label: String, title: String, text: String) = NotificationFacts(pkg, label, title, text)

    private val removeTemu = NotificationRule(1, NotificationRule.Action.REMOVE, packageName = "com.einnovation.temu", note = "Temu ads")

    @Test
    fun `a matching remove rule removes`() {
        val f = facts("com.einnovation.temu", "Temu", "Flash sale", "Up to 90% off today")
        assertEquals(Verdict.REMOVE, NotificationJudge.judge(f, listOf(removeTemu)))
    }

    @Test
    fun `login codes are protected even against a rule`() {
        val f = facts("com.einnovation.temu", "Temu", "Verification", "Your login code is 482913")
        assertEquals(Verdict.PROTECTED, NotificationJudge.judge(f, listOf(removeTemu)))
        val de = facts("ch.example", "Example", "Anmeldung", "Dein Bestätigungscode: 123 456")
        assertTrue(NotificationJudge.isCode(de))
    }

    @Test
    fun `words inside other words are no code`() {
        // "pin" in "shopping" and "tan" in "instant" once matched.
        val f = facts("com.shop", "Shop", "Instant shopping", "Order 12345 shipped")
        assertFalse(NotificationJudge.isCode(f))
    }

    @Test
    fun `banking apps are protected`() {
        assertTrue(NotificationJudge.isBanking(facts("ch.ubs.mobilebanking", "UBS", "", "")))
        assertTrue(NotificationJudge.isBanking(facts("ch.twint.payment", "TWINT", "", "")))
        assertTrue(NotificationJudge.isBanking(facts("com.example.app", "Raiffeisen Bank", "", "")))
        assertFalse(NotificationJudge.isBanking(facts("com.instagram.android", "Instagram", "", "")))
    }

    @Test
    fun `keep rules win over remove rules`() {
        val keep = NotificationRule(2, NotificationRule.Action.KEEP, packageName = "com.einnovation.temu", titleContains = "delivered")
        val f = facts("com.einnovation.temu", "Temu", "Parcel delivered", "Your parcel is here")
        assertEquals(Verdict.KEEP, NotificationJudge.judge(f, listOf(removeTemu, keep)))
    }

    @Test
    fun `nothing matching stays undecided`() {
        val f = facts("com.whatsapp", "WhatsApp", "Anna", "See you later")
        assertEquals(Verdict.UNDECIDED, NotificationJudge.judge(f, listOf(removeTemu)))
    }

    @Test
    fun `rules survive the trip through JSON`() {
        val back = NotificationRule.listFromJson(NotificationRule.listToJson(listOf(removeTemu)))
        assertEquals(1, back.size)
        assertEquals("com.einnovation.temu", back[0].packageName)
        assertEquals(NotificationRule.Action.REMOVE, back[0].action)
    }
}

class NotificationJudgePersonalTest {

    private fun facts(category: String? = null, messaging: Boolean = false, pkg: String = "com.example", title: String = "Hi", text: String = "there") =
        NotificationFacts(pkg, "Example", title, text, category, messaging)

    @org.junit.Test
    fun `a chat message is personal`() {
        org.junit.Assert.assertTrue(NotificationJudge.isPersonal(facts(category = "msg")))
        org.junit.Assert.assertTrue(NotificationJudge.isPersonal(facts(messaging = true)))
        org.junit.Assert.assertTrue(NotificationJudge.isPersonal(facts(category = "promo", messaging = true)))
    }

    @org.junit.Test
    fun `calls, alarms, reminders and events are personal`() {
        for (category in listOf("call", "missed_call", "voicemail", "alarm", "reminder", "event", "navigation", "transport")) {
            org.junit.Assert.assertTrue(category, NotificationJudge.isPersonal(facts(category = category)))
        }
    }

    @org.junit.Test
    fun `the category is read whatever its case`() {
        org.junit.Assert.assertTrue(NotificationJudge.isPersonal(facts(category = "MSG")))
    }

    @org.junit.Test
    fun `offers, news, mail and uncategorised notifications are not personal`() {
        for (category in listOf("promo", "recommendation", "social", "email", "status", "progress", "service", null, "", "something_new")) {
            org.junit.Assert.assertFalse("$category", NotificationJudge.isPersonal(facts(category = category)))
        }
    }

    @org.junit.Test
    fun `a swiped offer teaches the filter`() {
        org.junit.Assert.assertTrue(NotificationJudge.teaches(facts(category = "promo"), unwanted = true))
        org.junit.Assert.assertTrue(NotificationJudge.teaches(facts(), unwanted = true))
    }

    @org.junit.Test
    fun `a swiped chat message teaches nothing`() {
        org.junit.Assert.assertFalse(NotificationJudge.teaches(facts(category = "msg"), unwanted = true))
        org.junit.Assert.assertFalse(NotificationJudge.teaches(facts(messaging = true), unwanted = true))
    }

    @org.junit.Test
    fun `an opened chat message teaches that it is wanted`() {
        org.junit.Assert.assertTrue(NotificationJudge.teaches(facts(category = "msg"), unwanted = false))
    }

    @org.junit.Test
    fun `login codes teach nothing either way`() {
        val code = facts(title = "Your login code", text = "Use 482913 to sign in")
        org.junit.Assert.assertFalse(NotificationJudge.teaches(code, unwanted = true))
        org.junit.Assert.assertFalse(NotificationJudge.teaches(code, unwanted = false))
    }

    @org.junit.Test
    fun `banking teaches nothing either way`() {
        val bank = facts(pkg = "ch.twint.payment")
        org.junit.Assert.assertFalse(NotificationJudge.teaches(bank, unwanted = true))
        org.junit.Assert.assertFalse(NotificationJudge.teaches(bank, unwanted = false))
    }

    @org.junit.Test
    fun `facts made the old way have no category`() {
        val old = NotificationFacts("com.shop", "Shop", "Sale", "50% off")
        org.junit.Assert.assertNull(old.category)
        org.junit.Assert.assertFalse(old.messaging)
        org.junit.Assert.assertFalse(NotificationJudge.isPersonal(old))
    }
}
