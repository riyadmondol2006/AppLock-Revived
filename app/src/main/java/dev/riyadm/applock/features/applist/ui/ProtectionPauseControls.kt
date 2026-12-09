package dev.riyadm.applock.features.applist.ui

import android.os.SystemClock
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.riyadm.applock.R
import dev.riyadm.applock.core.pause.PauseWindow
import dev.riyadm.applock.features.applist.ui.ProtectionStatus.State
import kotlinx.coroutines.delay
import java.util.Date

private enum class PauseMode { HIDDEN, CAN_PAUSE, PAUSED }

/**
 * Timed pause controls shown at the bottom of [ProtectionStatusCard]: "Pause for a while" while
 * protection is on, and the countdown with "Resume now" while a pause runs. The home screen sits
 * behind the app's own lock screen, so starting a pause from here is an authenticated action.
 *
 * @param onPauseEnded the countdown reached zero; the caller re-reads the status
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ProtectionPauseControls(
    status: ProtectionStatus,
    onPause: (minutes: Int) -> Unit,
    onResume: () -> Unit,
    onPauseEnded: () -> Unit,
) {
    val mode = when {
        status.state == State.PAUSED && status.pausedUntilElapsed > 0L -> PauseMode.PAUSED
        status.state == State.ACTIVE -> PauseMode.CAN_PAUSE
        else -> PauseMode.HIDDEN
    }
    var showDialog by rememberSaveable { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme

    AnimatedContent(
        targetState = mode,
        transitionSpec = {
            (fadeIn(motion.defaultEffectsSpec()) + expandVertically(motion.defaultSpatialSpec())) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec())) using
                    SizeTransform(clip = false)
        },
        label = "pauseControls"
    ) { target ->
        when (target) {
            PauseMode.HIDDEN -> Box(Modifier.fillMaxWidth())
            PauseMode.CAN_PAUSE -> Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                TextButton(
                    onClick = { showDialog = true },
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = ButtonDefaults.TextButtonWithIconContentPadding
                ) {
                    Icon(
                        Icons.Rounded.PauseCircle,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize)
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.pause_action))
                }
            }

            PauseMode.PAUSED -> PausedRow(status.pausedUntilElapsed, onResume, onPauseEnded)
        }
    }

    if (showDialog && mode == PauseMode.CAN_PAUSE) {
        PauseDurationDialog(
            onDismiss = { showDialog = false },
            onConfirm = { minutes ->
                showDialog = false
                onPause(minutes)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PausedRow(pausedUntilElapsed: Long, onResume: () -> Unit, onEnded: () -> Unit) {
    val context = LocalContext.current
    var remaining by remember(pausedUntilElapsed) {
        mutableLongStateOf(pausedUntilElapsed - SystemClock.elapsedRealtime())
    }
    val currentOnEnded by rememberUpdatedState(onEnded)
    LaunchedEffect(pausedUntilElapsed) {
        while (true) {
            val left = pausedUntilElapsed - SystemClock.elapsedRealtime()
            remaining = left
            if (left <= 0L) {
                currentOnEnded()
                break
            }
            // Wake up when the shown (rounded up) seconds change.
            delay((left - 1) % 1_000L + 1L)
        }
    }
    val endsAt = remember(pausedUntilElapsed) {
        val wallEnd = System.currentTimeMillis() + (pausedUntilElapsed - SystemClock.elapsedRealtime())
        DateFormat.getTimeFormat(context).format(Date(wallEnd))
    }
    val left = DateUtils.formatElapsedTime(((remaining + 999L) / 1_000L).coerceAtLeast(0L))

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
                Icons.Rounded.Timer,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.pause_status_until, endsAt, left),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = onResume, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.pause_resume_now))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PauseDurationDialog(onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val choices = PauseWindow.CHOICES_MINUTES
    var selected by rememberSaveable { mutableIntStateOf(choices[1]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.PauseCircle, contentDescription = null) },
        title = { Text(stringResource(R.string.pause_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(stringResource(R.string.pause_dialog_text))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                ) {
                    choices.forEachIndexed { index, minutes ->
                        ToggleButton(
                            checked = minutes == selected,
                            onCheckedChange = { selected = minutes },
                            shapes = when (index) {
                                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                choices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                            },
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .semantics { role = Role.RadioButton }
                        ) {
                            Text(
                                pluralStringResource(R.plurals.pause_minutes_choice, minutes, minutes),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selected) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.pause_dialog_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.pause_dialog_cancel))
            }
        }
    )
}
