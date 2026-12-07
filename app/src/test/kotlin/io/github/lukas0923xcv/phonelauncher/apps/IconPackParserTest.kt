package io.github.lukas0923xcv.phonelauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.StringReader

class IconPackParserTest {

    private fun parse(xml: String): IconPackMap {
        val parser = KXmlParser()
        parser.setInput(StringReader(xml))
        return IconPackParser.parse(parser)
    }

    @Test
    fun `items, backgrounds, mask and scale are read`() {
        val map = parse(
            """
            <resources>
                <iconback img1="back_a" img2="back_b" />
                <iconmask img1="mask" />
                <iconupon img1="upon" />
                <scale factor="0.75" />
                <item component="ComponentInfo{com.example/com.example.Main}" drawable="example" />
                <item component="ComponentInfo{com.short/.Start}" drawable="short_start" />
            </resources>
            """.trimIndent(),
        )
        assertEquals("example", map.drawables["com.example/com.example.Main"])
        assertEquals("short_start", map.drawables["com.short/com.short.Start"])
        assertEquals(listOf("back_a", "back_b"), map.backs)
        assertEquals("mask", map.mask)
        assertEquals("upon", map.upon)
        assertEquals(0.75f, map.scale, 0.0001f)
    }

    @Test
    fun `broken entries are skipped and the first entry for an app wins`() {
        val map = parse(
            """
            <resources>
                <item component="ComponentInfo{com.example/com.example.Main}" drawable="first" />
                <item component="ComponentInfo{com.example/com.example.Main}" drawable="second" />
                <item component=":CALENDAR" drawable="calendar" />
                <item component="ComponentInfo{broken" drawable="broken" />
                <item component="ComponentInfo{com.nodrawable/com.nodrawable.Main}" />
                <scale factor="banana" />
            </resources>
            """.trimIndent(),
        )
        assertEquals(mapOf("com.example/com.example.Main" to "first"), map.drawables)
        assertEquals(1f, map.scale, 0.0001f)
    }

    @Test
    fun `entries before damaged xml are kept`() {
        val map = parse(
            """
            <resources>
                <item component="ComponentInfo{com.a/com.a.Main}" drawable="a" />
                <item component="ComponentInfo{com.b/com.b.Main}" drawable="b"
            """.trimIndent(),
        )
        assertEquals("a", map.drawables["com.a/com.a.Main"])
    }

    @Test
    fun `component keys`() {
        assertEquals("p/p.C", IconPackParser.componentKey("ComponentInfo{p/p.C}"))
        assertEquals("p/p.C", IconPackParser.componentKey("ComponentInfo{p/.C}"))
        assertNull(IconPackParser.componentKey(null))
        assertNull(IconPackParser.componentKey("ComponentInfo{p}"))
        assertNull(IconPackParser.componentKey("ComponentInfo{/C}"))
        assertNull(IconPackParser.componentKey("p/C"))
    }
}
