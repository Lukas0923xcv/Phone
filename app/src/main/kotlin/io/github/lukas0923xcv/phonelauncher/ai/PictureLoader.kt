package io.github.lukas0923xcv.phonelauncher.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream

/**
 * Reads a picture the user chose and makes a JPEG of it that Claude can take. Android's decoder
 * turns the picture upright by its EXIF data and scales it while it reads, so a 50-megapixel photo
 * never sits in memory at full size. Runs on a background thread.
 */
object PictureLoader {

    class Encoded(val mediaType: String, val data: String, val width: Int, val height: Int)

    fun load(context: Context, uri: Uri): Encoded? {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val (width, height) = PictureMath.fit(info.size.width, info.size.height)
                decoder.setTargetSize(width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: Exception) {
            Log.w(TAG, "cannot read the picture $uri", e)
            return null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "the picture $uri is too large to read", e)
            return null
        }
        // JPEG has no transparency, and a transparent screenshot would turn black around its content.
        val opaque = if (bitmap.hasAlpha()) onWhite(bitmap) else bitmap
        try {
            for (quality in PictureMath.QUALITIES) {
                val out = ByteArrayOutputStream()
                opaque.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (PictureMath.small(out.size())) {
                    return Encoded("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP), opaque.width, opaque.height)
                }
            }
            Log.w(TAG, "the picture $uri stays too large even at low quality")
            return null
        } finally {
            if (opaque !== bitmap) opaque.recycle()
            bitmap.recycle()
        }
    }

    private fun onWhite(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, 0f, 0f, null)
        return out
    }

    private const val TAG = "PhoneLauncher"
}
