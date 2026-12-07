package io.github.lukas0923xcv.phonelauncher.apps

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import kotlin.math.abs

/** An installed icon pack, opened through its own resources. */
class IconPack private constructor(
    val packageName: String,
    private val resources: Resources,
    private val map: IconPackMap,
) {
    private val backs: List<Bitmap> by lazy { map.backs.mapNotNull { bitmapNamed(it) } }
    private val mask: Bitmap? by lazy { map.mask?.let { bitmapNamed(it) } }
    private val upon: Bitmap? by lazy { map.upon?.let { bitmapNamed(it) } }

    /** The pack's own icon for an app, or null when the pack has none. */
    fun themedIcon(component: ComponentName, density: Int): Drawable? {
        val name = map.drawables["${component.packageName}/${component.className}"] ?: return null
        return drawableNamed(name, density)
    }

    /**
     * Dresses an app's own icon in the pack's style (background, cut-out mask,
     * overlay). Returns null when the pack defines no such style.
     */
    fun styleUnthemed(icon: Bitmap, size: Int, key: String): Bitmap? {
        if (backs.isEmpty() && mask == null && upon == null) return null
        val full = Rect(0, 0, size, size)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val inner = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val innerCanvas = Canvas(inner)
        val scaled = (size * map.scale).toInt().coerceIn(1, size)
        val offset = (size - scaled) / 2
        innerCanvas.drawBitmap(icon, null, Rect(offset, offset, offset + scaled, offset + scaled), paint)
        mask?.let {
            val cut = Paint(paint)
            cut.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            innerCanvas.drawBitmap(it, null, full, cut)
        }

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (backs.isNotEmpty()) canvas.drawBitmap(backs[abs(key.hashCode() % backs.size)], null, full, paint)
        canvas.drawBitmap(inner, 0f, 0f, paint)
        upon?.let { canvas.drawBitmap(it, null, full, paint) }
        return out
    }

    // Icon packs are other apps: their drawables can only be found by name.
    @SuppressLint("DiscouragedApi")
    private fun drawableNamed(name: String, density: Int): Drawable? {
        val id = resources.getIdentifier(name, "drawable", packageName)
        if (id == 0) return null
        return try {
            if (density > 0) resources.getDrawableForDensity(id, density, null) else resources.getDrawable(id, null)
        } catch (e: Exception) {
            null
        }
    }

    private fun bitmapNamed(name: String): Bitmap? = (drawableNamed(name, 0) as? BitmapDrawable)?.bitmap

    class Info(val packageName: String, val label: String)

    companion object {
        /** Intent actions by which icon packs announce themselves. */
        private val PACK_ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "org.adw.launcher.icons.ACTION_PICK_ICON",
            "com.novalauncher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "com.anddoes.launcher.THEME",
        )

        fun installed(context: Context): List<Info> {
            val pm = context.packageManager
            val found = LinkedHashMap<String, Info>()
            for (action in PACK_ACTIONS) {
                val matches = try {
                    pm.queryIntentActivities(Intent(action), 0)
                } catch (e: Exception) {
                    emptyList()
                }
                for (match in matches) {
                    val info = match.activityInfo ?: continue
                    if (info.packageName == context.packageName || info.packageName in found) continue
                    found[info.packageName] = Info(info.packageName, info.applicationInfo.loadLabel(pm).toString())
                }
            }
            return found.values.sortedBy { it.label.lowercase() }
        }

        @SuppressLint("DiscouragedApi")
        fun load(context: Context, packageName: String): IconPack? {
            return try {
                val resources = context.packageManager.getResourcesForApplication(packageName)
                val xmlId = resources.getIdentifier("appfilter", "xml", packageName)
                val map = if (xmlId != 0) {
                    resources.getXml(xmlId).use { IconPackParser.parse(it) }
                } else {
                    resources.assets.open("appfilter.xml").use { stream ->
                        val parser: XmlPullParser = Xml.newPullParser()
                        parser.setInput(stream, null)
                        IconPackParser.parse(parser)
                    }
                }
                IconPack(packageName, resources, map)
            } catch (e: Exception) {
                null
            }
        }
    }
}
