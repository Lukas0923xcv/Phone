package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/** Who gets an icon when several views ask for it, and what happens when things change while it is drawn. */
class RenderQueueTest {

    /** A queue whose background and main thread are lists of jobs, run one at a time by the test. */
    private class Bench {
        val background = ArrayList<() -> Unit>()
        val mainThread = ArrayList<() -> Unit>()
        var stamp = 0
        val kept = LinkedHashMap<String, String>()
        var fallbacks = 0
        var made = 0

        /** When set, the next makings give this: null for a failure, or an exception to throw. */
        var failWith: Throwable? = null
        var giveNothing = false

        val queue = RenderQueue<String>(
            worker = { background.add(it) },
            main = { mainThread.add(it) },
            stamp = { stamp },
            keep = { key, value -> kept[key] = value },
            fallback = {
                fallbacks++
                "placeholder"
            },
        )

        val prepared = ArrayList<String>()

        /** Asks for [key]. The result names the key and the stamp it was prepared under. */
        fun ask(key: String, into: MutableList<String>) {
            queue.request(key, { into.add(it) }) {
                val forStamp = stamp
                prepared.add("$key@$forStamp")
                val job: () -> String? = {
                    made++
                    failWith?.let { throw it }
                    if (giveNothing) null else "$key@$forStamp"
                }
                job
            }
        }

        fun runBackground(): Boolean {
            if (background.isEmpty()) return false
            background.removeAt(0)()
            return true
        }

        fun runMain(): Boolean {
            if (mainThread.isEmpty()) return false
            mainThread.removeAt(0)()
            return true
        }

        fun drain() {
            var rounds = 0
            while (runBackground() || runMain()) {
                rounds++
                check(rounds < 10_000) { "the queue never comes to rest" }
            }
        }
    }

    @Test
    fun `one asker gets the icon once it is drawn`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        assertTrue(got.isEmpty())
        assertEquals(1, bench.queue.pending)
        bench.runBackground()
        assertTrue("nothing is handed out on the background thread", got.isEmpty())
        bench.runMain()
        assertEquals(listOf("mail@0"), got)
        assertEquals(0, bench.queue.pending)
    }

    @Test
    fun `the drawn icon is kept`() {
        val bench = Bench()
        bench.ask("mail", ArrayList())
        bench.drain()
        assertEquals(mapOf("mail" to "mail@0"), bench.kept)
    }

    @Test
    fun `several askers of one icon share one drawing`() {
        val bench = Bench()
        val first = ArrayList<String>()
        val second = ArrayList<String>()
        val third = ArrayList<String>()
        bench.ask("mail", first)
        bench.ask("mail", second)
        bench.runBackground()
        bench.ask("mail", third)
        bench.drain()
        assertEquals(1, bench.made)
        assertEquals(listOf("mail@0"), first)
        assertEquals(listOf("mail@0"), second)
        assertEquals(listOf("mail@0"), third)
    }

    @Test
    fun `askers are served in the order they asked`() {
        val bench = Bench()
        val order = ArrayList<String>()
        bench.queue.request("mail", { order.add("first") }) { { "x" } }
        bench.queue.request("mail", { order.add("second") }) { { "x" } }
        bench.queue.request("mail", { order.add("third") }) { { "x" } }
        bench.drain()
        assertEquals(listOf("first", "second", "third"), order)
    }

    @Test
    fun `the work of the first asker is the one that is done`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.queue.request("mail", { got.add(it) }) { { "from the first" } }
        bench.queue.request("mail", { got.add(it) }) { { "from the second" } }
        bench.drain()
        assertEquals(listOf("from the first", "from the first"), got)
    }

    @Test
    fun `different icons are drawn apart and each asker gets their own`() {
        val bench = Bench()
        val mail = ArrayList<String>()
        val maps = ArrayList<String>()
        bench.ask("mail", mail)
        bench.ask("maps", maps)
        assertEquals(2, bench.queue.pending)
        bench.drain()
        assertEquals(listOf("mail@0"), mail)
        assertEquals(listOf("maps@0"), maps)
        assertEquals(2, bench.made)
    }

    @Test
    fun `a later drawing that finishes first is handed out first`() {
        val bench = Bench()
        val order = ArrayList<String>()
        bench.ask("mail", order)
        bench.ask("maps", order)
        // The second job runs before the first one.
        bench.background.removeAt(1)()
        bench.drain()
        assertEquals(listOf("maps@0", "mail@0"), order)
    }

    @Test
    fun `asking again after the icon went out starts a new drawing`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.drain()
        bench.ask("mail", got)
        bench.drain()
        assertEquals(2, bench.made)
        assertEquals(listOf("mail@0", "mail@0"), got)
    }

    // Failures

    @Test
    fun `an icon that cannot be drawn is replaced by the placeholder, which is not kept`() {
        val bench = Bench()
        bench.giveNothing = true
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.drain()
        assertEquals(listOf("placeholder"), got)
        assertTrue(bench.kept.isEmpty())
        assertEquals(1, bench.fallbacks)
    }

    @Test
    fun `a drawing that throws gives the placeholder and the queue goes on`() {
        val bench = Bench()
        bench.failWith = IllegalStateException("broken icon")
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.drain()
        assertEquals(listOf("placeholder"), got)
        bench.failWith = null
        bench.ask("maps", got)
        bench.drain()
        assertEquals(listOf("placeholder", "maps@0"), got)
        assertEquals(mapOf("maps" to "maps@0"), bench.kept)
    }

    @Test
    fun `running out of memory while drawing gives the placeholder too`() {
        val bench = Bench()
        bench.failWith = OutOfMemoryError("a very large icon")
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.drain()
        assertEquals(listOf("placeholder"), got)
        assertEquals(0, bench.queue.pending)
    }

    @Test
    fun `all askers of an icon that failed get the placeholder, asked for once`() {
        val bench = Bench()
        bench.giveNothing = true
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.ask("mail", got)
        bench.ask("mail", got)
        bench.drain()
        assertEquals(listOf("placeholder", "placeholder", "placeholder"), got)
        assertEquals(1, bench.fallbacks)
    }

    @Test
    fun `an icon that failed is tried again the next time it is asked for`() {
        val bench = Bench()
        bench.giveNothing = true
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.drain()
        bench.giveNothing = false
        bench.ask("mail", got)
        bench.drain()
        assertEquals(listOf("placeholder", "mail@0"), got)
    }

    // Settings that change while an icon is drawn

    @Test
    fun `an icon drawn for old settings is drawn again and not handed out`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.stamp = 1
        bench.runBackground()
        bench.runMain()
        assertTrue("the old drawing went out", got.isEmpty())
        assertTrue("the old drawing was kept", bench.kept.isEmpty())
        bench.drain()
        assertEquals(listOf("mail@1"), got)
        assertEquals(mapOf("mail" to "mail@1"), bench.kept)
        assertEquals(listOf("mail@0", "mail@1"), bench.prepared)
    }

    @Test
    fun `settings that change after the drawing but before the hand-out count too`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.runBackground()
        bench.stamp = 1
        bench.drain()
        assertEquals(listOf("mail@1"), got)
    }

    @Test
    fun `whoever joined during the old drawing gets the new one`() {
        val bench = Bench()
        val early = ArrayList<String>()
        val late = ArrayList<String>()
        bench.ask("mail", early)
        bench.stamp = 1
        bench.ask("mail", late)
        bench.runBackground()
        bench.runMain()
        val later = ArrayList<String>()
        bench.ask("mail", later)
        bench.drain()
        assertEquals(listOf("mail@1"), early)
        assertEquals(listOf("mail@1"), late)
        assertEquals(listOf("mail@1"), later)
        assertEquals(2, bench.made)
    }

    @Test
    fun `settings that change again and again are followed until they rest`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        for (stamp in 1..5) {
            bench.stamp = stamp
            bench.runBackground()
            bench.runMain()
            assertTrue(got.isEmpty())
        }
        bench.drain()
        assertEquals(listOf("mail@5"), got)
        assertEquals(6, bench.made)
    }

    @Test
    fun `a failed drawing for old settings is tried again for the new ones`() {
        val bench = Bench()
        bench.giveNothing = true
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.stamp = 1
        bench.runBackground()
        bench.runMain()
        bench.giveNothing = false
        bench.drain()
        assertEquals(listOf("mail@1"), got)
        assertEquals(0, bench.fallbacks)
    }

    // An app that is updated while its icon is drawn

    @Test
    fun `the icon of an app updated meanwhile is drawn again`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.queue.markOutdated { it == "mail" }
        bench.runBackground()
        bench.runMain()
        assertTrue(got.isEmpty())
        bench.drain()
        assertEquals(listOf("mail@0"), got)
        assertEquals(2, bench.made)
    }

    @Test
    fun `an update of one app leaves the icons of the others alone`() {
        val bench = Bench()
        val mail = ArrayList<String>()
        val maps = ArrayList<String>()
        bench.ask("mail", mail)
        bench.ask("maps", maps)
        bench.queue.markOutdated { it == "mail" }
        bench.drain()
        assertEquals(listOf("mail@0"), mail)
        assertEquals(listOf("maps@0"), maps)
        assertEquals(3, bench.made)
    }

    @Test
    fun `an update while nothing is drawn leaves no mark behind`() {
        val bench = Bench()
        bench.queue.markOutdated { true }
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.drain()
        assertEquals(1, bench.made)
        assertEquals(listOf("mail@0"), got)
    }

    @Test
    fun `an update is followed once, not for ever`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.queue.markOutdated { true }
        bench.drain()
        assertEquals(2, bench.made)
        bench.ask("mail", got)
        bench.drain()
        assertEquals(3, bench.made)
    }

    @Test
    fun `an update and new settings at the same time mean one more drawing, not two`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.ask("mail", got)
        bench.queue.markOutdated { true }
        bench.stamp = 1
        bench.drain()
        assertEquals(2, bench.made)
        assertEquals(listOf("mail@1"), got)
    }

    // Askers that ask again from inside their answer

    @Test
    fun `an asker may ask for the same icon again while being answered`() {
        val bench = Bench()
        val got = ArrayList<String>()
        var again = true
        fun ask() {
            bench.queue.request("mail", {
                got.add(it)
                if (again) {
                    again = false
                    ask()
                }
            }) { { "mail" } }
        }
        ask()
        bench.drain()
        assertEquals(listOf("mail", "mail"), got)
        assertEquals(0, bench.queue.pending)
    }

    @Test
    fun `an asker may ask for another icon while being answered`() {
        val bench = Bench()
        val got = ArrayList<String>()
        bench.queue.request("mail", {
            got.add(it)
            bench.ask("maps", got)
        }) { { "mail" } }
        bench.drain()
        assertEquals(listOf("mail", "maps@0"), got)
    }

    // Everything together

    @Test
    fun `whatever happens in whatever order, every asker is answered once with an icon for the settings of that moment`() {
        val random = Random(77)
        repeat(300) { round ->
            val bench = Bench()
            val keys = listOf("a", "b", "c")
            class Asker(val key: String) {
                val got = ArrayList<String>()
                var stampWhenAnswered = -1
            }
            val askers = ArrayList<Asker>()
            repeat(60) {
                when (random.nextInt(10)) {
                    0, 1, 2 -> {
                        val asker = Asker(keys[random.nextInt(keys.size)])
                        askers.add(asker)
                        bench.queue.request(asker.key, {
                            asker.got.add(it)
                            asker.stampWhenAnswered = bench.stamp
                        }) {
                            val forStamp = bench.stamp
                            val job: () -> String? = { if (random.nextInt(8) == 0) null else "${asker.key}@$forStamp" }
                            job
                        }
                    }
                    3, 4, 5 -> if (bench.background.isNotEmpty()) bench.background.removeAt(random.nextInt(bench.background.size))()
                    6, 7 -> bench.runMain()
                    8 -> bench.stamp++
                    else -> {
                        val key = keys[random.nextInt(keys.size)]
                        bench.queue.markOutdated { it == key }
                    }
                }
                // Nobody is answered twice, and an answer is never one made for other settings.
                for (asker in askers) {
                    assertTrue("round $round", asker.got.size <= 1)
                    val answer = asker.got.firstOrNull() ?: continue
                    if (answer != "placeholder") assertEquals("round $round", "${asker.key}@${asker.stampWhenAnswered}", answer)
                }
            }
            bench.drain()
            for (asker in askers) assertEquals("round $round: an asker of ${asker.key} was not answered", 1, asker.got.size)
            assertEquals("round $round", 0, bench.queue.pending)
            // What is kept was made for settings that held when it was kept, and is never the placeholder.
            assertFalse("round $round", bench.kept.values.any { it == "placeholder" })
            for ((key, value) in bench.kept) assertTrue("round $round", value.startsWith("$key@"))
        }
    }

    // The icon cache uses this queue and no bookkeeping of its own

    @Test
    fun `the icon cache hands its drawings to this queue`() {
        val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
        val cache = File(module, "src/main/kotlin/io/github/lukas0923xcv/phonelauncher/apps/IconCache.kt").readText()
        assertTrue(cache.contains("RenderQueue<Bitmap>("))
        assertTrue(cache.contains("queue.request(key, onReady)"))
        assertTrue(cache.contains("queue.markOutdated(ofPackage)"))
        assertTrue(cache.contains("stamp = { generation }"))
        assertFalse(cache.contains("HashMap<String, ArrayList<(Bitmap) -> Unit>>"))
        // The icon size is read for every drawing, on the main thread, not once for all of them.
        val enqueue = cache.substringAfter("private fun enqueue(").substringBefore("\n    }\n")
        assertTrue(enqueue.contains("val size = iconSizePx"))
    }
}
