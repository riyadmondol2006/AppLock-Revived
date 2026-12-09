package dev.riyadm.applock.services.watchdog

import android.content.Context
import androidx.core.content.edit

/** Settings of the protection watchdog, kept in their own file. */
internal object WatchdogSettings {
    private const val PREFS_NAME = "protection_watchdog"
    private const val KEY_AUTO_FALLBACK = "auto_fallback"

    /** Let another allowed backend lock apps while the selected one can't. On by default. */
    fun isAutoFallbackEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_FALLBACK, true)

    fun setAutoFallbackEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_AUTO_FALLBACK, enabled) }
        ProtectionWatchdog.requestCheck()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
