package dev.riyadm.applock.core.schedule

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class ProfileSchedulesTest {

    private val berlin = ZoneId.of("Europe/Berlin")
    private val utc = ZoneOffset.UTC
    private val profiles = setOf("home", "work", "guest")
    private val weekdays = setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY)
    private val everyDay = DayOfWeek.entries.toSet()

    // 2026-12-07 is a Monday.
    private fun at(date: String, time: String, zone: ZoneId = utc): ZonedDateTime =
        ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), zone)

    private fun rule(
        id: String,
        days: Set<DayOfWeek>,
        start: String,
        end: String,
        profile: String = "work",
    ) = ScheduleRule(
        id = id,
        days = days,
        startMinute = ScheduleRule.minuteOf(LocalTime.parse(start)),
        endMinute = ScheduleRule.minuteOf(LocalTime.parse(end)),
        profileId = profile
    )

    private fun decide(rules: List<ScheduleRule>, now: ZonedDateTime, fallback: String? = null) =
        ProfileSchedules.decide(rules, fallback, profiles, now)

    @Test
    fun daytimeWindowIsActiveOnlyBetweenStartAndEnd() {
        val rules = listOf(rule("w", weekdays, "09:00", "17:00"))
        assertThat(decide(rules, at("2026-12-07", "08:59")).windowProfileId).isNull()
        assertThat(decide(rules, at("2026-12-07", "09:00")).windowProfileId).isEqualTo("work")
        assertThat(decide(rules, at("2026-12-07", "16:59")).windowProfileId).isEqualTo("work")
        // The end is exclusive.
        assertThat(decide(rules, at("2026-12-07", "17:00")).windowProfileId).isNull()
        // Not on a weekend.
        assertThat(decide(rules, at("2026-12-12", "10:00")).windowProfileId).isNull()
    }

    @Test
    fun outsideEveryWindowUsesTheFallbackAndAStableKey() {
        val rules = listOf(rule("w", weekdays, "09:00", "17:00"))
        val evening = decide(rules, at("2026-12-07", "20:00"), fallback = "home")
        assertThat(evening.window).isNull()
        assertThat(evening.fallbackProfileId).isEqualTo("home")
        assertThat(evening.situationKey).isEqualTo(ProfileSchedules.KEY_OUTSIDE)
        assertThat(decide(rules, at("2026-12-08", "07:00")).situationKey).isEqualTo(ProfileSchedules.KEY_OUTSIDE)
    }

    @Test
    fun overnightWindowBelongsToTheDayItStarts() {
        // Friday night only: runs into Saturday morning, but not Saturday night.
        val rules = listOf(rule("n", setOf(FRIDAY), "22:00", "07:00", profile = "guest"))
        assertThat(decide(rules, at("2026-12-11", "21:59")).windowProfileId).isNull()
        val lateFriday = decide(rules, at("2026-12-11", "23:30"))
        val earlySaturday = decide(rules, at("2026-12-12", "03:00"))
        assertThat(lateFriday.windowProfileId).isEqualTo("guest")
        assertThat(earlySaturday.windowProfileId).isEqualTo("guest")
        // Same occurrence across midnight, so it is applied once.
        assertThat(earlySaturday.situationKey).isEqualTo(lateFriday.situationKey)
        assertThat(decide(rules, at("2026-12-12", "07:00")).windowProfileId).isNull()
        assertThat(decide(rules, at("2026-12-12", "23:00")).windowProfileId).isNull()
        // Thursday night isn't selected.
        assertThat(decide(rules, at("2026-12-11", "03:00")).windowProfileId).isNull()
    }

    @Test
    fun equalStartAndEndRunsAFullDayAndEachDayIsItsOwnOccurrence() {
        val rules = listOf(rule("we", setOf(SATURDAY, SUNDAY), "00:00", "00:00", profile = "home"))
        val saturday = decide(rules, at("2026-12-12", "23:59"))
        val sunday = decide(rules, at("2026-12-13", "00:00"))
        assertThat(saturday.windowProfileId).isEqualTo("home")
        assertThat(sunday.windowProfileId).isEqualTo("home")
        assertThat(sunday.situationKey).isNotEqualTo(saturday.situationKey)
        assertThat(decide(rules, at("2026-12-14", "00:00")).windowProfileId).isNull()
    }

    @Test
    fun theMostRecentlyStartedWindowWinsAndTheOuterOneResumes() {
        val rules = listOf(
            rule("work", weekdays, "09:00", "17:00", profile = "work"),
            rule("lunch", weekdays, "12:00", "13:00", profile = "home")
        )
        val morning = decide(rules, at("2026-12-07", "10:00"))
        val lunch = decide(rules, at("2026-12-07", "12:30"))
        val afternoon = decide(rules, at("2026-12-07", "13:00"))
        assertThat(morning.windowProfileId).isEqualTo("work")
        assertThat(lunch.windowProfileId).isEqualTo("home")
        assertThat(afternoon.windowProfileId).isEqualTo("work")
        assertThat(lunch.situationKey).isNotEqualTo(morning.situationKey)
        assertThat(afternoon.situationKey).isNotEqualTo(lunch.situationKey)
    }

    @Test
    fun aTieGoesToTheRuleListedFirst() {
        val rules = listOf(
            rule("a", everyDay, "09:00", "10:00", profile = "guest"),
            rule("b", everyDay, "09:00", "11:00", profile = "home")
        )
        assertThat(decide(rules, at("2026-12-07", "09:30")).windowProfileId).isEqualTo("guest")
        assertThat(decide(rules, at("2026-12-07", "10:30")).windowProfileId).isEqualTo("home")
    }

    @Test
    fun rulesForDeletedProfilesOrWithoutDaysAreIgnored() {
        val rules = listOf(
            rule("gone", everyDay, "00:00", "00:00", profile = "custom_gone"),
            rule("empty", emptySet(), "00:00", "00:00", profile = "work")
        )
        val decision = ProfileSchedules.decide(rules, "custom_gone", profiles, at("2026-12-07", "12:00"))
        assertThat(decision.window).isNull()
        assertThat(decision.fallbackProfileId).isNull()
        assertThat(ProfileSchedules.nextBoundary(ProfileSchedules.liveRules(rules, profiles), at("2026-12-07", "12:00")))
            .isNull()
    }

    @Test
    fun nextBoundaryIsTheEndInsideAWindowAndTheStartOutside() {
        val rules = listOf(rule("w", weekdays, "09:00", "17:00"))
        assertThat(ProfileSchedules.nextBoundary(rules, at("2026-12-07", "10:00")))
            .isEqualTo(at("2026-12-07", "17:00"))
        assertThat(ProfileSchedules.nextBoundary(rules, at("2026-12-07", "17:00")))
            .isEqualTo(at("2026-12-08", "09:00"))
        // Friday evening: the next one is Monday morning.
        assertThat(ProfileSchedules.nextBoundary(rules, at("2026-12-11", "18:00")))
            .isEqualTo(at("2026-12-14", "09:00"))
        // Exactly on a start, the next boundary is that window's end.
        assertThat(ProfileSchedules.nextBoundary(rules, at("2026-12-07", "09:00")))
            .isEqualTo(at("2026-12-07", "17:00"))
    }

    @Test
    fun nextBoundaryHandlesOvernightAndWeeklyRules() {
        val night = listOf(rule("n", setOf(FRIDAY), "22:00", "07:00"))
        assertThat(ProfileSchedules.nextBoundary(night, at("2026-12-12", "03:00")))
            .isEqualTo(at("2026-12-12", "07:00"))
        // Saturday after it ended: a week minus a few hours ahead.
        assertThat(ProfileSchedules.nextBoundary(night, at("2026-12-12", "08:00")))
            .isEqualTo(at("2026-12-18", "22:00"))
        val mondayOnly = listOf(rule("m", setOf(MONDAY), "09:00", "09:30"))
        assertThat(ProfileSchedules.nextBoundary(mondayOnly, at("2026-12-07", "10:00")))
            .isEqualTo(at("2026-12-14", "09:00"))
        assertThat(ProfileSchedules.nextBoundary(emptyList(), at("2026-12-07", "10:00"))).isNull()
    }

    @Test
    fun nextWindowStartSkipsTheRunningWindow() {
        val rules = listOf(
            rule("w", weekdays, "09:00", "17:00", profile = "work"),
            rule("e", everyDay, "20:00", "22:00", profile = "home")
        )
        val next = ProfileSchedules.nextWindowStart(rules, at("2026-12-07", "10:00"))
        assertThat(next?.rule?.id).isEqualTo("e")
        assertThat(next?.start).isEqualTo(at("2026-12-07", "20:00"))
    }

    @Test
    fun boundariesFollowTheWallClockAcrossSpringForward() {
        // Berlin skips 02:00-03:00 on 2026-03-29.
        val rules = listOf(rule("w", everyDay, "09:00", "17:00"))
        val boundary = ProfileSchedules.nextBoundary(rules, at("2026-03-28", "18:00", berlin))!!
        assertThat(boundary.toLocalDateTime()).isEqualTo(LocalDateTime.parse("2026-03-29T09:00"))
        assertThat(boundary.offset).isEqualTo(ZoneOffset.ofHours(2))
        // 15 hours of wall-clock time, only 14 of real time.
        val before = at("2026-03-28", "18:00", berlin)
        assertThat(java.time.Duration.between(before, boundary).toHours()).isEqualTo(14)
    }

    @Test
    fun aStartInTheSpringForwardGapMovesLaterAndAnEmptiedWindowIsSkipped() {
        val shifted = listOf(rule("g", everyDay, "02:30", "04:00"))
        val window = ProfileSchedules.windowOn(shifted.single(), LocalDate.parse("2026-03-29"), berlin)!!
        assertThat(window.start.toLocalTime()).isEqualTo(LocalTime.parse("03:30"))
        assertThat(decide(shifted, at("2026-03-29", "03:45", berlin)).windowProfileId).isEqualTo("work")
        assertThat(decide(shifted, at("2026-03-29", "03:15", berlin)).windowProfileId).isNull()

        // 02:30-03:15 lands entirely in the gap that night (03:30 to 03:15): it doesn't run.
        val swallowed = listOf(rule("s", everyDay, "02:30", "03:15"))
        assertThat(ProfileSchedules.windowOn(swallowed.single(), LocalDate.parse("2026-03-29"), berlin)).isNull()
        assertThat(ProfileSchedules.nextBoundary(swallowed, at("2026-03-29", "01:00", berlin)))
            .isEqualTo(at("2026-03-30", "02:30", berlin))
    }

    @Test
    fun theRepeatedHourOfFallBackStaysInsideTheWindow() {
        // Berlin repeats 02:00-03:00 on 2026-10-25.
        val rules = listOf(rule("f", everyDay, "02:30", "05:00"))
        val firstPass = ZonedDateTime.ofLocal(LocalDateTime.parse("2026-10-25T02:45"), berlin, ZoneOffset.ofHours(2))
        val secondPass = ZonedDateTime.ofLocal(LocalDateTime.parse("2026-10-25T02:45"), berlin, ZoneOffset.ofHours(1))
        assertThat(firstPass).isNotEqualTo(secondPass)
        assertThat(decide(rules, firstPass).windowProfileId).isEqualTo("work")
        assertThat(decide(rules, secondPass).windowProfileId).isEqualTo("work")
        assertThat(decide(rules, firstPass).situationKey).isEqualTo(decide(rules, secondPass).situationKey)
        // The start uses the earlier of the two 02:30s.
        val window = ProfileSchedules.windowOn(rules.single(), LocalDate.parse("2026-10-25"), berlin)!!
        assertThat(window.start.offset).isEqualTo(ZoneOffset.ofHours(2))
        assertThat(ProfileSchedules.nextBoundary(rules, secondPass)).isEqualTo(at("2026-10-25", "05:00", berlin))
    }

    @Test
    fun planActsOnceForEachWindow() {
        assertThat(ProfileSchedules.plan("rule:w@2026-12-07", "work", null, "home"))
            .isEqualTo(AutomationAction.SWITCH)
        assertThat(ProfileSchedules.plan("rule:w@2026-12-07", "work", "rule:w@2026-12-07", "home"))
            .isEqualTo(AutomationAction.NONE)
        assertThat(ProfileSchedules.plan("rule:w@2026-12-07", "work", "outside", "work"))
            .isEqualTo(AutomationAction.REMEMBER)
        assertThat(ProfileSchedules.plan("outside", null, "rule:w@2026-12-07", "work"))
            .isEqualTo(AutomationAction.REMEMBER)
        // The same rule the next day is a new occurrence.
        assertThat(ProfileSchedules.plan("rule:w@2026-12-08", "work", "rule:w@2026-12-07", "home"))
            .isEqualTo(AutomationAction.SWITCH)
    }

    @Test
    fun precedenceLinkedNetworkThenScheduleThenDefaults() {
        fun resolve(linked: String?, window: String?, netDefault: String?, schedDefault: String?) =
            ProfileAutomation.resolve(linked, window, netDefault, schedDefault)

        assertThat(resolve("home", "work", "guest", "guest"))
            .isEqualTo(AutomationTarget("home", AutomationSource.LINKED_NETWORK))
        assertThat(resolve(null, "work", "guest", "home"))
            .isEqualTo(AutomationTarget("work", AutomationSource.SCHEDULE))
        assertThat(resolve(null, null, "guest", "home"))
            .isEqualTo(AutomationTarget("guest", AutomationSource.NETWORK_DEFAULT))
        assertThat(resolve(null, null, null, "home"))
            .isEqualTo(AutomationTarget("home", AutomationSource.SCHEDULE_DEFAULT))
        assertThat(resolve(null, null, null, null)).isNull()
    }
}
