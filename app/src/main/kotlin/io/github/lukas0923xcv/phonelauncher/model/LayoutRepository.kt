package io.github.lukas0923xcv.phonelauncher.model

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

/**
 * The one in-memory layout of the process, plus loading and saving. The layout
 * itself is only touched on the main thread. Saving turns it into text there
 * and writes the text on a background thread.
 */
class LayoutRepository(context: Context) {

    val store = LayoutStore(File(context.applicationContext.filesDir, "layout"))
    private val writer = Executors.newSingleThreadExecutor()

    /** True when no saved layout existed and [layout] is the empty default. */
    var isFresh = false
        private set

    /** Where the layout came from on load. Anything but MAIN or NONE means a recovery happened. */
    var loadedFrom = LayoutStore.Source.NONE
        private set

    /** Set by the home screen. Called when another screen of the app changed the layout. */
    var onChangedElsewhere: (() -> Unit)? = null

    val layout: HomeLayout by lazy { loadInitial() }

    private fun loadInitial(): HomeLayout {
        val result = store.load()
        loadedFrom = result.source
        if (result.damagedCopy != null) Log.w(TAG, "layout file was unreadable, kept as ${result.damagedCopy.name}")
        val loaded = result.layout
        if (loaded != null) return loaded
        isFresh = true
        return HomeLayout(HomeLayout.DEFAULT_COLUMNS, HomeLayout.DEFAULT_ROWS, HomeLayout.DEFAULT_DOCK)
    }

    fun markInitialized() {
        isFresh = false
    }

    /** Sets the arrangement as it is now aside, so that an import or a grid change can be taken back. */
    fun keepPrevious() {
        store.keepPrevious(LayoutJson.encode(layout), System.currentTimeMillis())
    }

    /** Replaces the whole arrangement, used by import. The object stays the same so nobody holds a stale one. */
    fun replaceWith(other: HomeLayout) {
        layout.items.clear()
        layout.resize(other.columns, other.rows, other.dockSlots)
        layout.ensurePageCount(other.pageCount)
        for (item in other.allItemsDeep()) layout.noteExistingId(item.id)
        for (item in other.items.toList()) {
            if (!layout.place(item, item.container, item.page, item.x, item.y)) layout.placeAnywhere(item)
        }
        layout.trimTrailingEmptyPages()
        save()
    }

    fun save() {
        val json = LayoutJson.encode(layout)
        writer.execute {
            try {
                store.save(json)
            } catch (e: Exception) {
                Log.e(TAG, "saving the layout failed", e)
            }
        }
    }

    fun notifyChangedElsewhere() {
        onChangedElsewhere?.invoke()
    }

    private companion object {
        const val TAG = "PhoneLauncher"
    }
}
