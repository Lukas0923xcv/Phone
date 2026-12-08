package io.github.lukas0923xcv.phonelauncher

import io.github.lukas0923xcv.phonelauncher.notify.LocalFilter
import android.app.Application
import android.content.Context
import io.github.lukas0923xcv.phonelauncher.ai.ApiKeyStore
import io.github.lukas0923xcv.phonelauncher.ai.AssistantSession
import io.github.lukas0923xcv.phonelauncher.ai.ClaudeData
import io.github.lukas0923xcv.phonelauncher.apps.AppRepository
import io.github.lukas0923xcv.phonelauncher.apps.IconCache
import io.github.lukas0923xcv.phonelauncher.model.LayoutRepository
import io.github.lukas0923xcv.phonelauncher.safety.CrashGuard
import io.github.lukas0923xcv.phonelauncher.settings.Prefs

class LauncherApp : Application() {

    val prefs: Prefs by lazy { Prefs(this) }
    val apps: AppRepository by lazy { AppRepository(this) }
    val icons: IconCache by lazy { IconCache(this) }
    val layouts: LayoutRepository by lazy { LayoutRepository(this) }
    val claude: ClaudeData by lazy { ClaudeData(this) }
    val apiKey: ApiKeyStore by lazy { ApiKeyStore(this) }
    val localFilter: LocalFilter by lazy { LocalFilter(java.io.File(filesDir, "claude/filter.json")) }

    /** The chat with Claude. It outlives the home screen, which Android rebuilds now and then. */
    val assistantSession: AssistantSession by lazy { AssistantSession(this) }

    override fun onCreate() {
        super.onCreate()
        // First, so that a crash anywhere later in startup is already counted.
        CrashGuard.install(this)
    }
}

val Context.launcherApp: LauncherApp
    get() = applicationContext as LauncherApp
