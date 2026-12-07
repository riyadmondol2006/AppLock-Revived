package dev.riyadm.applock.features.applist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.riyadm.applock.R
import dev.riyadm.applock.features.settings.ui.UNLOCK_DURATION_OPTIONS
import dev.riyadm.applock.features.settings.ui.settingsItemColors
import dev.riyadm.applock.features.settings.ui.unlockDurationLabel
import dev.riyadm.applock.services.AppLockConstants
import kotlinx.coroutines.launch

/** The option of [UNLOCK_DURATION_OPTIONS] that [minutes] is shown as. */
internal fun relockOptionFor(minutes: Int): Int =
    if (minutes >= AppLockConstants.UNLOCK_UNTIL_SCREEN_OFF_MINUTES) Int.MAX_VALUE
    else UNLOCK_DURATION_OPTIONS.minBy { kotlin.math.abs(it.toLong() - minutes) }

/** Label of a per-app relock rule; null is "use the default" ([defaultMinutes]). */
@Composable
fun relockRuleLabel(minutes: Int?, defaultMinutes: Int): String =
    if (minutes == null) {
        stringResource(R.string.relock_use_default, unlockDurationLabel(defaultMinutes))
    } else unlockDurationLabel(relockOptionFor(minutes))

/**
 * Picks the relock rule of one app: the default (profile / settings duration), lock
 * immediately, after a number of minutes, or when the screen turns off.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppRelockRuleSheet(
    current: Int?,
    defaultMinutes: Int,
    onDismiss: () -> Unit,
    onSelect: (Int?) -> Unit,
) {
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    val options: List<Int?> = remember { listOf<Int?>(null) + UNLOCK_DURATION_OPTIONS }
    val selected = current?.let(::relockOptionFor)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = stringResource(R.string.relock_sheet_title),
                style = MaterialTheme.typography.headlineSmallEmphasized,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.relock_sheet_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            Spacer(Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                options.forEachIndexed { index, minutes ->
                    val isSelected = minutes == selected
                    SegmentedListItem(
                        selected = isSelected,
                        onClick = {
                            if (!isSelected) onSelect(minutes)
                            scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
                        },
                        shapes = ListItemDefaults.segmentedShapes(index, options.size),
                        modifier = Modifier.semantics { role = Role.RadioButton },
                        leadingContent = { RadioButton(selected = isSelected, onClick = null) },
                        colors = settingsItemColors(highlightSelected = true),
                        content = { Text(relockRuleLabel(minutes, defaultMinutes)) }
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
