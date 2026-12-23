package dev.riyadm.applock.core.lockout

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.pause.PauseClock
import org.junit.Test

class LockoutWindowTest {

    private val second = 1_000L
    private val hour = 3_600 * second
    private val start = PauseClock(wallMs = 1_700_000_000_000L, elapsedMs = 2 * hour, bootCount = 7)

    /** [start] moved on by [ms] on both clocks, same boot. */
    private fun later(ms: Long, wallShift: Long = 0L, bootCount: Int = start.bootCount) =
        PauseClock(start.wallMs + ms + wallShift, start.elapsedMs + ms, bootCount)

    private fun lockout(durationMs: Long = 30 * second, now: PauseClock = start) =
        LockoutWindow.start(durationMs, now)!!

    @Test
    fun start_endsAfterTheDurationOnBothClocks() {
        val window = lockout()
        assertThat(window.untilWallMs).isEqualTo(start.wallMs + 30 * second)
        assertThat(window.untilElapsedMs).isEqualTo(start.elapsedMs + 30 * second)
        assertThat(window.bootCount).isEqualTo(7)
        assertThat(window.durationMs).isEqualTo(30 * second)
        assertThat(window.remainingMs(start)).isEqualTo(30 * second)
    }

    @Test
    fun start_withoutAPositiveDuration_isNoLockout() {
        assertThat(LockoutWindow.start(0L, start)).isNull()
        assertThat(LockoutWindow.start(-5 * second, start)).isNull()
    }

    @Test
    fun remaining_countsDownAndEndsExactlyOnTime() {
        val window = lockout()
        assertThat(window.remainingMs(later(10 * second))).isEqualTo(20 * second)
        assertThat(window.remainingMs(later(30 * second - 1))).isEqualTo(1L)
        assertThat(window.remainingMs(later(30 * second))).isEqualTo(0L)
        assertThat(window.at(later(30 * second))).isNull()
        assertThat(window.remainingMs(later(hour))).isEqualTo(0L)
    }

    @Test
    fun movingTheClockForward_doesNotSkipTheLockout() {
        val window = lockout()
        val now = later(5 * second, wallShift = 24 * hour)
        assertThat(window.at(now)).isEqualTo(window)
        assertThat(window.remainingMs(now)).isEqualTo(25 * second)
    }

    @Test
    fun movingTheClockBack_doesNotStretchTheLockout() {
        val window = lockout()
        assertThat(window.remainingMs(later(5 * second, wallShift = -24 * hour))).isEqualTo(25 * second)
        assertThat(window.remainingMs(later(30 * second, wallShift = -24 * hour))).isEqualTo(0L)
    }

    @Test
    fun reboot_restartsTheWholeDuration() {
        val window = lockout()
        val afterBoot = PauseClock(start.wallMs + 10 * second, elapsedMs = 4 * second, bootCount = 8)

        val restarted = window.at(afterBoot)!!
        assertThat(restarted.durationMs).isEqualTo(30 * second)
        assertThat(restarted.untilElapsedMs).isEqualTo(34 * second)
        assertThat(restarted.bootCount).isEqualTo(8)
        assertThat(window.remainingMs(afterBoot)).isEqualTo(30 * second)

        // Once stored, the restarted lockout counts down like any other.
        val tenLater = afterBoot.copy(elapsedMs = 14 * second)
        assertThat(restarted.at(tenLater)).isEqualTo(restarted)
        assertThat(restarted.remainingMs(tenLater)).isEqualTo(20 * second)
        assertThat(restarted.remainingMs(afterBoot.copy(elapsedMs = 34 * second))).isEqualTo(0L)
    }

    @Test
    fun reboot_restartsEvenWhenTheWallClockSaysItIsOver() {
        // Clock set forward, then a reboot: the wall clock proves nothing.
        val window = lockout()
        val afterBoot = PauseClock(start.wallMs + 24 * hour, elapsedMs = 3 * second, bootCount = 8)
        assertThat(window.remainingMs(afterBoot)).isEqualTo(30 * second)
    }

    @Test
    fun reboot_withoutBootCount_isSeenOnTheElapsedClock() {
        val window = lockout(now = start.copy(bootCount = -1))
        val afterBoot = PauseClock(start.wallMs + 10 * second, elapsedMs = 4 * second, bootCount = -1)
        assertThat(window.remainingMs(afterBoot)).isEqualTo(30 * second)
        assertThat(window.at(afterBoot)!!.untilElapsedMs).isEqualTo(34 * second)
    }

    @Test
    fun unreadableBootCount_onOneSide_keepsCountingOnTheElapsedClock() {
        val window = lockout()
        assertThat(window.remainingMs(later(10 * second, bootCount = -1))).isEqualTo(20 * second)
        val unknown = lockout(now = start.copy(bootCount = -1))
        assertThat(unknown.remainingMs(later(10 * second))).isEqualTo(20 * second)
    }

    @Test
    fun clearedOrBrokenWindow_isNoLockout() {
        assertThat(lockout().copy(untilWallMs = 0L).remainingMs(start)).isEqualTo(0L)
        assertThat(lockout().copy(durationMs = 0L).remainingMs(start)).isEqualTo(0L)
        assertThat(lockout().copy(durationMs = -1L).at(start)).isNull()
    }

    @Test
    fun remaining_neverExceedsTheDuration() {
        // An end far past anything that was started counts as a restart, not as a longer lockout.
        val window = lockout().copy(untilElapsedMs = Long.MAX_VALUE)
        assertThat(window.remainingMs(start)).isEqualTo(30 * second)
    }

    @Test
    fun hugeDuration_doesNotOverflow() {
        val window = LockoutWindow.start(Long.MAX_VALUE / 2, start.copy(elapsedMs = Long.MAX_VALUE / 2 + 10))!!
        assertThat(window.untilElapsedMs).isEqualTo(Long.MAX_VALUE)
        assertThat(window.remainingMs(start.copy(elapsedMs = Long.MAX_VALUE / 2 + 10))).isGreaterThan(0L)
    }

    @Test
    fun fromWallClock_carriesOverWhatIsLeft() {
        val window = LockoutWindow.fromWallClock(start.wallMs + 20 * second, 480 * second, start)!!
        assertThat(window.durationMs).isEqualTo(20 * second)
        assertThat(window.untilElapsedMs).isEqualTo(start.elapsedMs + 20 * second)
        assertThat(window.remainingMs(later(5 * second))).isEqualTo(15 * second)
    }

    @Test
    fun fromWallClock_isCapped() {
        val window = LockoutWindow.fromWallClock(Long.MAX_VALUE, 480 * second, start)!!
        assertThat(window.durationMs).isEqualTo(480 * second)
        assertThat(window.remainingMs(start)).isEqualTo(480 * second)
    }

    @Test
    fun fromWallClock_inThePastOrWithoutCap_isNoLockout() {
        assertThat(LockoutWindow.fromWallClock(start.wallMs, 480 * second, start)).isNull()
        assertThat(LockoutWindow.fromWallClock(start.wallMs - second, 480 * second, start)).isNull()
        assertThat(LockoutWindow.fromWallClock(Long.MAX_VALUE, 0L, start)).isNull()
    }
}
