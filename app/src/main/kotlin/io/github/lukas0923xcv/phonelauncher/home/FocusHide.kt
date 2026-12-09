package io.github.lukas0923xcv.phonelauncher.home

import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem

/**
 * What a running focus time takes out of sight on the home screen. Only views are left out:
 * the arrangement keeps every item in its place, so all of them are back when the time ends.
 */
internal object FocusHide {

    /** Whether [item] is out of sight while the apps in [packages] are hidden. */
    fun hides(item: HomeItem, packages: Set<String>): Boolean {
        if (packages.isEmpty()) return false
        return when (item) {
            is AppItem -> item.packageName in packages
            // A shortcut opens the app that is meant to be out of reach.
            is ShortcutItem -> item.packageName in packages
            // A folder goes when everything in it goes. Its preview would be an empty tile otherwise.
            is FolderItem -> item.children.isNotEmpty() && item.children.all { hides(it, packages) }
            else -> false
        }
    }

    /** What an open folder and its preview show, in the folder's order. */
    fun shownIn(folder: FolderItem, packages: Set<String>): List<HomeItem> =
        if (packages.isEmpty()) folder.children.toList() else folder.children.filterNot { hides(it, packages) }
}
