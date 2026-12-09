package io.github.lukas0923xcv.phonelauncher.home

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ai.AssistantPanel
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.apps.AppRepository
import io.github.lukas0923xcv.phonelauncher.apps.ShortcutAccess
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.Removal
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.notify.CleanupService
import io.github.lukas0923xcv.phonelauncher.safety.CrashGuard
import io.github.lukas0923xcv.phonelauncher.safety.HomeSwitch
import io.github.lukas0923xcv.phonelauncher.safety.KeepOrRevert
import io.github.lukas0923xcv.phonelauncher.safety.SwitchActivity
import io.github.lukas0923xcv.phonelauncher.settings.Prefs
import io.github.lukas0923xcv.phonelauncher.settings.SettingsActivity
import io.github.lukas0923xcv.phonelauncher.ui.PlainEditText
import io.github.lukas0923xcv.phonelauncher.ui.SystemBars
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.isNightMode
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground
import io.github.lukas0923xcv.phonelauncher.ui.stepperRow
import io.github.lukas0923xcv.phonelauncher.widgets.WidgetController
import io.github.lukas0923xcv.phonelauncher.widgets.WidgetHostView
import io.github.lukas0923xcv.phonelauncher.widgets.WidgetPickerActivity
import io.github.lukas0923xcv.phonelauncher.widgets.widgetPlaceholder
import java.io.File

/** The home screen. */
class HomeActivity :
    Activity(),
    AppRepository.Listener,
    Workspace.Listener,
    DragLayer.Host,
    AppDrawer.Host,
    DragController.Host,
    FolderPopup.Host,
    WidgetController.Listener {

    private lateinit var app: LauncherApp
    override lateinit var layout: HomeLayout
        private set
    override lateinit var workspace: Workspace
        private set
    override lateinit var hotseat: CellLayout
        private set
    override lateinit var dropBar: DropBar
        private set
    private lateinit var dragLayer: DragLayer
    private lateinit var indicator: PageIndicator
    private lateinit var drawer: AppDrawer
    private lateinit var hint: TextView
    private lateinit var folderPopup: FolderPopup
    private lateinit var itemPopup: ItemPopup
    private lateinit var undoBar: UndoBar
    private lateinit var drag: DragController
    private lateinit var widgets: WidgetController
    private lateinit var shortcuts: ShortcutAccess
    private lateinit var keepOrRevert: KeepOrRevert
    private lateinit var assistantBar: TextView
    private lateinit var assistantPanel: AssistantPanel
    private lateinit var assistant: AssistantController

    private val handler = Handler(Looper.getMainLooper())
    private val bars = Rect()
    private var keyboard = 0
    private var darkText = false

    /** False when onCreate bailed out because the crash guard switched the launcher off. */
    private var ready = false
    /** The parts of this screen whose views are replaced when they are rebuilt. */
    private enum class Part { APP_LIST, SCREEN }

    private val rebuildGate = RebuildGate<Part>()
    private var backCallback: Any? = null

    /** Set right before a screen of this launcher opens on top, so the home screen stays visible behind it. */
    private var ownOverlayOpening = false

    /** Apps that an active focus time hides, by package name. */
    private var hiddenByFocus: Set<String> = emptySet()

    /** New apps waiting for the app list to contain them, as package name and user. */
    private val addedPackages = HashSet<Pair<String, Long>>()

    private val claudeListener: () -> Unit = { focusChanged() }

    /**
     * Asking Android for the wallpaper's colours takes a call to the system, which made every
     * return to the home screen slower. Android says when they change instead.
     */
    private var wallpaperChanged = false
    private var resumed = false
    private val wallpaperListener = WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0) {
            if (resumed) followWallpaper() else wallpaperChanged = true
        }
    }
    private val focusTick = Runnable { focusChanged() }

    private lateinit var homeStyle: IconStyle
    private lateinit var dockStyle: IconStyle
    private lateinit var panelStyle: IconStyle

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Prefs.KEY_ICON_SIZE, Prefs.KEY_ICON_PACK, Prefs.KEY_SHOW_LABELS, Prefs.KEY_ICON_TINT -> restyle()
            Prefs.KEY_HIDDEN -> refreshDrawerApps()
            Prefs.KEY_ASSISTANT -> updateAssistantBar()
        }
    }

    // Lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before anything else: repeated failures switch the launcher off instead of starting it again.
        if (!CrashGuard.onHomeStarting(this)) {
            super.onCreate(savedInstanceState)
            leaveToOtherHome()
            return
        }
        failOnPurposeIfAsked()
        super.onCreate(savedInstanceState)
        ready = true

        app = launcherApp
        layout = app.layouts.layout
        shortcuts = ShortcutAccess(this)
        widgets = WidgetController(this, app, this)
        widgets.restoreState(savedInstanceState)
        keepOrRevert = KeepOrRevert(this) { leaveToOtherHome() }

        SystemBars.goEdgeToEdge(window, lightBars = false)
        buildViews()
        drag = DragController(dragLayer, this)
        dragLayer.setOnDragListener(drag)
        setContentView(dragLayer)
        dragLayer.setOnApplyWindowInsetsListener { view, insets ->
            bars.set(SystemBars.systemInsets(view, insets))
            keyboard = SystemBars.keyboardHeight(view, insets)
            applyInsets()
            insets
        }

        app.apps.addListener(this)
        app.apps.start()
        // The app list outlives the home screen. When it is already loaded, no callback announces it.
        if (app.apps.loaded) takeAppList()

        readWallpaperTone()
        restyle()
        try {
            getSystemService(WallpaperManager::class.java)?.addOnColorsChangedListener(wallpaperListener, handler)
        } catch (e: Exception) {
            // Without the listener the tone is read once per start of the home screen.
        }

        app.prefs.store.registerOnSharedPreferenceChangeListener(prefsListener)
        app.layouts.onChangedElsewhere = { restyle() }
        app.claude.listeners.add(claudeListener)
        registerBackHandling()

        // The start counts as good once a frame was drawn and a second has passed without a crash.
        dragLayer.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                dragLayer.viewTreeObserver.removeOnPreDrawListener(this)
                handler.postDelayed({ CrashGuard.onHomeDrawn(this@HomeActivity) }, 1000)
                return true
            }
        })
    }

    override fun onStart() {
        super.onStart()
        if (!ready) return
        if (!HomeSwitch.isAliasEnabled(this)) {
            leaveToOtherHome()
            return
        }
        if (app.prefs.cleanupEnabled) CleanupService.ensureConnected(this)
        widgets.start()
        // The app switcher can make this screen visible without resuming it. Only onResume shows the icons.
        dragLayer.animate().cancel()
        dragLayer.alpha = 0f
    }

    override fun onResume() {
        super.onResume()
        if (!ready) return
        resumed = true
        showContent()
        keepOrRevert.onResume()
        if (wallpaperChanged) {
            wallpaperChanged = false
            followWallpaper()
        }
        // The API key is set in the settings screen, which does not tell this screen.
        updateAssistantBar()
        focusChanged()
        rebuildWhatWaited()
    }

    override fun onPause() {
        resumed = false
        if (ready) {
            // No touch outlasts this screen, even if Android never reported its end.
            rebuildGate.fingerLifted()
            keepOrRevert.onPause()
            hideContentUnderCover()
        }
        super.onPause()
    }

    /**
     * On the Nothing phone the app switcher is a see-through screen of the system launcher. It lies
     * on top of this one, which stays visible underneath, so the icons and the dock showed through
     * the app cards. The system launcher hides its own icons when its switcher opens, and this does
     * the same whenever another screen comes on top. Over an app that opens, the fade is not seen.
     */
    private fun hideContentUnderCover() {
        if (ownOverlayOpening) {
            ownOverlayOpening = false
            return
        }
        dragLayer.animate().cancel()
        // withLayer: fading the whole screen without one redraws every icon and widget each frame.
        dragLayer.animate().alpha(0f).setDuration(120).withLayer().start()
    }

    private fun showContent() {
        ownOverlayOpening = false
        dragLayer.animate().cancel()
        // At once: a fade-in made the icons appear late on every return and felt like lag.
        dragLayer.alpha = 1f
    }

    override fun onStop() {
        if (ready) {
            drag.cancel()
            // Leaving the home screen makes a pending removal final.
            undoBar.finish()
            widgets.stop()
            app.layouts.saveAgainIfFailed()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (ready) {
            // An orderly end, for example a rotation right after the start, is not a failed start.
            CrashGuard.onHomeDrawn(this)
            handler.removeCallbacksAndMessages(null)
            assistant.detach(rebuilding = isChangingConfigurations)
            app.claude.listeners.remove(claudeListener)
            try {
                getSystemService(WallpaperManager::class.java)?.removeOnColorsChangedListener(wallpaperListener)
            } catch (e: Exception) {
                // Nothing was registered.
            }
            app.apps.removeListener(this)
            app.prefs.store.unregisterOnSharedPreferenceChangeListener(prefsListener)
            app.layouts.onChangedElsewhere = null
            unregisterBackHandling()
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (ready) widgets.saveState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!ready) return
        // The home button was pressed while the home screen was already there.
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            val closedSomething = closeOverlays()
            if (!closedSomething && hasWindowFocus()) workspace.snapToPage(0)
        }
    }

    @Deprecated("Deprecated in the framework, still the only result callback for plain activities")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (!ready) return
        if (assistant.onActivityResult(requestCode, resultCode, data)) return
        if (widgets.onActivityResult(requestCode, resultCode)) return
        if (requestCode == REQUEST_PICK_WIDGET && resultCode == RESULT_OK && data != null) {
            @Suppress("DEPRECATION")
            val provider = data.getParcelableExtra<ComponentName>(WidgetPickerActivity.EXTRA_PROVIDER) ?: return
            widgets.add(provider, data.getLongExtra(WidgetPickerActivity.EXTRA_USER_SERIAL, 0))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (!ready) return
        assistant.onPermissionResult(requestCode)
    }

    /**
     * A keyboard sends its delete key as a key press. If the Claude panel is open and its input
     * field lost the focus, that press would reach nothing, so the panel gets to pick it up first.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ready && assistantPanel.rescueKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun leaveToOtherHome() {
        HomeSwitch.showHome(this)
        finishAndRemoveTask()
    }

    /**
     * Test hook for debug builds only. A marker file makes the home screen
     * fail on start, with an exception or by dying without one. This is how
     * the automated test exercises both halves of the crash guard.
     */
    private fun failOnPurposeIfAsked() {
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable) return
        if (File(filesDir, "crash_on_start").exists()) {
            throw IllegalStateException("crash requested by the test marker file")
        }
        // This marker is used up by the crash it causes, for the case of a single crash.
        if (File(filesDir, "crash_once").delete()) {
            throw IllegalStateException("single crash requested by the test marker file")
        }
        if (File(filesDir, "kill_on_start").exists()) Process.killProcess(Process.myPid())
    }

    // Views

    private fun buildViews() {
        dragLayer = DragLayer(this)
        dragLayer.host = this

        workspace = Workspace(this)
        workspace.listener = this
        dragLayer.addView(workspace, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        hint = TextView(this).apply {
            setText(R.string.home_hint)
            gravity = Gravity.CENTER
            textSize = 15f
            setPadding(dp(40), 0, dp(40), 0)
            visibility = View.GONE
        }
        dragLayer.addView(hint, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))

        indicator = PageIndicator(this)
        dragLayer.addView(indicator, FrameLayout.LayoutParams(MATCH_PARENT, dp(18), Gravity.BOTTOM))

        hotseat = CellLayout(this)
        dragLayer.addView(hotseat, FrameLayout.LayoutParams(MATCH_PARENT, dp(80), Gravity.BOTTOM))

        assistantBar = TextView(this).apply {
            setText(R.string.assistant_bar)
            gravity = Gravity.CENTER_VERTICAL
            textSize = 15f
            setTextColor(getColor(R.color.on_surface_dim))
            background = roundedBackground(getColor(R.color.surface), dp(22).toFloat())
            setPadding(dp(18), 0, dp(18), 0)
            elevation = dp(2).toFloat()
            setOnClickListener { openAssistant(showKeyboard = true, voice = false) }
            setOnLongClickListener {
                openAssistant(showKeyboard = false, voice = true)
                true
            }
            visibility = View.GONE
        }
        dragLayer.addView(assistantBar, FrameLayout.LayoutParams(MATCH_PARENT, dp(44), Gravity.BOTTOM))

        undoBar = UndoBar(this)
        dragLayer.addView(undoBar, FrameLayout.LayoutParams(MATCH_PARENT, dp(52), Gravity.BOTTOM))

        dropBar = DropBar(this)
        dragLayer.addView(dropBar, FrameLayout.LayoutParams(WRAP_CONTENT, dp(48), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        drawer = AppDrawer(this)
        drawer.host = this
        dragLayer.addView(drawer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        folderPopup = FolderPopup(this)
        folderPopup.host = this
        dragLayer.addView(folderPopup, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        itemPopup = ItemPopup(this)
        dragLayer.addView(itemPopup, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        assistantPanel = AssistantPanel(this)
        dragLayer.addView(assistantPanel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        assistant = AssistantController(
            this, app, assistantPanel,
            beforeOwnOverlay = { ownOverlayOpening = true },
            onLayoutChanged = { restyle() },
        )
    }

    /** The Claude bar shows once it is switched on in the settings and an API key is stored. */
    private fun updateAssistantBar() {
        val available = assistant.isAvailable
        if (!available && assistant.isOpen) assistant.close()
        val show = available && !drawer.isOpen
        if (show == (assistantBar.visibility == View.VISIBLE)) return
        // INVISIBLE keeps the room for the bar, so the pages do not jump while the app list opens.
        assistantBar.visibility = if (show) View.VISIBLE else if (available) View.INVISIBLE else View.GONE
        applyInsets()
    }

    private fun openAssistant(showKeyboard: Boolean, voice: Boolean) {
        itemPopup.dismiss()
        folderPopup.close()
        if (drawer.isOpen) drawer.close(animate = false)
        assistant.open(showKeyboard)
        if (voice) assistant.onAssistantMic()
    }

    private fun applyInsets() {
        val dockHeight = app.icons.iconSizePx + dp(28)
        val indicatorHeight = dp(18)
        val barSpace = if (assistantBar.visibility != View.GONE) dp(44) + dp(8) else 0
        (workspace.layoutParams as FrameLayout.LayoutParams).setMargins(
            bars.left, bars.top + dp(4), bars.right, bars.bottom + dockHeight + barSpace + indicatorHeight + dp(6),
        )
        (indicator.layoutParams as FrameLayout.LayoutParams).apply {
            height = indicatorHeight
            bottomMargin = bars.bottom + dockHeight + barSpace + dp(6)
        }
        (assistantBar.layoutParams as FrameLayout.LayoutParams).setMargins(
            bars.left + dp(24), 0, bars.right + dp(24), bars.bottom + dockHeight + dp(10),
        )
        assistantPanel.applyInsets(bars, keyboard)
        (hotseat.layoutParams as FrameLayout.LayoutParams).apply {
            height = dockHeight
            setMargins(bars.left + dp(8), 0, bars.right + dp(8), bars.bottom + dp(6))
        }
        (undoBar.layoutParams as FrameLayout.LayoutParams).setMargins(
            bars.left + dp(16), 0, bars.right + dp(16), bars.bottom + dockHeight + barSpace + dp(28),
        )
        (dropBar.layoutParams as FrameLayout.LayoutParams).topMargin = bars.top + dp(8)
        folderPopup.setPadding(bars.left + dp(16), bars.top + dp(16), bars.right + dp(16), bars.bottom + dp(16))
        drawer.applyInsets(bars, keyboard)
        dragLayer.requestLayout()
    }

    /** The part of the screen that the status and navigation bars leave free. */
    private fun safeArea(): Rect =
        Rect(bars.left, bars.top, dragLayer.width - bars.right, dragLayer.height - bars.bottom)

    private fun followWallpaper() {
        val wasDark = darkText
        val wasColor = app.icons.wallpaperColor
        readWallpaperTone()
        val iconsFollowWallpaper = app.prefs.iconTint == Prefs.TINT_WALLPAPER
        if (wasDark != darkText || (iconsFollowWallpaper && wasColor != app.icons.wallpaperColor)) restyle()
    }

    /** Light wallpapers get dark labels and dark status bar icons. */
    private fun readWallpaperTone() {
        var supportsDarkText = false
        try {
            val colors = getSystemService(WallpaperManager::class.java)
                ?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            if (colors != null) {
                supportsDarkText = colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
                app.icons.wallpaperColor = colors.primaryColor.toArgb()
            }
        } catch (e: Exception) {
            // Some phones refuse the question. White labels with a shadow work on any wallpaper.
        }
        darkText = supportsDarkText
        applyBarTone()
    }

    /**
     * Dark status bar icons where the background behind them is light. That background is the
     * wallpaper, or the app list while it covers the wallpaper.
     */
    private fun applyBarTone() {
        val lightBackground = if (drawer.isOpen) !isNightMode() else darkText
        SystemBars.setLightBars(window, lightBackground)
    }

    /** Applies icon size, label and colour settings and rebuilds the screen from the layout. */
    private fun restyle() {
        app.icons.syncWithSettings()
        val size = app.icons.iconSizePx
        val labelPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        val onWallpaper = if (darkText) 0xFF1B1B1F.toInt() else 0xFFFFFFFF.toInt()
        val folderOnWallpaper = if (darkText) 0x33000000 else 0x55FFFFFF
        homeStyle = IconStyle(size, labelPx, onWallpaper, !darkText, app.prefs.showLabels, folderOnWallpaper)
        dockStyle = IconStyle(size, labelPx, onWallpaper, !darkText, false, folderOnWallpaper)
        panelStyle = IconStyle(
            size, labelPx, getColor(R.color.on_surface), false, true, getColor(R.color.surface_variant),
        )
        indicator.color = onWallpaper
        hint.setTextColor(onWallpaper)
        if (darkText) {
            hint.setShadowLayer(0f, 0f, 0f, 0)
        } else {
            hint.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        }
        drawer.setIconStyle(panelStyle)
        drawer.setColumns(layout.columns)
        applyInsets()
        bindLayout()
        reopenFolderIfShowing()
    }

    // Building the screen from the layout

    private fun newPage(): CellLayout {
        val cells = CellLayout(this)
        cells.setGrid(layout.columns, layout.rows)
        cells.setPadding(dp(8), dp(4), dp(8), dp(4))
        return cells
    }

    private fun bindLayout() {
        // New views under a finger would lose its long press, and a dragged view has to stay.
        if (!rebuildGate.ask(Part.SCREEN, drag.isDragging)) return
        val page = workspace.currentPage
        widgets.detachViews()
        workspace.removeAllViews()
        for (i in 0 until layout.pageCount) workspace.addView(newPage())
        hotseat.removeAllViews()
        hotseat.setGrid(layout.dockSlots, 1)

        val liveWidgets = HashSet<Int>()
        for (item in layout.items) {
            if (isHiddenByFocus(item)) continue
            // An imported arrangement can name one widget id twice. Only the first item gets the widget.
            val view = if (item is WidgetItem && !liveWidgets.add(item.appWidgetId)) {
                widgetPlaceholderFor(item)
            } else {
                createItemView(item)
            }
            val target = if (item.container == Container.DOCK) {
                hotseat
            } else {
                workspace.pageAt(item.page.coerceIn(0, layout.pageCount - 1))
            }
            target.addItemView(view, item.x, item.y, item.spanX, item.spanY)
        }
        widgets.keepOnly(liveWidgets)

        workspace.snapToPage(page.coerceAtMost(layout.pageCount - 1), animate = false)
        indicator.set(layout.pageCount, workspace.currentPage)
        hint.visibility = if (layout.items.none { it.container == Container.DESKTOP }) View.VISIBLE else View.GONE
    }

    /** Saves the layout and shows its new state. Call after every change to it. */
    private fun commit() {
        layout.trimEmptyPages()
        app.layouts.save()
        bindLayout()
        reopenFolderIfShowing()
    }

    private fun createItemView(item: HomeItem): View {
        val style = if (item.container == Container.DOCK) dockStyle else homeStyle
        return when (item) {
            is AppItem, is ShortcutItem -> iconViewFor(item, style).also { view ->
                view.setOnClickListener { launchItem(item, view) }
                view.setOnLongClickListener {
                    beginItemDrag(item, view)
                    true
                }
            }
            is FolderItem -> IconView(this).also { view ->
                view.style = style
                view.item = item
                view.label = item.title.ifEmpty { getString(R.string.folder) }
                bindFolderPreview(view, item)
                view.setOnClickListener { openFolder(item) }
                view.setOnLongClickListener {
                    beginItemDrag(item, view)
                    true
                }
            }
            is WidgetItem -> widgetViewFor(item)
        }
    }

    /** An icon for an app or shortcut. Also used for the icons inside an open folder. */
    private fun iconViewFor(item: HomeItem, style: IconStyle): IconView {
        val view = IconView(this)
        view.style = style
        view.item = item
        view.icon = app.icons.placeholder()
        when (item) {
            is AppItem -> {
                val entry = app.apps.find(item.packageName, item.className, item.userSerial)
                if (entry != null) {
                    if (item.label != entry.label) item.label = entry.label
                    app.icons.loadApp(entry) { view.icon = it }
                } else {
                    // Not installed, or not known yet while the app list is still loading.
                    view.dimmed = app.apps.loaded
                }
                view.label = item.label
            }
            is ShortcutItem -> {
                view.label = item.label
                app.icons.loadShortcut(item, app.apps.userOf(item.userSerial)) { view.icon = it }
            }
            else -> {}
        }
        return view
    }

    private fun bindFolderPreview(view: IconView, folder: FolderItem) {
        // What a focus time hides is not in the small picture of the folder either.
        val shown = FocusHide.shownIn(folder, hiddenByFocus)
        val slots = arrayOfNulls<Bitmap>(minOf(4, shown.size))
        view.folderIcons = emptyList()
        shown.take(4).forEachIndexed { index, child ->
            val deliver: (Bitmap) -> Unit = { bitmap ->
                slots[index] = bitmap
                view.folderIcons = slots.filterNotNull()
            }
            when (child) {
                is AppItem -> {
                    val entry = app.apps.find(child.packageName, child.className, child.userSerial)
                    if (entry != null) app.icons.loadApp(entry, deliver) else deliver(app.icons.placeholder())
                }
                is ShortcutItem -> app.icons.loadShortcut(child, app.apps.userOf(child.userSerial), deliver)
                else -> {}
            }
        }
    }

    private fun widgetViewFor(item: WidgetItem): View {
        val live = widgets.viewFor(item) ?: return widgetPlaceholderFor(item)
        live.onLongPress = { beginWidgetDrag(item, live) }
        return live
    }

    /** Stands in for a widget Android no longer knows, for example after the arrangement moved to a new phone. */
    private fun widgetPlaceholderFor(item: WidgetItem): View {
        val placeholder = widgetPlaceholder(this, getString(R.string.widget_unavailable))
        placeholder.setOnClickListener { widgets.restore(item) }
        placeholder.setOnLongClickListener {
            beginWidgetDrag(item, placeholder)
            true
        }
        return placeholder
    }

    // Starting apps

    private fun launchItem(item: HomeItem, view: View) {
        val launched = when (item) {
            is AppItem -> {
                val entry = app.apps.find(item.packageName, item.className, item.userSerial)
                entry != null && app.apps.launch(entry, boundsOnScreen(view), launchOptions(view))
            }
            is ShortcutItem -> {
                val info = app.apps.userOf(item.userSerial)?.let { shortcuts.find(item.packageName, item.shortcutId, it) }
                info != null && shortcuts.start(info, boundsOnScreen(view), launchOptions(view))
            }
            else -> false
        }
        if (!launched) toast(R.string.app_not_available)
    }

    private fun boundsOnScreen(view: View): Rect {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
    }

    private fun launchOptions(view: View): Bundle? = try {
        ActivityOptions.makeClipRevealAnimation(view, 0, 0, view.width, view.height).toBundle()
    } catch (e: Exception) {
        null
    }

    private fun toast(textRes: Int) {
        Toast.makeText(this, textRes, Toast.LENGTH_SHORT).show()
    }

    // Long press: the menu appears, and moving the finger turns it into a drag

    private fun beginItemDrag(item: HomeItem, view: IconView) {
        val size = (view.style?.iconSize ?: app.icons.iconSizePx) * 115 / 100
        drag.start(DragPayload(item, isNew = false, source = view), DragController.IconShadow(view, size))
        showMenu(menuFor(item, view), view)
    }

    private fun beginWidgetDrag(item: WidgetItem, view: View) {
        drag.start(DragPayload(item, isNew = false, source = view), DragController.ViewShadow(view))
        showMenu(menuFor(item, view), view)
    }

    private fun showMenu(actions: List<ItemPopup.Action>, view: View) {
        val location = IntArray(2)
        val base = IntArray(2)
        view.getLocationInWindow(location)
        dragLayer.getLocationInWindow(base)
        val left = location[0] - base[0]
        val top = location[1] - base[1]
        val anchor = if (view is IconView) {
            val icon = RectF()
            view.iconBounds(icon)
            Rect(left + icon.left.toInt(), top + icon.top.toInt(), left + icon.right.toInt(), top + icon.bottom.toInt())
        } else {
            Rect(left, top, left + view.width, top + view.height)
        }
        itemPopup.show(actions, anchor, dragLayer.width, safeArea())
    }

    private fun menuFor(item: HomeItem, view: View): List<ItemPopup.Action> {
        val actions = ArrayList<ItemPopup.Action>()
        when (item) {
            is AppItem -> {
                val entry = app.apps.find(item.packageName, item.className, item.userSerial)
                if (entry != null) {
                    actions += shortcutActions(entry, view)
                    actions += ItemPopup.Action(getString(R.string.app_info)) { showAppInfo(entry, view) }
                }
            }
            is FolderItem -> actions += ItemPopup.Action(getString(R.string.rename)) { renameFolder(item) }
            is WidgetItem -> if (widgets.infoFor(item.appWidgetId) != null) {
                actions += ItemPopup.Action(getString(R.string.resize)) { resizeWidget(item) }
            }
            is ShortcutItem -> {}
        }
        actions += ItemPopup.Action(getString(R.string.remove)) { removeFromHome(item) }
        return actions
    }

    /** The entries an app offers for its long-press menu. A long press on one puts it on the home screen. */
    private fun shortcutActions(entry: AppEntry, view: View): List<ItemPopup.Action> {
        if (!shortcuts.hasAccess()) return emptyList()
        val density = resources.displayMetrics.densityDpi
        return shortcuts.forApp(entry.component, entry.user, MAX_SHORTCUTS).map { info ->
            val label = info.shortLabel ?: info.longLabel ?: entry.label
            ItemPopup.Action(label, shortcuts.icon(info, density), onLongPress = { pinShortcut(info, entry) }) {
                if (!shortcuts.start(info, boundsOnScreen(view), null)) toast(R.string.app_not_available)
            }
        }
    }

    private fun showAppInfo(entry: AppEntry, view: View) {
        if (!app.apps.showAppInfo(entry.component, entry.user, boundsOnScreen(view))) toast(R.string.not_available)
    }

    private fun pinShortcut(info: ShortcutInfo, entry: AppEntry) {
        val label = (info.shortLabel ?: info.longLabel ?: entry.label).toString()
        val item = ShortcutItem(info.`package`, info.id, entry.userSerial, label)
        val spot = layout.placeAnywhere(item, workspace.currentPage)
        syncPinnedShortcuts(item.packageName, item.userSerial)
        drawer.close()
        commit()
        workspace.snapToPage(spot.page)
        toast(R.string.added_to_home)
    }

    /** Tells Android which shortcuts of an app are on the home screen. It keeps those alive and drops the others. */
    private fun syncPinnedShortcuts(packageName: String, userSerial: Long) {
        val user = app.apps.userOf(userSerial) ?: return
        val ids = layout.allItemsDeep()
            .filterIsInstance<ShortcutItem>()
            .filter { it.packageName == packageName && it.userSerial == userSerial }
            .map { it.shortcutId }
        shortcuts.setPinned(packageName, ids, user)
    }

    // Drag and drop

    override fun onDragMoved(payload: DragPayload) {
        itemPopup.dismiss()
        folderPopup.close()
        if (drawer.isOpen) drawer.close(animate = false)
        hint.visibility = View.GONE
        shrinkPages(true)
    }

    /**
     * While something is dragged, the pages are drawn a little smaller and
     * rest on the dock. That frees the strip at the top for the bar that
     * removes an item, which would otherwise lie over the first row of icons.
     */
    private fun shrinkPages(shrink: Boolean) {
        val height = workspace.height
        val scale = if (shrink && height > 0) {
            ((height - dp(DRAG_STRIP_DP)).toFloat() / height).coerceIn(0.5f, 1f)
        } else {
            1f
        }
        workspace.pivotX = workspace.width / 2f
        workspace.pivotY = height.toFloat()
        workspace.animate().scaleX(scale).scaleY(scale).setDuration(140).start()
    }

    override fun onDragFinished(changed: Boolean, moved: Boolean) {
        shrinkPages(false)
        // A drag ends with the finger up, whatever became of the touch that began it.
        rebuildGate.fingerLifted()
        val waited = rebuildGate.isWaiting(Part.SCREEN)
        if (changed) {
            commit()
        } else if (moved || waited) {
            // A page added for this drag and then not used goes away again.
            layout.trimEmptyPages()
            bindLayout()
            if (waited) reopenFolderIfShowing()
        }
        rebuildWhatWaited()
    }

    override fun onFingerDown() = rebuildGate.fingerWentDown()

    override fun onFingerUp() = rebuildGate.fingerLifted()

    override fun onTouchOver() {
        // Queued when the finger lifted, so this screen can be gone by now.
        if (ready && !isDestroyed) rebuildWhatWaited()
    }

    /** Catches up on what was held back while a finger was on the screen. */
    private fun rebuildWhatWaited() {
        for (part in rebuildGate.due(drag.isDragging)) {
            when (part) {
                Part.APP_LIST -> refreshDrawerApps()
                Part.SCREEN -> {
                    bindLayout()
                    reopenFolderIfShowing()
                }
            }
        }
    }

    override fun addPageForDrag(): Boolean {
        if (layout.pageCount >= HomeLayout.MAX_PAGES) return false
        layout.addPage()
        workspace.addView(newPage())
        indicator.set(layout.pageCount, workspace.currentPage)
        return true
    }

    override fun showMessage(textRes: Int) = toast(textRes)

    /**
     * Takes an item off the home screen. Nothing is uninstalled. For a few
     * seconds an Undo button brings the item back, and only after that is a
     * widget's id given back to Android.
     */
    override fun removeFromHome(item: HomeItem) {
        undoBar.finish()
        val removal = Removal.of(layout, item)
        commit()

        val name = when (item) {
            is AppItem -> item.label
            is ShortcutItem -> item.label
            is FolderItem -> item.title.ifEmpty { getString(R.string.folder) }
            is WidgetItem -> getString(R.string.widget)
        }
        undoBar.show(
            getString(R.string.removed_from_home, name),
            onUndo = {
                removal.undo(layout, workspace.currentPage)
                commit()
            },
            onFinal = { finalizeRemoval(item) },
        )
    }

    private fun finalizeRemoval(item: HomeItem) {
        when (item) {
            is WidgetItem -> {
                // Only a widget id that is really this item's own goes back to Android.
                val usedElsewhere = layout.items.any { it is WidgetItem && it.appWidgetId == item.appWidgetId }
                if (!usedElsewhere && widgets.owns(item)) widgets.delete(item.appWidgetId)
            }
            is ShortcutItem -> syncPinnedShortcuts(item.packageName, item.userSerial)
            is FolderItem -> item.children.filterIsInstance<ShortcutItem>()
                .forEach { syncPinnedShortcuts(it.packageName, it.userSerial) }
            is AppItem -> {}
        }
    }

    // Folders

    private fun openFolder(folder: FolderItem) {
        itemPopup.dismiss()
        val shown = FocusHide.shownIn(folder, hiddenByFocus)
        if (shown.isEmpty()) {
            // A focus time began that hides all of it while it was open.
            folderPopup.close()
            return
        }
        folderPopup.open(folder, shown, panelStyle) { child ->
            iconViewFor(child, panelStyle)
        }
    }

    private fun reopenFolderIfShowing() {
        // It comes with the rebuild that waits: new views in the open folder would lose a long press too.
        if (rebuildGate.isWaiting(Part.SCREEN)) return
        val folder = folderPopup.folder ?: return
        if (layout.items.any { it === folder }) openFolder(folder) else folderPopup.close()
    }

    override fun onFolderItemClicked(item: HomeItem, view: IconView) {
        launchItem(item, view)
        handler.postDelayed({ folderPopup.close() }, 400)
    }

    override fun onFolderItemLongPressed(item: HomeItem, view: IconView) = beginItemDrag(item, view)

    override fun onFolderTitleClicked(folder: FolderItem) = renameFolder(folder)

    private fun renameFolder(folder: FolderItem) {
        val builder = AlertDialog.Builder(this)
        val input = PlainEditText(builder.context)
        input.setText(folder.title)
        input.setSelection(input.text.length)
        input.isSingleLine = true
        input.setHint(R.string.folder)
        val frame = FrameLayout(builder.context)
        frame.setPadding(dp(20), dp(8), dp(20), 0)
        frame.addView(input, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        builder.setTitle(R.string.rename)
            .setView(frame)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                folder.title = input.text.toString().trim()
                commit()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Widgets

    private fun pickWidget() {
        val page = workspace.currentPageView()
        val intent = Intent(this, WidgetPickerActivity::class.java)
            .putExtra(WidgetPickerActivity.EXTRA_CELL_WIDTH, page?.cellWidth ?: 0)
            .putExtra(WidgetPickerActivity.EXTRA_CELL_HEIGHT, page?.cellHeight ?: 0)
            .putExtra(WidgetPickerActivity.EXTRA_COLUMNS, layout.columns)
            .putExtra(WidgetPickerActivity.EXTRA_ROWS, layout.rows)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PICK_WIDGET)
        } catch (e: Exception) {
            toast(R.string.not_available)
        }
    }

    override fun onWidgetReady(appWidgetId: Int, info: AppWidgetProviderInfo, userSerial: Long) {
        val page = workspace.currentPageView()
        val (spanX, spanY) = WidgetController.spansFor(
            info, page?.cellWidth ?: 0, page?.cellHeight ?: 0, layout.columns, layout.rows,
        )
        val item = WidgetItem(appWidgetId, info.provider.packageName, info.provider.className, userSerial)
        item.spanX = spanX
        item.spanY = spanY
        val spot = layout.placeAnywhere(item, workspace.currentPage)
        commit()
        workspace.snapToPage(spot.page)
    }

    override fun onWidgetRestored(itemId: Long, appWidgetId: Int) {
        val item = layout.items.firstOrNull { it.id == itemId } as? WidgetItem
        if (item == null) {
            widgets.delete(appWidgetId)
            return
        }
        item.appWidgetId = appWidgetId
        commit()
    }

    override fun onWidgetFailed() = toast(R.string.widget_not_added)

    private fun resizeWidget(item: WidgetItem) {
        var spanX = item.spanX
        var spanY = item.spanY
        val builder = AlertDialog.Builder(this)
        val content = LinearLayout(builder.context)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(24), dp(8), dp(16), 0)
        content.addView(stepperRow(builder.context, getString(R.string.width), spanX, 1, layout.columns) { spanX = it })
        content.addView(stepperRow(builder.context, getString(R.string.height), spanY, 1, layout.rows) { spanY = it })
        builder.setTitle(R.string.resize)
            .setView(content)
            .setPositiveButton(android.R.string.ok) { _, _ -> applyResize(item, spanX, spanY) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyResize(item: WidgetItem, spanX: Int, spanY: Int) {
        if (spanX == item.spanX && spanY == item.spanY) return
        if (layout.items.none { it === item }) return
        if (!layout.resizeItem(item, spanX, spanY)) {
            toast(R.string.no_room_here)
            return
        }
        commit()
    }

    // App list

    private fun refreshDrawerApps() {
        if (!rebuildGate.ask(Part.APP_LIST, drag.isDragging)) return
        val hidden = app.prefs.hiddenApps
        drawer.setApps(app.apps.apps.filter { it.key !in hidden && it.component.packageName !in hiddenByFocus })
    }

    /**
     * Focus times hide their apps on the home screen and in the app list while they run. Checked
     * again at the next start or end of one.
     */
    private fun focusChanged() {
        if (!ready) return
        handler.removeCallbacks(focusTick)
        val list = app.claude.focusTimes()
        val now = CleanupService.hiddenByFocus(list)
        if (now != hiddenByFocus) {
            hiddenByFocus = now
            refreshDrawerApps()
            bindLayout()
            reopenFolderIfShowing()
        }
        CleanupService.minutesToNextFocusChange(list)?.let { minutes ->
            // A few seconds late, so the new minute has begun when the check runs.
            val second = (System.currentTimeMillis() / 1000) % 60
            handler.postDelayed(focusTick, (minutes * 60 - second + 2) * 1000L)
        }
    }

    private fun isHiddenByFocus(item: HomeItem): Boolean = FocusHide.hides(item, hiddenByFocus)

    override fun isHiddenNow(item: HomeItem): Boolean = isHiddenByFocus(item)

    private fun takeAppList() {
        if (app.layouts.isFresh) fillDockOnFirstRun()
        refreshDrawerApps()
    }

    override fun onAppsChanged() {
        takeAppList()
        bindLayout()
        reopenFolderIfShowing()
        if (addedPackages.isNotEmpty()) {
            val added = app.apps.apps.filter { (it.component.packageName to it.userSerial) in addedPackages }
            addedPackages.clear()
            assistant.sortNewApps(added)
        }
    }

    override fun onPackageAdded(packageName: String, userSerial: Long) {
        if (app.prefs.autoSort) addedPackages += packageName to userSerial
    }

    override fun onPackageChanged(packageName: String) {
        // An update of the icon pack can change every icon, an update of an app only its own.
        if (packageName == app.prefs.iconPack) app.icons.clear() else app.icons.forgetPackage(packageName)
    }

    override fun onPackageRemoved(packageName: String, userSerial: Long) {
        if (packageName == app.prefs.iconPack) app.icons.clear()
        // The app was uninstalled, so its icons have nothing left to open.
        val removed = layout.removeApp(packageName, userSerial)
        if (removed > 0) {
            layout.trimEmptyPages()
            app.layouts.save()
        }
    }

    override fun onDrawerAppClicked(entry: AppEntry, view: IconView) {
        if (app.apps.launch(entry, boundsOnScreen(view), launchOptions(view))) {
            // Close without animation once the app covers the screen.
            handler.postDelayed({ drawer.close(animate = false) }, 400)
        } else {
            toast(R.string.app_not_available)
        }
    }

    override fun onDrawerAppLongPressed(entry: AppEntry, view: IconView) {
        val item = AppItem(entry.component.packageName, entry.component.className, entry.userSerial, entry.label)
        val size = (view.style?.iconSize ?: app.icons.iconSizePx) * 115 / 100
        drag.start(DragPayload(item, isNew = true, source = view), DragController.IconShadow(view, size))

        val actions = ArrayList<ItemPopup.Action>()
        actions += shortcutActions(entry, view)
        actions += ItemPopup.Action(getString(R.string.add_to_home)) { addAppToHome(entry) }
        actions += ItemPopup.Action(getString(R.string.app_info)) { showAppInfo(entry, view) }
        actions += ItemPopup.Action(getString(R.string.hide_app)) {
            app.prefs.hiddenApps = app.prefs.hiddenApps + entry.key
            Toast.makeText(this, getString(R.string.app_hidden, entry.label), Toast.LENGTH_LONG).show()
        }
        showMenu(actions, view)
    }

    override fun onDrawerOpenChanged() {
        applyBarTone()
        // The bar has a shadow, which draws it above the app list. It belongs to the home screen only.
        updateAssistantBar()
    }

    private fun addAppToHome(entry: AppEntry) {
        val item = AppItem(entry.component.packageName, entry.component.className, entry.userSerial, entry.label)
        val spot = layout.placeAnywhere(item, workspace.currentPage)
        drawer.close()
        commit()
        workspace.snapToPage(spot.page)
    }

    /** Puts phone, messages, browser and camera into the dock the first time the launcher runs. */
    private fun fillDockOnFirstRun() {
        val intents = listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://")),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        )
        val used = HashSet<String>()
        for (intent in intents) {
            val pkg = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName ?: continue
            if (pkg == "android" || !used.add(pkg)) continue
            val entry = app.apps.apps.firstOrNull {
                it.component.packageName == pkg && app.apps.isMainUser(it.userSerial)
            } ?: continue
            val slot = layout.firstFreeDockSlot() ?: break
            val item = AppItem(pkg, entry.component.className, entry.userSerial, entry.label)
            layout.place(item, Container.DOCK, 0, slot, 0)
        }
        app.layouts.markInitialized()
        app.layouts.save()
    }

    // Gestures

    override fun canSwipeFrom(x: Float, y: Float): Boolean {
        if (drawer.isOpen || folderPopup.isOpen || itemPopup.isShowing || drag.isDragging || assistant.isOpen) return false
        // A swipe that starts on a widget belongs to the widget, which may be a list that scrolls.
        val overPages = y >= workspace.top && y < workspace.bottom
        return !(overPages && workspace.itemViewAt(x - workspace.left, y - workspace.top) is WidgetHostView)
    }

    override fun onSwipeUp() {
        drawer.open(app.prefs.keyboardOnDrawerOpen)
    }

    override fun onSwipeDown() {
        if (!app.prefs.swipeDownNotifications) return
        if (!NotificationShade.expand(this)) LockService.showNotifications()
    }

    override fun onTouchDown(x: Float, y: Float): Boolean {
        if (itemPopup.isShowing && !itemPopup.contains(x, y)) {
            itemPopup.dismiss()
            return true
        }
        return false
    }

    override fun onPageChanged(page: Int) {
        indicator.set(layout.pageCount, page)
    }

    override fun onEmptyLongPress(rawX: Float, rawY: Float) {
        dragLayer.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        AlertDialog.Builder(this)
            .setItems(
                arrayOf(
                    getString(R.string.widgets),
                    getString(R.string.menu_wallpaper),
                    getString(R.string.open_launcher_settings),
                    getString(R.string.menu_switch),
                ),
            ) { _, which ->
                when (which) {
                    0 -> pickWidget()
                    1 -> startActivitySafely(
                        Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), getString(R.string.menu_wallpaper)),
                    )
                    2 -> startOwnScreen(SettingsActivity::class.java)
                    3 -> startOwnScreen(SwitchActivity::class.java)
                }
            }
            .show()
    }

    override fun onEmptyDoubleTap() {
        if (!app.prefs.doubleTapLock) return
        if (!LockService.lock()) toast(R.string.lock_not_ready)
    }

    /** Settings and the switch open as a task of their own, so the home button leaves them intact. */
    private fun startOwnScreen(screen: Class<out Activity>) {
        startActivitySafely(Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun startActivitySafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast(R.string.not_available)
        }
    }

    // Back and home

    /** Closes whatever is open on top of the home screen. Returns true when something was closed. */
    private fun closeOverlays(): Boolean {
        var closed = false
        if (assistant.isOpen) {
            assistant.close()
            closed = true
        }
        if (itemPopup.isShowing) {
            itemPopup.dismiss()
            closed = true
        }
        if (folderPopup.isOpen) {
            folderPopup.close()
            closed = true
        }
        if (drawer.isOpen) {
            drawer.close()
            closed = true
        }
        return closed
    }

    private fun registerBackHandling() {
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = OnBackInvokedCallback { closeOverlays() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        }
    }

    private fun unregisterBackHandling() {
        if (Build.VERSION.SDK_INT >= 33) {
            (backCallback as? OnBackInvokedCallback)?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
    }

    // Android 12 and older deliver the back button here. Newer versions use the callback registered above.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Used on Android 12 and older, where the back callback above does not exist")
    override fun onBackPressed() {
        // A home screen has nothing behind it to go back to, so back only closes what is open.
        closeOverlays()
    }

    private companion object {
        const val REQUEST_PICK_WIDGET = 101
        const val MAX_SHORTCUTS = 4

        /** The height the pages give up during a drag: the bar at the top with the space around it. */
        const val DRAG_STRIP_DP = 60
    }
}
