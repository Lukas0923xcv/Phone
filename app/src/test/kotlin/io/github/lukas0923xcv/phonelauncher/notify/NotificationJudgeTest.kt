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
