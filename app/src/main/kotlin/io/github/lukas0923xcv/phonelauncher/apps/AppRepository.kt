package io.github.lukas0923xcv.phonelauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import java.text.Collator
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The list of installed apps for all profiles of the user (personal, work),
 * kept current through Android's LauncherApps callbacks.
 */
class AppRepository(context: Context) {

    interface Listener {
        fun onAppsChanged()
        fun onPackageRemoved(packageName: String, userSerial: Long) {}
        fun onPackageChanged(packageName: String) {}

        /** A new app was installed. It is in [apps] by the next [onAppsChanged]. */
        fun onPackageAdded(packageName: String, userSerial: Long) {}
    }

    private val context = context.applicationContext
    private val launcherApps = this.context.getSystemService(LauncherApps::class.java)
    private val userManager = this.context.getSystemService(UserManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val listeners = CopyOnWriteArrayList<Listener>()

    /** All apps, sorted by name. Replaced as a whole on the main thread. */
    var apps: List<AppEntry> = emptyList()
        private set
    private var byKey: Map<String, AppEntry> = emptyMap()

    /** False until the first load has finished. Until then a missing app only means "not known yet". */
    var loaded = false
        private set

    private var started = false
    private val reloadQueued = AtomicBoolean(false)

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            val serial = serialOf(user)
            for (listener in listeners) listener.onPackageRemoved(packageName, serial)
            reload()
        }

        override fun onPackageAdded(packageName: String, user: UserHandle) {
            val serial = serialOf(user)
            for (listener in listeners) listener.onPackageAdded(packageName, serial)
            reload()
        }

        override fun onPackageChanged(packageName: String, user: UserHandle) {
            // An update may bring a new icon.
            for (listener in listeners) listener.onPackageChanged(packageName)
            reload()
        }

        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesSuspended(packageNames: Array<out String>, user: UserHandle) = reload()
        override fun onPackagesUnsuspended(packageNames: Array<out String>, user: UserHandle) = reload()
    }

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    /** Starts listening for package changes and loads the list once. Safe to call repeatedly. */
    fun start() {
        if (started) return
        started = true
        try {
            launcherApps?.registerCallback(callback, main)
        } catch (e: Exception) {
            Log.w(TAG, "cannot listen for package changes", e)
        }
        reload()
    }

    fun reload() {
        // One queued run is enough: it starts after this request and sees the change.
        if (!reloadQueued.compareAndSet(false, true)) return
        loader.execute {
            reloadQueued.set(false)
            val fresh = query()
            main.post {
                apps = fresh
                byKey = fresh.associateBy { it.key }
                loaded = true
                for (listener in listeners) listener.onAppsChanged()
            }
        }
    }

    private fun query(): List<AppEntry> {
        val service = launcherApps ?: return emptyList()
        val result = ArrayList<AppEntry>()
        val profiles = try {
            service.profiles
        } catch (e: Exception) {
            listOf(Process.myUserHandle())
        }
        for (user in profiles) {
            val serial = serialOf(user)
            val activities = try {
                service.getActivityList(null, user)
            } catch (e: Exception) {
                Log.w(TAG, "cannot list apps of profile $serial", e)
                emptyList()
            }
            for (info in activities) {
                val label = try {
                    info.label?.toString()
                } catch (e: Exception) {
                    null
                }
                result.add(AppEntry(info.componentName, user, serial, label ?: info.componentName.packageName))
            }
        }
        val collator = Collator.getInstance()
        collator.strength = Collator.SECONDARY
        result.sortWith { a, b ->
            val byLabel = collator.compare(a.label, b.label)
            if (byLabel != 0) byLabel else a.key.compareTo(b.key)
        }
        return result
    }

    fun find(packageName: String, className: String, userSerial: Long): AppEntry? =
        byKey[AppEntry.keyOf(packageName, className, userSerial)]

    fun find(key: String): AppEntry? = byKey[key]

    fun serialOf(user: UserHandle): Long = try {
        userManager?.getSerialNumberForUser(user) ?: 0L
    } catch (e: Exception) {
        0L
    }

    fun userOf(serial: Long): UserHandle? = try {
        userManager?.getUserForSerialNumber(serial)
    } catch (e: Exception) {
        null
    }

    fun isMainUser(serial: Long): Boolean = serial == serialOf(Process.myUserHandle())

    /** True when the package exists on the phone, even if it shows no icon right now. */
    fun isPackageInstalled(packageName: String): Boolean = try {
        context.packageManager.getApplicationInfo(packageName, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Starts the app. Returns false when Android refuses, for example for an app that was just removed. */
    fun launch(entry: AppEntry, sourceBounds: Rect?, options: Bundle?): Boolean = try {
        launcherApps!!.startMainActivity(entry.component, entry.user, sourceBounds, options)
        true
    } catch (e: Exception) {
        Log.w(TAG, "cannot start ${entry.key}", e)
        false
    }

    fun showAppInfo(component: ComponentName, user: UserHandle, sourceBounds: Rect?): Boolean = try {
        launcherApps!!.startAppDetailsActivity(component, user, sourceBounds, null)
        true
    } catch (e: Exception) {
        false
    }

    private companion object {
        const val TAG = "PhoneLauncher"
    }
}
