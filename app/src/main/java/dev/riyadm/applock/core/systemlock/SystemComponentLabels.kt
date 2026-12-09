package dev.riyadm.applock.core.systemlock

import android.content.Context
import dev.riyadm.applock.R

/**
 * Display name of a pseudo package such as [SystemComponents.QUICK_SETTINGS_KEY],
 * [SystemComponents.UNINSTALL_KEY] or
 * [HostedApps.GEMINI_IN_GOOGLE_APP_KEY], or null for a real one.
 */
fun Context.systemComponentLabel(packageName: String): String? = when {
    packageName == SystemComponents.UNINSTALL_KEY -> getString(R.string.uninstall_guard_label)
    SystemComponents.isPseudoPackage(packageName) -> getString(R.string.system_lock_quick_settings_label)
    HostedApps.isHostedKey(packageName) -> getString(R.string.hosted_gemini_label)
    else -> null
}
