package dev.riyadm.applock.features.applist.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.RemoveModerator
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SyncLock
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiLock
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.riyadm.applock.R
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.ui.MorphingIconBadge
import dev.riyadm.applock.features.applist.ui.ProtectionStatus.State
import dev.riyadm.applock.ui.motion.pressScale

private class StatusStyle(
    val container: Color,
    val content: Color,
    val badgeContainer: Color,
    val badgeContent: Color,
    val polygon: RoundedPolygon,
    val icon: ImageVector,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun statusStyle(state: State): StatusStyle {
    val colors = MaterialTheme.colorScheme
    return when (state) {
        State.ACTIVE -> StatusStyle(
            colors.primaryContainer, colors.onPrimaryContainer,
            colors.primary, colors.onPrimary,
            MaterialShapes.Cookie9Sided, Icons.Rounded.Shield
        )

        State.PAUSED -> StatusStyle(
            colors.surfaceContainerHigh, colors.onSurface,
            colors.secondaryContainer, colors.onSecondaryContainer,
            MaterialShapes.Pentagon, Icons.Rounded.RemoveModerator
        )

        State.NEEDS_SETUP -> StatusStyle(
            colors.errorContainer, colors.onErrorContainer,
            colors.error, colors.onError,
            MaterialShapes.SoftBurst, Icons.Rounded.GppMaybe
        )

        State.SERVICE_STOPPED -> StatusStyle(
            colors.tertiaryContainer, colors.onTertiaryContainer,
            colors.tertiary, colors.onTertiary,
            MaterialShapes.Clover4Leaf, Icons.Rounded.RestartAlt
        )

        // Still protected, but not by the chosen method: calm colours, an "attention" shape.
        State.FALLBACK -> StatusStyle(
            colors.secondaryContainer, colors.onSecondaryContainer,
            colors.tertiary, colors.onTertiary,
            MaterialShapes.Gem, Icons.Rounded.SyncLock
        )
    }
}

/** Protection is on, but relaxed because the phone is on a trusted Wi-Fi network. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun relaxedStyle(): StatusStyle {
    val colors = MaterialTheme.colorScheme
    return StatusStyle(
        colors.secondaryContainer, colors.onSecondaryContainer,
        colors.secondary, colors.onSecondary,
        MaterialShapes.Sunny, Icons.Rounded.WifiLock
    )
}

/**
 * Hero card on the home screen summarising whether apps are actually being protected.
 * When something is wrong the whole card becomes a button that starts the matching fix.
 * The badge morphs between expressive shapes as the state changes; the container colour is
 * animated in the draw phase only.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProtectionStatusCard(
    status: ProtectionStatus,
    lockedCount: Int,
    onProtectionToggle: (Boolean) -> Unit,
    onFix: () -> Unit,
    onFixAntiUninstall: () -> Unit,
    modifier: Modifier = Modifier,
    /** Extra controls at the bottom of the card (timed pause). */
    footer: @Composable () -> Unit = {},
) {
    val state = status.state
    val trustedNetwork by TrustedNetworkMonitor.status.collectAsStateWithLifecycle()
    val relaxedSsid = trustedNetwork.relaxedSsid.takeIf { state == State.ACTIVE }
    // A trusted Bluetooth device relaxes locking on its own; Wi-Fi is named first when both do.
    val relaxedDevice = trustedNetwork.bluetooth.relaxedDeviceName
        .takeIf { state == State.ACTIVE && relaxedSsid == null }
    val relaxed = relaxedSsid != null || relaxedDevice != null
    val style = if (relaxed) relaxedStyle() else statusStyle(state)
    val motion = MaterialTheme.motionScheme
    val container by animateColorAsState(style.container, motion.defaultEffectsSpec(), label = "container")
    val cardShape = MaterialTheme.shapes.extraLarge
    val interactionSource = remember { MutableInteractionSource() }
    val needsAction = state != State.ACTIVE

    val backendLabel = stringResource(status.backend.labelRes())
    val lockedText = pluralStringResource(R.plurals.applist_locked_count, lockedCount, lockedCount)
    val title = when (state) {
        State.ACTIVE if relaxed -> stringResource(R.string.trusted_status_relaxed_title)
        State.ACTIVE -> stringResource(R.string.applist_status_active_title)
        State.PAUSED -> stringResource(R.string.applist_status_paused_title)
        State.NEEDS_SETUP -> stringResource(R.string.applist_status_setup_title)
        State.SERVICE_STOPPED -> stringResource(R.string.applist_status_stopped_title)
        State.FALLBACK -> stringResource(R.string.watchdog_status_fallback_title)
    }
    val description = when (state) {
        State.ACTIVE if relaxedSsid != null -> stringResource(R.string.trusted_status_relaxed_desc, relaxedSsid)
        State.ACTIVE if relaxedDevice != null ->
            stringResource(R.string.trusted_status_relaxed_bluetooth_desc, relaxedDevice)
        State.ACTIVE -> stringResource(R.string.applist_status_active_desc, lockedText, backendLabel)
        State.PAUSED -> stringResource(R.string.applist_status_paused_desc)
        State.NEEDS_SETUP -> stringResource(
            R.string.applist_status_setup_desc,
            stringResource(status.blockingPermission!!.titleResId)
        )

        State.SERVICE_STOPPED -> stringResource(R.string.applist_status_stopped_desc, backendLabel)
        State.FALLBACK -> stringResource(
            R.string.watchdog_status_fallback_desc,
            backendLabel,
            stringResource(status.fallback!!.labelRes())
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (needsAction) Modifier.pressScale(interactionSource, 0.97f) else Modifier)
            .clip(cardShape)
            .drawBehind { drawRect(container) }
            .then(
                if (needsAction) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = ripple(),
                        onClick = onFix
                    )
                } else Modifier
            )
            .padding(20.dp)
    ) {
        CompositionLocalProvider(LocalContentColor provides style.content) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MorphingIconBadge(
                    polygon = style.polygon,
                    icon = style.icon,
                    containerColor = style.badgeContainer,
                    contentColor = style.badgeContent,
                    size = 64.dp,
                    rotate = false
                )
                Spacer(Modifier.width(16.dp))
                AnimatedContent(
                    targetState = title to description,
                    transitionSpec = {
                        fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                    },
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.weight(1f),
                    label = "statusText"
                ) { (titleText, descriptionText) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleLargeEmphasized
                        )
                        Text(
                            text = descriptionText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = style.content.copy(alpha = 0.85f)
                        )
                    }
                }
                if (state != State.NEEDS_SETUP) {
                    Spacer(Modifier.width(12.dp))
                    val switchDescription = stringResource(R.string.applist_status_switch_cd)
                    Switch(
                        checked = status.protectEnabled,
                        onCheckedChange = onProtectionToggle,
                        thumbContent = if (status.protectEnabled) {
                            {
                                Icon(
                                    Icons.Rounded.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        } else null,
                        modifier = Modifier.semantics { contentDescription = switchDescription }
                    )
                }
            }

            AnimatedVisibility(
                visible = status.antiUninstallPermission != null && state != State.NEEDS_SETUP,
                enter = fadeIn(motion.defaultEffectsSpec()) + expandVertically(motion.defaultSpatialSpec()),
                exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec())
            ) {
                val permission = status.antiUninstallPermission
                if (permission != null) {
                    AntiUninstallIssueRow(permission, onFixAntiUninstall)
                }
            }
            footer()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AntiUninstallIssueRow(permission: MissingPermission, onFix: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.7f),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(
                    R.string.applist_status_secondary_issue,
                    stringResource(permission.titleResId)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = onFix, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.applist_status_fix))
            }
        }
    }
}
