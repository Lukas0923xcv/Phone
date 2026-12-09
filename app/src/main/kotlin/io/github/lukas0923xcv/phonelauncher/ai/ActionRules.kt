package io.github.lukas0923xcv.phonelauncher.ai

import android.app.WallpaperManager

/** The small decisions in carrying out what the user applied, kept apart from the screen so unit tests cover them. */
internal object ActionRules {

    /**
     * Whether an action changes something the history can bring back. An app that was opened, a
     * timer and an alarm belong to other apps once they are started, and the wallpaper is Android's.
     */
    fun isRecorded(action: PlannedAction): Boolean = when (action) {
        is PlannedAction.Launch, is PlannedAction.OpenSettings, is PlannedAction.Timer, is PlannedAction.Alarm,
        is PlannedAction.Wallpaper, PlannedAction.RequestPhotoAccess, PlannedAction.UndoLast -> false
        else -> true
    }

    /** Days counted from Monday 1 to Sunday 7, as the clock app wants them: Sunday 1, Monday 2, Saturday 7. */
    fun calendarDays(days: List<Int>): ArrayList<Int> = ArrayList(days.map { it % 7 + 1 })

    /** Which screens a wallpaper goes on. Anything but "lock" and "both" means the home screen. */
    fun wallpaperScreens(target: String): Int = when (target) {
        "lock" -> WallpaperManager.FLAG_LOCK
        "both" -> WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        else -> WallpaperManager.FLAG_SYSTEM
    }

    /**
     * The change that "take that back" means: the newest one, leaving out the record this very
     * run made a moment ago for the other things it was asked to do.
     */
    fun changeToUndo(history: List<ClaudeData.Change>, recorded: Long?): ClaudeData.Change? =
        history.firstOrNull { it.time != recorded }
}
