package dev.riyadm.applock.core.broadcast

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.edit
import dev.riyadm.applock.R
import dev.riyadm.applock.features.admin.DeviceAdminController
import dev.riyadm.applock.services.keepalive.ProcessHosts

class DeviceAdmin : DeviceAdminReceiver() {
    companion object {
        private const val TAG = "DeviceAdmin"
        private const val SETTINGS_PREFS_NAME = "app_lock_settings"
        private const val KEY_ANTI_UNINSTALL = "anti_uninstall"
    }

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        ProcessHosts.notifyChanged()
        // Only the anti-uninstall switch turns protection on. An admin granted on its own from
        // the system settings stays a plain admin the user can remove from App Lock or Settings.
        if (DeviceAdminController.consumeEnableRequest(context)) {
            settingsPrefs(context).edit(commit = true) { putBoolean(KEY_ANTI_UNINSTALL, true) }
        }

        // setUninstallBlocked() is only allowed for device/profile owners; a regular device admin
        // gets a SecurityException, which used to crash the process here.
        try {
            val dpm = getManager(context)
            val pkg = context.packageName
            if (dpm.isDeviceOwnerApp(pkg) || dpm.isProfileOwnerApp(pkg)) {
                dpm.setUninstallBlocked(getWho(context), pkg, true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not block uninstall", e)
        }
    }

    /**
     * Shown by the system before the admin is deactivated. Only warns while anti-uninstall is on
     * (normally the accessibility guard keeps the user off this screen then); once it is off, or
     * right after the user authenticated in App Lock, deactivating goes through without a word.
     */
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence? {
        val antiUninstall = settingsPrefs(context).getBoolean(KEY_ANTI_UNINSTALL, false)
        if (!antiUninstall || DeviceAdminController.isDisableGraceActive()) return null
        return context.getString(R.string.device_admin_disable_requested_warning)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        settingsPrefs(context).edit(commit = true) { putBoolean(KEY_ANTI_UNINSTALL, false) }
        DeviceAdminController.endDisableGrace()
        ProcessHosts.notifyChanged()
    }

    private fun settingsPrefs(context: Context) =
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
}
