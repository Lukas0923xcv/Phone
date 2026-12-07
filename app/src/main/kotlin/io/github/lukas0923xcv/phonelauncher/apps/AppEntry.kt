package io.github.lukas0923xcv.phonelauncher.apps

import android.content.ComponentName
import android.os.UserHandle

/** One launchable activity as Android reports it, for one user profile. */
class AppEntry(
    val component: ComponentName,
    val user: UserHandle,
    val userSerial: Long,
    val label: String,
) {
    val normalizedLabel: String = SearchUtil.normalize(label)
    val key: String = keyOf(component.packageName, component.className, userSerial)

    companion object {
        fun keyOf(packageName: String, className: String, userSerial: Long): String =
            "$packageName/$className#$userSerial"
    }
}
