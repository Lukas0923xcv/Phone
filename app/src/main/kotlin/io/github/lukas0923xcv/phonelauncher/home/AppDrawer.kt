package io.github.lukas0923xcv.phonelauncher.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.SectionIndexer
import android.widget.TextView
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.apps.SearchUtil
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.ui.PlainEditText
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground
import kotlin.math.abs

/** The list of all apps with a search field. It slides up over the home screen. */
class AppDrawer(context: Context) : LinearLayout(context) {

    interface Host {
        fun onDrawerAppClicked(entry: AppEntry, view: IconView)
        fun onDrawerAppLongPressed(entry: AppEntry, view: IconView)
        /** The list has started to open or to close. [isOpen] already has the new value. */
        fun onDrawerOpenChanged()
    }

    var host: Host? = null

    var isOpen = false
        private set

    private val icons = context.launcherApp.icons
    private val search: EditText
    private val grid: GridView
    private val emptyText: TextView
    private val adapter = Adapter()

    private var allApps: List<AppEntry> = emptyList()
    private var style: IconStyle? = null
    private var rowHeight = 0

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var pulling = false

    init {
        orientation = VERTICAL
        visibility = GONE
        // Keeps touches from reaching the home screen underneath.
        isClickable = true
        // Opaque: icons, widgets and labels of the home screen underneath would otherwise show
        // through as faint shapes between the apps of the list.
        setBackgroundColor(context.getColor(R.color.surface))

        search = PlainEditText(context).apply {
            setHint(R.string.search_apps)
            setHintTextColor(context.getColor(R.color.on_surface_dim))
            setTextColor(context.getColor(R.color.on_surface))
            textSize = 16f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = roundedBackground(context.getColor(R.color.surface_variant), dp(24).toFloat())
            setPadding(dp(20), 0, dp(20), 0)
            gravity = Gravity.CENTER_VERTICAL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = applyFilter()
            })
            setOnEditorActionListener { _, _, _ ->
                // Enter starts the best match.
                val first = adapter.items.firstOrNull()
                val view = grid.getChildAt(0) as? IconView
                if (first != null && view != null && text.isNotEmpty()) host?.onDrawerAppClicked(first, view)
                true
            }
        }
        addView(search, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)).apply {
            setMargins(dp(16), dp(12), dp(16), dp(8))
        })

        emptyText = TextView(context).apply {
            setText(R.string.no_apps_found)
            setTextColor(context.getColor(R.color.on_surface_dim))
            textSize = 15f
            gravity = Gravity.CENTER
            visibility = GONE
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }
        addView(emptyText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        grid = GridView(context).apply {
            numColumns = 4
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            isVerticalScrollBarEnabled = false
            isFastScrollEnabled = true
            clipToPadding = false
            selector = android.graphics.drawable.ColorDrawable(0)
            setPadding(dp(8), dp(4), dp(8), dp(16))
            adapter = this@AppDrawer.adapter
        }
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun setColumns(columns: Int) {
        grid.numColumns = columns
    }

    fun setIconStyle(style: IconStyle) {
        this.style = style
        rowHeight = style.iconSize + dp(44)
        adapter.notifyDataSetChanged()
    }

    /** Sets the apps to show: everything Android reports minus the hidden ones. */
    fun setApps(apps: List<AppEntry>) {
        allApps = apps
        applyFilter()
    }

    fun applyInsets(bars: Rect, keyboard: Int) {
        setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard))
    }

    fun open(showKeyboard: Boolean) {
        if (isOpen) return
        isOpen = true
        host?.onDrawerOpenChanged()
        search.setText("")
        grid.setSelection(0)
        visibility = VISIBLE
        val from = if (height > 0) height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
        translationY = from
        animate().translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).withEndAction(null).start()
        if (showKeyboard) {
            search.requestFocus()
            post { inputMethods()?.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    fun close(animate: Boolean = true) {
        if (!isOpen) return
        isOpen = false
        host?.onDrawerOpenChanged()
        inputMethods()?.hideSoftInputFromWindow(windowToken, 0)
        search.clearFocus()
        val finish = Runnable {
            visibility = GONE
            translationY = 0f
        }
        if (animate && height > 0) {
            animate().translationY(height.toFloat()).setDuration(180).setInterpolator(DecelerateInterpolator())
                .withEndAction(finish).start()
        } else {
            animate().cancel()
            finish.run()
        }
    }

    private fun inputMethods(): InputMethodManager? = context.getSystemService(InputMethodManager::class.java)

    private fun applyFilter() {
        val query = SearchUtil.normalize(search.text.toString())
        adapter.items = if (query.isEmpty()) {
            allApps
        } else {
            allApps.mapNotNull { app ->
                val rank = SearchUtil.rank(app.normalizedLabel, query)
                if (rank < 0) null else rank to app
            }.sortedBy { it.first }.map { it.second }
        }
        adapter.searching = query.isNotEmpty()
        adapter.notifyDataSetChanged()
        emptyText.visibility = if (adapter.items.isEmpty() && query.isNotEmpty()) VISIBLE else GONE
        grid.isFastScrollEnabled = query.isEmpty()
    }

    // A downward pull on the search field, or on the list while it is at the top, closes the panel.

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                pulling = false
            }
            MotionEvent.ACTION_MOVE -> if (!pulling && isPullDown(ev)) pulling = true
        }
        return pulling
    }

    private fun isPullDown(ev: MotionEvent): Boolean {
        val dx = ev.x - downX
        val dy = ev.y - downY
        val listAtTop = downY < grid.top || !grid.canScrollVertically(-1)
        return dy > touchSlop && dy > abs(dx) * 1.5f && listAtTop
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        // A touch on the panel's own background arrives here without passing the check above.
        if (!pulling && ev.actionMasked == MotionEvent.ACTION_MOVE && isPullDown(ev)) pulling = true
        if (!pulling) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> translationY = (ev.y - downY).coerceAtLeast(0f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pulling = false
                if (translationY > dp(96)) {
                    close()
                } else {
                    animate().translationY(0f).setDuration(150).withEndAction(null).start()
                }
            }
        }
        return true
    }

    private inner class Adapter : BaseAdapter(), SectionIndexer {

        var items: List<AppEntry> = emptyList()
            set(value) {
                field = value
                sections = null
            }
        var searching = false

        private var sections: Array<String>? = null
        private var sectionStarts: IntArray = IntArray(0)

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): AppEntry = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView as? IconView ?: IconView(context)
            val entry = items[position]
            // A view that comes back keeps its layout parameters. The grid marks them on the view
            // it measures first, and a fresh object would lose that mark: the first app of the
            // list would then never be attached to the window and would not react to touches.
            val params = view.layoutParams
            if (params == null) {
                view.layoutParams = AbsListView.LayoutParams(AbsListView.LayoutParams.MATCH_PARENT, rowHeight)
            } else if (params.height != rowHeight) {
                params.height = rowHeight
                view.layoutParams = params
            }
            view.style = style
            view.item = entry
            view.label = entry.label
            view.scaleX = 1f
            view.scaleY = 1f
            val cached = icons.cachedApp(entry)
            if (cached != null) {
                view.icon = cached
            } else {
                view.icon = icons.placeholder()
                icons.loadApp(entry) { bitmap -> if (view.item === entry) view.icon = bitmap }
            }
            view.setOnClickListener { host?.onDrawerAppClicked(entry, view) }
            view.setOnLongClickListener {
                host?.onDrawerAppLongPressed(entry, view)
                true
            }
            return view
        }

        private fun buildSections() {
            val names = ArrayList<String>()
            val starts = ArrayList<Int>()
            var last: String? = null
            items.forEachIndexed { index, app ->
                // Without accents, so that "Ämter" files under A and the letters stay in one run.
                val first = app.normalizedLabel.take(1).uppercase()
                val letter = if (first.isNotEmpty() && first[0].isLetter()) first else "#"
                if (letter != last) {
                    names.add(letter)
                    starts.add(index)
                    last = letter
                }
            }
            sections = names.toTypedArray()
            sectionStarts = starts.toIntArray()
        }

        override fun getSections(): Array<String> {
            if (sections == null) buildSections()
            return sections!!
        }

        override fun getPositionForSection(sectionIndex: Int): Int {
            if (sections == null) buildSections()
            if (sectionStarts.isEmpty()) return 0
            return sectionStarts[sectionIndex.coerceIn(0, sectionStarts.size - 1)]
        }

        override fun getSectionForPosition(position: Int): Int {
            if (sections == null) buildSections()
            var section = 0
            for (i in sectionStarts.indices) {
                if (sectionStarts[i] <= position) section = i else break
            }
            return section
        }
    }
}
