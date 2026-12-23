package dev.riyadm.applock.core.schedule

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.pause.PauseClock
import org.junit.Test
import java.time.Instant

/** Profile schedules run on real time, whatever someone sets the phone's clock to (#17). */
class ScheduleClockTest {

    private val hour = 3_600_000L
    private val start = Instant.parse("2026-12-21T09:00:00Z").toEpochMilli()

    /** The phone: [real] is the true time, [shift] how far its clock is off. */
    private var real = start
    private var shift = 0L
    private var booted = start - 5 * hour
    private var boot = 7
    private var zone = "Asia/Dhaka"
    private var autoTime = false
    private var autoZone = false

    private fun phone() = PauseClock(real + shift, real - booted, boot)
    private var clock = trusted()

    private fun trusted() = ScheduleClock.trusting(phone(), zone, autoTime, autoZone)

    private fun look() {
        clock = clock.look(phone(), zone, autoTime, autoZone)
    }

    private fun scheduleTime() = clock.toScheduleMs(real + shift)

    @Test
    fun followsThePhoneWhileNobodyTouchesItsClock() {
        real += 6 * hour
        look()
        assertThat(scheduleTime()).isEqualTo(real)
        assertThat(clock.toWallMs(real)).isEqualTo(real)
        assertThat(clock.at(scheduleTime()).zone.id).isEqualTo("Asia/Dhaka")
    }

    @Test
    fun aTimeSetByHandDoesntMoveTheSchedule() {
        shift = 8 * hour
        look()
        assertThat(scheduleTime()).isEqualTo(real)
        real += hour
        look()
        assertThat(scheduleTime()).isEqualTo(real)
        // The alarm for a boundary still goes off at the real time of it.
        assertThat(clock.toWallMs(real + hour)).isEqualTo(real + hour + shift)

        shift = -3 * hour
        look()
        assertThat(scheduleTime()).isEqualTo(real)
    }

    @Test
    fun turningOnAutomaticTimeWithoutANetworkDoesntMakeItRight() {
        shift = 8 * hour
        look()
        autoTime = true
        look()
        real += 60_000L
        look()
        assertThat(scheduleTime()).isEqualTo(real)
    }

    @Test
    fun aCorrectionByThePhoneCountsAtOnce() {
        // The clock ran two hours late all along, and the network fixes it.
        shift = -2 * hour
        autoTime = true
        clock = trusted()
        shift = 0L
        look()
        assertThat(clock.offsetMs).isEqualTo(0L)
        assertThat(scheduleTime()).isEqualTo(real)

        // Also when someone had set it by hand in between.
        autoTime = false
        shift = 8 * hour
        look()
        autoTime = true
        shift = 0L
        look()
        assertThat(scheduleTime()).isEqualTo(real)
    }

    @Test
    fun switchingAutomaticOnRightAfterAChangeByHandDoesntMakeItRight() {
        // Nobody looked between the change and the switch.
        shift = 8 * hour
        zone = "America/Los_Angeles"
        autoTime = true
        autoZone = true
        look()
        assertThat(scheduleTime()).isEqualTo(real)
        assertThat(clock.zoneId).isEqualTo("Asia/Dhaka")

        real += 60_000L
        look()
        assertThat(scheduleTime()).isEqualTo(real)
        assertThat(clock.zoneId).isEqualTo("Asia/Dhaka")

        // From then on the phone sets them.
        shift = 0L
        zone = "Europe/Paris"
        look()
        assertThat(clock.offsetMs).isEqualTo(0L)
        assertThat(clock.zoneId).isEqualTo("Europe/Paris")
    }

    @Test
    fun switchingAutomaticOffAndOnAgainDoesntHideAChangeByHand() {
        autoTime = true
        autoZone = true
        clock = trusted()
        look()

        autoTime = false
        autoZone = false
        look()
        shift = 8 * hour
        zone = "America/Los_Angeles"
        autoTime = true
        autoZone = true
        look()
        assertThat(scheduleTime()).isEqualTo(real)
        assertThat(clock.zoneId).isEqualTo("Asia/Dhaka")
    }

    @Test
    fun aRebootDoesntMakeATimeSetByHandRight() {
        shift = 8 * hour
        look()
        real += hour
        booted = real
        boot++
        look()
        real += hour
        look()
        assertThat(scheduleTime()).isEqualTo(real)
    }

    @Test
    fun manySmallStepsAddUp() {
        repeat(100) {
            shift += 1_000L
            look()
        }
        assertThat(clock.offsetMs).isEqualTo(100_000L)
        assertThat(scheduleTime()).isEqualTo(real)
    }

    @Test
    fun aTimeZonePickedByHandDoesntCount_oneSetByThePhoneDoes() {
        zone = "America/Los_Angeles"
        look()
        assertThat(clock.zoneId).isEqualTo("Asia/Dhaka")
        // Turning automatic time zone on changes nothing until the phone really sets one.
        autoZone = true
        look()
        assertThat(clock.zoneId).isEqualTo("Asia/Dhaka")

        zone = "Europe/Paris"
        look()
        assertThat(clock.zoneId).isEqualTo("Europe/Paris")
    }

    @Test
    fun onlyRealChangesAreWorthStoring() {
        assertThat(clock.isSameAs(clock.copy(baseMs = clock.baseMs + 3, offsetMs = 3))).isTrue()
        assertThat(clock.isSameAs(clock.copy(baseMs = clock.baseMs + 1_000))).isFalse()
        assertThat(clock.isSameAs(clock.copy(zoneId = "UTC"))).isFalse()
        assertThat(clock.isSameAs(clock.copy(bootCount = 8))).isFalse()
        assertThat(clock.isSameAs(clock.copy(seenAutoTime = true))).isFalse()
        assertThat(clock.isSameAs(clock.copy(seenAutoZone = true))).isFalse()
        assertThat(clock.isSameAs(null)).isFalse()
    }
}
