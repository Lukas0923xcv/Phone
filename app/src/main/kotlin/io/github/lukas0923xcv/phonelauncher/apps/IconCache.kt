package io.github.lukas0923xcv.phonelauncher.apps

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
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

    /** Goes up on every [clear], so that results rendered with old settings are not cached. */
    private var generation = 0

    @Volatile
    private var pack: IconPack? = null

    @Volatile
    private var packResolved = false

    val iconSizePx: Int
        get() = context.dp(context.launcherApp.prefs.iconSizeDp)

    /** Forgets every icon, for a new icon size, icon pack or changed apps. */
    fun clear() {
        generation++
        packResolved = false
        cache.evictAll()
    }

    private var filledForSize = -1
    private var filledForPack: String? = null

    /** Forgets every icon when the icon size or icon pack setting differs from what the cache was filled with. */
    fun syncWithSettings() {
        val prefs = context.launcherApp.prefs
        val size = prefs.iconSizeDp
        val packName = prefs.iconPack
        if (size == filledForSize && packName == filledForPack) return
        filledForSize = size
        filledForPack = packName
        clear()
    }

    /** Forgets the icons of one app, after it was updated. */
    fun forgetPackage(packageName: String) {
        for (key in cache.snapshot().keys) {
            if (key.startsWith("$packageName/") || key.startsWith("shortcut:$packageName/")) cache.remove(key)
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
        val size = iconSizePx
        enqueue(key, onReady) { renderApp(entry, size) }
    }

    fun loadShortcut(item: ShortcutItem, user: UserHandle?, onReady: (Bitmap) -> Unit) {
        val key = "shortcut:${item.packageName}/${item.shortcutId}#${item.userSerial}"
        val cached = cache.get(key)
        if (cached != null) {
            onReady(cached)
            return
        }
        val size = iconSizePx
        enqueue(key, onReady) { renderShortcut(item, user, size) }
    }

    /** A plain placeholder in the current icon size, for apps that are missing. */
    fun placeholder(): Bitmap {
        val key = "placeholder"
        cache.get(key)?.let { return it }
        val bitmap = render(context.packageManager.defaultActivityIcon, iconSizePx)
        cache.put(key, bitmap)
        return bitmap
    }

    private fun enqueue(key: String, onReady: (Bitmap) -> Unit, render: () -> Bitmap?) {
        val queue = waiting[key]
        if (queue != null) {
            queue.add(onReady)
            return
        }
        waiting[key] = arrayListOf(onReady)
        val startedIn = generation
        workers.execute {
            val bitmap = try {
                render()
            } catch (e: Throwable) {
                null
            }
            main.post {
                val callbacks = waiting.remove(key) ?: return@post
                val result = bitmap ?: placeholder()
                if (bitmap != null && startedIn == generation) cache.put(key, bitmap)
                for (callback in callbacks) callback(result)
            }
        }
    }

    private fun currentPack(): IconPack? {
        if (!packResolved) {
            synchronized(this) {
                if (!packResolved) {
                    val name = context.launcherApp.prefs.iconPack
                    pack = if (name == null) null else IconPack.load(context, name)
                    packResolved = true
                }
            }
        }
        return pack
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
        var bitmap = render(drawable, size)
        if (!themed && pack != null) pack.styleUnthemed(bitmap, size, entry.key)?.let { bitmap = it }
        if (!context.launcherApp.apps.isMainUser(entry.userSerial)) bitmap = badge(bitmap, entry.user, size)
        return bitmap
    }

    private fun renderShortcut(item: ShortcutItem, user: UserHandle?, size: Int): Bitmap? {
        if (user == null) return null
        val access = ShortcutAccess(context)
        val info = access.find(item.packageName, item.shortcutId, user) ?: return null
        val drawable = access.icon(info, context.resources.displayMetrics.densityDpi) ?: return null
        var bitmap = render(drawable, size)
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
