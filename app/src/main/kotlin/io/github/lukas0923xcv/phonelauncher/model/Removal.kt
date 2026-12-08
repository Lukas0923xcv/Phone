package io.github.lukas0923xcv.phonelauncher.model

/**
 * An item taken off the home screen, with what Undo needs to put it back: its cell, or its folder
 * and its place among the folder's apps. A folder of two turns back into the one app that is left
 * when the other is removed, so Undo may have to build that folder again.
 */
class Removal private constructor(
    val item: HomeItem,
    private val folder: FolderItem?,
    private val indexInFolder: Int,
    private val lastSibling: HomeItem?,
    private val container: Container,
    private val page: Int,
    private val x: Int,
    private val y: Int,
) {

    /**
     * Puts the item back where it was. When that place is gone, it goes to the first free cell:
     * from its own page on, or from [fallbackPage] on for an app whose folder no longer exists.
     */
    fun undo(layout: HomeLayout, fallbackPage: Int) {
        // A second Undo for the same removal must not put the item there twice.
        if (layout.allItemsDeep().any { it === item }) return
        if (backIntoFolder(layout)) return
        // An app that came out of a folder has no cell of its own to go back to.
        val backInPlace = folder == null && layout.place(item, container, page, x, y)
        if (!backInPlace) layout.placeAnywhere(item, if (folder == null) page else fallbackPage)
    }

    private fun backIntoFolder(layout: HomeLayout): Boolean {
        val folder = folder ?: return false
        val home: FolderItem = when {
            layout.items.any { it === folder } -> folder.takeIf { layout.addToFolder(it, item) }
            lastSibling != null && layout.items.any { it === lastSibling } ->
                // The folder comes back as the one it was: same name, same id.
                layout.createFolder(lastSibling, item, folder.title)?.also { it.id = folder.id }
            else -> null
        } ?: return false
        // Back to its old place among the folder's apps, not to the end.
        val children = home.children
        val now = children.indexOfFirst { it === item }
        val wanted = indexInFolder.coerceIn(0, children.size - 1)
        if (now >= 0 && now != wanted) {
            children.removeAt(now)
            children.add(wanted, item)
        }
        return true
    }

    companion object {
        /** Takes [item] off the home screen and returns what brings it back. */
        fun of(layout: HomeLayout, item: HomeItem): Removal {
            val folder = layout.folderOf(item)
            val removal = Removal(
                item, folder,
                indexInFolder = folder?.children?.indexOfFirst { it === item } ?: -1,
                lastSibling = folder?.children?.singleOrNull { it !== item },
                container = item.container, page = item.page, x = item.x, y = item.y,
            )
            layout.remove(item)
            return removal
        }
    }
}
