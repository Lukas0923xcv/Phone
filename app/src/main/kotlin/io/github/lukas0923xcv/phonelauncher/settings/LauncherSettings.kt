package io.github.lukas0923xcv.phonelauncher.settings

/**
 * The settings that a change by Claude can touch and that Undo brings back. [Prefs] keeps them
 * on the phone; unit tests use a plain object.
 */
interface LauncherSettings {
    var iconSizeDp: Int
    var showLabels: Boolean

    /** Package name of the chosen icon pack, or null for the apps' own icons. */
    var iconPack: String?

    /** Null for the apps' own colours, "wallpaper", or a colour as #RRGGBB. */
    var iconTint: String?

    /** Keys of apps that are left out of the app list. */
    var hiddenApps: Set<String>
    var swipeDownNotifications: Boolean
    var keyboardOnDrawerOpen: Boolean
    var autoSort: Boolean
}
