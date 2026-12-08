package io.github.lukas0923xcv.phonelauncher.settings

import android.content.Context
import android.content.SharedPreferences

/** The launcher's own settings. The grid size lives in the layout file, because it defines what the positions mean. */
class Prefs(context: Context) : LauncherSettings, ClaudeSwitches {

    val store: SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override var iconSizeDp: Int
        get() = store.getInt(KEY_ICON_SIZE, DEFAULT_ICON_SIZE).coerceIn(MIN_ICON_SIZE, MAX_ICON_SIZE)
        set(value) = store.edit().putInt(KEY_ICON_SIZE, value.coerceIn(MIN_ICON_SIZE, MAX_ICON_SIZE)).apply()

    override var showLabels: Boolean
        get() = store.getBoolean(KEY_SHOW_LABELS, true)
        set(value) = store.edit().putBoolean(KEY_SHOW_LABELS, value).apply()

    /** Package name of the chosen icon pack, or null for the apps' own icons. */
    override var iconPack: String?
        get() = store.getString(KEY_ICON_PACK, null)
        set(value) = store.edit().putString(KEY_ICON_PACK, value).apply()

    /** Keys of apps that are left out of the app list. See AppEntry.key. */
    override var hiddenApps: Set<String>
        get() = store.getStringSet(KEY_HIDDEN, emptySet())?.toSet() ?: emptySet()
        set(value) = store.edit().putStringSet(KEY_HIDDEN, HashSet(value)).apply()

    override var swipeDownNotifications: Boolean
        get() = store.getBoolean(KEY_SWIPE_DOWN, true)
        set(value) = store.edit().putBoolean(KEY_SWIPE_DOWN, value).apply()

    var doubleTapLock: Boolean
        get() = store.getBoolean(KEY_DOUBLE_TAP, false)
        set(value) = store.edit().putBoolean(KEY_DOUBLE_TAP, value).apply()

    override var keyboardOnDrawerOpen: Boolean
        get() = store.getBoolean(KEY_DRAWER_KEYBOARD, false)
        set(value) = store.edit().putBoolean(KEY_DRAWER_KEYBOARD, value).apply()

    /**
     * Colour for all icons: null for the apps' own colours, [TINT_WALLPAPER] for a colour taken
     * from the wallpaper, or a colour as #RRGGBB.
     */
    override var iconTint: String?
        get() = store.getString(KEY_ICON_TINT, null)?.takeIf { it == TINT_WALLPAPER || parseColor(it) != null }
        set(value) = store.edit().putString(KEY_ICON_TINT, value).apply()

    /** Learn on the phone from swiped-away and opened notifications, and remove what looks unwanted. */
    override var localFilter: Boolean
        get() = store.getBoolean(KEY_LOCAL_FILTER, true)
        set(value) = store.edit().putBoolean(KEY_LOCAL_FILTER, value).apply()

    /** The Claude bar on the home screen. Off until the user switches it on. */
    override var assistantEnabled: Boolean
        get() = store.getBoolean(KEY_ASSISTANT, false)
        set(value) = store.edit().putBoolean(KEY_ASSISTANT, value).apply()

    /** Newly installed apps go into the folder Claude finds fitting. */
    override var autoSort: Boolean
        get() = store.getBoolean(KEY_AUTO_SORT, false)
        set(value) = store.edit().putBoolean(KEY_AUTO_SORT, value).apply()

    /** Notifications are cleaned up by the user's rules. Needs notification access as well. */
    override var cleanupEnabled: Boolean
        get() = store.getBoolean(KEY_CLEANUP, false)
        set(value) = store.edit().putBoolean(KEY_CLEANUP, value).apply()

    /** Notifications that no rule covers are shown to Claude, which decides. */
    override var askClaudeAboutUnknown: Boolean
        get() = store.getBoolean(KEY_ASK_CLAUDE, false)
        set(value) = store.edit().putBoolean(KEY_ASK_CLAUDE, value).apply()

    companion object {
        const val FILE = "settings"
        const val KEY_ICON_TINT = "icon_tint"
        const val TINT_WALLPAPER = "wallpaper"
        const val KEY_LOCAL_FILTER = "notification_local_filter"
        const val KEY_ASSISTANT = "assistant_enabled"
        const val KEY_AUTO_SORT = "auto_sort"
        const val KEY_CLEANUP = "notification_cleanup"
        const val KEY_ASK_CLAUDE = "notification_ask_claude"
        const val KEY_ICON_SIZE = "icon_size_dp"
        const val KEY_SHOW_LABELS = "show_labels"
        const val KEY_ICON_PACK = "icon_pack"
        const val KEY_HIDDEN = "hidden_apps"
        const val KEY_SWIPE_DOWN = "swipe_down_notifications"
        const val KEY_DOUBLE_TAP = "double_tap_lock"
        const val KEY_DRAWER_KEYBOARD = "drawer_keyboard"

        const val DEFAULT_ICON_SIZE = 52
        const val MIN_ICON_SIZE = 40
        const val MAX_ICON_SIZE = 68

        /** "#RRGGBB" to an opaque colour, or null. */
        fun parseColor(text: String): Int? {
            val hex = text.trim().removePrefix("#")
            // Checked sign by sign: the number parser alone would also take "+12345" and "-12345".
            if (hex.length != 6 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            return hex.toInt(16) or 0xFF000000.toInt()
        }

        fun formatColor(color: Int): String = String.format(java.util.Locale.ROOT, "#%06X", color and 0xFFFFFF)
    }
}
