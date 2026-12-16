package dev.riyadm.applock.features.settings.ui

import android.os.Build
import android.os.PowerManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.isAccessibilityServiceEnabled
import dev.riyadm.applock.core.utils.openAppInfoSettings
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.features.notifications.LockedAppNotificationListener
import dev.riyadm.applock.services.keepalive.KeepAliveSettings
import dev.riyadm.applock.ui.components.ExpressivePermissionDialog

/**
 * Lets the Usage stats method run without being listed under "Active apps" in quick settings,
 * whose Stop button ends the app. The other methods manage that by themselves (see ServiceKeeper).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ActiveAppsSection(backend: BackendImplementation) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    if (backend != BackendImplementation.USAGE_STATS) return

    val context = LocalContext.current
    var enabled by remember { mutableStateOf(KeepAliveSettings.isListenerHostEnabled(context)) }
    var hasAccess by remember { mutableStateOf(LockedAppNotificationListener.hasAccess(context)) }
    var accessibilityOn by remember { mutableStateOf(context.isAccessibilityServiceEnabled()) }
    var batteryExempt by remember { mutableStateOf(true) }
    var showExplanation by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        hasAccess = LockedAppNotificationListener.hasAccess(context)
        accessibilityOn = context.isAccessibilityServiceEnabled()
        batteryExempt = context.getSystemService<PowerManager>()
            ?.isIgnoringBatteryOptimizations(context.packageName) != false
        onPauseOrDispose { }
    }

    // Stored before access is there: Android connects the listener as soon as it is granted, even
    // if the user doesn't come back to this screen.
    fun turnOn() {
        KeepAliveSettings.setListenerHostEnabled(context, true)
        enabled = true
        LockedAppNotificationListener.requestRebindIfPossible(context)
    }

    val isOn = enabled && hasAccess
    val footer = stringResource(R.string.active_apps_footer)
    SettingsGroup(
        title = stringResource(R.string.active_apps_title),
        footer = if (batteryExempt) footer else stringResource(R.string.active_apps_battery_hint) + " " + footer
    ) {
        item { shapes ->
            SwitchSettingItem(
                shapes = shapes,
                icon = Icons.Rounded.VisibilityOff,
                title = stringResource(R.string.active_apps_switch_title),
                summary = stringResource(
                    when {
                        isOn -> R.string.active_apps_switch_desc_on
                        accessibilityOn -> R.string.active_apps_switch_desc_accessibility
                        else -> R.string.active_apps_switch_desc
                    }
                ),
                checked = isOn,
                onCheckedChange = { wanted ->
                    when {
                        !wanted -> {
                            KeepAliveSettings.setListenerHostEnabled(context, false)
                            enabled = false
                            LockedAppNotificationListener.unbindIfUnused(context)
                        }

                        hasAccess -> turnOn()
                        else -> showExplanation = true
                    }
                },
                accent = SettingsAccent.Secondary
            )
        }
    }

    if (showExplanation) {
        ExpressivePermissionDialog(
            icon = Icons.Rounded.VisibilityOff,
            iconShape = MaterialShapes.Cookie9Sided,
            title = stringResource(R.string.active_apps_dialog_title),
            text = stringResource(R.string.active_apps_dialog_text),
            supportingText = stringResource(R.string.active_apps_dialog_privacy) + "\n\n" +
                    stringResource(R.string.hide_notifications_dialog_restricted, stringResource(R.string.app_name)),
            confirmText = stringResource(R.string.hide_notifications_dialog_continue),
            onConfirm = {
                showExplanation = false
                turnOn()
                if (!openNotificationAccessSettings(context)) openAppInfoSettings(context)
            },
            onDismiss = { showExplanation = false },
            dismissText = stringResource(R.string.hide_notifications_dialog_not_now)
        )
    }
}
