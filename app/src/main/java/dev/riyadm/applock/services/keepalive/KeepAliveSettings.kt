package dev.riyadm.applock.services.keepalive

import android.content.Context
import androidx.core.content.edit

/** Settings about how the lock services stay alive, kept in their own file. */
internal object KeepAliveSettings {
    private const val PREFS_NAME = "keep_alive"
    private const val KEY_USE_LISTENER = "use_notification_listener"

    /**
     * Keep the notification listener bound only so the app needs no foreground service. Off by
     * default: it needs notification access.
     */
    fun isListenerHostEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_USE_LISTENER, false)

    fun setListenerHostEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit { putBoolean(KEY_USE_LISTENER, enabled) }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
