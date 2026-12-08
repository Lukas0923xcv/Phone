package io.github.lukas0923xcv.phonelauncher.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFilterTest {

    private fun shop(n: Int) = NotificationFacts("com.shop", "Shop", "Flash sale $n", "Up to 70% off today only")
    private fun chat(n: Int) = NotificationFacts("com.chat", "Chat", "Anna", "Are we still meeting at $n?")

    @Test
    fun `it decides nothing before it has seen enough`() {
        val filter = LocalFilter(null)
        repeat(3) { filter.learn(shop(it), unwanted = true) }
        assertFalse(filter.isReady())
    }

    @Test
    fun `it learns what the user swipes away and what they open`() {
        val filter = LocalFilter(null)
        repeat(12) { filter.learn(shop(it), unwanted = true) }
        repeat(12) { filter.learn(chat(it), unwanted = false) }
        assertTrue(filter.isReady())
        assertTrue(filter.unwantedChance(shop(99)) > LocalFilter.THRESHOLD)
        assertTrue(filter.unwantedChance(chat(99)) < 0.1)
    }
}
