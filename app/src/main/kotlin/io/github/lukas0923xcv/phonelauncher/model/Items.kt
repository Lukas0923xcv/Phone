package io.github.lukas0923xcv.phonelauncher.model

/** Where a top-level item sits. Items inside a folder have no position of their own. */
enum class Container { DESKTOP, DOCK }

sealed class HomeItem {
    var id: Long = 0
    var container: Container = Container.DESKTOP
    var page: Int = 0
    var x: Int = 0
    var y: Int = 0
    var spanX: Int = 1
    var spanY: Int = 1
}

/** A launchable activity of an installed app. The label is kept so the item can still be named when the app is missing. */
class AppItem(
    val packageName: String,
    val className: String,
    val userSerial: Long,
    var label: String,
) : HomeItem()

/** A shortcut that an app asked to pin, for example a browser bookmark. */
class ShortcutItem(
    val packageName: String,
    val shortcutId: String,
    val userSerial: Long,
    var label: String,
) : HomeItem()

class FolderItem(var title: String) : HomeItem() {
    /** Apps and shortcuts, in display order. */
    val children = mutableListOf<HomeItem>()
}

class WidgetItem(
    var appWidgetId: Int,
    val providerPackage: String,
    val providerClass: String,
    val userSerial: Long,
) : HomeItem()

data class Cell(val x: Int, val y: Int)

data class Placement(val page: Int, val x: Int, val y: Int)
