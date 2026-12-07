package dev.riyadm.applock.features.admin

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.features.lockscreen.ui.LockScreen
import dev.riyadm.applock.features.lockscreen.ui.LockScreenSpec
import dev.riyadm.applock.ui.theme.AppLockTheme
import kotlinx.coroutines.launch

/**
 * Turns anti-uninstall off: asks for the App Lock credential, clears the anti-uninstall setting
 * and removes App Lock's device admin, so nothing stands in the way of uninstalling anymore.
 * Shares the lock screen UI, including brute-force lockout. Biometrics are not accepted here.
 */
class AdminDisableActivity : ComponentActivity() {

    private var working = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancel()
        })

        setContent {
            AppLockTheme {
                LockScreen(
                    spec = LockScreenSpec(
                        packageName = packageName,
                        title = stringResource(R.string.lock_admin_title),
                        subtitle = stringResource(R.string.device_admin_disable_subtitle),
                        fallbackIcon = Icons.Rounded.Shield,
                        onClose = ::cancel,
                        closeIcon = Icons.Rounded.Close,
                        closeContentDescription = stringResource(R.string.lock_admin_cancel_cd),
                        onSuccess = ::onVerified
                    )
                )
            }
        }
    }

    private fun onVerified() {
        if (working) return
        working = true
        // Turn the flag off first: the accessibility guard and DeviceAdmin.onDisableRequested
        // both key off it, so the admin can go away (here or in the system settings) unhindered.
        appLockRepository().setAntiUninstallEnabled(false)
        DeviceAdminController.startDisableGrace()
        lifecycleScope.launch {
            val removed = DeviceAdminController.remove(applicationContext)
            Toast.makeText(
                applicationContext,
                if (removed) R.string.device_admin_disabled_toast
                else R.string.device_admin_remove_failed_toast,
                Toast.LENGTH_LONG
            ).show()
            setResult(RESULT_OK)
            finish()
        }
    }

    private fun cancel() {
        if (working) return
        setResult(RESULT_CANCELED)
        finish()
    }
}
