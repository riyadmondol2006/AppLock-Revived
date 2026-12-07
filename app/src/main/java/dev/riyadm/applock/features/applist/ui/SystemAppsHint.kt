package dev.riyadm.applock.features.applist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.riyadm.applock.R
import dev.riyadm.applock.features.applist.domain.LockBlockReason

/**
 * Shown at the top of the search results when system apps that match (e.g. "Package installer",
 * "Wallpaper & style") are hidden because "Show system apps" is off.
 */
@Composable
internal fun HiddenSystemAppsHint(
    count: Int,
    onShow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onShow,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.Android, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = pluralStringResource(R.plurals.applist_hidden_system_matches, count, count),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = stringResource(R.string.applist_hidden_system_matches_desc),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            TextButton(onClick = onShow) {
                Text(stringResource(R.string.applist_hidden_system_matches_action))
            }
        }
    }
}

/** Why an app can't be locked, shown in place of its package name. */
@Composable
internal fun lockBlockReasonText(reason: LockBlockReason?): String? = when (reason) {
    null -> null
    LockBlockReason.SELF -> stringResource(R.string.applist_lock_blocked_self)
    LockBlockReason.SYSTEM_UI -> stringResource(R.string.applist_lock_blocked_system_ui)
    LockBlockReason.LAUNCHER -> stringResource(R.string.applist_lock_blocked_launcher)
    LockBlockReason.PERMISSION_CONTROLLER -> stringResource(R.string.applist_lock_blocked_permission_controller)
    LockBlockReason.KEYBOARD -> stringResource(R.string.applist_lock_blocked_keyboard)
    LockBlockReason.GOOGLE_APP -> stringResource(R.string.applist_lock_blocked_google_app)
    LockBlockReason.CORE_SYSTEM -> stringResource(R.string.applist_lock_blocked_core_system)
}
