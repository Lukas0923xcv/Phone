package io.github.lukas0923xcv.phonelauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The texts of the app in English and German: both languages have every text, with the same
 * blanks for numbers and names, so no screen falls back to the other language or shows "%d".
 */
class ResourcesTest {

    /** The folder of the app module. Gradle runs the tests there; another runner can say where it is. */
    private val module = File(System.getProperty("phone.app.dir") ?: ".")
    private val res = File(module, "src/main/res")
    private val source = File(module, "src/main")

    private class Texts(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>, val fixed: Set<String>)

    private fun load(folder: String): Texts {
        val file = File(res, "$folder/strings.xml")
        assertTrue("missing $file", file.isFile)
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val strings = LinkedHashMap<String, String>()
        val plurals = LinkedHashMap<String, Map<String, String>>()
        val fixed = HashSet<String>()
        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            when (node.tagName) {
                "string" -> {
                    assertFalse("$folder: the text $name is there twice", strings.containsKey(name))
                    strings[name] = node.textContent
                    if (node.getAttribute("translatable") == "false") fixed += name
                }
                "plurals" -> {
                    assertFalse("$folder: the plural $name is there twice", plurals.containsKey(name))
                    val forms = LinkedHashMap<String, String>()
                    val items = node.getElementsByTagName("item")
                    for (j in 0 until items.length) {
                        val item = items.item(j) as Element
                        forms[item.getAttribute("quantity")] = item.textContent
                    }
                    plurals[name] = forms
                }
            }
        }
        return Texts(strings, plurals, fixed)
    }

    private val english by lazy { load("values") }
    private val german by lazy { load("values-de") }

    /** The blanks of a text, such as %d or %1\$s, in a fixed order. A doubled percent sign is no blank. */
    private fun blanks(text: String): List<String> =
        Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z%]""").findAll(text).map { it.value }.filter { it != "%%" }.sorted().toList()

    private fun allTexts(texts: Texts): List<Pair<String, String>> =
        texts.strings.map { it.key to it.value } + texts.plurals.flatMap { (name, forms) -> forms.map { "$name/${it.key}" to it.value } }

    @Test
    fun `there are texts at all`() {
        assertTrue(english.strings.size > 150)
        assertTrue(german.strings.size > 150)
    }

    @Test
    fun `every English text has a German one`() {
        val missing = english.strings.keys.filter { it !in english.fixed && it !in german.strings }
        assertEquals("texts without a German version", emptyList<String>(), missing)
    }

    @Test
    fun `no German text is left over from a text that no longer exists`() {
        val extra = german.strings.keys.filter { it !in english.strings }
        assertEquals("German texts without an English one", emptyList<String>(), extra)
    }

    @Test
    fun `names that are the same in every language are not translated`() {
        for (name in english.fixed) assertFalse("$name is marked as not to translate but has a German text", name in german.strings)
        assertTrue("app_name" in english.fixed)
    }

    @Test
    fun `English and German have the same blanks in every text`() {
        for ((name, text) in english.strings) {
            val other = german.strings[name] ?: continue
            assertEquals("the blanks of $name differ", blanks(text), blanks(other))
        }
    }

    @Test
    fun `a text with more than one blank numbers them, so a translation can reorder them`() {
        for ((name, text) in allTexts(english) + allTexts(german)) {
            val found = blanks(text)
            if (found.size > 1) assertTrue("$name: $found", found.all { it.contains('$') })
        }
    }

    @Test
    fun `numbered blanks start at one and leave no gap`() {
        for ((name, text) in allTexts(english) + allTexts(german)) {
            val numbers = Regex("""%(\d+)\$""").findAll(text).map { it.groupValues[1].toInt() }.toSortedSet().toList()
            if (numbers.isNotEmpty()) assertEquals(name, (1..numbers.size).toList(), numbers)
        }
    }

    @Test
    fun `both languages have the same plurals`() {
        assertEquals(english.plurals.keys, german.plurals.keys)
    }

    @Test
    fun `every plural has a form for one and a form for the rest`() {
        for ((name, forms) in english.plurals + german.plurals.mapKeys { "de " + it.key }) {
            assertTrue("$name has no form for one", "one" in forms)
            assertTrue("$name has no form for the rest", "other" in forms)
        }
    }

    @Test
    fun `the forms of a plural have the same blanks in both languages`() {
        for ((name, forms) in english.plurals) {
            val expected = blanks(forms.getValue("other"))
            for ((quantity, text) in forms + german.plurals.getValue(name).mapKeys { "de " + it.key }) {
                assertEquals("$name/$quantity", expected, blanks(text))
            }
        }
    }

    @Test
    fun `no text is empty or only spaces`() {
        for ((name, text) in allTexts(english) + allTexts(german)) assertTrue("$name is empty", text.isNotBlank())
    }

    @Test
    fun `no text starts or ends with a space`() {
        for ((name, text) in allTexts(english) + allTexts(german)) assertEquals(name, text.trim(), text)
    }

    @Test
    fun `no text has two spaces in a row`() {
        for ((name, text) in allTexts(english) + allTexts(german)) assertFalse(name, text.contains("  "))
    }

    @Test
    fun `German texts are written the Swiss way, with ss`() {
        for ((name, text) in allTexts(german)) assertFalse("$name contains an Eszett", text.contains('ß'))
    }

    @Test
    fun `no text shouts or pauses with a long dash`() {
        for ((name, text) in allTexts(english) + allTexts(german)) {
            assertFalse("$name has an exclamation mark", text.contains('!'))
            assertFalse("$name has an em dash", text.contains('—'))
            assertFalse("$name has a spaced en dash", text.contains(" – "))
        }
    }

    @Test
    fun `no text carries a percent sign that is neither a blank nor doubled`() {
        for ((name, text) in allTexts(english) + allTexts(german)) {
            val rest = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[a-zA-Z%]""").replace(text, "")
            assertFalse("$name: a lone percent sign breaks formatting", rest.contains('%'))
        }
    }

    @Test
    fun `German texts are not the English ones copied over`() {
        // Short labels and names can be the same in both languages. Whole sentences cannot.
        val same = english.strings.filter { (name, text) -> german.strings[name] == text && text.length > 25 }.keys
        assertEquals("texts that are the same in both languages", emptySet<String>(), same)
    }

    @Test
    fun `every text is used somewhere in the app`() {
        val code = source.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "xml") && it.name != "strings.xml" }
            .joinToString("\n") { it.readText() }
        val unused = (english.strings.keys + english.plurals.keys).filter { name ->
            !Regex("""R\.(string|plurals)\.$name\b""").containsMatchIn(code) && !Regex("""@string/$name\b""").containsMatchIn(code)
        }
        assertEquals("texts that nothing shows", emptyList<String>(), unused)
    }

    @Test
    fun `every text the code asks for exists`() {
        val asked = source.walkTopDown().filter { it.isFile && it.extension == "kt" }
            // android.R.string.ok and its like are Android's own texts.
            .flatMap { Regex("""(?<![\w.])R\.string\.(\w+)""").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
        val missing = asked.filter { it !in english.strings }
        assertEquals(emptyList<String>(), missing)
        assertTrue(asked.size > 100)
    }

    @Test
    fun `texts shown with a number or a name have a blank for each`() {
        // getString(R.string.x, a, b) with no blank in x would drop a and b without a word.
        val calls = Regex("""getString\(\s*R\.string\.(\w+)\s*,""")
        val withArguments = source.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .flatMap { calls.findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
        for (name in withArguments) {
            val text = english.strings[name] ?: continue
            assertTrue("$name is shown with a value but has no blank for it", blanks(text).isNotEmpty())
        }
        assertTrue(withArguments.isNotEmpty())
    }
}
