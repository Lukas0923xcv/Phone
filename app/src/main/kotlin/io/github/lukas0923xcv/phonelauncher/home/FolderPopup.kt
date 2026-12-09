package io.github.lukas0923xcv.phonelauncher.home

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground
import kotlin.math.min

/** An opened folder: a card in the middle of the screen with the folder's apps. A tap next to it closes it. */
class FolderPopup(context: Context) : FrameLayout(context) {

    interface Host {
        fun onFolderItemClicked(item: HomeItem, view: IconView)
        fun onFolderItemLongPressed(item: HomeItem, view: IconView)
        fun onFolderTitleClicked(folder: FolderItem)
    }

    var host: Host? = null

    /** The folder on show, or null while closed. */
    var folder: FolderItem? = null
        private set

    val isOpen: Boolean
        get() = folder != null

    private val card = LinearLayout(context)
    private val title = TextView(context)
    private val scroll = ScrollView(context)
    private val grid = CellLayout(context)

    init {
        visibility = GONE
        setBackgroundColor(context.getColor(R.color.scrim))
        setOnClickListener { close() }

        card.orientation = LinearLayout.VERTICAL
        card.background = roundedBackground(context.getColor(R.color.surface), dp(28).toFloat())
        card.elevation = dp(12).toFloat()
        card.setPadding(dp(12), dp(8), dp(12), dp(12))
        // Taps on the card itself must not reach the close handler behind it.
        card.isClickable = true

        title.textSize = 18f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setTextColor(context.getColor(R.color.on_surface))
        title.gravity = Gravity.CENTER
        title.isSingleLine = true
        title.setPadding(dp(12), dp(12), dp(12), dp(12))
        title.setOnClickListener { folder?.let { host?.onFolderTitleClicked(it) } }
        card.addView(title, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        card.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(card, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    /** Opens [folder] showing [children], which leaves out what a focus time hides. [makeIcon] builds the view for one of them. */
    fun open(folder: FolderItem, children: List<HomeItem>, style: IconStyle, makeIcon: (HomeItem) -> IconView) {
        this.folder = folder
        title.text = folder.title.ifEmpty { context.getString(R.string.folder) }

        val count = children.size
        val columns = when {
            count <= 4 -> 2
            count <= 9 -> 3
            else -> 4
        }
        val rows = (count + columns - 1) / columns
        val cellHeight = style.iconSize + dp(44)
        val cellWidth = style.iconSize + dp(36)

        grid.removeAllViews()
        grid.setGrid(columns, rows.coerceAtLeast(1))
        grid.fixedCellHeight = cellHeight
        children.forEachIndexed { index, child ->
            val view = makeIcon(child)
            view.setOnClickListener { host?.onFolderItemClicked(child, view) }
            view.setOnLongClickListener {
                host?.onFolderItemLongPressed(child, view)
                true
            }
            grid.addItemView(view, index % columns, index / columns, 1, 1)
        }

        // Four rows fit without scrolling. A larger folder shows half of the fifth row as a hint.
        val visibleHeight = if (rows <= MAX_ROWS) rows * cellHeight else MAX_ROWS * cellHeight + cellHeight / 2
        scroll.layoutParams = LinearLayout.LayoutParams(columns * cellWidth, visibleHeight)
        scroll.scrollTo(0, 0)

        visibility = VISIBLE
        alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        animate().alpha(1f).setDuration(140).withEndAction(null).start()
        card.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
    }

    fun close() {
        if (!isOpen) return
        folder = null
        animate().cancel()
        // The icons stay in place while hidden: one of them may be the source of a drag in progress.
        visibility = GONE
    }

    private companion object {
        const val MAX_ROWS = 4
    }
}
