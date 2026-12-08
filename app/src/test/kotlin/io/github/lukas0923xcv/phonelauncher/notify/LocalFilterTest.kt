package io.github.lukas0923xcv.phonelauncher.notify

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class LocalFilterTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun shop(n: Int) = NotificationFacts("com.shop", "Shop", "Flash sale $n", "Up to 70% off today only")
    private fun chat(n: Int) = NotificationFacts("com.chat", "Chat", "Anna", "Are we still meeting at $n?")

    private fun trained(file: File? = null) = LocalFilter(file).also { filter ->
        repeat(12) { filter.learn(shop(it), unwanted = true) }
        repeat(12) { filter.learn(chat(it), unwanted = false) }
    }

    @Test
    fun `it decides nothing before it has seen enough`() {
        val filter = LocalFilter(null)
        repeat(3) { filter.learn(shop(it), unwanted = true) }
        assertFalse(filter.isReady())
    }

    @Test
    fun `it learns what the user swipes away and what they open`() {
        val filter = trained()
        assertTrue(filter.isReady())
        assertTrue(filter.unwantedChance(shop(99)) > LocalFilter.THRESHOLD)
        assertTrue(filter.unwantedChance(chat(99)) < 0.1)
    }

    @Test
    fun `a new filter has learned nothing`() {
        val filter = LocalFilter(null)
        assertEquals(0, filter.learnedCount())
        assertFalse(filter.isReady())
        assertEquals(0.5, filter.unwantedChance(shop(1)), 0.0)
    }

    @Test
    fun `every lesson is counted`() {
        val filter = LocalFilter(null)
        filter.learn(shop(1), unwanted = true)
        assertEquals(1, filter.learnedCount())
        filter.learn(chat(1), unwanted = false)
        assertEquals(2, filter.learnedCount())
        filter.learn(shop(1), unwanted = true)
        assertEquals(3, filter.learnedCount())
    }

    @Test
    fun `a heavier lesson counts as many`() {
        val filter = LocalFilter(null)
        filter.learn(shop(1), unwanted = true, weight = 3)
        assertEquals(3, filter.learnedCount())
        filter.learn(shop(1), unwanted = true, weight = 0)
        assertEquals(3, filter.learnedCount())
    }

    @Test
    fun `it needs enough of both kinds`() {
        val filter = LocalFilter(null)
        repeat(LocalFilter.MIN_EACH) { filter.learn(shop(it), unwanted = true) }
        repeat(LocalFilter.MIN_EACH - 1) { filter.learn(chat(it), unwanted = false) }
        assertFalse(filter.isReady())
        filter.learn(chat(99), unwanted = false)
        assertTrue(filter.isReady())
    }

    @Test
    fun `only swipes never make it ready`() {
        val filter = LocalFilter(null)
        repeat(500) { filter.learn(shop(it), unwanted = true) }
        assertFalse(filter.isReady())
        assertEquals(0.5, filter.unwantedChance(shop(1)), 0.0)
    }

    @Test
    fun `only taps never make it ready`() {
        val filter = LocalFilter(null)
        repeat(500) { filter.learn(chat(it), unwanted = false) }
        assertFalse(filter.isReady())
        assertEquals(0.5, filter.unwantedChance(chat(1)), 0.0)
    }

    @Test
    fun `the chance is always between zero and one`() {
        val filter = trained()
        val long = NotificationFacts("com.shop", "Shop", "sale ".repeat(2000), "off today only ".repeat(2000))
        for (facts in listOf(shop(1), chat(1), long, NotificationFacts("", "", "", ""))) {
            val chance = filter.unwantedChance(facts)
            assertTrue("$chance", chance in 0.0..1.0)
            assertFalse(chance.isNaN())
        }
    }

    @Test
    fun `an app it has never seen is not removed`() {
        val filter = trained()
        val unknown = NotificationFacts("org.unknown", "Unknown", "Zebra", "Quokka wombat")
        assertTrue(filter.unwantedChance(unknown) < LocalFilter.THRESHOLD)
    }

    @Test
    fun `it knows an app by where the notification comes from`() {
        val filter = trained()
        val newWords = NotificationFacts("com.shop", "Shop", "Zebra", "Quokka wombat")
        assertTrue(filter.unwantedChance(newWords) > 0.5)
    }

    @Test
    fun `an app the user both opens and swipes stays undecided`() {
        val filter = LocalFilter(null)
        repeat(20) {
            filter.learn(shop(it), unwanted = true)
            filter.learn(shop(it), unwanted = false)
        }
        assertTrue(filter.isReady())
        assertTrue(filter.unwantedChance(shop(99)) < LocalFilter.THRESHOLD)
    }

    @Test
    fun `the words tell offers and parcels of one app apart`() {
        val filter = LocalFilter(null)
        repeat(15) { filter.learn(NotificationFacts("com.shop", "Shop", "Flash sale", "Coupons and discounts for you"), unwanted = true) }
        repeat(15) { filter.learn(NotificationFacts("com.shop", "Shop", "Parcel update", "Your order was delivered"), unwanted = false) }
        val offer = filter.unwantedChance(NotificationFacts("com.shop", "Shop", "Flash sale", "More coupons and discounts"))
        val parcel = filter.unwantedChance(NotificationFacts("com.shop", "Shop", "Parcel update", "Your order is on its way"))
        assertTrue("$offer", offer > 0.9)
        assertTrue("$parcel", parcel < 0.1)
    }

    @Test
    fun `forgetting starts over`() {
        val filter = trained()
        filter.forget()
        assertEquals(0, filter.learnedCount())
        assertFalse(filter.isReady())
        assertEquals(0.5, filter.unwantedChance(shop(1)), 0.0)
    }

    @Test
    fun `it can learn again after forgetting`() {
        val filter = trained()
        filter.forget()
        filter.learn(shop(1), unwanted = true)
        assertEquals(1, filter.learnedCount())
    }

    // The file

    @Test
    fun `what it learned is still there after a restart`() {
        val file = File(folder.root, "filter.json")
        val before = trained(file)
        val after = LocalFilter(file)
        assertEquals(24, after.learnedCount())
        assertTrue(after.isReady())
        assertEquals(before.unwantedChance(shop(99)), after.unwantedChance(shop(99)), 1e-12)
        assertEquals(before.unwantedChance(chat(99)), after.unwantedChance(chat(99)), 1e-12)
    }

    @Test
    fun `every lesson is written at once`() {
        val file = File(folder.root, "filter.json")
        LocalFilter(file).learn(shop(1), unwanted = true)
        assertEquals(1, LocalFilter(file).learnedCount())
    }

    @Test
    fun `the folder is made when it is missing`() {
        val file = File(folder.root, "a/b/filter.json")
        LocalFilter(file).learn(shop(1), unwanted = true)
        assertTrue(file.exists())
    }

    @Test
    fun `no half-written file is left behind`() {
        val file = File(folder.root, "filter.json")
        trained(file)
        assertEquals(listOf("filter.json"), folder.root.list()!!.toList())
        JSONObject(file.readText())
    }

    @Test
    fun `forgetting empties the file too`() {
        val file = File(folder.root, "filter.json")
        trained(file).forget()
        assertEquals(0, LocalFilter(file).learnedCount())
    }

    @Test
    fun `forgetting before anything was read does not bring the old file back`() {
        val file = File(folder.root, "filter.json")
        trained(file)
        val fresh = LocalFilter(file)
        fresh.forget()
        assertEquals(0, fresh.learnedCount())
        assertEquals(0, LocalFilter(file).learnedCount())
    }

    @Test
    fun `a damaged file starts the learning over`() {
        val file = File(folder.root, "filter.json")
        for (garbage in listOf("", "not json", "{", "[1,2,3]", "{\"keep\":\"many\"}", "\u0000\u0001\u0002")) {
            file.writeText(garbage)
            val filter = LocalFilter(file)
            assertEquals("\"$garbage\"", 0, filter.learnedCount())
            filter.learn(shop(1), unwanted = true)
            assertEquals(1, LocalFilter(file).learnedCount())
        }
    }

    @Test
    fun `nonsense numbers in the file do not break it`() {
        val file = File(folder.root, "filter.json")
        file.writeText("""{"keep":-5,"remove":-7,"words":{"sale":[-3,-9],"odd":"text","short":[1]}}""")
        val filter = LocalFilter(file)
        assertEquals(0, filter.learnedCount())
        val chance = filter.unwantedChance(shop(1))
        assertFalse(chance.isNaN())
        assertTrue(chance in 0.0..1.0)
        trainedOn(filter)
        assertFalse(filter.unwantedChance(shop(1)).isNaN())
    }

    private fun trainedOn(filter: LocalFilter) {
        repeat(12) { filter.learn(shop(it), unwanted = true) }
        repeat(12) { filter.learn(chat(it), unwanted = false) }
    }

    @Test
    fun `a file that cannot be written does not stop the learning`() {
        // The target is a folder, so nothing can be written over it.
        val file = File(folder.root, "taken")
        File(file, "inside").apply { parentFile.mkdirs() }.writeText("x")
        val filter = LocalFilter(file)
        filter.learn(shop(1), unwanted = true)
        assertEquals(1, filter.learnedCount())
    }

    @Test
    fun `the file stays small however much it learns`() {
        val file = File(folder.root, "filter.json")
        val filter = LocalFilter(file)
        var word = 0
        repeat(200) {
            val text = (0 until 40).joinToString(" ") { "word${('a' + word % 26)}${('a' + word / 26 % 26)}${('a' + word++ / 676 % 26)}x" }
            filter.learn(NotificationFacts("com.app$it", "App", "", text), unwanted = it % 2 == 0)
        }
        val words = JSONObject(file.readText()).getJSONObject("words")
        assertTrue("${words.length()}", words.length() <= LocalFilter.MAX_WORDS)
        assertEquals(200, filter.learnedCount())
    }

    @Test
    fun `learning from many places at once loses nothing`() {
        val filter = LocalFilter(File(folder.root, "filter.json"))
        val start = CountDownLatch(1)
        val threads = (0 until 8).map { t ->
            thread {
                start.await()
                repeat(50) { filter.learn(shop(t * 100 + it), unwanted = it % 2 == 0) }
            }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(400, filter.learnedCount())
        assertEquals(400, LocalFilter(File(folder.root, "filter.json")).learnedCount())
    }

    // What it looks at

    @Test
    fun `the app counts three times`() {
        val tokens = LocalFilter.tokens(NotificationFacts("com.shop", "Shop", "", ""))
        assertEquals(setOf("app:com.shop", "app2:com.shop", "app3:com.shop"), tokens)
    }

    @Test
    fun `words are read in lower case`() {
        val tokens = LocalFilter.tokens(NotificationFacts("p", "", "Flash SALE", "Today"))
        assertTrue(tokens.containsAll(listOf("flash", "sale", "today")))
    }

    @Test
    fun `a word counts once however often it appears`() {
        val tokens = LocalFilter.tokens(NotificationFacts("p", "", "sale sale", "Sale SALE"))
        assertEquals(1, tokens.count { it == "sale" })
    }

    @Test
    fun `numbers are left out`() {
        val tokens = LocalFilter.tokens(NotificationFacts("p", "", "Order 482913", "70% off 2026"))
        assertFalse(tokens.any { it.all(Char::isDigit) })
        assertTrue("order" in tokens)
    }

    @Test
    fun `very short words are left out`() {
        val tokens = LocalFilter.tokens(NotificationFacts("p", "", "to be or", "an it"))
        assertEquals(3, tokens.size)
    }

    @Test
    fun `umlauts and accents are part of a word`() {
        val tokens = LocalFilter.tokens(NotificationFacts("p", "", "Grüsse aus Zürich", "café déjà"))
        assertTrue(tokens.containsAll(listOf("grüsse", "aus", "zürich", "café", "déjà")))
    }

    @Test
    fun `punctuation and emoji split words`() {
        val tokens = LocalFilter.tokens(NotificationFacts("p", "", "sale!!!now", "big😀deal"))
        assertTrue(tokens.containsAll(listOf("sale", "now", "big", "deal")))
    }

    @Test
    fun `a long notification is cut to a fixed number of words`() {
        val text = (1..500).joinToString(" ") { "word${('a' + it % 26)}${('a' + it / 26)}" }
        assertEquals(64, LocalFilter.tokens(NotificationFacts("p", "", text, text)).size)
    }

    @Test
    fun `the app name shown to the user is not a word`() {
        // Only the package tells apps apart. Two apps can carry the same name.
        val tokens = LocalFilter.tokens(NotificationFacts("p", "Shopping", "", ""))
        assertFalse("shopping" in tokens)
    }
}
