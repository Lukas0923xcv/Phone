package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.Random

/** The order of the app list, with apps written as name to key. */
class AppOrderTest {

    private fun sorted(locale: Locale, vararg apps: Pair<String, String>): List<String> =
        apps.toList().sortedWith(AppListMath.byName(AppListMath.collator(locale), { it.first }, { it.second })).map { it.first }

    private fun german(vararg names: String) = sorted(Locale.GERMAN, *names.map { it to "pkg/$it" }.toTypedArray())

    @Test
    fun `apps come in the order of their names`() {
        assertEquals(listOf("Camera", "Mail", "Zoo"), german("Zoo", "Camera", "Mail"))
    }

    @Test
    fun `capital and small letters sort together`() {
        assertEquals(listOf("alpha", "Beta", "camera", "Delta"), german("Delta", "camera", "Beta", "alpha"))
    }

    @Test
    fun `in German an umlaut sorts with its plain letter`() {
        assertEquals(listOf("Apfel", "Ärzte", "Auto", "Zoo"), german("Zoo", "Auto", "Ärzte", "Apfel"))
        assertEquals(listOf("Oper", "Österreich", "Otto"), german("Otto", "Österreich", "Oper"))
    }

    @Test
    fun `in Swedish the same umlaut comes after z`() {
        val swedish = sorted(Locale.forLanguageTag("sv"), "Zoo" to "1", "Auto" to "2", "Ärzte" to "3")
        assertEquals(listOf("Auto", "Zoo", "Ärzte"), swedish)
    }

    @Test
    fun `the sharp s sorts like a double s`() {
        assertEquals(listOf("Maske", "Masse", "Maße", "Mast"), german("Mast", "Maße", "Masse", "Maske"))
    }

    @Test
    fun `a name that starts with a digit comes before the letters`() {
        assertEquals(listOf("1Password", "9GAG", "Amazon"), german("Amazon", "9GAG", "1Password"))
    }

    @Test
    fun `a shorter name comes before a longer one that starts with it`() {
        assertEquals(listOf("Clock", "Clock Pro"), german("Clock Pro", "Clock"))
    }

    @Test
    fun `two apps with the same name follow their key`() {
        val apps = arrayOf("Phone" to "com.b/Main#0", "Phone" to "com.a/Main#0")
        val order = apps.toList().sortedWith(AppListMath.byName(AppListMath.collator(Locale.GERMAN), { it.first }, { it.second }))
        assertEquals(listOf("com.a/Main#0", "com.b/Main#0"), order.map { it.second })
    }

    @Test
    fun `names that differ only in capital letters count as the same name and follow their key`() {
        val apps = listOf("mail" to "b", "Mail" to "a", "MAIL" to "c")
        val order = apps.sortedWith(AppListMath.byName(AppListMath.collator(Locale.GERMAN), { it.first }, { it.second }))
        assertEquals(listOf("a", "b", "c"), order.map { it.second })
    }

    @Test
    fun `the work copy of an app sits next to the personal one`() {
        val apps = listOf("Chrome" to "com.android.chrome/Main#10", "Docs" to "docs#0", "Chrome" to "com.android.chrome/Main#0")
        val order = apps.sortedWith(AppListMath.byName(AppListMath.collator(Locale.GERMAN), { it.first }, { it.second }))
        assertEquals(listOf("com.android.chrome/Main#0", "com.android.chrome/Main#10", "docs#0"), order.map { it.second })
    }

    @Test
    fun `an app without a name comes first and breaks nothing`() {
        assertEquals(listOf("", "Camera"), german("Camera", ""))
    }

    @Test
    fun `an empty list and a single app sort to themselves`() {
        assertEquals(emptyList<String>(), german())
        assertEquals(listOf("Camera"), german("Camera"))
    }

    @Test
    fun `the collator of the phone's own language works without being told one`() {
        val order = listOf("b" to "2", "a" to "1").sortedWith(AppListMath.byName(AppListMath.collator(), { it.first }, { it.second }))
        assertEquals(listOf("a", "b"), order.map { it.first })
    }

    @Test
    fun `whatever order Android lists the apps in, the app list comes out the same`() {
        val random = Random(20261209)
        val syllables = listOf("a", "ä", "A", "b", "B", "ss", "ß", "o", "ö", "z", "Z", "1", " ", "é", "e", "Ü", "u")
        for (locale in listOf(Locale.GERMAN, Locale.ENGLISH, Locale.forLanguageTag("sv"), Locale.forLanguageTag("tr"), Locale.JAPANESE)) {
            val order = AppListMath.byName<Pair<String, String>>(AppListMath.collator(locale), { it.first }, { it.second })
            repeat(60) { round ->
                val apps = List(1 + random.nextInt(40)) { index ->
                    val name = (0..random.nextInt(4)).joinToString("") { syllables[random.nextInt(syllables.size)] }
                    name to "app$index"
                }
                val expected = apps.sortedWith(order)
                repeat(5) {
                    assertEquals("$locale, round $round", expected, apps.shuffled(random).sortedWith(order))
                }
                // Neighbours are in order, and only apps with different keys can be neighbours.
                for (i in 1 until expected.size) {
                    assertTrue("$locale, round $round", order.compare(expected[i - 1], expected[i]) < 0)
                    assertTrue("$locale, round $round", order.compare(expected[i], expected[i - 1]) > 0)
                }
            }
        }
    }

    @Test
    fun `the order agrees with the letters at the side of the list`() {
        val random = Random(77)
        val names = listOf("Amazon", "Ärzte", "auto", "Bahn", "bank", "Österreich", "Otto", "Zoo", "zebra", "9GAG", "1Password", "Éclair", "Uhr", "Über")
        repeat(100) {
            val apps = names.shuffled(random).take(1 + random.nextInt(names.size)).map { it to "pkg/$it" }
            val order = apps.sortedWith(AppListMath.byName(AppListMath.collator(Locale.GERMAN), { it.first }, { it.second }))
            val sections = AppListMath.sections(order.map { SearchUtil.normalize(it.first) })
            // Each letter shows once: a sorted list never comes back to a letter it has left.
            assertEquals(sections.names.toList().toString(), sections.names.size, sections.names.toSet().size)
        }
    }
}
