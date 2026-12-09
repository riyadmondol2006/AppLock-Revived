package dev.riyadm.applock.core.schedule

import androidx.compose.runtime.Immutable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Activates [profileId] on [days] from [startMinute] to [endMinute] (minutes after midnight,
 * local time). The window belongs to the day it starts on: when [endMinute] is at or before
 * [startMinute] it ends on the next day, so 22:00–07:00 on Friday runs into Saturday morning and
 * equal times mean a full day.
 */
@Immutable
data class ScheduleRule(
    val id: String,
    val days: Set<DayOfWeek>,
    val startMinute: Int,
    val endMinute: Int,
    val profileId: String,
) {
    val overnight: Boolean get() = endMinute <= startMinute

    val startTime: LocalTime get() = timeOf(startMinute)
    val endTime: LocalTime get() = timeOf(endMinute)

    companion object {
        const val MINUTES_PER_DAY = 24 * 60

        fun timeOf(minute: Int): LocalTime =
            LocalTime.of(minute.mod(MINUTES_PER_DAY) / 60, minute.mod(MINUTES_PER_DAY) % 60)

        fun minuteOf(time: LocalTime): Int = time.hour * 60 + time.minute
    }
}

/** One occurrence of [rule], starting on [date]. [start] is inclusive, [end] exclusive. */
data class ScheduleWindow(
    val rule: ScheduleRule,
    val date: LocalDate,
    val start: ZonedDateTime,
    val end: ZonedDateTime,
) {
    /** Names this occurrence, so it is applied once and a manual switch holds until the next one. */
    val key: String get() = "rule:${rule.id}@$date"
}

/**
 * What the schedule wants at one moment. [situationKey] changes at every window boundary.
 * [windowProfileId] is the profile of the window in effect (null outside every window) and
 * [fallbackProfileId] the "outside schedules" profile (null: don't change).
 */
data class ScheduleDecision(
    val situationKey: String,
    val window: ScheduleWindow?,
    val fallbackProfileId: String?,
) {
    val windowProfileId: String? get() = window?.rule?.profileId
}

/**
 * Pure schedule rules, kept apart from the alarm and the switcher so they can be tested with a
 * fixed clock and zone.
 *
 * Times are local wall-clock times resolved with java.time, so daylight saving is handled the
 * way a clock on the wall would: a start or end that falls in a spring-forward gap moves later
 * by the length of the gap (02:30 becomes 03:30), one in a fall-back overlap uses the earlier
 * instant, and a window that ends up empty doesn't happen that day.
 */
internal object ProfileSchedules {

    const val KEY_OUTSIDE = "outside"

    /** The occurrence of [rule] that starts on [date], or null if it doesn't run that day. */
    fun windowOn(rule: ScheduleRule, date: LocalDate, zone: ZoneId): ScheduleWindow? {
        if (date.dayOfWeek !in rule.days) return null
        val start = ZonedDateTime.of(date, rule.startTime, zone)
        val endDate = if (rule.overnight) date.plusDays(1) else date
        val end = ZonedDateTime.of(endDate, rule.endTime, zone)
        if (!end.isAfter(start)) return null
        return ScheduleWindow(rule, date, start, end)
    }

    /**
     * Windows that contain [now], the one in effect first: the most recently started wins, so a
     * short window inside a longer one takes over while it lasts. On a tie the rule listed first
     * wins.
     */
    fun activeWindows(rules: List<ScheduleRule>, now: ZonedDateTime): List<ScheduleWindow> {
        val today = now.toLocalDate()
        // A window lasts at most a day (25 hours across a fall-back), so only yesterday's
        // windows can still be running.
        return rules.withIndex()
            .flatMap { (index, rule) ->
                listOf(today.minusDays(1), today).mapNotNull { date ->
                    windowOn(rule, date, now.zone)?.let { IndexedValue(index, it) }
                }
            }
            .filter { (_, window) -> !now.isBefore(window.start) && now.isBefore(window.end) }
            .sortedWith(
                compareByDescending<IndexedValue<ScheduleWindow>> { it.value.start.toInstant() }
                    .thenBy { it.index }
            )
            .map { it.value }
    }

    /** Rules without days or whose profile was deleted are treated as if they didn't exist. */
    fun liveRules(rules: List<ScheduleRule>, existingProfileIds: Set<String>): List<ScheduleRule> =
        rules.filter { it.days.isNotEmpty() && it.profileId in existingProfileIds }

    fun decide(
        rules: List<ScheduleRule>,
        fallbackProfileId: String?,
        existingProfileIds: Set<String>,
        now: ZonedDateTime,
    ): ScheduleDecision {
        val window = activeWindows(liveRules(rules, existingProfileIds), now).firstOrNull()
        return ScheduleDecision(
            situationKey = window?.key ?: KEY_OUTSIDE,
            window = window,
            fallbackProfileId = fallbackProfileId?.takeIf { it in existingProfileIds }
        )
    }

    /**
     * The first instant after [now] at which any window starts or ends, or null when no rule
     * ever runs. Every weekday recurs within a week, so the next eight days cover it.
     */
    fun nextBoundary(rules: List<ScheduleRule>, now: ZonedDateTime): ZonedDateTime? {
        val today = now.toLocalDate()
        return rules.asSequence()
            .filter { it.days.isNotEmpty() }
            .flatMap { rule -> (-1L..7L).asSequence().mapNotNull { windowOn(rule, today.plusDays(it), now.zone) } }
            .flatMap { sequenceOf(it.start, it.end) }
            .filter { it.isAfter(now) }
            .minByOrNull { it.toInstant() }
    }

    /** The next window to start after [now], for showing what comes next. */
    fun nextWindowStart(rules: List<ScheduleRule>, now: ZonedDateTime): ScheduleWindow? {
        val today = now.toLocalDate()
        return rules.withIndex().asSequence()
            .filter { it.value.days.isNotEmpty() }
            .flatMap { (index, rule) ->
                (0L..7L).asSequence().mapNotNull { windowOn(rule, today.plusDays(it), now.zone)?.let { w -> IndexedValue(index, w) } }
            }
            .filter { it.value.start.isAfter(now) }
            .minWithOrNull(compareBy<IndexedValue<ScheduleWindow>> { it.value.start.toInstant() }.thenBy { it.index })
            ?.value
    }

    /**
     * Acts only when the schedule moved to another window (or out of one) since the last one
     * handled, so a profile picked by hand stays until the next boundary.
     */
    fun plan(situationKey: String, targetProfileId: String?, lastKey: String?, activeProfileId: String): AutomationAction {
        if (situationKey == lastKey) return AutomationAction.NONE
        if (targetProfileId == null || targetProfileId == activeProfileId) return AutomationAction.REMEMBER
        return AutomationAction.SWITCH
    }
}

enum class AutomationAction { NONE, REMEMBER, SWITCH }

/** Which automation picked the profile, in the order they win. */
enum class AutomationSource { LINKED_NETWORK, SCHEDULE, NETWORK_DEFAULT, SCHEDULE_DEFAULT }

data class AutomationTarget(val profileId: String, val source: AutomationSource)

/**
 * Precedence when network profiles and schedules both want a profile:
 *  1. the profile of a linked network, while connected to it;
 *  2. the profile of the schedule window in effect;
 *  3. the network profiles' "other networks" profile;
 *  4. the schedules' "outside schedules" profile.
 * A specific rule always beats a fallback, and between two of the same kind the network wins.
 * Null means nothing wants a change.
 */
internal object ProfileAutomation {
    fun resolve(
        linkedNetworkProfileId: String?,
        scheduleProfileId: String?,
        networkDefaultProfileId: String?,
        scheduleDefaultProfileId: String?,
    ): AutomationTarget? = when {
        linkedNetworkProfileId != null -> AutomationTarget(linkedNetworkProfileId, AutomationSource.LINKED_NETWORK)
        scheduleProfileId != null -> AutomationTarget(scheduleProfileId, AutomationSource.SCHEDULE)
        networkDefaultProfileId != null -> AutomationTarget(networkDefaultProfileId, AutomationSource.NETWORK_DEFAULT)
        scheduleDefaultProfileId != null -> AutomationTarget(scheduleDefaultProfileId, AutomationSource.SCHEDULE_DEFAULT)
        else -> null
    }
}
