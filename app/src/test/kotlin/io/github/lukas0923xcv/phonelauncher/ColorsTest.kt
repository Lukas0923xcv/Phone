package io.github.lukas0923xcv.phonelauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The colours of the launcher's own panels, light and dark, fixed and taken from the wallpaper:
 * every palette has every colour, and text can be read on its background in each of them.
 */
class ColorsTest {

    private val module = File(System.getProperty("phone.app.dir") ?: ".").canonicalFile
    private val res = File(module, "src/main/res")

    private val light = load("values")
    private val dark = load("values-night")
    private val lightWallpaper = load("values-v31")
    private val darkWallpaper = load("values-night-v31")
    private val palettes = mapOf(
        "light" to light, "dark" to dark, "light from the wallpaper" to lightWallpaper,
        "dark from the wallpaper" to darkWallpaper,
    )

    /** The colours that follow the theme. The icon background and the scrim are the same everywhere. */
    private val themed = setOf("surface", "surface_variant", "on_surface", "on_surface_dim", "accent", "on_accent")

    private fun load(folder: String): Map<String, String> {
        val file = File(res, "$folder/colors.xml")
        assertTrue("missing $file", file.isFile)
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val out = LinkedHashMap<String, String>()
        val nodes = root.getElementsByTagName("color")
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as Element
            val name = node.getAttribute("name")
            assertTrue("$folder: the colour $name is there twice", name !in out)
            out[name] = node.textContent.trim()
        }
        return out
    }

    /**
     * How bright a colour is, from 0 to 1. A fixed colour is computed the usual way. A colour taken
     * from the wallpaper is one step of Android's palettes, and the step says how light it is
     * whatever the wallpaper: step 0 is white, 500 is the middle, 1000 is black.
     */
    private fun brightness(value: String): Double {
        if (value.startsWith("#")) {
            val hex = value.removePrefix("#").takeLast(6)
            assertEquals("not a colour: $value", 6, hex.length)
            val channels = (0..2).map { hex.substring(it * 2, it * 2 + 2).toInt(16) / 255.0 }
                .map { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
        }
        val match = Regex("^@android:color/system_(accent|neutral)[123]_(\\d+)$").find(value)
            ?: error("neither a fixed colour nor a step of the wallpaper palette: $value")
        val step = match.groupValues[2].toInt()
        val lightness = when (step) {
            0 -> 100.0
            10 -> 99.0
            50 -> 95.0
            else -> 100.0 - step / 10.0
        }
        return if (lightness > 8) ((lightness + 16) / 116).pow(3.0) else lightness / 903.3
    }

    private fun contrast(a: String, b: String): Double {
        val first = brightness(a)
        val second = brightness(b)
        return (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    private fun assertReadable(palette: String, text: String, background: String, atLeast: Double = 4.5) {
        val colours = palettes.getValue(palette)
        val ratio = contrast(colours.getValue(text), colours.getValue(background))
        assertTrue(
            "$palette: $text on $background has a contrast of ${"%.2f".format(ratio)}, less than $atLeast",
            ratio >= atLeast,
        )
    }

    // Every palette is complete

    @Test
    fun `the light palette has every themed colour`() {
        assertTrue(light.keys.containsAll(themed))
    }

    @Test
    fun `the dark palette changes exactly the themed colours`() {
        assertEquals(themed, dark.keys)
    }

    @Test
    fun `the palettes from the wallpaper change exactly the themed colours`() {
        assertEquals(themed, lightWallpaper.keys)
        assertEquals(themed, darkWallpaper.keys)
    }

    @Test
    fun `fixed palettes hold fixed colours, with all four parts`() {
        for ((folder, colours) in listOf("values" to light, "values-night" to dark)) {
            for ((name, value) in colours) {
                if (name == "ic_launcher_background") continue
                assertTrue("$folder: $name is $value", Regex("^#[0-9A-F]{8}$").matches(value))
            }
        }
    }

    @Test
    fun `the palettes from the wallpaper only use Android's wallpaper colours`() {
        for (colours in listOf(lightWallpaper, darkWallpaper)) {
            for ((name, value) in colours) {
                assertTrue("$name is $value", Regex("^@android:color/system_(accent|neutral)[123]_\\d+$").matches(value))
            }
        }
    }

    @Test
    fun `every step of the wallpaper palettes is one that Android has`() {
        val steps = setOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)
        for (colours in listOf(lightWallpaper, darkWallpaper)) {
            for (value in colours.values) assertTrue(value, value.substringAfterLast('_').toInt() in steps)
        }
    }

    @Test
    fun `panels are solid, so the wallpaper never shines through text`() {
        for (colours in listOf(light, dark)) {
            for (name in themed) assertTrue("$name is see-through", colours.getValue(name).startsWith("#FF"))
        }
    }

    @Test
    fun `the scrim is see-through and dark`() {
        val scrim = light.getValue("scrim")
        val alpha = scrim.removePrefix("#").take(2).toInt(16)
        assertTrue(alpha in 0x33..0xCC)
        assertTrue(brightness(scrim) < 0.05)
    }

    @Test
    fun `every colour the code asks for exists`() {
        val used = File(module, "src/main/kotlin").walkTopDown().filter { it.extension == "kt" }
            .flatMap { Regex("R\\.color\\.([a-z_0-9]+)").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
        assertTrue(used.isNotEmpty())
        assertTrue("missing: ${used - light.keys}", light.keys.containsAll(used))
    }

    @Test
    fun `every colour is used by the code, a theme or the icon`() {
        val kotlin = File(module, "src/main/kotlin").walkTopDown().filter { it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        val xml = res.walkTopDown().filter { it.extension == "xml" && it.name != "colors.xml" }
            .joinToString("\n") { it.readText() }
        for (name in light.keys) {
            assertTrue("$name is never used", "R.color.$name" in kotlin || "@color/$name" in xml)
        }
    }

    // Light is light and dark is dark

    @Test
    fun `light panels are light and dark panels are dark`() {
        for (palette in listOf(light, lightWallpaper)) {
            assertTrue(brightness(palette.getValue("surface")) > 0.7)
            assertTrue(brightness(palette.getValue("on_surface")) < 0.1)
        }
        for (palette in listOf(dark, darkWallpaper)) {
            assertTrue(brightness(palette.getValue("surface")) < 0.1)
            assertTrue(brightness(palette.getValue("on_surface")) > 0.7)
        }
    }

    @Test
    fun `the second panel colour differs from the first, but not by much`() {
        for ((name, palette) in palettes) {
            val ratio = contrast(palette.getValue("surface"), palette.getValue("surface_variant"))
            assertTrue("$name: the two panel colours look the same", ratio > 1.05)
            assertTrue("$name: the two panel colours are far apart (${"%.2f".format(ratio)})", ratio < 2.0)
        }
    }

    @Test
    fun `dim text is dimmer than normal text and still text`() {
        for ((name, palette) in palettes) {
            val normal = contrast(palette.getValue("on_surface"), palette.getValue("surface"))
            val dim = contrast(palette.getValue("on_surface_dim"), palette.getValue("surface"))
            assertTrue("$name: dim text is not dimmer", dim < normal)
        }
    }

    // Text can be read

    @Test
    fun `normal text can be read on a panel`() {
        for (palette in palettes.keys) assertReadable(palette, "on_surface", "surface", 7.0)
    }

    @Test
    fun `normal text can be read on the second panel colour`() {
        for (palette in palettes.keys) assertReadable(palette, "on_surface", "surface_variant", 7.0)
    }

    @Test
    fun `dim text can be read on a panel`() {
        for (palette in palettes.keys) assertReadable(palette, "on_surface_dim", "surface")
    }

    @Test
    fun `accent text can be read on a panel`() {
        for (palette in palettes.keys) assertReadable(palette, "accent", "surface")
    }

    @Test
    fun `text on the accent colour can be read`() {
        for (palette in palettes.keys) assertReadable(palette, "on_accent", "accent")
    }

    @Test
    fun `the accent stands out from the second panel colour`() {
        for (palette in palettes.keys) assertReadable(palette, "accent", "surface_variant", 3.0)
    }

    // The measuring itself

    @Test
    fun `black on white has the largest contrast there is`() {
        assertEquals(21.0, contrast("#FF000000", "#FFFFFFFF"), 0.01)
        assertEquals(21.0, contrast("@android:color/system_neutral1_1000", "@android:color/system_neutral1_0"), 0.01)
    }

    @Test
    fun `a colour on itself has no contrast`() {
        assertEquals(1.0, contrast("#FF2F4B8F", "#FF2F4B8F"), 0.0001)
        assertEquals(1.0, contrast("@android:color/system_accent1_600", "@android:color/system_accent2_600"), 0.0001)
    }

    @Test
    fun `the steps of a wallpaper palette get darker as the number grows`() {
        val steps = listOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)
        val values = steps.map { brightness("@android:color/system_neutral1_$it") }
        assertEquals(values.sortedDescending(), values)
        assertEquals(values.size, values.toSet().size)
    }

    @Test
    fun `the middle step of a palette is the middle grey`() {
        // Lightness 50 is a luminance of about 0.184, the grey that #777777 comes close to.
        assertEquals(0.184, brightness("@android:color/system_neutral1_500"), 0.002)
        assertEquals(brightness("#FF777777"), brightness("@android:color/system_neutral1_500"), 0.01)
    }
}
