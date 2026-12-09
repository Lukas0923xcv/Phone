package io.github.lukas0923xcv.phonelauncher.ai

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The size and file size a picture from the user is sent to Claude at. Claude scales anything
 * larger down before it looks, so sending more only costs time on the phone's connection.
 */
object PictureMath {

    /** The longest edge Claude takes without scaling. */
    const val MAX_EDGE = 1568

    /** About the most pixels Claude takes without scaling. */
    const val MAX_PIXELS = 1_150_000

    /** The API takes at most 5 MB of base64 per picture, which is 3.75 MB of JPEG. This leaves room. */
    const val MAX_BYTES = 3_500_000

    /** JPEG qualities to try in turn until the picture is small enough. */
    val QUALITIES = listOf(85, 70, 55, 40)

    /** Width and height to decode at: the picture's own size, scaled down to fit both limits, never up. */
    fun fit(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return max(1, width) to max(1, height)
        val scale = min(
            1.0,
            min(MAX_EDGE.toDouble() / max(width, height), sqrt(MAX_PIXELS.toDouble() / (width.toLong() * height))),
        )
        if (scale >= 1.0) return width to height
        // The small addition keeps 12000 * (1568 / 12000) at 1568, which floating point makes 1567.99...
        return max(1, floor(width * scale + 1e-6).toInt()) to max(1, floor(height * scale + 1e-6).toInt())
    }

    /** Whether a JPEG of this many bytes may go to the API. */
    fun small(bytes: Int): Boolean = bytes in 1..MAX_BYTES
}
