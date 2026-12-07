package dev.riyadm.applock.features.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import androidx.core.content.getSystemService
import dev.riyadm.applock.core.broadcast.DeviceAdmin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Device admin state of App Lock and the ways it is turned on and off.
 *
 * Device admin only exists for anti-uninstall: while it is active Android refuses to uninstall
 * the app. The anti-uninstall flag in the settings and the admin grant can drift apart (admin
 * granted from the system settings, a restored backup, an older version that turned the flag off
 * without removing the admin), so callers check both and offer to remove a leftover admin.
 */
object DeviceAdminController {
    private const val TAG = "DeviceAdminController"
    private const val PREFS_NAME = "dev.riyadm.applock.admin_prefs"
    private const val KEY_ENABLE_REQUESTED_AT = "enable_requested_at"

    /** How long a request made in App Lock counts when the system reports the admin enabled. */
    private const val ENABLE_REQUEST_WINDOW_MS = 10 * 60_000L

    /** How long the accessibility guard stays out of the way after an authenticated disable. */
    private const val DISABLE_GRACE_MS = 60_000L

    private const val REMOVE_TIMEOUT_MS = 5_000L
    private const val REMOVE_POLL_MS = 100L

    @Volatile
    private var disableGraceUntil = 0L

    fun component(context: Context): ComponentName = ComponentName(context, DeviceAdmin::class.java)

    fun isActive(context: Context): Boolean = runCatching {
        context.getSystemService<DevicePolicyManager>()?.isAdminActive(component(context)) == true
    }.getOrDefault(false)

    /** Called right before App Lock opens the system "activate device admin" screen. */
    fun markEnableRequested(context: Context) {
        prefs(context).edit { putLong(KEY_ENABLE_REQUESTED_AT, System.currentTimeMillis()) }
    }

    /**
     * True when the admin that was just enabled was asked for by App Lock's anti-uninstall
     * switch, rather than granted on its own from the system settings. Clears the request.
     */
    fun consumeEnableRequest(context: Context): Boolean {
        val prefs = prefs(context)
        val requestedAt = prefs.getLong(KEY_ENABLE_REQUESTED_AT, 0L)
        prefs.edit { remove(KEY_ENABLE_REQUESTED_AT) }
        val age = System.currentTimeMillis() - requestedAt
        return requestedAt > 0L && age in 0..ENABLE_REQUEST_WINDOW_MS
    }

    /** Lets the device admin be deactivated for a short while, after the user authenticated. */
    fun startDisableGrace() {
        disableGraceUntil = SystemClock.elapsedRealtime() + DISABLE_GRACE_MS
    }

    fun endDisableGrace() {
        disableGraceUntil = 0L
    }

    fun isDisableGraceActive(): Boolean = SystemClock.elapsedRealtime() < disableGraceUntil

    /**
     * Removes App Lock's device admin and waits until the system reports it gone. An app may
     * always remove its own admin; the system finishes the removal asynchronously after
     * [DeviceAdmin.onDisabled] ran. Returns true when no admin is left.
     */
    suspend fun remove(context: Context): Boolean = withContext(Dispatchers.IO) {
        val dpm = context.getSystemService<DevicePolicyManager>() ?: return@withContext false
        val component = component(context)
        if (!isActive(context)) return@withContext true
        try {
            val pkg = context.packageName
            // Only owners can block uninstalling; undo it before the admin goes away.
            if (dpm.isDeviceOwnerApp(pkg) || dpm.isProfileOwnerApp(pkg)) {
                dpm.setUninstallBlocked(component, pkg, false)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not unblock uninstall", e)
        }
        try {
            dpm.removeActiveAdmin(component)
        } catch (e: Exception) {
            Log.e(TAG, "removeActiveAdmin failed", e)
            return@withContext false
        }
        val deadline = SystemClock.elapsedRealtime() + REMOVE_TIMEOUT_MS
        while (isActive(context) && SystemClock.elapsedRealtime() < deadline) {
            delay(REMOVE_POLL_MS)
        }
        !isActive(context)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
