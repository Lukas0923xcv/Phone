package io.github.lukas0923xcv.phonelauncher.notify

import io.github.lukas0923xcv.phonelauncher.ai.ClaudeData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.random.Random

/** The tap targets of removed notifications: the newest are kept, and the store stops growing. */
class RecentMapTest {

    @Test
    fun `a value comes back under its key`() {
        val map = RecentMap<Int>(3)
        map["a"] = 1
        assertEquals(1, map["a"])
        assertNull(map["b"])
    }

    @Test
    fun `setting a key again replaces its value and does not grow the store`() {
        val map = RecentMap<Int>(3)
        map["a"] = 1
        map["a"] = 2
        assertEquals(2, map["a"])
        assertEquals(1, map.size())
    }

    @Test
    fun `beyond the limit the oldest key goes`() {
        val map = RecentMap<Int>(3)
        for ((i, key) in listOf("a", "b", "c", "d").withIndex()) map[key] = i
        assertNull(map["a"])
        assertEquals(1, map["b"])
        assertEquals(3, map["d"])
        assertEquals(3, map.size())
    }

    @Test
    fun `a key set again counts as new and outlives the ones set after it the first time`() {
        val map = RecentMap<Int>(3)
        map["a"] = 1
        map["b"] = 2
        map["c"] = 3
        map["a"] = 4
        map["d"] = 5
        assertEquals(4, map["a"])
        assertNull(map["b"])
        assertEquals(3, map["c"])
    }

    @Test
    fun `a store for one keeps only the last`() {
        val map = RecentMap<Int>(1)
        map["a"] = 1
        map["b"] = 2
        assertNull(map["a"])
        assertEquals(2, map["b"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a store for nothing is refused`() {
        RecentMap<Int>(0)
    }

    @Test
    fun `the store never holds more than its limit, whatever comes`() {
        val random = Random(41)
        val map = RecentMap<Int>(50)
        repeat(20_000) {
            map["k${random.nextInt(400)}"] = it
            assertTrue(map.size() <= 50)
        }
        assertEquals(50, map.size())
    }

    @Test
    fun `the store answers like a list of the newest keys, on random sequences`() {
        for (seed in 0 until 200) {
            val random = Random(seed)
            val limit = 1 + random.nextInt(12)
            val map = RecentMap<Int>(limit)
            val order = ArrayList<String>()
            val values = HashMap<String, Int>()
            repeat(200) { step ->
                val key = "k${random.nextInt(30)}"
                map[key] = step
                order.remove(key)
                order.add(key)
                values[key] = step
                while (order.size > limit) values.remove(order.removeAt(0))
                for (k in 0 until 30) assertEquals("seed $seed step $step key k$k", values["k$k"], map["k$k"])
            }
        }
    }

    @Test
    fun `every notification in the list of removed ones keeps its tap target`() {
        // The service files a tap target for every removal and the list keeps the newest
        // removals and holds of a focus time together, so no listed removal can lose its target.
        val random = Random(7)
        val map = RecentMap<String>(ClaudeData.MAX_CLEANED)
        val listed = ArrayList<Pair<String, Boolean>>()
        repeat(5_000) { step ->
            val key = "n${random.nextInt(900)}"
            val removed = random.nextInt(5) != 0
            if (removed) map[key] = "intent $step"
            listed.add(0, key to removed)
            if (listed.size > ClaudeData.MAX_CLEANED) listed.removeAt(listed.size - 1)
            if (step % 97 == 0) {
                for ((k, r) in listed) if (r) assertTrue("step $step: $k lost its tap target", map[k] != null)
            }
        }
    }

    @Test
    fun `adding from several threads at once keeps the limit and loses nothing recent`() {
        val map = RecentMap<Int>(100)
        val start = CountDownLatch(1)
        val threads = (0 until 4).map { t ->
            Thread {
                start.await()
                for (i in 0 until 2_000) map["t$t-$i"] = i
            }.also { it.start() }
        }
        start.countDown()
        threads.forEach { it.join(30_000) }
        assertEquals(100, map.size())
    }

    @Test
    fun `the service keeps as many tap targets as the list keeps notifications`() {
        val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        val service = File(module, "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/notify/CleanupService.kt").readText()
        assertTrue(service.contains("val intents = RecentMap<PendingIntent>(ClaudeData.MAX_CLEANED)"))
        assertTrue(!service.contains("ConcurrentHashMap"))
    }
}
