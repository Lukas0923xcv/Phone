package io.github.lukas0923xcv.phonelauncher.safety

import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import io.github.lukas0923xcv.phonelauncher.R
import io.github.lukas0923xcv.phonelauncher.settings.SettingsActivity
import io.github.lukas0923xcv.phonelauncher.ui.SystemBars
import io.github.lukas0923xcv.phonelauncher.ui.dp
import io.github.lukas0923xcv.phonelauncher.ui.isNightMode
import io.github.lukas0923xcv.phonelauncher.ui.roundedBackground
import java.text.DateFormat
import java.util.Date

/**
 * The screen behind the app icon: one switch that turns the launcher on or
 * off, and the list of other ways back to the previous home screen.
 */
class SwitchActivity : Activity() {

    private lateinit var state: SafetyState
    private lateinit var statusView: TextView
    private lateinit var switchView: Switch
    private lateinit var noticeCard: LinearLayout
    private lateinit var noticeText: TextView
    private lateinit var detailsButton: Button

    private val handler = Handler(Looper.getMainLooper())
    private var refreshing = false

    /** True from the tap on the switch until Android has made this the home app or the attempt was given up. */
    private var switchingOn = false
    private var awaitingHomeSettings = false
    private var roleRequestedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        state = SafetyState(this)
        awaitingHomeSettings = savedInstanceState?.getBoolean(STATE_AWAITING_SETTINGS) ?: false
        switchingOn = savedInstanceState?.getBoolean(STATE_SWITCHING_ON) ?: false
        SystemBars.goEdgeToEdge(window, lightBars = !isNightMode())
        setContentView(buildContent())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_AWAITING_SETTINGS, awaitingHomeSettings)
        outState.putBoolean(STATE_SWITCHING_ON, switchingOn)
    }

    override fun onResume() {
        super.onResume()
        // A tap on the Quick Settings tile. It is acted on here and not in onCreate: Android
        // runs this method once more before a screen opened from onCreate covers this one, and
        // the check below would then find the launcher not chosen and give the attempt up.
        val asked = state.takeSwitchOnRequest(System.currentTimeMillis())
        if (awaitingHomeSettings) {
            awaitingHomeSettings = false
            // Back from Android's settings. Without this launcher chosen there, the off state is restored.
            when {
                HomeSwitch.isDefaultHome(this) -> {
                    onSwitchedOn()
                    return
                }
                // The home screen has been in front since, so the launcher was chosen back then
                // and this screen was only left behind. What happened later is no cancelled attempt.
                // A new tap on the tile starts over below.
                state.homeSeenSinceSwitchOn || asked -> switchingOn = false
                else -> {
                    abandonSwitchOn()
                    return
                }
            }
        }
        if (asked && !HomeSwitch.isOn(this)) turnOn()
        if (!isFinishing) refresh()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // Switching

    private fun turnOn() {
        switchingOn = true
        HomeSwitch.setAliasEnabled(this, true)
        // From here on the home screen may appear by any route (Android's question, its settings,
        // the home button), so the safety net is armed now and not when this screen comes back.
        state.resetForSwitchOn(System.currentTimeMillis())
        if (HomeSwitch.isDefaultHome(this)) {
            onSwitchedOn()
            return
        }
        val request = HomeSwitch.roleRequestIntent(this)
        if (request != null) {
            try {
                roleRequestedAt = SystemClock.elapsedRealtime()
                @Suppress("DEPRECATION")
                startActivityForResult(request, REQUEST_ROLE)
                return
            } catch (e: ActivityNotFoundException) {
                // Fall through to the settings screen.
            }
        }
        openHomeSettings()
    }

    @Deprecated("Deprecated in the framework, still the only result callback for plain activities")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_ROLE) return
        if (HomeSwitch.isDefaultHome(this)) {
            onSwitchedOn()
            return
        }
        if (resultCode == RESULT_OK) {
            // Android said yes, but the home button does not lead here. Either the answer is an
            // old one (Android 16 shows the new home screen itself, and this screen only hears
            // about it when the user comes back to it, by which time the launcher may be off
            // again), or Android skipped its question because it still lists this launcher from
            // before. One more look after a moment, then the state as it is stands.
            handler.postDelayed({
                if (HomeSwitch.isDefaultHome(this)) {
                    onSwitchedOn()
                } else {
                    switchingOn = false
                    refresh()
                }
            }, ROLE_SETTLE_MS)
            return
        }
        // Android answers at once, without showing its question, after the
        // question was declined before. The settings screen still works then.
        val answeredAtOnce = SystemClock.elapsedRealtime() - roleRequestedAt < INSTANT_ANSWER_MS
        if (answeredAtOnce) {
            AlertDialog.Builder(this)
                .setMessage(R.string.switch_role_not_asked)
                .setPositiveButton(R.string.open_settings) { _, _ -> openHomeSettings() }
                .setNegativeButton(android.R.string.cancel) { _, _ -> abandonSwitchOn() }
                .setOnCancelListener { abandonSwitchOn() }
                .show()
        } else {
            abandonSwitchOn()
        }
    }

    private fun abandonSwitchOn() {
        switchingOn = false
        HomeSwitch.setAliasEnabled(this, false)
        state.pendingConfirmation = false
        refresh()
    }

    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            awaitingHomeSettings = true
            Toast.makeText(this, R.string.switch_choose_in_settings, Toast.LENGTH_LONG).show()
        } catch (e: ActivityNotFoundException) {
            // No such settings screen on this phone. Pressing home makes Android ask instead.
            switchingOn = false
            HomeSwitch.showHome(this)
        }
    }

    /**
     * Android has made this the home app. The home screen comes next, unless it
     * has been in front already: then Android brought it up by itself and the
     * user has come back to this screen on purpose, so they stay here.
     */
    private fun onSwitchedOn() {
        switchingOn = false
        HomeSwitch.refreshTile(this)
        if (state.homeSeenSinceSwitchOn) {
            refresh()
        } else {
            HomeSwitch.showHome(this)
            finish()
        }
    }

    private fun turnOff() {
        if (!HomeSwitch.turnOff(this)) {
            Toast.makeText(this, R.string.switch_no_other_home, Toast.LENGTH_LONG).show()
        }
        refresh()
        // Android names the new home app a moment after the entry is disabled.
        handler.postDelayed({ refresh() }, 800)
    }

    // Screen

    private fun refresh() {
        var enabled = HomeSwitch.isAliasEnabled(this)
        val home = HomeSwitch.homeState(this)
        // Another home app was chosen while this launcher was on, in Android's settings or in
        // its question. Off then means fully off, so that Android stops offering this one.
        if (enabled && !switchingOn && home == HomeSwitch.HomeState.OTHER_APP) {
            HomeSwitch.setAliasEnabled(this, false)
            state.pendingConfirmation = false
            HomeSwitch.refreshTile(this)
            enabled = false
        }
        refreshing = true
        switchView.isChecked = enabled
        refreshing = false

        val asks = enabled && home == HomeSwitch.HomeState.ASKS
        statusView.text = when {
            enabled && home == HomeSwitch.HomeState.THIS_LAUNCHER -> getString(R.string.switch_status_on)
            // Switched on, but Android wants an answer first: after a crash of the launcher,
            // or after another home app was installed.
            asks && !switchingOn -> getString(R.string.switch_status_asks)
            else -> {
                val label = HomeSwitch.currentHomeLabel(this)
                if (label != null) getString(R.string.switch_status_off, label) else getString(R.string.switch_status_off_unknown)
            }
        }

        val reason = state.autoOffReason
        val notice = when {
            !enabled && reason != null -> {
                val time = formatTime(state.autoOffAt)
                when (reason) {
                    SafetyState.REASON_CRASHES ->
                        getString(R.string.auto_off_crashes, time, CrashGuardLogic.MAX_CRASHES)
                    SafetyState.REASON_STARTUP ->
                        getString(R.string.auto_off_startup, time, CrashGuardLogic.MAX_STARTS_WITHOUT_FRAME)
                    else ->
                        getString(R.string.auto_off_not_confirmed, time, KeepOrRevert.SECONDS)
                }
            }
            asks && !switchingOn && state.lastCrashAt > state.switchedOnAt ->
                getString(R.string.crash_then_asks, formatTime(state.lastCrashAt))
            else -> null
        }
        if (notice == null) {
            noticeCard.visibility = View.GONE
        } else {
            noticeText.text = notice
            detailsButton.visibility = if (state.lastCrashTrace != null) View.VISIBLE else View.GONE
            noticeCard.visibility = View.VISIBLE
        }
    }

    private fun formatTime(millis: Long): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

    private fun buildContent(): View {
        val pad = dp(24)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        column.addView(TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Large)
            setText(R.string.app_name)
            textSize = 28f
        })

        statusView = TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
            setPadding(0, dp(8), 0, dp(16))
        }
        column.addView(statusView)

        switchView = Switch(this).apply {
            setText(R.string.switch_title)
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
            minHeight = dp(64)
            setPadding(dp(16), 0, dp(16), 0)
            background = roundedBackground(getColor(R.color.surface_variant), dp(20).toFloat())
            setOnCheckedChangeListener { _, checked ->
                if (!refreshing) {
                    if (checked) turnOn() else turnOff()
                }
            }
        }
        column.addView(switchView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        column.addView(TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
            setText(R.string.switch_explanation)
            setPadding(0, dp(12), 0, dp(8))
        })

        noticeText = TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
        }
        detailsButton = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            setText(R.string.crash_details)
            setOnClickListener { showCrashDetails() }
        }
        noticeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(4))
            background = roundedBackground(getColor(R.color.surface_variant), dp(20).toFloat())
            addView(noticeText)
            addView(detailsButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.END })
            visibility = View.GONE
        }
        column.addView(noticeCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

        column.addView(TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium)
            setText(R.string.more_ways_title)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(24), 0, dp(4))
        })
        column.addView(TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
            setText(R.string.more_ways_text)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12))
        })

        column.addView(actionButton(R.string.add_tile) { addTile() })
        column.addView(actionButton(R.string.open_home_settings) {
            try {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show()
            }
        })
        column.addView(actionButton(R.string.open_launcher_settings) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })

        column.addView(TextView(this).apply {
            setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Small)
            text = getString(R.string.version_line, versionName())
            setPadding(0, dp(24), 0, 0)
        })

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(column, MATCH_PARENT, WRAP_CONTENT)
        }
        SystemBars.padForSystemBars(scroll)
        return scroll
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

    private fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            val statusBar = getSystemService(StatusBarManager::class.java)
            if (statusBar != null) {
                statusBar.requestAddTileService(
                    ComponentName(this, SwitchTileService::class.java),
                    getString(R.string.app_name),
                    Icon.createWithResource(this, R.drawable.ic_tile),
                    mainExecutor,
                ) { result ->
                    val message = when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> R.string.tile_added
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.tile_already_added
                        else -> R.string.tile_not_added
                    }
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
                return
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_tile)
            .setMessage(R.string.tile_manual_text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showCrashDetails() {
        val trace = state.lastCrashTrace ?: return
        val text = TextView(this).apply {
            this.text = trace
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(dp(24), dp(16), dp(24), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.crash_details_title)
            .setView(ScrollView(this).apply { addView(text) })
            .setPositiveButton(R.string.copy) { _, _ ->
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.crash_details_title), trace))
                Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    companion object {
        private const val STATE_AWAITING_SETTINGS = "awaiting_settings"
        private const val STATE_SWITCHING_ON = "switching_on"
        private const val REQUEST_ROLE = 1
        private const val INSTANT_ANSWER_MS = 700L
        private const val ROLE_SETTLE_MS = 700L
    }
}
