package io.github.lukas0923xcv.phonelauncher.apps

/** Colour arithmetic for icons drawn in one colour, free of Android classes. Colours are 0xAARRGGBB. */
internal object ColorMath {

    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    fun red(color: Int) = (color shr 16) and 0xFF
    fun green(color: Int) = (color shr 8) and 0xFF
    fun blue(color: Int) = color and 0xFF

    fun rgb(red: Int, green: Int, blue: Int): Int = BLACK or (red shl 16) or (green shl 8) or blue

    /** [a] moved towards [b]: 0 is [a], 1 is [b]. The result is opaque. */
    fun blend(a: Int, b: Int, amount: Float): Int {
        fun mix(x: Int, y: Int) = (x + (y - x) * amount).toInt().coerceIn(0, 255)
        return rgb(mix(red(a), red(b)), mix(green(a), green(b)), mix(blue(a), blue(b)))
    }

    /** How bright a colour looks, from 0 for black to 1 for white. */
    fun luminance(color: Int): Float = (0.299f * red(color) + 0.587f * green(color) + 0.114f * blue(color)) / 255f

    /** The shades one icon colour is drawn in. */
    class Shades(val plate: Int, val dark: Int, val light: Int, val mark: Int)

    /**
     * The plate is the colour itself. A symbol on it has to stand out: dark on a bright plate,
     * light on a dark one.
     */
    fun shades(color: Int): Shades {
        val dark = blend(color, BLACK, 0.55f)
        val light = blend(color, WHITE, 0.85f)
        val mark = if (luminance(color) > 0.5f) blend(color, BLACK, 0.7f) else light
        return Shades(color, dark, light, mark)
    }

    /**
     * A colour matrix of four rows of five that maps black to [dark] and white to [light], by
     * brightness. Transparency stays.
     */
    fun duotone(dark: Int, light: Int): FloatArray {
        fun row(d: Int, l: Int): FloatArray {
            val span = (l - d) / 255f
            return floatArrayOf(0.299f * span, 0.587f * span, 0.114f * span, 0f, d.toFloat())
        }
        return row(red(dark), red(light)) + row(green(dark), green(light)) + row(blue(dark), blue(light)) +
            floatArrayOf(0f, 0f, 0f, 1f, 0f)
    }

    /** The memory for drawn icons: a sixth of what the app may use, within 8 and 48 MB. */
    fun cacheBytes(maxMemory: Long): Int = (maxMemory / 6).coerceIn(8L * 1024 * 1024, 48L * 1024 * 1024).toInt()
}
