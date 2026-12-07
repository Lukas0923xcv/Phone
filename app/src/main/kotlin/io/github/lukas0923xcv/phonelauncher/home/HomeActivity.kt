package io.github.lukas0923xcv.phonelauncher.home

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.apps.AppEntry
import io.github.lukas0923xcv.phonelauncher.apps.AppRepository
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.model.AppItem
import io.github.lukas0923xcv.phonelauncher.model.Container
import io.github.lukas0923xcv.phonelauncher.model.FolderItem
import io.github.lukas0923xcv.phonelauncher.model.HomeItem
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.model.WidgetItem
import io.github.lukas0923xcv.phonelauncher.safety.CrashGuard
import io.github.lukas0923xcv.phonelauncher.safety.HomeSwitch
import io.github.lukas0923xcv.phonelauncher.safety.KeepOrRevert
import io.github.lukas0923xcv.phonelauncher.safety.SwitchActivity
import io.github.lukas0923xcv.phonelauncher.settings.Prefs
import io.github.lukas0923xcv.phonelauncher.settings.SettingsActivity
import io.github.lukas0923xcv.phonelauncher.ui.SystemBars
import io.github.lukas0923xcv.phonelauncher.ui.dp
import java.io.File

/** The home screen. */
class HomeActivity :
    Activity(),
    AppRepository.Listener,
    Workspace.Listener,
    DragLayer.Host,
    AppDrawer.Host {

    private lateinit var app: LauncherApp
    private lateinit var layout: HomeLayout
    private lateinit var dragLayer: DragLayer
    private lateinit var workspace: Workspace
    private lateinit var hotseat: CellLayout
    private lateinit var indicator: PageIndicator
    private lateinit var drawer: AppDrawer
    private lateinit var hint: TextView
    private lateinit var keepOrRevert: KeepOrRevert

    private val handler = Handler(Looper.getMainLooper())
    private val bars = Rect()
    private var keyboard = 0
    private var darkText = false
    private var started = false
    private var backCallback: Any? = null

    private lateinit var homeStyle: IconStyle
    private lateinit var dockStyle: IconStyle
    private lateinit var drawerStyle: IconStyle

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Prefs.KEY_ICON_SIZE, Prefs.KEY_ICON_PACK -> {
                app.icons.clear()
                restyle()
            }
            Prefs.KEY_SHOW_LABELS -> restyle()
            Prefs.KEY_HIDDEN -> refreshDrawerApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before anything else: three starts in a row that never reached a drawn frame switch the launcher off.
        if (!CrashGuard.onHomeStarting(this)) {
            super.onCreate(savedInstanceState)
            leaveToOtherHome()
            return
        }
        failOnPurposeIfAsked()
        super.onCreate(savedInstanceState)
        started = true

        app = launcherApp
        layout = app.layouts.layout
        keepOrRevert = KeepOrRevert(this) { leaveToOtherHome() }

        SystemBars.goEdgeToEdge(window, lightBars = false)
        buildViews()
        setContentView(dragLayer)
        dragLayer.setOnApplyWindowInsetsListener { _, insets ->
            bars.set(SystemBars.systemInsets(insets))
            keyboard = SystemBars.keyboardHeight(insets)
            applyInsets()
            insets
        }

        readWallpaperTone()
        restyle()

        app.apps.addListener(this)
        app.apps.start()
        app.prefs.store.registerOnSharedPreferenceChangeListener(prefsListener)
        app.layouts.onChangedElsewhere = { bindLayout() }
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
        if (started && !HomeSwitch.isAliasEnabled(this)) leaveToOtherHome()
    }

    override fun onResume() {
        super.onResume()
        if (!started) return
        keepOrRevert.onResume()
        val wasDark = darkText
        readWallpaperTone()
        if (wasDark != darkText) restyle()
    }

    override fun onPause() {
        if (started) keepOrRevert.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (started) {
            // An orderly end, for example a rotation right after the start, is not a failed start.
            CrashGuard.onHomeDrawn(this)
            handler.removeCallbacksAndMessages(null)
            app.apps.removeListener(this)
            app.prefs.store.unregisterOnSharedPreferenceChangeListener(prefsListener)
            app.layouts.onChangedElsewhere = null
            unregisterBackHandling()
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!started) return
        // The home button was pressed while the home screen was already there.
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            val wasAtRest = !drawer.isOpen
            closeOverlays()
            if (wasAtRest && hasWindowFocus()) workspace.snapToPage(0)
        }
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

        drawer = AppDrawer(this)
        drawer.host = this
        dragLayer.addView(drawer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun applyInsets() {
        val dockHeight = app.icons.iconSizePx + dp(28)
        val indicatorHeight = dp(18)
        (workspace.layoutParams as FrameLayout.LayoutParams).setMargins(
            bars.left, bars.top + dp(4), bars.right, bars.bottom + dockHeight + indicatorHeight + dp(6),
        )
        (indicator.layoutParams as FrameLayout.LayoutParams).apply {
            height = indicatorHeight
            bottomMargin = bars.bottom + dockHeight + dp(6)
        }
        (hotseat.layoutParams as FrameLayout.LayoutParams).apply {
            height = dockHeight
            setMargins(bars.left + dp(8), 0, bars.right + dp(8), bars.bottom + dp(6))
        }
        drawer.applyInsets(bars, keyboard)
        dragLayer.requestLayout()
    }

    /** Light wallpapers get dark labels and dark status bar icons. */
    private fun readWallpaperTone() {
        var supportsDarkText = false
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                val colors = getSystemService(WallpaperManager::class.java)
                    ?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                if (colors != null) {
                    supportsDarkText = colors.colorHints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
                }
            } catch (e: Exception) {
                // Some phones refuse the question. White labels with a shadow work on any wallpaper.
            }
        }
        darkText = supportsDarkText
        SystemBars.setLightBars(window, darkText)
    }

    private fun restyle() {
        val size = app.icons.iconSizePx
        val labelPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        val onWallpaper = if (darkText) 0xFF1B1B1F.toInt() else 0xFFFFFFFF.toInt()
        val folderOnWallpaper = if (darkText) 0x33000000 else 0x55FFFFFF
        homeStyle = IconStyle(size, labelPx, onWallpaper, !darkText, app.prefs.showLabels, folderOnWallpaper)
        dockStyle = IconStyle(size, labelPx, onWallpaper, !darkText, false, folderOnWallpaper)
        drawerStyle = IconStyle(
            size, labelPx, getColor(R.color.on_surface), false, true, getColor(R.color.surface_variant),
        )
        indicator.color = onWallpaper
        hint.setTextColor(onWallpaper)
        if (darkText) hint.setShadowLayer(0f, 0f, 0f, 0) else hint.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        drawer.setIconStyle(drawerStyle)
        drawer.setColumns(layout.columns)
        applyInsets()
        bindLayout()
    }

    // Binding the layout to views

    private fun bindLayout() {
        val page = workspace.currentPage
        workspace.removeAllViews()
        for (i in 0 until layout.pageCount) {
            val cells = CellLayout(this)
            cells.setGrid(layout.columns, layout.rows)
            cells.setPadding(dp(8), dp(4), dp(8), dp(4))
            workspace.addView(cells)
        }
        hotseat.removeAllViews()
        hotseat.setGrid(layout.dockSlots, 1)

        for (item in layout.items) {
            val view = createItemView(item) ?: continue
            val target = if (item.container == Container.DOCK) hotseat else workspace.pageAt(item.page)
            target.addItemView(view, item.x, item.y, item.spanX, item.spanY)
        }

        workspace.snapToPage(page.coerceAtMost(layout.pageCount - 1), animate = false)
        indicator.set(layout.pageCount, workspace.currentPage)
        hint.visibility = if (layout.items.none { it.container == Container.DESKTOP }) View.VISIBLE else View.GONE
    }

    private fun createItemView(item: HomeItem): View? {
        val style = if (item.container == Container.DOCK) dockStyle else homeStyle
        return when (item) {
            is AppItem -> iconViewFor(item, style).also { view ->
                view.setOnClickListener { launchItem(item, view) }
            }
            is ShortcutItem -> iconViewFor(item, style).also { view ->
                view.setOnClickListener { launchItem(item, view) }
            }
            is FolderItem -> IconView(this).also { view ->
                view.style = style
                view.item = item
                view.label = item.title.ifEmpty { getString(R.string.folder) }
                bindFolderPreview(view, item)
            }
            is WidgetItem -> null
        }
    }

    /** An icon for an app or shortcut, also used inside folders. */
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
        val slots = arrayOfNulls<Bitmap>(minOf(4, folder.children.size))
        view.folderIcons = emptyList()
        folder.children.take(4).forEachIndexed { index, child ->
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

    // Starting apps

    private fun launchItem(item: HomeItem, view: View) {
        val started = when (item) {
            is AppItem -> {
                val entry = app.apps.find(item.packageName, item.className, item.userSerial)
                entry != null && app.apps.launch(entry, boundsOnScreen(view), launchOptions(view))
            }
            else -> false
        }
        if (!started) Toast.makeText(this, R.string.app_not_available, Toast.LENGTH_SHORT).show()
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

    // App list

    private fun refreshDrawerApps() {
        val hidden = app.prefs.hiddenApps
        drawer.setApps(app.apps.apps.filter { it.key !in hidden })
    }

    override fun onAppsChanged() {
        if (app.layouts.isFresh) fillDockOnFirstRun()
        refreshDrawerApps()
        bindLayout()
    }

    override fun onPackageChanged(packageName: String) {
        app.icons.forgetPackage(packageName)
    }

    override fun onPackageRemoved(packageName: String, userSerial: Long) {
        val removed = layout.removeWhere { item ->
            (item is AppItem && item.packageName == packageName && item.userSerial == userSerial) ||
                (item is ShortcutItem && item.packageName == packageName && item.userSerial == userSerial)
        }
        if (removed > 0) {
            layout.trimTrailingEmptyPages()
            app.layouts.save()
        }
    }

    override fun onDrawerAppClicked(entry: AppEntry, view: IconView) {
        if (app.apps.launch(entry, boundsOnScreen(view), launchOptions(view))) {
            // Close without animation once the app covers the screen.
            handler.postDelayed({ drawer.close(animate = false) }, 400)
        } else {
            Toast.makeText(this, R.string.app_not_available, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDrawerAppLongPressed(entry: AppEntry, view: IconView) {
        AlertDialog.Builder(this)
            .setTitle(entry.label)
            .setItems(arrayOf(getString(R.string.add_to_home), getString(R.string.app_info))) { _, which ->
                when (which) {
                    0 -> addAppToHome(entry)
                    1 -> app.apps.showAppInfo(entry.component, entry.user, boundsOnScreen(view))
                }
            }
            .show()
    }

    override fun onDrawerClosed() {}

    private fun addAppToHome(entry: AppEntry) {
        val item = AppItem(entry.component.packageName, entry.component.className, entry.userSerial, entry.label)
        val spot = layout.placeAnywhere(item, workspace.currentPage)
        app.layouts.save()
        drawer.close()
        bindLayout()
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

    override fun canSwipeFrom(x: Float, y: Float): Boolean = !drawer.isOpen

    override fun onSwipeUp() {
        drawer.open(app.prefs.keyboardOnDrawerOpen)
    }

    override fun onSwipeDown() {
        if (app.prefs.swipeDownNotifications) NotificationShade.expand(this)
    }

    override fun onTouchDown(x: Float, y: Float): Boolean = false

    override fun onPageChanged(page: Int) {
        indicator.set(layout.pageCount, page)
    }

    override fun onEmptyLongPress(rawX: Float, rawY: Float) {
        dragLayer.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        AlertDialog.Builder(this)
            .setItems(
                arrayOf(
                    getString(R.string.menu_wallpaper),
                    getString(R.string.open_launcher_settings),
                    getString(R.string.menu_switch),
                ),
            ) { _, which ->
                when (which) {
                    0 -> startActivitySafely(
                        Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), getString(R.string.menu_wallpaper)),
                    )
                    1 -> startOwnScreen(SettingsActivity::class.java)
                    2 -> startOwnScreen(SwitchActivity::class.java)
                }
            }
            .show()
    }

    override fun onEmptyDoubleTap() {}

    /** Settings and the switch open as a task of their own, so the home button leaves them intact. */
    private fun startOwnScreen(screen: Class<out Activity>) {
        startActivitySafely(Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun startActivitySafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show()
        }
    }

    // Back and home

    /** Closes whatever is open on top of the home screen. Returns true when something was closed. */
    private fun closeOverlays(): Boolean {
        if (drawer.isOpen) {
            drawer.close()
            return true
        }
        return false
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

    @Deprecated("Used on Android 12 and older, where the back callback above does not exist")
    override fun onBackPressed() {
        // A home screen has nothing behind it to go back to, so back only closes what is open.
        closeOverlays()
    }
}
