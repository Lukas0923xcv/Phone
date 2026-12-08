package io.github.lukas0923xcv.phonelauncher.notify

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRuleTest {

    private val remove = NotificationRule.Action.REMOVE
    private val keep = NotificationRule.Action.KEEP

    private fun facts(pkg: String = "com.shop", title: String = "Flash sale", text: String = "Up to 70% off") =
        NotificationFacts(pkg, "Shop", title, text)

    // Matching

    @Test
    fun `a rule for an app matches everything from that app`() {
        val rule = NotificationRule(1, remove, packageName = "com.shop")
        assertTrue(rule.matches(facts()))
        assertTrue(rule.matches(facts(title = "", text = "")))
    }

    @Test
    fun `a rule for an app matches no other app`() {
        val rule = NotificationRule(1, remove, packageName = "com.shop")
        assertFalse(rule.matches(facts(pkg = "com.shop.other")))
        assertFalse(rule.matches(facts(pkg = "com.Shop")))
        assertFalse(rule.matches(facts(pkg = "")))
    }

    @Test
    fun `a rule without any condition matches nothing`() {
        assertFalse(NotificationRule(1, remove).matches(facts()))
        assertFalse(NotificationRule(1, remove, titleContains = "", textContains = "  ").matches(facts()))
    }

    @Test
    fun `a rule with only the app's name matches nothing`() {
        // The name is for showing the rule. Two apps can carry the same name.
        assertFalse(NotificationRule(1, remove, appLabel = "Shop").matches(facts()))
    }

    @Test
    fun `the title is matched whatever the case`() {
        val rule = NotificationRule(1, remove, titleContains = "SALE")
        assertTrue(rule.matches(facts(title = "Flash sale today")))
        assertFalse(rule.matches(facts(title = "Parcel delivered")))
    }

    @Test
    fun `a title condition does not look at the text`() {
        val rule = NotificationRule(1, remove, titleContains = "sale")
        assertFalse(rule.matches(facts(title = "Hello", text = "sale")))
    }

    @Test
    fun `a text condition looks at the text and the title`() {
        val rule = NotificationRule(1, remove, textContains = "sale")
        assertTrue(rule.matches(facts(title = "Hello", text = "Big SALE")))
        assertTrue(rule.matches(facts(title = "Flash sale", text = "Hello")))
        assertFalse(rule.matches(facts(title = "Hello", text = "there")))
    }

    @Test
    fun `every condition that is set has to match`() {
        val rule = NotificationRule(1, remove, packageName = "com.shop", titleContains = "sale", textContains = "70%")
        assertTrue(rule.matches(facts()))
        assertFalse(rule.matches(facts(pkg = "com.other")))
        assertFalse(rule.matches(facts(title = "Parcel")))
        assertFalse(rule.matches(facts(text = "Up to 50% off")))
    }

    @Test
    fun `a rule without an app matches any app`() {
        val rule = NotificationRule(1, remove, textContains = "70% off")
        assertTrue(rule.matches(facts(pkg = "com.a")))
        assertTrue(rule.matches(facts(pkg = "com.b")))
    }

    @Test
    fun `special characters in a condition are plain text`() {
        val rule = NotificationRule(1, remove, textContains = "(50%) .* [x]")
        assertTrue(rule.matches(facts(text = "now (50%) .* [x] off")))
        assertFalse(rule.matches(facts(text = "now 50% anything x off")))
    }

    @Test
    fun `umlauts are matched whatever the case`() {
        val rule = NotificationRule(1, remove, titleContains = "ÜBERRASCHUNG")
        assertTrue(rule.matches(facts(title = "Eine überraschung für dich")))
    }

    // JSON

    @Test
    fun `a full rule survives the trip through JSON`() {
        val rule = NotificationRule(42, keep, "com.shop", "Shop", "delivered", "parcel", "never touch parcels")
        val back = NotificationRule.fromJson(JSONObject(rule.toJson().toString()))!!
        assertEquals(42L, back.id)
        assertEquals(keep, back.action)
        assertEquals("com.shop", back.packageName)
        assertEquals("Shop", back.appLabel)
        assertEquals("delivered", back.titleContains)
        assertEquals("parcel", back.textContains)
        assertEquals("never touch parcels", back.note)
    }

    @Test
    fun `conditions that are not set are left out of the JSON`() {
        val json = NotificationRule(1, remove, packageName = "com.shop").toJson()
        assertFalse(json.has("title"))
        assertFalse(json.has("text"))
        assertFalse(json.has("app"))
        val back = NotificationRule.fromJson(json)!!
        assertNull(back.titleContains)
        assertNull(back.textContains)
        assertNull(back.appLabel)
    }

    @Test
    fun `a rule with an unknown action is dropped`() {
        assertNull(NotificationRule.fromJson(JSONObject("""{"id":1,"action":"EXPLODE","package":"com.shop"}""")))
        assertNull(NotificationRule.fromJson(JSONObject("""{"id":1,"package":"com.shop"}""")))
        assertNull(NotificationRule.fromJson(JSONObject("""{"id":1,"action":"remove","package":"com.shop"}""")))
    }

    @Test
    fun `blank conditions in the JSON count as not set`() {
        val back = NotificationRule.fromJson(JSONObject("""{"id":1,"action":"REMOVE","package":"  ","title":""}"""))!!
        assertNull(back.packageName)
        assertNull(back.titleContains)
        assertFalse(back.matches(facts()))
    }

    @Test
    fun `a list keeps its order and drops what is broken`() {
        val array = JSONArray(
            """[{"id":1,"action":"REMOVE","package":"a"},"junk",{"id":2,"action":"NOPE"},17,null,{"id":3,"action":"KEEP","package":"c"}]""",
        )
        val rules = NotificationRule.listFromJson(array)
        assertEquals(listOf(1L, 3L), rules.map { it.id })
    }

    @Test
    fun `no list is an empty list`() {
        assertTrue(NotificationRule.listFromJson(null).isEmpty())
        assertTrue(NotificationRule.listFromJson(JSONArray()).isEmpty())
    }

    @Test
    fun `many rules survive the trip through JSON`() {
        val rules = (1..200L).map { NotificationRule(it, if (it % 2 == 0L) keep else remove, packageName = "com.app$it", note = "note $it") }
        val back = NotificationRule.listFromJson(JSONArray(NotificationRule.listToJson(rules).toString()))
        assertEquals(rules.map { it.id }, back.map { it.id })
        assertEquals(rules.map { it.action }, back.map { it.action })
        assertEquals(rules.map { it.note }, back.map { it.note })
    }

    // Judging

    @Test
    fun `without rules nothing is decided`() {
        assertEquals(Verdict.UNDECIDED, NotificationJudge.judge(facts(), emptyList()))
    }

    @Test
    fun `a keep rule keeps`() {
        assertEquals(Verdict.KEEP, NotificationJudge.judge(facts(), listOf(NotificationRule(1, keep, packageName = "com.shop"))))
    }

    @Test
    fun `the order of the rules does not matter`() {
        val a = NotificationRule(1, remove, packageName = "com.shop")
        val b = NotificationRule(2, keep, packageName = "com.shop", titleContains = "sale")
        assertEquals(Verdict.KEEP, NotificationJudge.judge(facts(), listOf(a, b)))
        assertEquals(Verdict.KEEP, NotificationJudge.judge(facts(), listOf(b, a)))
    }

    @Test
    fun `a keep rule that does not match leaves the remove rule in force`() {
        val a = NotificationRule(1, remove, packageName = "com.shop")
        val b = NotificationRule(2, keep, packageName = "com.shop", titleContains = "delivered")
        assertEquals(Verdict.REMOVE, NotificationJudge.judge(facts(), listOf(a, b)))
    }

    @Test
    fun `a login code is protected even against a rule that removes everything from the app`() {
        val rule = NotificationRule(1, remove, packageName = "com.shop")
        val code = facts(title = "Shop", text = "Your verification code is 482913")
        assertEquals(Verdict.PROTECTED, NotificationJudge.judge(code, listOf(rule)))
    }

    @Test
    fun `a bank is protected even against a rule`() {
        val rule = NotificationRule(1, remove, packageName = "ch.postfinance.android")
        assertEquals(Verdict.PROTECTED, NotificationJudge.judge(facts(pkg = "ch.postfinance.android"), listOf(rule)))
    }

    // Codes

    private fun code(title: String, text: String) = NotificationJudge.isCode(NotificationFacts("p", "", title, text))

    @Test
    fun `login codes in English are found`() {
        assertTrue(code("Google", "G-482913 is your Google verification code."))
        assertTrue(code("Your code", "1234"))
        assertTrue(code("", "Use 482 913 to log in"))
        assertTrue(code("", "Use 482-913 to sign in"))
        assertTrue(code("", "Your OTP is 48291357"))
        assertTrue(code("2FA", "482913"))
        assertTrue(code("", "PIN: 4829"))
    }

    @Test
    fun `login codes in German are found`() {
        assertTrue(code("", "Dein Bestätigungscode lautet 482913"))
        assertTrue(code("", "Ihr Sicherheitscode: 482913"))
        assertTrue(code("Anmeldung", "482913"))
        assertTrue(code("", "Einmalpasswort 482913"))
        assertTrue(code("", "Zum Bestätigen 482913 eingeben"))
    }

    @Test
    fun `a code word without a number is no code`() {
        assertFalse(code("Login", "Somebody signed in to your account"))
        assertFalse(code("", "Verify your email address"))
    }

    @Test
    fun `a number without a code word is no code`() {
        assertFalse(code("Order 482913", "Your parcel was shipped"))
        assertFalse(code("", "Call 0791234567"))
    }

    @Test
    fun `a price next to a code word is no code`() {
        assertFalse(code("Login bonus", "CHF 1299.00 for you"))
        assertFalse(code("Login bonus", "1,299 points"))
    }

    @Test
    fun `numbers too short or too long are no code`() {
        assertFalse(code("Code", "123"))
        assertFalse(code("Code", "123456789"))
    }

    @Test
    fun `code words are found whatever the case`() {
        assertTrue(code("", "VERIFICATION 482913"))
        assertTrue(code("", "Login Code 482913"))
    }

    // Banks

    private fun bank(pkg: String, label: String = "") = NotificationJudge.isBanking(NotificationFacts(pkg, label, "", ""))

    @Test
    fun `Swiss banks and payment apps are found by their package`() {
        for (pkg in listOf(
            "ch.postfinance.android", "ch.raiffeisen.android", "com.ubs.swidKXJ.android", "ch.zkb.slv.mobile.client.android",
            "ch.twint.payment", "com.revolut.revolut", "com.paypal.android.p2pmobile", "ch.neon.app", "com.yuh.app",
            "de.number26.android.n26", "com.transferwise.android", "com.klarna.android",
        )) {
            assertTrue(pkg, bank(pkg))
        }
    }

    @Test
    fun `a bank is found by its name when the package does not say`() {
        assertTrue(bank("com.example.app", "Alternative Bank Schweiz"))
        assertTrue(bank("com.example.app", "TWINT"))
        assertTrue(bank("com.example.app", "PostFinance"))
        assertTrue(bank("com.example.app", "Kantonalbank"))
    }

    @Test
    fun `apps that only sound like a bank are not one`() {
        assertFalse(bank("com.booking", "Booking.com"))
        assertFalse(bank("com.whatsapp", "WhatsApp"))
        assertFalse(bank("com.instagram.android", "Instagram"))
        assertFalse(bank("com.spotify.music", "Spotify"))
        assertFalse(bank("com.zalando.shopping", "Zalando"))
    }

    @Test
    fun `the package is read whatever the case and with underscores`() {
        assertTrue(bank("CH.TWINT.Payment"))
        assertTrue(bank("com.example.credit_suisse"))
        assertTrue(bank("com.example.my_bank"))
    }
}
