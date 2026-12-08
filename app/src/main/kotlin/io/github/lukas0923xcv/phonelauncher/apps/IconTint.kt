package io.github.lukas0923xcv.phonelauncher.apps

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The colour math for single-colour icons. Plain integers only, so the unit tests run without
 * Android. A colour is 0xAARRGGBB as everywhere in Android.
 *
 * Every icon becomes a tile in [Palette.background] with its symbol in [Palette.foreground]. Both
 * share the hue of the chosen colour; only the lightness differs, so the icons stay readable
 * whatever colour was chosen.
 */
object IconTint {

    /** The setting value for "take the colour from the wallpaper". */
    const val WALLPAPER = "wallpaper"

    /** Used when the wallpaper does not tell its colours. */
    const val FALLBACK = 0xFF607D8B.toInt()

    data class Palette(val background: Int, val foreground: Int)

    /** "#RRGGBB" or "RRGGBB" to an opaque colour, null for anything else. */
    fun parse(value: String?): Int? {
        val hex = value?.trim()?.removePrefix("#") ?: return null
        if (hex.length != 6) return null
        val rgb = hex.toIntOrNull(16) ?: return null
        return (0xFF shl 24) or rgb
    }

    fun format(color: Int): String = "#%06X".format(color and 0xFFFFFF)

    /**
     * A light tile with a dark symbol where the wallpaper is light, and a dark tile with a light
     * symbol where it is dark.
     */
    fun palette(base: Int, lightWallpaper: Boolean): Palette {
        val (h, s, _) = toHsl(base)
        return if (lightWallpaper) {
            Palette(fromHsl(h, min(s, 0.55f), 0.90f), fromHsl(h, min(s, 0.60f), 0.30f))
        } else {
            Palette(fromHsl(h, min(s, 0.45f), 0.17f), fromHsl(h, min(s, 0.70f), 0.82f))
        }
    }

    /** Perceived brightness from 0 to 1. */
    fun luminance(color: Int): Float {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        return (0.299f * r + 0.587f * g + 0.114f * b) / 255f
    }

    /**
     * Recolours an icon in place. [pixels] are unpremultiplied ARGB as Bitmap.getPixels returns
     * them. The brightness that most of the icon has is taken for its tile and gets the
     * background colour; whatever stands out from it gets the foreground colour, whether the
     * symbol is darker or lighter than its tile. Returns false when the icon has no tile of its
     * own (a bare symbol), which the caller then puts on one.
     */
    fun recolour(pixels: IntArray, palette: Palette): Boolean {
        val counts = IntArray(BUCKETS)
        val sums = FloatArray(BUCKETS)
        var opaque = 0
        for (p in pixels) {
            if ((p ushr 24) < 200) continue
            opaque++
            val lum = luminance(p)
            val bucket = min(BUCKETS - 1, (lum * BUCKETS).toInt())
            counts[bucket]++
            sums[bucket] += lum
        }
        if (opaque == 0) return false
        val hasTile = opaque >= pixels.size * TILE_COVERAGE
        // The mean brightness of the most common brightness band.
        val mode = counts.indices.maxBy { counts[it] }
        val tile = sums[mode] / counts[mode]
        val range = max(tile, 1f - tile).coerceAtLeast(0.2f)
        for (i in pixels.indices) {
            val p = pixels[i]
            val alpha = p ushr 24
            if (alpha == 0) continue
            // A bare symbol is all foreground. On a tile, the distance from the tile's brightness
            // decides, with a small dead zone so that gradients in the tile stay one colour.
            val t = if (hasTile) ((abs(luminance(p) - tile) / range - DEAD_ZONE) * 1.8f).coerceIn(0f, 1f) else 1f
            pixels[i] = (alpha shl 24) or (mix(palette.background, palette.foreground, t) and 0xFFFFFF)
        }
        return hasTile
    }

    fun mix(from: Int, to: Int, t: Float): Int {
        fun channel(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * t).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun toHsl(color: Int): Triple<Float, Float, Float> {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val l = (maxC + minC) / 2f
        val d = maxC - minC
        if (d == 0f) return Triple(0f, 0f, l)
        val s = d / (1f - abs(2f * l - 1f))
        val h = when (maxC) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return Triple(if (h < 0f) h + 360f else h, s.coerceIn(0f, 1f), l)
    }

    private fun fromHsl(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun byte(v: Float) = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }

    private const val BUCKETS = 16
    private const val DEAD_ZONE = 0.08f

    /** Share of the square an icon must cover to count as having a tile of its own. */
    private const val TILE_COVERAGE = 0.5f
}
