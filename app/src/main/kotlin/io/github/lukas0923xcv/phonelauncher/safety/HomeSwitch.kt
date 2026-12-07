package io.github.lukas0923xcv.phonelauncher.safety

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.service.quicksettings.TileService

/**
 * The on/off switch of the launcher.
 *
 * The home screen is reachable for Android only through the manifest entry
 * "HomeAlias", which ships disabled. Switching on enables that entry and asks
 * Android to make it the home app. Switching off disables it again, and
 * Android goes back to the home app that is left, which is the one the phone
 * came with. Nothing else on the phone is touched in either direction.
 */
object HomeSwitch {

    private const val ALIAS_CLASS = "io.github.lukas0923xcv.phonelauncher.HomeAlias"

    private fun alias(context: Context) = ComponentName(context.packageName, ALIAS_CLASS)

    fun homeIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_HOME)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun isAliasEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(alias(context)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setAliasEnabled(context: Context, enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        // DONT_KILL_APP: without it Android kills this process, and with it the screen the user is looking at.
        context.packageManager.setComponentEnabledSetting(alias(context), state, PackageManager.DONT_KILL_APP)
    }

    /** What Android does when the home button is pressed. */
    enum class HomeState {
        /** It opens this launcher. */
        THIS_LAUNCHER,

        /** It asks which home app to use. */
        ASKS,

        /** It opens another home app. */
        OTHER_APP,
    }

    /**
     * Where the home button leads right now.
     *
     * The home role of Android 10 and newer is left out of this on purpose.
     * After a launcher has crashed, Android forgets that it was the chosen
     * home app and asks again, while the role still names it.
     */
    fun homeState(context: Context): HomeState {
        val pm = context.packageManager
        val resolved = pm.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
            ?: return HomeState.ASKS
        if (resolved.packageName == context.packageName) return HomeState.THIS_LAUNCHER
        // Android's question is a screen of the system and no home app itself. The same goes
        // for the placeholder that the settings app shows until the phone is unlocked.
        val isHomeApp = otherHomeApps(context).any { it.activityInfo?.packageName == resolved.packageName }
        return if (isHomeApp) HomeState.OTHER_APP else HomeState.ASKS
    }

    fun isDefaultHome(context: Context): Boolean = homeState(context) == HomeState.THIS_LAUNCHER

    /**
     * On means that Android offers this launcher as a home app and has not
     * been told to use another one. It stays on while Android asks.
     */
    fun isOn(context: Context): Boolean =
        isAliasEnabled(context) && homeState(context) != HomeState.OTHER_APP

    /** The intent for Android's "set as default home app" question, where the system has one (Android 10 and newer). */
    fun roleRequestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < 29) return null
        val roles = context.getSystemService(RoleManager::class.java) ?: return null
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME)) return null
        return roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
    }

    /** Home apps other than this one. The settings app's placeholder home screen does not count. */
    fun otherHomeApps(context: Context): List<ResolveInfo> =
        context.packageManager.queryIntentActivities(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)
            .filter { info ->
                val pkg = info.activityInfo?.packageName
                pkg != null && pkg != context.packageName && pkg != "com.android.settings" && info.priority >= 0
            }

    fun hasOtherHomeApp(context: Context): Boolean = otherHomeApps(context).isNotEmpty()

    /** The name of the home app Android uses right now, or null while it would ask the user to choose. */
    fun currentHomeLabel(context: Context): String? {
        val pm = context.packageManager
        val resolved = pm.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY) ?: return null
        val info = resolved.activityInfo ?: return null
        if (info.packageName == "android") return null
        return info.applicationInfo.loadLabel(pm).toString()
    }

    /**
     * Switches the launcher off. Refuses when no other home app exists, because
     * the phone would be left without a home screen.
     */
    fun turnOff(context: Context): Boolean {
        if (!hasOtherHomeApp(context)) return false
        setAliasEnabled(context, false)
        SafetyState(context).pendingConfirmation = false
        refreshTile(context)
        return true
    }

    /** Shows whatever home app Android resolves now. */
    fun showHome(context: Context) {
        try {
            context.startActivity(homeIntent())
        } catch (e: Exception) {
            // No home app can be started right now. The caller's screen simply stays.
        }
    }

    fun refreshTile(context: Context) {
        try {
            TileService.requestListeningState(context, ComponentName(context, SwitchTileService::class.java))
        } catch (e: Exception) {
            // The tile is not added to Quick Settings, or the system refuses the request. Nothing depends on it.
        }
    }
}
