package dev.riyadm.applock.features.settings.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.isAccessibilityServiceEnabled
import dev.riyadm.applock.data.repository.AppLockRepository

/**
 * "Hide locked apps in Recents". Works with every detection method as long as the accessibility
 * service is on, because only that can see and cover the cards.
 */
@Composable
fun RecentsSection(repository: AppLockRepository) {
    val context = LocalContext.current
    var hide by remember { mutableStateOf(repository.isHideInRecentsEnabled()) }
    var available by remember { mutableStateOf(context.isAccessibilityServiceEnabled()) }

    // The service is switched on in the system settings; re-check when coming back.
    LifecycleResumeEffect(Unit) {
        available = context.isAccessibilityServiceEnabled()
        onPauseOrDispose { }
    }

    SettingsGroup(
        title = stringResource(R.string.recents_section_title),
        footer = stringResource(R.string.recents_footer)
    ) {
        item { shapes ->
            SwitchSettingItem(
                shapes = shapes,
                icon = Icons.Rounded.VisibilityOff,
                title = stringResource(R.string.recents_hide_title),
                summary = stringResource(
                    if (available) R.string.recents_hide_desc else R.string.recents_hide_desc_unavailable
                ),
                checked = hide && available,
                onCheckedChange = {
                    hide = it
                    repository.setHideInRecentsEnabled(it)
                },
                enabled = available,
                accent = SettingsAccent.Tertiary
            )
        }
    }
}
