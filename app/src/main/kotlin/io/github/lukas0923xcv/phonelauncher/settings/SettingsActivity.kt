package io.github.lukas0923xcv.phonelauncher.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.LauncherApp
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.ai.PlannedAction
import io.github.lukas0923xcv.phonelauncher.apps.IconPack
import io.github.lukas0923xcv.phonelauncher.apps.ShortcutAccess
import io.github.lukas0923xcv.phonelauncher.home.LockService
import io.github.lukas0923xcv.phonelauncher.launcherApp
import io.github.lukas0923xcv.phonelauncher.model.HomeLayout
import io.github.lukas0923xcv.phonelauncher.model.LayoutJson
import io.github.lukas0923xcv.phonelauncher.model.ShortcutItem
import io.github.lukas0923xcv.phonelauncher.safety.SwitchActivity
import io.github.lukas0923xcv.phonelauncher.ui.PlainEditText
import io.github.lukas0923xcv.phonelauncher.ui.SystemBars
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.isNightMode
import io.github.lukas0923xcv.phonelauncher.ui.stepperRow
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.text.DateFormat
import java.util.Date

/** The launcher's settings: grid, icons, app list, gestures and the backup of the arrangement. */
class SettingsActivity : Activity() {

    private lateinit var app: LauncherApp
    private lateinit var iconPackValue: TextView
    private lateinit var hiddenValue: TextView
    private lateinit var iconColorValue: TextView
    private lateinit var doubleTapSwitch: Switch
    private lateinit var lockStatus: TextView
    private lateinit var previousButton: Button
    private val claude = ClaudeSettings(this)

    /** True while the screen sets a switch itself, so that this does not count as a tap. */
    private var refreshing = false

    /** One copy per visit is enough to take back any number of grid changes. */
    private var keptBeforeGridChange = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = launcherApp
        // The names of hidden apps come from the app list, which is not loaded while the launcher is off.
        app.apps.start()
        SystemBars.goEdgeToEdge(window, lightBars = !isNightMode())
        setContentView(buildContent())
    }

    override fun onStart() {
        super.onStart()
        // This screen can stay open in the background for days. Each return to it is a new visit.
        keptBeforeGridChange = false
    }

    override fun onResume() {
        super.onResume()
        // The lock service may have been switched on in Android's settings in the meantime.
        refreshValues()
    }

    // Screen

    private fun buildContent(): View {
        val layout = app.layouts.layout
        val prefs = app.prefs
        val pad = dp(24)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        column.addView(TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Large)
            setText(R.string.open_launcher_settings)
            textSize = 28f
        })

        column.addView(header(R.string.settings_home))
        column.addView(
            stepperRow(
                this, getString(R.string.settings_columns), layout.columns, HomeLayout.MIN_COLUMNS, HomeLayout.MAX_COLUMNS,
            ) { resizeGrid(columns = it) },
        )
        column.addView(
            stepperRow(this, getString(R.string.settings_rows), layout.rows, HomeLayout.MIN_ROWS, HomeLayout.MAX_ROWS) {
                resizeGrid(rows = it)
            },
        )
        column.addView(
            stepperRow(this, getString(R.string.settings_dock), layout.dockSlots, HomeLayout.MIN_DOCK, HomeLayout.MAX_DOCK) {
                resizeGrid(dock = it)
            },
        )
        column.addView(
            stepperRow(
                this, getString(R.string.settings_icon_size), prefs.iconSizeDp, Prefs.MIN_ICON_SIZE, Prefs.MAX_ICON_SIZE,
                step = ICON_SIZE_STEP,
            ) { prefs.iconSizeDp = it },
        )
        column.addView(switchRow(R.string.settings_labels, prefs.showLabels) { prefs.showLabels = it })
        iconPackValue = valueRow(column, R.string.settings_icon_pack) { chooseIconPack() }
        iconColorValue = valueRow(column, R.string.settings_icon_color) { chooseIconColor() }

        column.addView(header(R.string.settings_app_list))
        column.addView(switchRow(R.string.settings_keyboard, prefs.keyboardOnDrawerOpen) { prefs.keyboardOnDrawerOpen = it })
        hiddenValue = valueRow(column, R.string.settings_hidden) { showHiddenApps() }

        column.addView(header(R.string.settings_gestures))
        column.addView(switchRow(R.string.settings_swipe_down, prefs.swipeDownNotifications) { prefs.swipeDownNotifications = it })
        doubleTapSwitch = switchRow(R.string.settings_double_tap, prefs.doubleTapLock) { checked ->
            prefs.doubleTapLock = checked
            if (checked && !LockService.isRunning) showLockSetup()
            refreshValues()
        }
        doubleTapSwitch.isEnabled = LockService.isSupported
        column.addView(doubleTapSwitch)
        lockStatus = TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
            setPadding(0, dp(4), 0, dp(12))
            setOnClickListener { if (LockService.isSupported) showLockSetup() }
        }
        column.addView(lockStatus)

        claude.build(column)

        column.addView(header(R.string.settings_backup))
        column.addView(actionButton(R.string.settings_export) { startExport() })
        column.addView(actionButton(R.string.settings_import) { startImport() })
        previousButton = actionButton(R.string.settings_previous) { choosePrevious() }
        column.addView(previousButton)

        column.addView(header(R.string.settings_launcher))
        column.addView(actionButton(R.string.menu_switch) { open(Intent(this, SwitchActivity::class.java)) })
        column.addView(TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
            text = getString(R.string.version_line, versionName())
            setPadding(0, dp(24), 0, 0)
        })

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(column, MATCH_PARENT, WRAP_CONTENT)
        }
        SystemBars.padForSystemBars(scroll)
        return scroll
    }

    private fun refreshValues() {
        val prefs = app.prefs
        val pack = prefs.iconPack
        val packLabel = if (pack == null) null else IconPack.installed(this).firstOrNull { it.packageName == pack }?.label
        iconPackValue.text = packLabel ?: getString(R.string.settings_icon_pack_default)
        iconColorValue.text = PlannedAction.describeTint(this, prefs.iconTint ?: "")

        val hidden = prefs.hiddenApps.size
        hiddenValue.text = if (hidden == 0) {
            getString(R.string.none)
        } else {
            resources.getQuantityString(R.plurals.settings_hidden_count, hidden, hidden)
        }

        refreshing = true
        doubleTapSwitch.isChecked = prefs.doubleTapLock
        refreshing = false
        when {
            !LockService.isSupported -> {
                lockStatus.setText(R.string.settings_double_tap_old)
                lockStatus.visibility = View.VISIBLE
            }
            prefs.doubleTapLock && !LockService.isRunning -> {
                lockStatus.setText(R.string.lock_service_off)
                lockStatus.visibility = View.VISIBLE
            }
            else -> lockStatus.visibility = View.GONE
        }

        previousButton.visibility = if (app.layouts.store.previous().isEmpty()) View.GONE else View.VISIBLE
        claude.refresh()
    }

    fun setQuietly(switch: Switch, checked: Boolean) {
        refreshing = true
        switch.isChecked = checked
        refreshing = false
    }

    fun note(textRes: Int): TextView = TextView(this).apply {
        setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
        setText(textRes)
        setPadding(0, dp(4), 0, dp(8))
    }

    fun header(textRes: Int): TextView = TextView(this).apply {
        setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
        setText(textRes)
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(getColor(R.color.accent))
        setPadding(0, dp(28), 0, dp(4))
    }

    fun switchRow(textRes: Int, checked: Boolean, onChange: (Boolean) -> Unit): Switch = Switch(this).apply {
        setText(textRes)
        setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
        minHeight = dp(56)
        isChecked = checked
        setOnCheckedChangeListener { _, value -> if (!refreshing) onChange(value) }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

    /** Adds a row with a title and its current value underneath. Returns the view that shows the value. */
    fun valueRow(parent: LinearLayout, titleRes: Int, onClick: () -> Unit): TextView {
        val value = TextView(this)
        value.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
        val title = TextView(this)
        title.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
        title.setText(titleRes)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(64)
        row.isFocusable = true
        val ripple = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        row.setBackgroundResource(ripple.resourceId)
        row.addView(title)
        row.addView(value)
        row.setOnClickListener { onClick() }
        parent.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return value
    }

    private fun actionButton(textRes: Int, action: () -> Unit): Button = Button(this).apply {
        setText(textRes)
        isAllCaps = false
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) }
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private fun toast(textRes: Int) {
        Toast.makeText(this, textRes, Toast.LENGTH_SHORT).show()
    }

    fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast(R.string.not_available)
        }
    }

    // Grid

    private fun resizeGrid(columns: Int? = null, rows: Int? = null, dock: Int? = null) {
        val layout = app.layouts.layout
        if (!keptBeforeGridChange) {
            // A smaller grid moves the icons that no longer fit. The copy lets the user take that back.
            app.layouts.keepPrevious()
            keptBeforeGridChange = true
        }
        layout.resize(columns ?: layout.columns, rows ?: layout.rows, dock ?: layout.dockSlots)
        layout.trimEmptyPages()
        app.layouts.save()
        app.layouts.notifyChangedElsewhere()
        refreshValues()
    }

    // Icon pack

    private fun chooseIconPack() {
        val packs = IconPack.installed(this)
        if (packs.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_icon_pack)
                .setMessage(R.string.settings_no_icon_packs)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val labels = arrayOf(getString(R.string.settings_icon_pack_default)) + packs.map { it.label }
        val current = packs.indexOfFirst { it.packageName == app.prefs.iconPack } + 1
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_icon_pack)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                app.prefs.iconPack = if (which == 0) null else packs[which - 1].packageName
                dialog.dismiss()
                refreshValues()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Icon colour

    private fun chooseIconColor() {
        val labels = arrayOf(
            getString(R.string.icon_color_original),
            getString(R.string.icon_color_wallpaper),
            getString(R.string.icon_color_custom),
        )
        val current = when (app.prefs.iconTint) {
            null -> 0
            Prefs.TINT_WALLPAPER -> 1
            else -> 2
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_icon_color)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                dialog.dismiss()
                when (which) {
                    0 -> app.prefs.iconTint = null
                    1 -> app.prefs.iconTint = Prefs.TINT_WALLPAPER
                    2 -> askForColor()
                }
                refreshValues()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askForColor() {
        val builder = AlertDialog.Builder(this)
        val input = PlainEditText(builder.context)
        input.isSingleLine = true
        input.setText(app.prefs.iconTint?.takeIf { it.startsWith("#") } ?: "#")
        input.setSelection(input.text.length)
        val frame = FrameLayout(builder.context)
        frame.setPadding(dp(20), dp(8), dp(20), 0)
        frame.addView(input, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        builder.setTitle(R.string.icon_color_custom)
            .setMessage(R.string.icon_color_custom_text)
            .setView(frame)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val color = Prefs.parseColor(input.text.toString())
                if (color == null) toast(R.string.icon_color_invalid) else app.prefs.iconTint = Prefs.formatColor(color)
                refreshValues()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Hidden apps

    private fun showHiddenApps() {
        val hidden = app.prefs.hiddenApps
        if (hidden.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_hidden)
                .setMessage(R.string.settings_hidden_none)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        // An app that is not installed right now is listed by its package name.
        val entries = hidden
            .map { key -> key to (app.apps.find(key)?.label ?: key.substringBefore('/')) }
            .sortedBy { it.second.lowercase() }
        val stillHidden = BooleanArray(entries.size) { true }
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_hidden)
            .setMultiChoiceItems(entries.map { it.second }.toTypedArray(), stillHidden) { _, which, checked ->
                stillHidden[which] = checked
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                app.prefs.hiddenApps = entries.filterIndexed { index, _ -> stillHidden[index] }.map { it.first }.toSet()
                refreshValues()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Double tap to lock

    private fun showLockSetup() {
        AlertDialog.Builder(this)
            .setTitle(R.string.lock_setup_title)
            .setMessage(R.string.lock_setup_text)
            .setPositiveButton(R.string.open_accessibility) { _, _ -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton(R.string.app_info) { _, _ ->
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // Backup of the arrangement

    private fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, EXPORT_NAME)
        startForResult(intent, REQUEST_EXPORT)
    }

    private fun startImport() {
        // Any type: file managers label JSON files in different ways.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        startForResult(intent, REQUEST_IMPORT)
    }

    private fun startForResult(intent: Intent, requestCode: Int) {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, requestCode)
        } catch (e: Exception) {
            toast(R.string.not_available)
        }
    }

    @Deprecated("Deprecated in the framework, still the only result callback for plain activities")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        when (requestCode) {
            REQUEST_EXPORT -> export(uri)
            REQUEST_IMPORT -> import(uri)
        }
    }

    private fun export(uri: Uri) {
        // The rules and focus times travel along. The API key never leaves the phone this way.
        val json = JSONObject(LayoutJson.encode(app.layouts.layout)).put(EXTRAS, claude.exportExtras()).toString(2)
        val written = try {
            // "wt" empties an existing file first, so no tail of a longer old version stays behind.
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) } != null
        } catch (e: Exception) {
            false
        }
        toast(if (written) R.string.export_done else R.string.export_failed)
    }

    private fun import(uri: Uri) {
        val text = try {
            contentResolver.openInputStream(uri)?.use { readLimited(it) }
        } catch (e: Exception) {
            null
        }
        val imported = try {
            text?.let { LayoutJson.decode(it) }
        } catch (e: Exception) {
            null
        }
        if (text == null || imported == null) {
            toast(R.string.import_failed)
            return
        }
        val extras = try {
            JSONObject(text).optJSONObject(EXTRAS)
        } catch (e: Exception) {
            null
        }
        confirmReplace(imported, extras)
    }

    /** Reads the text of a file, or null when it is far too large to be an arrangement. */
    private fun readLimited(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            buffer.write(chunk, 0, read)
            if (buffer.size() > MAX_IMPORT_BYTES) return null
        }
        return buffer.toString("UTF-8")
    }

    private fun choosePrevious() {
        val copies = app.layouts.store.previous()
        if (copies.isEmpty()) {
            refreshValues()
            return
        }
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val labels = copies.map { format.format(Date(it.savedAt)) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_previous_title)
            .setItems(labels) { _, which ->
                val earlier = try {
                    LayoutJson.decode(copies[which].file.readText(Charsets.UTF_8))
                } catch (e: Exception) {
                    null
                }
                if (earlier == null) toast(R.string.import_failed) else confirmReplace(earlier)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmReplace(replacement: HomeLayout, extras: JSONObject? = null) {
        AlertDialog.Builder(this)
            .setTitle(R.string.import_title)
            .setMessage(R.string.import_message)
            .setPositiveButton(R.string.replace) { _, _ ->
                app.layouts.keepPrevious()
                app.layouts.replaceWith(replacement)
                keepShortcutsPinned()
                extras?.let { claude.importExtras(it) }
                app.layouts.notifyChangedElsewhere()
                // The grid may have changed with the arrangement, so the rows are built again.
                setContentView(buildContent())
                refreshValues()
                toast(R.string.import_done)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Android only keeps a pinned shortcut alive while a home app holds it.
     * After a new arrangement came in, the shortcuts it contains are pinned in
     * addition to the ones already held, so that the earlier arrangement keeps
     * working if the user brings it back.
     */
    private fun keepShortcutsPinned() {
        val shortcuts = ShortcutAccess(this)
        if (!shortcuts.hasAccess()) return
        val byApp = app.layouts.layout.allItemsDeep()
            .filterIsInstance<ShortcutItem>()
            .groupBy { it.packageName to it.userSerial }
        for ((owner, items) in byApp) {
            val user = app.apps.userOf(owner.second) ?: continue
            val ids = (items.map { it.shortcutId } + shortcuts.pinnedIds(owner.first, user)).distinct()
            shortcuts.setPinned(owner.first, ids, user)
        }
    }

    private companion object {
        const val REQUEST_EXPORT = 301
        const val REQUEST_IMPORT = 302
        const val EXPORT_NAME = "phone-launcher-arrangement.json"
        const val MAX_IMPORT_BYTES = 2 * 1024 * 1024
        const val ICON_SIZE_STEP = 4
        const val EXTRAS = "claude"
    }
}
