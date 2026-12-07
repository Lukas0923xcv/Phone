package io.github.lukas0923xcv.phonelauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.UserHandle

/**
 * App shortcuts: the entries apps offer on long press, and shortcuts they ask
 * to pin. Android only answers these calls for the current home app, so every
 * method degrades to "nothing" while the launcher is switched off.
 */
class ShortcutAccess(context: Context) {

    private val launcherApps = context.applicationContext.getSystemService(LauncherApps::class.java)

    fun hasAccess(): Boolean = try {
        launcherApps?.hasShortcutHostPermission() == true
    } catch (e: Exception) {
        false
    }

    fun find(packageName: String, shortcutId: String, user: UserHandle): ShortcutInfo? =
        query(packageName, user) { it.setShortcutIds(listOf(shortcutId)) }.firstOrNull()

    /** The shortcuts an app publishes for its long-press menu, most important first. */
    fun forApp(component: ComponentName, user: UserHandle, limit: Int): List<ShortcutInfo> =
        query(component.packageName, user, FLAGS_PUBLISHED) { it.setActivity(component) }
            .filter { it.isEnabled }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank }))
            .take(limit)

    fun pinnedIds(packageName: String, user: UserHandle): List<String> =
        query(packageName, user, LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED) { it }.map { it.id }

    /** Tells Android which shortcuts of an app this launcher still shows. Leaving one out unpins it. */
    fun setPinned(packageName: String, ids: List<String>, user: UserHandle) {
        if (!hasAccess()) return
        try {
            launcherApps?.pinShortcuts(packageName, ids, user)
        } catch (e: Exception) {
            // The app is gone or the profile is locked. The pin state then no longer matters.
        }
    }

    fun icon(info: ShortcutInfo, density: Int): Drawable? = try {
        launcherApps?.getShortcutIconDrawable(info, density)
    } catch (e: Exception) {
        null
    }

    fun start(info: ShortcutInfo, sourceBounds: Rect?, options: Bundle?): Boolean = try {
        launcherApps!!.startShortcut(info, sourceBounds, options)
        true
    } catch (e: Exception) {
        false
    }

    private fun query(
        packageName: String,
        user: UserHandle,
        flags: Int = FLAGS_ALL,
        configure: (LauncherApps.ShortcutQuery) -> LauncherApps.ShortcutQuery,
    ): List<ShortcutInfo> {
        if (!hasAccess()) return emptyList()
        return try {
            val query = LauncherApps.ShortcutQuery().setPackage(packageName).setQueryFlags(flags)
            launcherApps?.getShortcuts(configure(query), user) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private companion object {
        const val FLAGS_PUBLISHED = LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
        const val FLAGS_ALL = FLAGS_PUBLISHED or LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
    }
}
