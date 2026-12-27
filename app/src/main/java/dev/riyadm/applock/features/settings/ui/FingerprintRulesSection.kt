package dev.riyadm.applock.features.settings.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiLock
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.riyadm.applock.R
import dev.riyadm.applock.core.trusted.TrustedNetworkSettings
import dev.riyadm.applock.core.utils.openAppInfoSettings
import dev.riyadm.applock.features.face.FaceUnlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** When the fingerprint is enough: after the owner's face, and only on trusted Wi-Fi. */
@Composable
fun FingerprintRulesSection(
    biometricsOn: Boolean,
    snackbarHostState: SnackbarHostState,
    onSetUpFace: () -> Unit,
    onOpenTrustedNetworks: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val face = remember(context) { FaceUnlock(context) }
    val networks = remember(context) { TrustedNetworkSettings(context) }
    val supported = remember(context) { FaceUnlock.isSupported(context) }
    var faceOn by remember { mutableStateOf(face.isEnabled) }
    var enrolled by remember { mutableStateOf(face.isEnrolled) }
    var hasCamera by remember { mutableStateOf(face.hasCameraPermission) }
    var onlyTrusted by remember { mutableStateOf(networks.isBiometricLimited()) }
    val deletedText = stringResource(R.string.face_deleted)

    LifecycleResumeEffect(Unit) {
        faceOn = face.isEnabled
        enrolled = face.isEnrolled
        hasCamera = face.hasCameraPermission
        onlyTrusted = networks.isBiometricLimited()
        onPauseOrDispose { }
    }

    val cameraMissing = faceOn && enrolled && !hasCamera
    SettingsGroup(title = stringResource(R.string.fingerprint_rules_title)) {
        item { shapes ->
            SwitchSettingItem(
                shapes = shapes,
                icon = Icons.Rounded.Face,
                title = stringResource(R.string.face_title),
                summary = stringResource(
                    when {
                        !supported -> R.string.face_desc_unsupported
                        cameraMissing -> R.string.face_desc_no_camera
                        faceOn -> R.string.face_desc_on
                        !biometricsOn -> R.string.face_desc_needs_biometrics
                        else -> R.string.face_desc_off
                    }
                ),
                checked = faceOn,
                // It can always be turned off.
                enabled = faceOn || (supported && biometricsOn),
                onCheckedChange = { checked ->
                    when {
                        !checked -> {
                            face.isEnabled = false
                            faceOn = false
                        }

                        enrolled && hasCamera -> {
                            face.isEnabled = true
                            faceOn = true
                        }

                        else -> onSetUpFace()
                    }
                },
                accent = if (cameraMissing) SettingsAccent.Error else SettingsAccent.Primary
            )
        }
        if (cameraMissing) {
            item { shapes ->
                ActionSettingItem(
                    shapes = shapes,
                    icon = Icons.Rounded.Face,
                    title = stringResource(R.string.trusted_action_open_settings),
                    summary = null,
                    onClick = { openAppInfoSettings(context) },
                    external = true
                )
            }
        }
        if (enrolled) {
            item { shapes ->
                ActionSettingItem(
                    shapes = shapes,
                    icon = Icons.Rounded.Refresh,
                    title = stringResource(R.string.face_redo_title),
                    summary = stringResource(R.string.face_redo_desc),
                    onClick = onSetUpFace
                )
            }
            item { shapes ->
                ActionSettingItem(
                    shapes = shapes,
                    icon = Icons.Rounded.DeleteOutline,
                    title = stringResource(R.string.face_delete_title),
                    summary = stringResource(R.string.face_delete_desc),
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { face.forget() }
                            faceOn = false
                            enrolled = false
                            snackbarHostState.showSnackbar(deletedText)
                        }
                    }
                )
            }
        }
        item { shapes ->
            ActionSettingItem(
                shapes = shapes,
                icon = Icons.Rounded.WifiLock,
                title = stringResource(R.string.trusted_biometric_title),
                summary = stringResource(
                    if (onlyTrusted) R.string.fingerprint_rules_wifi_on else R.string.trusted_biometric_desc_off
                ),
                onClick = onOpenTrustedNetworks
            )
        }
    }
}
