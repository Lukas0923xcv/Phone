package io.github.lukas0923xcv.phonelauncher.apps

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.util.LruCache
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.ui.dp
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Renders app icons to bitmaps off the main thread and keeps them in memory.
 * All public methods are for the main thread. Callbacks arrive there too.
 */
class IconCache(context: Context) {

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

    /** Forgets every icon, for a new icon size, icon pack or changed apps. */
    fun clear() {
        generation++
        cache.evictAll()
    }

    private var filledForSize = -1
    private var filledForPack: String? = null
    private var filledForTint: IconTint.Palette? = null

    /** The colours of single-colour icons, or null for the apps' own colours. Read by the workers. */
    @Volatile
    private var tint: IconTint.Palette? = null

    /** True when the icon size, icon pack or icon colour differs from what the cache was filled with. */
    fun isOutOfDate(): Boolean {
        val prefs = context.launcherApp.prefs
        return prefs.iconSizeDp != filledForSize || prefs.iconPack != filledForPack || resolveTint() != filledForTint
    }

    /** Forgets every icon when the icon size, icon pack or icon colour differs from what the cache was filled with. */
    fun syncWithSettings() {
        val prefs = context.launcherApp.prefs
        val size = prefs.iconSizeDp
        val packName = prefs.iconPack
        val palette = resolveTint()
        if (size == filledForSize && packName == filledForPack && palette == filledForTint) return
        filledForSize = size
        filledForPack = packName
        filledForTint = palette
        tint = palette
        clear()
    }

    /** The colour of the wallpaper as "#RRGGBB" values, the most prominent first. Empty when the phone does not tell. */
    fun wallpaperColors(): List<String> {
        val colors = readWallpaperColors() ?: return emptyList()
        return listOfNotNull(colors.primaryColor, colors.secondaryColor, colors.tertiaryColor)
            .map { IconTint.format(it.toArgb()) }
    }

    private fun readWallpaperColors(): WallpaperColors? = try {
        context.getSystemService(WallpaperManager::class.java)?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
    } catch (e: Exception) {
        null
    }

    private fun resolveTint(): IconTint.Palette? {
        val setting = context.launcherApp.prefs.iconColor ?: return null
        val colors = readWallpaperColors()
        val lightWallpaper = colors != null && colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        val base = if (setting == IconTint.WALLPAPER) {
            colors?.primaryColor?.toArgb() ?: IconTint.FALLBACK
        } else {
            IconTint.parse(setting) ?: return null
        }
        return IconTint.palette(base, lightWallpaper)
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
        val palette = tint
        // An app's own one-colour symbol (Android's themed icons) looks best. The rest is recoloured.
        val mono: Bitmap? = if (palette != null && !themed) monochrome(drawable, size, palette) else null
        var bitmap: Bitmap = mono ?: render(drawable, size)
        if (mono == null) {
            if (!themed && pack != null) {
                val styled = pack.styleUnthemed(bitmap, size, entry.key)
                if (styled != null) bitmap = styled
            }
            if (palette != null) bitmap = recolour(bitmap, size, palette)
        }
        if (!context.launcherApp.apps.isMainUser(entry.userSerial)) bitmap = badge(bitmap, entry.user, size)
        return bitmap
    }

    /** The app's monochrome layer on a tile of the palette, or null when the app has none. */
    private fun monochrome(drawable: Drawable, size: Int, palette: IconTint.Palette): Bitmap? {
        val adaptive = drawable as? AdaptiveIconDrawable ?: return null
        val symbol = adaptive.monochrome ?: return null
        val tinted = (symbol.constantState?.newDrawable(context.resources) ?: symbol).mutate()
        tinted.setTint(palette.foreground)
        return render(AdaptiveIconDrawable(ColorDrawable(palette.background), tinted), size)
    }

    /** The icon in the two colours of the palette. A bare symbol without a tile gets a round one. */
    private fun recolour(bitmap: Bitmap, size: Int, palette: IconTint.Palette): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val hasTile = IconTint.recolour(pixels, palette)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (hasTile) {
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            return out
        }
        val symbol = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.color = palette.background
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        // The symbol shrinks to fit inside the circle.
        val inset = size * 0.18f
        canvas.drawBitmap(symbol, null, android.graphics.RectF(inset, inset, size - inset, size - inset), paint)
        symbol.recycle()
        return out
    }

    private fun renderShortcut(item: ShortcutItem, user: UserHandle?, size: Int): Bitmap? {
        if (user == null) return null
        val access = ShortcutAccess(context)
        val info = access.find(item.packageName, item.shortcutId, user) ?: return null
        val drawable = access.icon(info, context.resources.displayMetrics.densityDpi) ?: return null
        var bitmap = render(drawable, size)
        tint?.let { bitmap = recolour(bitmap, size, it) }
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

    private fun cacheBytes(): Int {
        val sixth = Runtime.getRuntime().maxMemory() / 6
        return sixth.coerceIn(8L * 1024 * 1024, 48L * 1024 * 1024).toInt()
    }
}
