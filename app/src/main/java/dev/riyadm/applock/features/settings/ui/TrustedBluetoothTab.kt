package dev.riyadm.applock.features.settings.ui

import android.bluetooth.BluetoothClass
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.NearbyError
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.riyadm.applock.R
import dev.riyadm.applock.core.trusted.BluetoothProblem
import dev.riyadm.applock.core.trusted.BluetoothStatus
import dev.riyadm.applock.core.trusted.PairedDevice
import dev.riyadm.applock.core.trusted.TrustedBluetoothDevice
import dev.riyadm.applock.core.trusted.TrustedBluetoothSettings
import dev.riyadm.applock.core.utils.openAppInfoSettings
import dev.riyadm.applock.ui.components.ExpressivePermissionDialog

/** Settings and devices of the "Bluetooth" tab, kept in memory next to the stored values. */
@Stable
class TrustedBluetoothUiState(private val settings: TrustedBluetoothSettings) {
    var enabled by mutableStateOf(settings.isEnabled())
        private set
    var devices by mutableStateOf(settings.getDevices())
        private set

    fun reload() {
        enabled = settings.isEnabled()
        devices = settings.getDevices()
    }

    fun turn(on: Boolean) {
        settings.setEnabled(on)
        enabled = on
    }

    fun add(device: PairedDevice): TrustedBluetoothDevice {
        val trusted = TrustedBluetoothDevice(
            address = device.address,
            name = device.name,
            deviceClass = device.deviceClass,
            addedAt = System.currentTimeMillis()
        )
        settings.addDevice(trusted)
        devices = settings.getDevices()
        return trusted
    }

    fun restore(device: TrustedBluetoothDevice) {
        settings.addDevice(device)
        devices = settings.getDevices()
    }

    fun remove(device: TrustedBluetoothDevice) {
        settings.removeDevice(device.address)
        devices = settings.getDevices()
    }
}

@Composable
fun rememberTrustedBluetoothState(context: Context): TrustedBluetoothUiState =
    remember(context) { TrustedBluetoothUiState(TrustedBluetoothSettings(context)) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TrustedBluetoothEnableDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ExpressivePermissionDialog(
        icon = Icons.Rounded.Bluetooth,
        title = stringResource(R.string.bluetooth_enable_title),
        text = stringResource(R.string.bluetooth_enable_text),
        supportingText = stringResource(R.string.bluetooth_enable_supporting),
        confirmText = stringResource(R.string.bluetooth_enable_confirm),
        iconShape = MaterialShapes.SoftBurst,
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

internal fun openBluetoothSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        openAppInfoSettings(context)
    }
}

/**
 * The tab's list rows. [onRequestEnable] opens the confirmation dialog (turning trust off needs
 * none, because it only makes locking stricter).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun LazyListScope.trustedBluetoothItems(
    state: TrustedBluetoothUiState,
    status: BluetoothStatus,
    onRequestEnable: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onAdd: () -> Unit,
    onRemove: (TrustedBluetoothDevice) -> Unit,
) {
    item(key = "bt_master", contentType = "master") {
        SettingsGroup(title = null, modifier = Modifier.animateItem()) {
            item { shapes ->
                SwitchSettingItem(
                    shapes = shapes,
                    icon = Icons.Rounded.Bluetooth,
                    title = stringResource(R.string.bluetooth_master_switch),
                    summary = stringResource(
                        if (state.enabled) R.string.bluetooth_desc_on else R.string.bluetooth_desc_off
                    ),
                    checked = state.enabled,
                    onCheckedChange = { checked -> if (checked) onRequestEnable() else state.turn(false) },
                    accent = SettingsAccent.Tertiary
                )
            }
        }
    }

    item(key = "bt_warning", contentType = "note") {
        NoticeCard(
            icon = Icons.Rounded.GppMaybe,
            title = stringResource(R.string.bluetooth_warning_title),
            text = stringResource(R.string.bluetooth_warning_text),
            modifier = Modifier
                .animateItem()
                .padding(top = 12.dp)
        )
    }

    status.problem?.let { problem ->
        item(key = "bt_problem", contentType = "problem") {
            val (icon, title, text) = when (problem) {
                BluetoothProblem.PERMISSION -> Triple(
                    Icons.Rounded.NearbyError,
                    stringResource(R.string.bluetooth_problem_permission_title),
                    stringResource(R.string.bluetooth_problem_permission_desc)
                )

                BluetoothProblem.BLUETOOTH_OFF -> Triple(
                    Icons.Rounded.BluetoothDisabled,
                    stringResource(R.string.bluetooth_problem_off_title),
                    stringResource(R.string.bluetooth_problem_off_desc)
                )

                BluetoothProblem.UNSUPPORTED -> Triple(
                    Icons.Rounded.BluetoothDisabled,
                    stringResource(R.string.bluetooth_problem_unsupported_title),
                    stringResource(R.string.bluetooth_problem_unsupported_desc)
                )
            }
            NoticeCard(
                icon = icon,
                title = title,
                text = text,
                actionLabel = when (problem) {
                    BluetoothProblem.PERMISSION -> stringResource(R.string.trusted_action_allow)
                    BluetoothProblem.BLUETOOTH_OFF -> stringResource(R.string.bluetooth_action_open_bluetooth)
                    BluetoothProblem.UNSUPPORTED -> null
                },
                onAction = when (problem) {
                    BluetoothProblem.PERMISSION -> onRequestPermission
                    BluetoothProblem.BLUETOOTH_OFF -> onOpenBluetoothSettings
                    BluetoothProblem.UNSUPPORTED -> null
                },
                error = true,
                modifier = Modifier
                    .animateItem()
                    .padding(top = 12.dp)
            )
        }
    }

    item(key = "bt_saved_header", contentType = "header") {
        SettingsSectionHeader(stringResource(R.string.bluetooth_saved_header), modifier = Modifier.animateItem())
    }
    if (state.devices.isEmpty()) {
        item(key = "bt_saved_empty", contentType = "empty") {
            Text(
                text = stringResource(R.string.bluetooth_saved_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .animateItem()
                    .padding(horizontal = 16.dp)
            )
        }
    } else {
        itemsIndexed(
            items = state.devices,
            key = { _, device -> "bt_${device.address}" },
            contentType = { _, _ -> "device" }
        ) { index, device ->
            val connected = device.address in status.connectedAddresses
            val relaxing = status.relaxed && status.matchedDevice?.address == device.address
            val haptics = rememberSettingsHaptics()
            SegmentedListItem(
                shapes = ListItemDefaults.segmentedShapes(index, state.devices.size),
                modifier = Modifier
                    .animateItem()
                    .padding(top = if (index == 0) 0.dp else ListItemDefaults.SegmentedGap),
                leadingContent = {
                    SettingsIcon(
                        bluetoothClassIcon(device.deviceClass),
                        if (connected) SettingsAccent.Tertiary else SettingsAccent.Secondary
                    )
                },
                trailingContent = {
                    IconButton(
                        onClick = {
                            haptics.press()
                            onRemove(device)
                        },
                        shapes = IconButtonDefaults.shapes()
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.trusted_remove_cd, device.name)
                        )
                    }
                },
                supportingContent = {
                    Text(
                        "${
                            stringResource(
                                when {
                                    relaxing -> R.string.bluetooth_saved_relaxing
                                    connected -> R.string.trusted_saved_connected
                                    else -> R.string.bluetooth_saved_not_connected
                                }
                            )
                        } · ${device.address}"
                    )
                },
                colors = settingsItemColors(),
                content = { Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }
    }

    item(key = "bt_add", contentType = "add") {
        val haptics = rememberSettingsHaptics()
        Button(
            onClick = {
                haptics.press()
                if (status.problem == BluetoothProblem.PERMISSION) onRequestPermission() else onAdd()
            },
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier
                .animateItem()
                .fillMaxWidth()
                .padding(top = 16.dp)
                .height(ButtonDefaults.MediumContainerHeight)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Text(stringResource(R.string.bluetooth_add), modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
        }
    }

    item(key = "bt_footer", contentType = "footer") {
        Text(
            text = stringResource(R.string.bluetooth_footer) + "\n\n" +
                stringResource(R.string.followups_trusted_two_step_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .animateItem()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp)
        )
    }
}

/** Lists paired devices that aren't trusted yet; picking one trusts it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BluetoothDevicePickerDialog(
    devices: List<PairedDevice>,
    onPick: (PairedDevice) -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Bluetooth, contentDescription = null) },
        title = { Text(stringResource(R.string.bluetooth_picker_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (devices.isEmpty()) {
                    Text(
                        stringResource(R.string.bluetooth_picker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                devices.forEach { device ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onPick(device) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsIcon(
                            bluetoothClassIcon(device.deviceClass),
                            if (device.connected) SettingsAccent.Tertiary else SettingsAccent.Secondary
                        )
                        Spacer(Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                device.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (device.connected) {
                                    "${stringResource(R.string.bluetooth_picker_connected)} · ${device.address}"
                                } else {
                                    device.address
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onOpenBluetoothSettings, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.bluetooth_action_open_bluetooth))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.cancel_button))
            }
        }
    )
}

/** A rough icon for the kind of device: car kit, headphones, watch, phone, computer or input. */
internal fun bluetoothClassIcon(deviceClass: Int): ImageVector {
    if (deviceClass == TrustedBluetoothDevice.CLASS_UNKNOWN) return Icons.Rounded.Bluetooth
    if (deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
        deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
    ) {
        return Icons.Rounded.DirectionsCar
    }
    return when (deviceClass and MAJOR_MASK) {
        BluetoothClass.Device.Major.AUDIO_VIDEO -> Icons.Rounded.Headphones
        BluetoothClass.Device.Major.WEARABLE -> Icons.Rounded.Watch
        BluetoothClass.Device.Major.PHONE -> Icons.Rounded.Smartphone
        BluetoothClass.Device.Major.COMPUTER -> Icons.Rounded.Computer
        BluetoothClass.Device.Major.PERIPHERAL -> Icons.Rounded.Keyboard
        else -> Icons.Rounded.Bluetooth
    }
}

private const val MAJOR_MASK = 0x1F00
