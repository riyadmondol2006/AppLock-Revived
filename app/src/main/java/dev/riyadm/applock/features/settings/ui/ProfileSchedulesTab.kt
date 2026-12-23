package dev.riyadm.applock.features.settings.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AlarmOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.riyadm.applock.R
import dev.riyadm.applock.core.schedule.ProfileSchedules
import dev.riyadm.applock.core.schedule.ScheduleProfileSwitcher
import dev.riyadm.applock.core.schedule.ScheduleRule
import dev.riyadm.applock.core.schedule.ScheduleSettings
import dev.riyadm.applock.core.utils.openAppInfoSettings
import dev.riyadm.applock.data.repository.LockProfile
import dev.riyadm.applock.data.repository.LockProfilesRepository
import dev.riyadm.applock.features.profiles.ui.icon
import dev.riyadm.applock.features.profiles.ui.profileName
import dev.riyadm.applock.ui.components.ExpressivePermissionDialog
import dev.riyadm.applock.ui.components.ExpressiveShapeIcon
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Settings and rules of the "Schedules" tab, kept in memory next to the stored values. Every
 * change applies the schedule right away and re-arms the boundary alarm.
 */
@Stable
class ProfileSchedulesUiState(private val context: Context, private val settings: ScheduleSettings) {
    var enabled by mutableStateOf(settings.isEnabled())
        private set
    var defaultProfileId by mutableStateOf(settings.getDefaultProfileId())
        private set
    var rules by mutableStateOf(settings.getRules())
        private set
    var exactAllowed by mutableStateOf(ScheduleProfileSwitcher.canScheduleExact(context))
        private set

    fun reload() {
        enabled = settings.isEnabled()
        defaultProfileId = settings.getDefaultProfileId()
        rules = settings.getRules()
        exactAllowed = ScheduleProfileSwitcher.canScheduleExact(context)
    }

    fun turn(on: Boolean) {
        settings.setEnabled(on)
        enabled = on
        apply()
    }

    fun setDefault(id: String?) {
        settings.setDefaultProfileId(id)
        defaultProfileId = id
        apply()
    }

    fun saveRule(rule: ScheduleRule) {
        settings.setRule(rule)
        rules = settings.getRules()
        apply()
    }

    fun removeRule(rule: ScheduleRule) {
        settings.removeRule(rule.id)
        rules = settings.getRules()
        apply()
    }

    private fun apply() = ScheduleProfileSwitcher.sync(context)
}

@Composable
fun rememberProfileSchedulesState(context: Context): ProfileSchedulesUiState =
    remember(context) { ProfileSchedulesUiState(context.applicationContext, ScheduleSettings(context)) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SchedulesEnableDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ExpressivePermissionDialog(
        icon = Icons.Rounded.Schedule,
        title = stringResource(R.string.schedules_enable_title),
        text = stringResource(R.string.schedules_enable_text),
        supportingText = stringResource(R.string.schedules_enable_supporting),
        confirmText = stringResource(R.string.schedules_enable_confirm),
        iconShape = MaterialShapes.Cookie7Sided,
        onConfirm = onConfirm,
        onDismiss = onDismiss
    )
}

/** A starting point for a new schedule: weekdays 9 to 5 with the Work profile, if it exists. */
internal fun newScheduleTemplate(profiles: List<LockProfile>, activeId: String): ScheduleRule = ScheduleRule(
    id = ScheduleSettings.newRuleId(),
    days = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
    startMinute = 9 * 60,
    endMinute = 17 * 60,
    profileId = profiles.firstOrNull { it.id == LockProfilesRepository.ID_WORK }?.id
        ?: profiles.firstOrNull { it.id != activeId }?.id
        ?: activeId
)

/** Opens the system page for "Alarms & reminders" access (Android 12+), or app info. */
internal fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
            return
        } catch (_: Exception) {
        }
    }
    openAppInfoSettings(context)
}

/**
 * The tab's list rows. [now] drives the "Right now" card; [linkedNetworkProfile] is the profile
 * of the linked network the phone is on (network profiles win then), if any.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun LazyListScope.profileScheduleItems(
    state: ProfileSchedulesUiState,
    profiles: List<LockProfile>,
    now: ZonedDateTime,
    linkedNetworkProfile: LockProfile?,
    onRequestEnable: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (ScheduleRule) -> Unit,
    onRemove: (ScheduleRule) -> Unit,
    onAllowExact: () -> Unit,
) {
    item(key = "sc_master", contentType = "master") {
        SettingsGroup(title = null, modifier = Modifier.animateItem()) {
            item { shapes ->
                SwitchSettingItem(
                    shapes = shapes,
                    icon = Icons.Rounded.Schedule,
                    title = stringResource(R.string.schedules_master_switch),
                    summary = stringResource(
                        if (state.enabled) R.string.schedules_desc_on else R.string.schedules_desc_off
                    ),
                    checked = state.enabled,
                    onCheckedChange = { checked -> if (checked) onRequestEnable() else state.turn(false) },
                    accent = SettingsAccent.Tertiary
                )
            }
        }
    }

    if (state.enabled && !state.exactAllowed) {
        item(key = "sc_exact", contentType = "problem") {
            NoticeCard(
                icon = Icons.Rounded.AlarmOff,
                title = stringResource(R.string.schedules_exact_title),
                text = stringResource(R.string.schedules_exact_text),
                actionLabel = stringResource(R.string.schedules_exact_action),
                onAction = onAllowExact,
                error = true,
                modifier = Modifier
                    .animateItem()
                    .padding(top = 12.dp)
            )
        }
    }

    item(key = "sc_now_header", contentType = "header") {
        SettingsSectionHeader(stringResource(R.string.schedules_now_header), modifier = Modifier.animateItem())
    }
    item(key = "sc_now", contentType = "current") {
        ScheduleNowCard(
            state = state,
            profiles = profiles,
            now = now,
            linkedNetworkProfile = linkedNetworkProfile,
            modifier = Modifier.animateItem()
        )
    }

    item(key = "sc_default_header", contentType = "header") {
        SettingsSectionHeader(stringResource(R.string.schedules_default_header), modifier = Modifier.animateItem())
    }
    item(key = "sc_default", contentType = "default") {
        val noneLabel = stringResource(R.string.network_profiles_default_none)
        val selected = profiles.firstOrNull { it.id == state.defaultProfileId }
        var expanded by remember { mutableStateOf(false) }
        SettingsGroup(title = null, modifier = Modifier.animateItem()) {
            item { shapes ->
                ActionSettingItem(
                    shapes = shapes,
                    icon = Icons.Rounded.EventBusy,
                    title = stringResource(R.string.schedules_default_title),
                    summary = stringResource(R.string.schedules_default_summary),
                    onClick = { expanded = true },
                    accent = SettingsAccent.Secondary,
                    trailing = {
                        ProfileMenu(
                            expanded = expanded,
                            onExpandedChange = { expanded = it },
                            label = selected?.let { profileName(it) } ?: noneLabel,
                            profiles = profiles,
                            noneLabel = noneLabel,
                            onSelect = { state.setDefault(it) }
                        )
                    }
                )
            }
        }
    }

    item(key = "sc_list_header", contentType = "header") {
        SettingsSectionHeader(stringResource(R.string.schedules_list_header), modifier = Modifier.animateItem())
    }
    if (state.rules.isEmpty()) {
        item(key = "sc_list_empty", contentType = "empty") {
            Text(
                text = stringResource(R.string.schedules_list_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .animateItem()
                    .padding(horizontal = 16.dp)
            )
        }
    } else {
        itemsIndexed(
            items = state.rules,
            key = { _, rule -> "sc_rule_${rule.id}" },
            contentType = { _, _ -> "rule" }
        ) { index, rule ->
            val existing = remember(profiles) { profiles.mapTo(HashSet()) { it.id } }
            val running = remember(rule, now, existing) {
                ProfileSchedules.activeWindows(ProfileSchedules.liveRules(state.rules, existing), now)
                    .firstOrNull()?.rule?.id == rule.id
            }
            ScheduleRuleItem(
                rule = rule,
                shapes = ListItemDefaults.segmentedShapes(index, state.rules.size),
                profile = profiles.firstOrNull { it.id == rule.profileId },
                running = state.enabled && running,
                onClick = { onEdit(rule) },
                onRemove = { onRemove(rule) },
                modifier = Modifier
                    .animateItem()
                    .padding(top = if (index == 0) 0.dp else ListItemDefaults.SegmentedGap)
            )
        }
    }
    item(key = "sc_add", contentType = "add") {
        val haptics = rememberSettingsHaptics()
        Button(
            onClick = {
                haptics.press()
                onAdd()
            },
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier
                .animateItem()
                .fillMaxWidth()
                .padding(top = 16.dp)
                .height(ButtonDefaults.MediumContainerHeight)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Text(stringResource(R.string.schedules_add), modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
        }
    }

    item(key = "sc_precedence", contentType = "note") {
        NoticeCard(
            icon = Icons.Rounded.Wifi,
            title = stringResource(R.string.schedules_precedence_title),
            text = stringResource(R.string.schedules_precedence_text),
            modifier = Modifier
                .animateItem()
                .padding(top = 20.dp)
        )
    }

    item(key = "sc_footer", contentType = "footer") {
        Text(
            text = stringResource(R.string.schedules_footer) + "\n\n" + stringResource(R.string.schedules_clock_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .animateItem()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScheduleNowCard(
    state: ProfileSchedulesUiState,
    profiles: List<LockProfile>,
    now: ZonedDateTime,
    linkedNetworkProfile: LockProfile?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val existing = remember(profiles) { profiles.mapTo(HashSet()) { it.id } }
    val decision = remember(state.rules, state.defaultProfileId, existing, now) {
        ProfileSchedules.decide(state.rules, state.defaultProfileId, existing, now)
    }
    val next = remember(state.rules, existing, now) {
        ProfileSchedules.nextWindowStart(ProfileSchedules.liveRules(state.rules, existing), now)
    }
    val window = decision.window
    val windowProfile = profiles.firstOrNull { it.id == decision.windowProfileId }
    val fallbackProfile = profiles.firstOrNull { it.id == decision.fallbackProfileId }
    val colors = MaterialTheme.colorScheme
    val highlighted = state.enabled && windowProfile != null

    val title = if (window != null && windowProfile != null) {
        stringResource(
            R.string.schedules_now_running,
            profileName(windowProfile),
            momentLabel(context, locale, window.end, now)
        )
    } else {
        stringResource(R.string.schedules_now_outside)
    }
    val lines = buildList {
        if (window != null) {
            add(stringResource(R.string.schedules_now_running_desc, ruleSummary(context, locale, window.rule)))
        } else {
            val nextProfile = next?.let { upcoming -> profiles.firstOrNull { it.id == upcoming.rule.profileId } }
            add(
                if (next != null && nextProfile != null) {
                    stringResource(
                        R.string.schedules_now_next,
                        profileName(nextProfile),
                        momentLabel(context, locale, next.start, now)
                    )
                } else {
                    stringResource(R.string.schedules_now_no_next)
                }
            )
            if (fallbackProfile != null) add(stringResource(R.string.schedules_now_fallback, profileName(fallbackProfile)))
        }
        if (!state.enabled) {
            add(stringResource(R.string.schedules_now_off))
        } else if (linkedNetworkProfile != null) {
            add(stringResource(R.string.schedules_now_network_wins))
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (highlighted) colors.tertiaryContainer else colors.surfaceContainer,
        contentColor = if (highlighted) colors.onTertiaryContainer else colors.onSurface
    ) {
        Row(modifier = Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            ExpressiveShapeIcon(
                icon = windowProfile?.kind?.icon ?: Icons.Rounded.Schedule,
                shape = if (highlighted) MaterialShapes.Cookie9Sided else MaterialShapes.Circle,
                containerColor = if (highlighted) colors.tertiary else colors.secondaryContainer,
                contentColor = if (highlighted) colors.onTertiary else colors.onSecondaryContainer,
                size = 56.dp
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                lines.forEach {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalContentColor.current.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScheduleRuleItem(
    rule: ScheduleRule,
    shapes: ListItemShapes,
    profile: LockProfile?,
    running: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val haptics = rememberSettingsHaptics()
    val supporting = buildString {
        if (running) append(stringResource(R.string.schedules_rule_running)).append(" · ")
        append(profile?.let { profileName(it) } ?: stringResource(R.string.schedules_rule_deleted_note))
    }
    SegmentedListItem(
        onClick = onClick,
        shapes = shapes,
        modifier = modifier,
        leadingContent = {
            SettingsIcon(
                profile?.kind?.icon ?: Icons.Rounded.Schedule,
                when {
                    profile == null -> SettingsAccent.Error
                    running -> SettingsAccent.Tertiary
                    else -> SettingsAccent.Secondary
                }
            )
        },
        trailingContent = {
            IconButton(
                onClick = {
                    haptics.press()
                    onRemove()
                },
                shapes = IconButtonDefaults.shapes()
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.schedules_remove_cd))
            }
        },
        supportingContent = { Text(supporting) },
        colors = settingsItemColors(),
        content = { Text(ruleSummary(context, locale, rule), maxLines = 2, overflow = TextOverflow.Ellipsis) }
    )
}

/** Add/edit dialog: day chips, start and end time pickers and the profile. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ScheduleRuleEditor(
    initial: ScheduleRule,
    isNew: Boolean,
    profiles: List<LockProfile>,
    onSave: (ScheduleRule) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var days by remember(initial.id) { mutableStateOf(initial.days) }
    var start by remember(initial.id) { mutableStateOf(initial.startMinute) }
    var end by remember(initial.id) { mutableStateOf(initial.endMinute) }
    var profileId by remember(initial.id) {
        mutableStateOf(initial.profileId.takeIf { id -> profiles.any { it.id == id } } ?: profiles.firstOrNull()?.id)
    }
    var picking by remember { mutableStateOf<Boolean?>(null) } // true: start, false: end
    var menuExpanded by remember { mutableStateOf(false) }
    val profile = profiles.firstOrNull { it.id == profileId }
    val canSave = days.isNotEmpty() && profile != null

    picking?.let { pickingStart ->
        val minute = if (pickingStart) start else end
        val pickerState = rememberTimePickerState(
            initialHour = minute / 60,
            initialMinute = minute % 60,
            is24Hour = DateFormat.is24HourFormat(context)
        )
        TimePickerDialog(
            onDismissRequest = { picking = null },
            title = {
                Text(
                    stringResource(
                        if (pickingStart) R.string.schedules_time_picker_start else R.string.schedules_time_picker_end
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val picked = pickerState.hour * 60 + pickerState.minute
                        if (pickingStart) start = picked else end = picked
                        picking = null
                    },
                    shapes = ButtonDefaults.shapes()
                ) { Text(stringResource(R.string.schedules_time_picker_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { picking = null }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.cancel_button))
                }
            }
        ) {
            TimePicker(state = pickerState)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Schedule, contentDescription = null) },
        title = {
            Text(
                stringResource(if (isNew) R.string.schedules_editor_add_title else R.string.schedules_editor_edit_title)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.schedules_editor_days), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    weekOrder(locale).forEach { day ->
                        val selected = day in days
                        FilterChip(
                            selected = selected,
                            onClick = { days = if (selected) days - day else days + day },
                            label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) }
                        )
                    }
                }
                if (days.isEmpty()) {
                    Text(
                        stringResource(R.string.schedules_editor_no_days),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    ActionSettingItem(
                        shapes = ListItemDefaults.segmentedShapes(0, 3),
                        icon = Icons.Rounded.Schedule,
                        title = stringResource(R.string.schedules_editor_start),
                        summary = null,
                        onClick = { picking = true },
                        accent = SettingsAccent.Secondary,
                        trailing = { TimeLabel(timeLabel(context, locale, ScheduleRule.timeOf(start))) }
                    )
                    ActionSettingItem(
                        shapes = ListItemDefaults.segmentedShapes(1, 3),
                        icon = Icons.Rounded.EventBusy,
                        title = stringResource(R.string.schedules_editor_end),
                        summary = when {
                            end == start -> stringResource(R.string.schedules_editor_all_day)
                            end < start -> stringResource(R.string.schedules_editor_overnight)
                            else -> null
                        },
                        onClick = { picking = false },
                        accent = SettingsAccent.Secondary,
                        trailing = { TimeLabel(timeLabel(context, locale, ScheduleRule.timeOf(end))) }
                    )
                    ActionSettingItem(
                        shapes = ListItemDefaults.segmentedShapes(2, 3),
                        icon = profile?.kind?.icon ?: Icons.Rounded.Schedule,
                        title = stringResource(R.string.profiles_selector_title),
                        summary = null,
                        onClick = { menuExpanded = true },
                        accent = SettingsAccent.Tertiary,
                        trailing = {
                            ProfileMenu(
                                expanded = menuExpanded,
                                onExpandedChange = { menuExpanded = it },
                                label = profile?.let { profileName(it) }
                                    ?: stringResource(R.string.network_profiles_deleted_profile),
                                profiles = profiles,
                                noneLabel = null,
                                onSelect = { id -> if (id != null) profileId = id }
                            )
                        }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canSave,
                onClick = {
                    val id = profileId ?: return@Button
                    onSave(initial.copy(days = days, startMinute = start, endMinute = end, profileId = id))
                },
                shapes = ButtonDefaults.shapes()
            ) { Text(stringResource(R.string.schedules_editor_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.cancel_button))
            }
        }
    )
}

@Composable
private fun TimeLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp)
    )
}

/** A rounded notice with an optional action, used for the exact-alarm warning and the precedence note. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NoticeCard(
    icon: ImageVector,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    error: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (error) colors.errorContainer else colors.surfaceContainerLow,
        contentColor = if (error) colors.onErrorContainer else colors.onSurface
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (error) colors.error else colors.tertiary,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (error) colors.onErrorContainer else colors.onSurfaceVariant
                    )
                }
            }
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = onAction,
                        shapes = ButtonDefaults.shapes(),
                        colors = if (error) {
                            ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)
                        } else {
                            ButtonDefaults.buttonColors()
                        }
                    ) { Text(actionLabel) }
                }
            }
        }
    }
}

/** The seven days starting with the locale's first day of the week. */
internal fun weekOrder(locale: Locale): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return (0L until 7L).map { first.plus(it) }
}

/** "Mon–Fri · 09:00 – 17:00", in the locale's week order and the phone's 12/24-hour setting. */
internal fun ruleSummary(context: Context, locale: Locale, rule: ScheduleRule): String {
    val start = timeLabel(context, locale, rule.startTime)
    val end = timeLabel(context, locale, rule.endTime)
    val times = when {
        rule.startMinute == rule.endMinute -> context.getString(R.string.schedules_rule_all_day, start)
        rule.overnight -> context.getString(R.string.schedules_rule_times_overnight, start, end)
        else -> context.getString(R.string.schedules_rule_times, start, end)
    }
    return "${daysLabel(context, locale, rule.days)} · $times"
}

/** Runs of three or more consecutive days collapse to "Mon–Fri"; every day reads "Every day". */
internal fun daysLabel(context: Context, locale: Locale, days: Set<DayOfWeek>): String {
    if (days.size == 7) return context.getString(R.string.schedules_days_every)
    val order = weekOrder(locale)
    val runs = mutableListOf<MutableList<DayOfWeek>>()
    order.forEach { day ->
        if (day !in days) return@forEach
        val last = runs.lastOrNull()
        if (last != null && order.indexOf(last.last()) == order.indexOf(day) - 1) last += day else runs += mutableListOf(day)
    }
    return runs.joinToString(", ") { run ->
        val first = run.first().getDisplayName(TextStyle.SHORT, locale)
        if (run.size >= 3) "$first–${run.last().getDisplayName(TextStyle.SHORT, locale)}"
        else run.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
    }
}

internal fun timeLabel(context: Context, locale: Locale, time: LocalTime): String {
    val skeleton = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
    return time.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale))
}

/** The time alone when it is today, otherwise prefixed with the day ("Tue 09:00"). */
private fun momentLabel(context: Context, locale: Locale, moment: ZonedDateTime, now: ZonedDateTime): String {
    val time = timeLabel(context, locale, moment.toLocalTime())
    return if (moment.toLocalDate() == now.toLocalDate()) time
    else "${moment.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)} $time"
}
