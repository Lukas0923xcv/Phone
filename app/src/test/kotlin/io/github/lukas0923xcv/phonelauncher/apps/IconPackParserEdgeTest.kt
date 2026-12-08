package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.StringReader

class IconPackParserEdgeTest {

    private fun parse(xml: String): IconPackMap {
        val parser = KXmlParser()
        parser.setInput(StringReader(xml))
        return IconPackParser.parse(parser)
    }

    private fun item(pkg: String, drawable: String) = "<item component=\"ComponentInfo{$pkg/$pkg.Main}\" drawable=\"$drawable\" />"

    private fun assertEmpty(map: IconPackMap) {
        assertTrue(map.drawables.isEmpty())
        assertTrue(map.backs.isEmpty())
        assertNull(map.mask)
        assertNull(map.upon)
        assertEquals(1f, map.scale, 0.0001f)
    }

    @Test
    fun `a pack without entries has nothing and a scale of one`() {
        assertEmpty(parse("<resources></resources>"))
        assertEmpty(parse("<resources />"))
    }

    @Test
    fun `a file that is no xml gives an empty pack`() {
        assertEmpty(parse(""))
        assertEmpty(parse("this is not xml"))
        assertEmpty(parse("<<<>>>"))
    }

    @Test
    fun `a header and comments are skipped`() {
        val map = parse(
            """<?xml version="1.0" encoding="utf-8"?>
            <!-- made by hand -->
            <resources>
                <!-- ${item("com.hidden", "hidden")} -->
                ${item("com.a", "a")}
            </resources>""",
        )
        assertEquals(mapOf("com.a/com.a.Main" to "a"), map.drawables)
    }

    @Test
    fun `a scale outside the sensible range is ignored`() {
        for (factor in listOf("0.05", "0.1", "0", "-1", "2.01", "3", "NaN", "", "1,5")) {
            assertEquals("factor '$factor'", 1f, parse("<resources><scale factor=\"$factor\" /></resources>").scale, 0.0001f)
        }
        assertEquals(2f, parse("<resources><scale factor=\"2\" /></resources>").scale, 0.0001f)
        assertEquals(0.11f, parse("<resources><scale factor=\"0.11\" /></resources>").scale, 0.0001f)
    }

    @Test
    fun `the last scale that can be read wins`() {
        val map = parse("<resources><scale factor=\"0.8\" /><scale factor=\"0.9\" /><scale factor=\"banana\" /><scale /></resources>")
        assertEquals(0.9f, map.scale, 0.0001f)
    }

    @Test
    fun `only img attributes count as backgrounds, in their order and over several tags`() {
        val map = parse("<resources><iconback img1=\"a\" other=\"x\" img2=\"b\" /><iconback img1=\"c\" /></resources>")
        assertEquals(listOf("a", "b", "c"), map.backs)
    }

    @Test
    fun `a mask or an overlay without img1 keeps the earlier one`() {
        val map = parse(
            "<resources><iconmask img1=\"m\" /><iconmask img2=\"x\" /><iconupon img1=\"u\" /><iconupon /></resources>",
        )
        assertEquals("m", map.mask)
        assertEquals("u", map.upon)
    }

    @Test
    fun `a later mask replaces an earlier one`() {
        assertEquals("second", parse("<resources><iconmask img1=\"first\" /><iconmask img1=\"second\" /></resources>").mask)
    }

    @Test
    fun `an entry with an empty drawable or without a component is skipped`() {
        val map = parse(
            "<resources><item component=\"ComponentInfo{com.a/com.a.Main}\" drawable=\"\" />" +
                "<item drawable=\"lonely\" /><item />${item("com.b", "b")}</resources>",
        )
        assertEquals(mapOf("com.b/com.b.Main" to "b"), map.drawables)
    }

    @Test
    fun `tags are found at any depth and unknown ones are ignored`() {
        val map = parse(
            "<resources><group><more>${item("com.deep", "deep")}</more></group>" +
                "<calendar component=\"ComponentInfo{com.cal/com.cal.Main}\" prefix=\"cal_\" />" +
                "<dynamic-clock drawable=\"clock\" /></resources>",
        )
        assertEquals(mapOf("com.deep/com.deep.Main" to "deep"), map.drawables)
    }

    @Test
    fun `two activities of one app are two entries`() {
        val map = parse(
            "<resources><item component=\"ComponentInfo{com.a/com.a.One}\" drawable=\"one\" />" +
                "<item component=\"ComponentInfo{com.a/com.a.Two}\" drawable=\"two\" /></resources>",
        )
        assertEquals(mapOf("com.a/com.a.One" to "one", "com.a/com.a.Two" to "two"), map.drawables)
    }

    @Test
    fun `text between the tags does no harm`() {
        val map = parse("<resources>words ${item("com.a", "a")} and more &amp; more ${item("com.b", "b")}</resources>")
        assertEquals(2, map.drawables.size)
    }

    @Test
    fun `everything before a damaged entry is kept, with what it set up`() {
        val map = parse("<resources><scale factor=\"0.7\" /><iconback img1=\"back\" />${item("com.a", "a")}<item component=</resources>")
        assertEquals(mapOf("com.a/com.a.Main" to "a"), map.drawables)
        assertEquals(listOf("back"), map.backs)
        assertEquals(0.7f, map.scale, 0.0001f)
    }

    @Test
    fun `a large pack is read completely`() {
        val xml = buildString {
            append("<resources>")
            for (i in 0 until 6000) append(item("com.app$i", "icon_$i"))
            append("</resources>")
        }
        val map = parse(xml)
        assertEquals(6000, map.drawables.size)
        assertEquals("icon_5999", map.drawables["com.app5999/com.app5999.Main"])
    }

    @Test
    fun `spaces inside the braces are tolerated`() {
        assertEquals("com.a/com.a.Main", IconPackParser.componentKey("ComponentInfo{ com.a/com.a.Main }"))
    }

    @Test
    fun `what comes before and after the braces does not matter`() {
        assertEquals("p/p.C", IconPackParser.componentKey("{p/.C}"))
        assertEquals("p/p.C", IconPackParser.componentKey("Anything{p/.C}trailing"))
    }

    @Test
    fun `a class of another package keeps its full name`() {
        assertEquals("com.a/org.b.Main", IconPackParser.componentKey("ComponentInfo{com.a/org.b.Main}"))
        assertEquals("com.a/Main", IconPackParser.componentKey("ComponentInfo{com.a/Main}"))
    }

    @Test
    fun `an inner class keeps its dollar sign`() {
        assertEquals("com.a/com.a.Main\$Alias", IconPackParser.componentKey("ComponentInfo{com.a/.Main\$Alias}"))
    }

    @Test
    fun `components that name no class or no package are refused`() {
        for (raw in listOf("ComponentInfo{com.a/}", "ComponentInfo{}", "ComponentInfo{ }", "}{", "", "{", "}", "ComponentInfo{/}", "com.a/com.a.Main")) {
            assertNull("'$raw' was read as a component", IconPackParser.componentKey(raw))
        }
    }
}
