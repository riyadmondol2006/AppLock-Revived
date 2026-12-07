package dev.riyadm.applock.features.settings.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.features.applist.ui.AppIconCache
import dev.riyadm.applock.features.notifications.AppHideMode
import dev.riyadm.applock.features.notifications.HideAction
import dev.riyadm.applock.features.notifications.HideNotificationsPolicy
import dev.riyadm.applock.features.notifications.LockedAppNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A locked app as shown in the hide-notifications screens. */
@Immutable
internal data class LockedAppEntry(val packageName: String, val label: String, val icon: ImageBitmap?)

/** Installed locked apps, sorted by name. Call off the main thread. */
internal fun loadLockedAppEntries(context: Context, repository: AppLockRepository): List<LockedAppEntry> =
    repository.getLockedApps().mapNotNull { pkg ->
        try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            LockedAppEntry(pkg, AppIconCache.getLabel(context, info), AppIconCache.getIcon(context, info))
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: Exception) {
            LockedAppEntry(pkg, pkg, null)
        }
    }.sortedBy { it.label.lowercase() }

/** Opens the system notification settings of [packageName], where "Pop on screen" lives. */
internal fun openAppNotificationSettings(context: Context, packageName: String) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.hide_notifications_v2_open_failed, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.hide_notifications_v2_open_failed, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun appHideModeLabel(mode: AppHideMode): String = stringResource(
    when (mode) {
        AppHideMode.DEFAULT -> R.string.hide_notifications_v2_mode_default
        AppHideMode.DONT_HIDE -> R.string.hide_notifications_v2_mode_dont_hide
        AppHideMode.HIDE_CONTENT -> R.string.hide_notifications_v2_mode_content
        AppHideMode.HIDE_COMPLETELY -> R.string.hide_notifications_v2_mode_completely
    }
)

@Composable
private fun appHideModeDescription(mode: AppHideMode): String = stringResource(
    when (mode) {
        AppHideMode.DEFAULT -> R.string.hide_notifications_v2_mode_default_desc
        AppHideMode.DONT_HIDE -> R.string.hide_notifications_v2_mode_dont_hide_desc
        AppHideMode.HIDE_CONTENT -> R.string.hide_notifications_v2_mode_content_desc
        AppHideMode.HIDE_COMPLETELY -> R.string.hide_notifications_v2_mode_completely_desc
    }
)

/** "Use default (Hide content)" and friends: what a row's choice means right now. */
@Composable
private fun appHideModeSummary(mode: AppHideMode, globalMute: Boolean): String =
    if (mode == AppHideMode.DEFAULT) {
        val effective = when (HideNotificationsPolicy.resolveAction(globalMute, null)) {
            HideAction.HIDE_COMPLETELY -> AppHideMode.HIDE_COMPLETELY
            else -> AppHideMode.HIDE_CONTENT
        }
        stringResource(R.string.hide_notifications_v2_mode_default_with, appHideModeLabel(effective))
    } else {
        appHideModeLabel(mode)
    }

@Composable
internal fun LockedAppIcon(app: LockedAppEntry, size: Int = 40) {
    val icon = app.icon
    if (icon != null) {
        Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(size.dp))
    } else {
        Icon(
            imageVector = Icons.Rounded.Android,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(size.dp)
        )
    }
}

/** Per-app choice of how a locked app's notifications are hidden. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HideNotificationsAppsScreen(navController: NavController) {
    val context = LocalContext.current
    val repository = remember(context) { context.appLockRepository() }

    var apps by remember { mutableStateOf<List<LockedAppEntry>?>(null) }
    var modes by remember { mutableStateOf(repository.getHideNotificationsAppModes()) }
    var globalMute by remember { mutableStateOf(repository.isHideLockedNotificationsMute()) }
    var featureOn by remember { mutableStateOf(repository.isHideLockedNotificationsEnabled()) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }

    LifecycleResumeEffect(Unit) {
        refreshKey++
        onPauseOrDispose { }
    }

    LaunchedEffect(refreshKey) {
        modes = repository.getHideNotificationsAppModes()
        globalMute = repository.isHideLockedNotificationsMute()
        featureOn = repository.isHideLockedNotificationsEnabled() &&
            LockedAppNotificationListener.hasAccess(context)
        apps = withContext(Dispatchers.IO) { loadLockedAppEntries(context, repository) }
    }

    val editingApp = editing?.let { pkg -> apps?.firstOrNull { it.packageName == pkg } }
    if (editingApp != null) {
        AppHideModeDialog(
            app = editingApp,
            selected = modes[editingApp.packageName] ?: AppHideMode.DEFAULT,
            globalMute = globalMute,
            onSelect = { mode ->
                repository.setHideNotificationsAppMode(editingApp.packageName, mode)
                modes = repository.getHideNotificationsAppModes()
                LockedAppNotificationListener.onModesChanged(context)
            },
            onOpenSystemSettings = { openAppNotificationSettings(context, editingApp.packageName) },
            onDismiss = { editing = null }
        )
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val layoutDirection = LocalLayoutDirection.current
    val onBack = dropUnlessResumed { navController.popBackStack() }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.hide_notifications_v2_screen_title)) },
                subtitle = { Text(stringResource(R.string.hide_notifications_v2_screen_subtitle)) },
                navigationIcon = {
                    IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.settings_screen_back_cd)
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.surface
    ) { innerPadding ->
        val list = apps
        if (list == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) { ContainedLoadingIndicator() }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = innerPadding.calculateStartPadding(layoutDirection) + 16.dp,
                end = innerPadding.calculateEndPadding(layoutDirection) + 16.dp,
                top = innerPadding.calculateTopPadding(),
                bottom = innerPadding.calculateBottomPadding() + 32.dp
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            if (!featureOn) {
                item(key = "off", contentType = "note") {
                    Text(
                        text = stringResource(R.string.hide_notifications_v2_screen_off),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)
                    )
                }
            }
            if (list.isEmpty()) {
                item(key = "empty", contentType = "note") {
                    Text(
                        text = stringResource(R.string.hide_notifications_v2_screen_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            itemsIndexed(list, key = { _, app -> app.packageName }, contentType = { _, _ -> "app" }) { index, app ->
                val mode = modes[app.packageName] ?: AppHideMode.DEFAULT
                SegmentedListItem(
                    onClick = { editing = app.packageName },
                    shapes = ListItemDefaults.segmentedShapes(index, list.size),
                    leadingContent = { LockedAppIcon(app) },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    supportingContent = {
                        Text(
                            text = appHideModeSummary(mode, globalMute),
                            color = if (mode == AppHideMode.DEFAULT) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.primary
                        )
                    },
                    colors = settingsItemColors(),
                    content = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }
    }
}

@Composable
private fun AppHideModeDialog(
    app: LockedAppEntry,
    selected: AppHideMode,
    globalMute: Boolean,
    onSelect: (AppHideMode) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberSettingsHaptics()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { LockedAppIcon(app, size = 32) },
        title = { Text(app.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.selectableGroup()) {
                AppHideMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = mode == selected,
                                role = Role.RadioButton,
                                onClick = {
                                    if (mode != selected) {
                                        haptics.tick()
                                        onSelect(mode)
                                    }
                                }
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = mode == selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = if (mode == AppHideMode.DEFAULT) appHideModeSummary(mode, globalMute)
                                else appHideModeLabel(mode),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                text = appHideModeDescription(mode),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.hide_notifications_v2_done)) }
        },
        dismissButton = {
            TextButton(onClick = onOpenSystemSettings) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.hide_notifications_v2_app_notification_settings))
            }
        }
    )
}

/**
 * Explains why a heads-up can flash a locked app's content and lets the user jump to an app's
 * notification settings to turn its pop-ups off.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StopPopupsDialog(apps: List<LockedAppEntry>?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val appName = stringResource(R.string.app_name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hide_notifications_v2_popups_title)) },
        text = {
            Column {
                Text(stringResource(R.string.hide_notifications_v2_popups_dialog_text, appName))
                Spacer(Modifier.height(12.dp))
                when {
                    apps == null -> Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) { ContainedLoadingIndicator() }

                    apps.isEmpty() -> Text(
                        stringResource(R.string.hide_notifications_v2_popups_dialog_empty),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    else -> LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        itemsIndexed(apps, key = { _, app -> app.packageName }) { _, app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(role = Role.Button) {
                                        openAppNotificationSettings(context, app.packageName)
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                LockedAppIcon(app, size = 32)
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    app.label,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.hide_notifications_v2_close)) }
        }
    )
}
