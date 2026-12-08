package io.github.lukas0923xcv.phonelauncher.apps

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.util.LruCache
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.settings.Prefs
import io.github.lukas0923xcv.phonelauncher.ui.dp
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Renders app icons to bitmaps off the main thread and keeps them in memory.
 * All public methods are for the main thread. Callbacks arrive there too.
 */
class IconCache(context: Context) {

    private companion object {
        /** Used for "match the wallpaper" while the wallpaper's colours are not known. */
        const val DEFAULT_TINT = 0xFF3F6E6A.toInt()
    }

    private val context = context.applicationContext
    private val launcherApps = this.context.getSystemService(LauncherApps::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(2)

    private val cache = object : LruCache<String, Bitmap>(cacheBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Callbacks waiting for an icon that is being rendered. */
    private val waiting = HashMap<String, ArrayList<(Bitmap) -> Unit>>()

    /** Icons that are being rendered for an app that was updated in the meantime. */
    private val outdated = HashSet<String>()

    /** Goes up on every [clear]. An icon rendered with old settings is rendered again and not handed out. */
    @Volatile
    private var generation = 0

    private class LoadedPack(val name: String?, val generation: Int, val pack: IconPack?)

    @Volatile
    private var loadedPack: LoadedPack? = null
    private val packLock = Any()

    val iconSizePx: Int
        get() = context.dp(context.launcherApp.prefs.iconSizeDp)

    /** The main colour of the wallpaper, for icons coloured to match it. Set by the home screen. */
    var wallpaperColor: Int? = null

    /** The colour every icon is drawn in, or null for the apps' own colours. Read on the main thread. */
    @Volatile
    private var tint: Int? = null

    private fun currentTint(): Int? = when (val setting = context.launcherApp.prefs.iconTint) {
        null -> null
        Prefs.TINT_WALLPAPER -> wallpaperColor ?: DEFAULT_TINT
        else -> Prefs.parseColor(setting)
    }

    /** Forgets every icon, for a new icon size, icon pack or changed apps. */
    fun clear() {
        generation++
        cache.evictAll()
    }

    private var filledForSize = -1
    private var filledForPack: String? = null
    private var filledForTint: Int? = null

    /** Forgets every icon when the icon size or icon pack setting differs from what the cache was filled with. */
    fun syncWithSettings() {
        val prefs = context.launcherApp.prefs
        val size = prefs.iconSizeDp
        val packName = prefs.iconPack
        val wantedTint = currentTint()
        if (size == filledForSize && packName == filledForPack && wantedTint == filledForTint) return
        filledForSize = size
        filledForPack = packName
        filledForTint = wantedTint
        tint = wantedTint
        clear()
    }

    /** Forgets the icons of one app, after it was updated. */
    fun forgetPackage(packageName: String) {
        val ofPackage = { key: String -> key.startsWith("$packageName/") || key.startsWith("shortcut:$packageName/") }
        for (key in cache.snapshot().keys) {
            if (ofPackage(key)) cache.remove(key)
        }
        for (key in waiting.keys) {
            if (ofPackage(key)) outdated.add(key)
        }
    }

    fun cachedApp(entry: AppEntry): Bitmap? = cache.get(entry.key)

    fun loadApp(entry: AppEntry, onReady: (Bitmap) -> Unit) {
        val key = entry.key
        val cached = cache.get(key)
        if (cached != null) {
            onReady(cached)
            return
        }
        enqueue(key, onReady) { size -> renderApp(entry, size) }
    }

    fun loadShortcut(item: ShortcutItem, user: UserHandle?, onReady: (Bitmap) -> Unit) {
        val key = "shortcut:${item.packageName}/${item.shortcutId}#${item.userSerial}"
        val cached = cache.get(key)
        if (cached != null) {
            onReady(cached)
            return
        }
        enqueue(key, onReady) { size -> renderShortcut(item, user, size) }
    }

    /** A plain placeholder in the current icon size, for apps that are missing. */
    fun placeholder(): Bitmap {
        val key = "placeholder"
        cache.get(key)?.let { return it }
        val bitmap = render(context.packageManager.defaultActivityIcon, iconSizePx)
        cache.put(key, bitmap)
        return bitmap
    }

    private fun enqueue(key: String, onReady: (Bitmap) -> Unit, render: (size: Int) -> Bitmap?) {
        val queue = waiting[key]
        if (queue != null) {
            queue.add(onReady)
            return
        }
        waiting[key] = arrayListOf(onReady)
        start(key, render)
    }

    private fun start(key: String, render: (size: Int) -> Bitmap?) {
        val startedIn = generation
        val size = iconSizePx
        workers.execute {
            val bitmap = try {
                render(size)
            } catch (e: Throwable) {
                null
            }
            main.post {
                val appUpdated = outdated.remove(key)
                if (startedIn != generation || appUpdated) {
                    // The icon size, the icon pack or the app itself changed while this icon was
                    // rendered. Callbacks may have joined since, and all of them get the new one.
                    start(key, render)
                    return@post
                }
                val callbacks = waiting.remove(key) ?: return@post
                val result = bitmap ?: placeholder()
                if (bitmap != null) cache.put(key, bitmap)
                for (callback in callbacks) callback(result)
            }
        }
    }

    /**
     * The icon pack of the setting, for the worker threads. It is read again after every
     * [clear], and a pack that was read while the setting changed is not kept.
     */
    private fun currentPack(): IconPack? {
        val name = context.launcherApp.prefs.iconPack
        val wanted = generation
        loadedPack?.let { if (it.name == name && it.generation == wanted) return it.pack }
        // One worker reads the pack. The other one waits here and then finds it.
        synchronized(packLock) {
            loadedPack?.let { if (it.name == name && it.generation == wanted) return it.pack }
            val pack = if (name == null) null else IconPack.load(context, name)
            loadedPack = LoadedPack(name, wanted, pack)
            return pack
        }
    }

    private fun renderApp(entry: AppEntry, size: Int): Bitmap {
        val density = context.resources.displayMetrics.densityDpi
        val pack = currentPack()
        var drawable = pack?.themedIcon(entry.component, density)
        val themed = drawable != null
        if (drawable == null) {
            val info = launcherApps?.resolveActivity(Intent().setComponent(entry.component), entry.user)
            drawable = info?.getIcon(density) ?: context.packageManager.defaultActivityIcon
        }
        val color = tint
        var bitmap = if (color != null) renderTinted(drawable, size, color) else render(drawable, size)
        if (color == null && !themed && pack != null) pack.styleUnthemed(bitmap, size, entry.key)?.let { bitmap = it }
        if (!context.launcherApp.apps.isMainUser(entry.userSerial)) bitmap = badge(bitmap, entry.user, size)
        return bitmap
    }

    private fun renderShortcut(item: ShortcutItem, user: UserHandle?, size: Int): Bitmap? {
        if (user == null) return null
        val access = ShortcutAccess(context)
        val info = access.find(item.packageName, item.shortcutId, user) ?: return null
        val drawable = access.icon(info, context.resources.displayMetrics.densityDpi) ?: return null
        val color = tint
        var bitmap = if (color != null) renderTinted(drawable, size, color) else render(drawable, size)
        if (!context.launcherApp.apps.isMainUser(item.userSerial)) bitmap = badge(bitmap, user, size)
        return bitmap
    }

    /** Adds the work profile badge that Android draws on apps of a second profile. */
    private fun badge(bitmap: Bitmap, user: UserHandle, size: Int): Bitmap = try {
        render(context.packageManager.getUserBadgedIcon(BitmapDrawable(context.resources, bitmap), user), size)
    } catch (e: Exception) {
        bitmap
    }

    private fun render(drawable: Drawable, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val width = drawable.intrinsicWidth
        val height = drawable.intrinsicHeight
        if (drawable is AdaptiveIconDrawable || width <= 0 || height <= 0 || width == height) {
            drawable.setBounds(0, 0, size, size)
        } else {
            // An old-style icon that is not square keeps its proportions.
            val scale = size.toFloat() / max(width, height)
            val w = (width * scale).toInt()
            val h = (height * scale).toInt()
            val left = (size - w) / 2
            val top = (size - h) / 2
            drawable.setBounds(left, top, left + w, top + h)
        }
        drawable.draw(canvas)
        return bitmap
    }

    /**
     * Draws an icon in shades of one colour. An app that offers a one-colour version of its icon
     * (Android 13's themed icons) gets that drawn on a plate of the colour. Every other icon keeps
     * its shapes and light and dark parts, mapped onto shades of the colour.
     */
    private fun renderTinted(drawable: Drawable, size: Int, color: Int): Bitmap {
        val plate = color
        val dark = blend(color, Color.BLACK, 0.55f)
        val light = blend(color, Color.WHITE, 0.85f)
        val mark = if (luminance(plate) > 0.5f) blend(color, Color.BLACK, 0.7f) else light
        if (drawable is AdaptiveIconDrawable) {
            val mono = drawable.monochrome?.mutate()
            val front = if (mono != null) {
                mono.setTint(mark)
                mono
            } else {
                drawable.foreground?.mutate()?.apply { colorFilter = duotone(dark, light) }
            }
            if (front != null) return render(AdaptiveIconDrawable(ColorDrawable(plate), front), size)
        }
        val plain = render(drawable, size)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(plain, 0f, 0f, Paint().apply { colorFilter = duotone(dark, light) })
        return out
    }

    /** Maps black to [dark] and white to [light], by brightness. Transparency stays. */
    private fun duotone(dark: Int, light: Int): ColorMatrixColorFilter {
        fun row(d: Int, l: Int): FloatArray {
            val span = (l - d) / 255f
            return floatArrayOf(0.299f * span, 0.587f * span, 0.114f * span, 0f, d.toFloat())
        }
        val r = row(Color.red(dark), Color.red(light))
        val g = row(Color.green(dark), Color.green(light))
        val b = row(Color.blue(dark), Color.blue(light))
        return ColorMatrixColorFilter(ColorMatrix(r + g + b + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
    }

    private fun blend(a: Int, b: Int, amount: Float): Int {
        fun mix(x: Int, y: Int) = (x + (y - x) * amount).toInt().coerceIn(0, 255)
        return Color.rgb(mix(Color.red(a), Color.red(b)), mix(Color.green(a), Color.green(b)), mix(Color.blue(a), Color.blue(b)))
    }

    private fun luminance(color: Int): Float =
        (0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)) / 255f

    private fun cacheBytes(): Int {
        val sixth = Runtime.getRuntime().maxMemory() / 6
        return sixth.coerceIn(8L * 1024 * 1024, 48L * 1024 * 1024).toInt()
    }
}
