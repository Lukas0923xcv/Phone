package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Collator
import java.util.Locale

class AppListMathTest {

    private fun labels(vararg names: String) = names.map { SearchUtil.normalize(it) }

    private fun search(query: String, vararg names: String): List<String> =
        AppListMath.search(names.toList(), SearchUtil.normalize(query)) { SearchUtil.normalize(it) }

    // Searching

    @Test
    fun `an empty search shows the whole list as it is`() {
        val all = listOf("Camera", "Mail", "Zoo")
        assertSame(all, AppListMath.search(all, "") { it })
    }

    @Test
    fun `a search that only holds spaces shows the whole list`() {
        assertEquals(listOf("Camera", "Mail"), search("   ", "Camera", "Mail"))
    }

    @Test
    fun `apps that start with the search come before apps that only contain it`() {
        assertEquals(listOf("Mail", "Gmail"), search("mail", "Gmail", "Mail"))
    }

    @Test
    fun `a word that starts with the search comes before a match inside a word`() {
        assertEquals(listOf("Map", "Google Maps", "Bitmap"), search("map", "Bitmap", "Google Maps", "Map"))
    }

    @Test
    fun `initials match last`() {
        assertEquals(listOf("Gmail", "Google Maps"), search("gm", "Google Maps", "Gmail"))
    }

    @Test
    fun `within one kind of match the order of the list stays`() {
        assertEquals(listOf("Calendar", "Camera", "Cards"), search("ca", "Calendar", "Camera", "Cards"))
        assertEquals(listOf("Cards", "Camera", "Calendar"), search("ca", "Cards", "Camera", "Calendar"))
    }

    @Test
    fun `apps that do not match are left out`() {
        assertEquals(listOf("Clock"), search("clo", "Camera", "Clock", "Mail"))
        assertEquals(emptyList<String>(), search("xyz", "Camera", "Clock", "Mail"))
    }

    @Test
    fun `accents and case do not matter`() {
        assertEquals(listOf("Zürich Verkehr"), search("ZURICH", "Zürich Verkehr", "Bern"))
        assertEquals(listOf("Straßenkarte"), search("strasse", "Straßenkarte"))
    }

    @Test
    fun `nothing is found twice and nothing is invented`() {
        val random = java.util.Random(5)
        val words = listOf("mail", "map", "cam", "note", "pay", "go", "my", "sbb", "pro", "lite")
        repeat(300) {
            val apps = (0 until 30).map { index ->
                (1..(1 + random.nextInt(3))).joinToString(" ") { words[random.nextInt(words.size)] } + " $index"
            }
            val query = words[random.nextInt(words.size)].take(1 + random.nextInt(3))
            val found = AppListMath.search(apps, query) { it }
            assertEquals(found.size, found.toSet().size)
            assertTrue(apps.containsAll(found))
            for (app in apps) assertEquals(app, SearchUtil.rank(app, query) >= 0, app in found)
            val ranks = found.map { SearchUtil.rank(it, query) }
            assertEquals(ranks.sorted(), ranks)
        }
    }

    // The letters at the side

    @Test
    fun `an empty list has no letters`() {
        val sections = AppListMath.sections(emptyList())
        assertEquals(0, sections.names.size)
        assertEquals(0, sections.positionFor(0))
        assertEquals(0, sections.positionFor(5))
        assertEquals(0, sections.sectionFor(0))
    }

    @Test
    fun `each first letter gets one section where it starts`() {
        val sections = AppListMath.sections(labels("Amazon", "Apple", "Bank", "Camera", "Clock", "Contacts"))
        assertArrayEquals(arrayOf("A", "B", "C"), sections.names)
        assertArrayEquals(intArrayOf(0, 2, 3), sections.starts)
    }

    @Test
    fun `digits and signs file under the hash`() {
        val sections = AppListMath.sections(labels("1Password", "9GAG", "+Plus", "Amazon"))
        assertArrayEquals(arrayOf("#", "A"), sections.names)
        assertArrayEquals(intArrayOf(0, 3), sections.starts)
    }

    @Test
    fun `an app without a name files under the hash`() {
        val sections = AppListMath.sections(labels("", "Amazon"))
        assertArrayEquals(arrayOf("#", "A"), sections.names)
    }

    @Test
    fun `umlauts file under their plain letter`() {
        val sections = AppListMath.sections(labels("Amazon", "Ämter", "Apple", "Öffi", "Opera", "Über", "Uhr"))
        assertArrayEquals(arrayOf("A", "O", "U"), sections.names)
        assertArrayEquals(intArrayOf(0, 3, 5), sections.starts)
    }

    @Test
    fun `lower and upper case share a letter`() {
        val sections = AppListMath.sections(labels("eBay", "Edge", "iTunes", "Instagram"))
        assertArrayEquals(arrayOf("E", "I"), sections.names)
    }

    @Test
    fun `the position of a section is where its first app sits`() {
        val sections = AppListMath.sections(labels("Amazon", "Apple", "Bank", "Camera", "Clock"))
        assertEquals(0, sections.positionFor(0))
        assertEquals(2, sections.positionFor(1))
        assertEquals(3, sections.positionFor(2))
    }

    @Test
    fun `a section number outside the list is pulled back in`() {
        val sections = AppListMath.sections(labels("Amazon", "Bank", "Camera"))
        assertEquals(0, sections.positionFor(-4))
        assertEquals(2, sections.positionFor(3))
        assertEquals(2, sections.positionFor(Int.MAX_VALUE))
    }

    @Test
    fun `every position knows its section`() {
        val sections = AppListMath.sections(labels("Amazon", "Apple", "Bank", "Camera", "Clock", "Contacts"))
        assertEquals(listOf(0, 0, 1, 2, 2, 2), (0..5).map { sections.sectionFor(it) })
    }

    @Test
    fun `a position past the end belongs to the last section`() {
        val sections = AppListMath.sections(labels("Amazon", "Bank"))
        assertEquals(1, sections.sectionFor(99))
        assertEquals(0, sections.sectionFor(-1))
    }

    @Test
    fun `sections and positions agree for any sorted list`() {
        val random = java.util.Random(9)
        val collator = Collator.getInstance(Locale.GERMAN).apply { strength = Collator.SECONDARY }
        val starts = "aäbcdeéfghijklmnoöpqrsßtuüvwxyz0123456789+".toList()
        repeat(200) {
            val apps = (0 until random.nextInt(80)).map { "${starts[random.nextInt(starts.size)]}app${random.nextInt(1000)}" }
                .sortedWith { a, b -> collator.compare(a, b) }
            val sections = AppListMath.sections(apps.map { SearchUtil.normalize(it) })
            assertEquals(sections.names.size, sections.starts.size)
            // Starts rise, and no letter appears twice in a sorted list.
            assertEquals(sections.starts.toList().sorted().distinct(), sections.starts.toList())
            assertEquals(sections.names.toList().distinct(), sections.names.toList())
            for (position in apps.indices) {
                val section = sections.sectionFor(position)
                assertTrue(sections.positionFor(section) <= position)
                if (section + 1 < sections.starts.size) assertTrue(sections.positionFor(section + 1) > position)
                val first = SearchUtil.normalize(apps[position]).take(1).uppercase()
                assertEquals(if (first[0].isLetter()) first else "#", sections.names[section])
            }
        }
    }

    // Icons of a package

    @Test
    fun `an app's icon belongs to its package`() {
        assertTrue(AppListMath.isIconOfPackage("com.shop/com.shop.Main#0", "com.shop"))
    }

    @Test
    fun `a shortcut's icon belongs to its package`() {
        assertTrue(AppListMath.isIconOfPackage("shortcut:com.shop/offer#0", "com.shop"))
    }

    @Test
    fun `a package whose name only starts the same is another app`() {
        assertFalse(AppListMath.isIconOfPackage("com.shop.pro/com.shop.pro.Main#0", "com.shop"))
        assertFalse(AppListMath.isIconOfPackage("shortcut:com.shop.pro/x#0", "com.shop"))
        assertFalse(AppListMath.isIconOfPackage("com.sho/com.sho.Main#0", "com.shop"))
    }

    @Test
    fun `the key the app list uses is recognised`() {
        val key = AppEntry.keyOf("org.mozilla.firefox", "org.mozilla.fenix.App", 10)
        assertTrue(AppListMath.isIconOfPackage(key, "org.mozilla.firefox"))
        assertFalse(AppListMath.isIconOfPackage(key, "org.mozilla"))
    }
}
