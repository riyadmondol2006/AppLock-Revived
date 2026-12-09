package dev.riyadm.applock.core.pause

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class PauseWindowTest {

    private val minute = 60_000L
    private val start = PauseClock(wallMs = 1_700_000_000_000L, elapsedMs = 5 * 60 * minute, bootCount = 12)

    /** [start] moved on by [ms] on both clocks, same boot. */
    private fun later(ms: Long, wallShift: Long = 0L, bootCount: Int = start.bootCount) =
        PauseClock(start.wallMs + ms + wallShift, start.elapsedMs + ms, bootCount)

    @Test
    fun start_endsAfterTheChosenMinutesOnBothClocks() {
        val pause = PauseWindow.start(15, start)
        assertThat(pause.untilWallMs).isEqualTo(start.wallMs + 15 * minute)
        assertThat(pause.untilElapsedMs).isEqualTo(start.elapsedMs + 15 * minute)
        assertThat(pause.bootCount).isEqualTo(12)
        assertThat(pause.remainingMs(start)).isEqualTo(15 * minute)
    }

    @Test
    fun remaining_countsDownAndEndsExactlyOnTime() {
        val pause = PauseWindow.start(5, start)
        assertThat(pause.remainingMs(later(minute))).isEqualTo(4 * minute)
        assertThat(pause.remainingMs(later(5 * minute - 1))).isEqualTo(1L)
        assertThat(pause.remainingMs(later(5 * minute))).isEqualTo(0L)
        assertThat(pause.remainingMs(later(2 * 60 * minute))).isEqualTo(0L)
    }

    @Test
    fun movingTheClockBack_neverExtendsAPause() {
        val pause = PauseWindow.start(5, start)
        // Wall clock set back an hour: the elapsed clock still decides.
        assertThat(pause.remainingMs(later(2 * minute, wallShift = -60 * minute))).isEqualTo(3 * minute)
        assertThat(pause.remainingMs(later(5 * minute, wallShift = -60 * minute))).isEqualTo(0L)
    }

    @Test
    fun movingTheClockForward_endsThePauseEarlyOnlyBeyondTheSlack() {
        val pause = PauseWindow.start(30, start)
        // Small corrections (NTP) are tolerated.
        assertThat(pause.remainingMs(later(minute, wallShift = minute))).isEqualTo(29 * minute)
        // A big jump can't be told apart from a reboot: the pause ends, which is the safe side.
        assertThat(pause.remainingMs(later(minute, wallShift = 10 * minute))).isEqualTo(0L)
    }

    @Test
    fun reboot_endsThePause_byBootCount() {
        val pause = PauseWindow.start(60, start)
        // After the reboot the elapsed clock happens to be past the old start again.
        val afterReboot = PauseClock(start.wallMs + 2 * minute, start.elapsedMs + minute, bootCount = 13)
        assertThat(pause.remainingMs(afterReboot)).isEqualTo(0L)
    }

    @Test
    fun reboot_endsThePause_withoutBootCount() {
        val pause = PauseWindow.start(60, start.copy(bootCount = -1))
        // Elapsed clock restarted near zero: the old end looks far away in elapsed time.
        val afterReboot = PauseClock(start.wallMs + 3 * minute, elapsedMs = 40_000L, bootCount = -1)
        assertThat(pause.remainingMs(afterReboot)).isEqualTo(0L)
        // Same boot, unknown boot count: still counts down normally.
        assertThat(pause.remainingMs(later(10 * minute, bootCount = -1))).isEqualTo(50 * minute)
    }

    @Test
    fun reboot_endsThePause_evenIfTheElapsedClockLooksValid() {
        // Paused shortly after boot; after a quick reboot the elapsed clock is lower than the end
        // but the wall clock shows that more time passed than the pause had left.
        val early = PauseClock(start.wallMs, elapsedMs = 2 * minute, bootCount = -1)
        val pause = PauseWindow.start(15, early)
        val afterReboot = PauseClock(start.wallMs + 6 * minute, elapsedMs = minute, bootCount = -1)
        assertThat(pause.remainingMs(afterReboot)).isEqualTo(0L)
    }

    @Test
    fun emptyOrCorruptPause_isNotAPause() {
        assertThat(PauseWindow(0L, 0L, -1).remainingMs(start)).isEqualTo(0L)
        assertThat(PauseWindow(start.wallMs + minute, 0L, 12).remainingMs(start)).isEqualTo(0L)
        // Longer than any pause can be.
        val tooLong = PauseWindow(start.wallMs + 3 * 24 * 60 * minute, start.elapsedMs + 3 * 24 * 60 * minute, 12)
        assertThat(tooLong.remainingMs(start)).isEqualTo(0L)
    }

    @Test
    fun durations_areChecked() {
        assertThat(PauseWindow.CHOICES_MINUTES).containsExactly(5, 15, 30, 60).inOrder()
        assertThat(PauseWindow.CHOICES_MINUTES.all(PauseWindow::isValidMinutes)).isTrue()
        assertThat(PauseWindow.isValidMinutes(0)).isFalse()
        assertThat(PauseWindow.isValidMinutes(PauseWindow.MAX_MINUTES)).isTrue()
        assertThat(PauseWindow.isValidMinutes(PauseWindow.MAX_MINUTES + 1)).isFalse()
        assertThrows(IllegalArgumentException::class.java) { PauseWindow.start(0, start) }
        // The longest pause is not mistaken for a reboot.
        val longest = PauseWindow.start(PauseWindow.MAX_MINUTES, start)
        assertThat(longest.remainingMs(start)).isEqualTo(PauseWindow.MAX_PAUSE_MS)
    }

    @Test
    fun automationMinutes_acceptIntLongAndStringInRange() {
        assertThat(PauseWindow.parseMinutes(15)).isEqualTo(15)
        assertThat(PauseWindow.parseMinutes(30L)).isEqualTo(30)
        assertThat(PauseWindow.parseMinutes(" 45 ")).isEqualTo(45)
        assertThat(PauseWindow.parseMinutes(1440)).isEqualTo(1440)
        assertThat(PauseWindow.parseMinutes(0)).isNull()
        assertThat(PauseWindow.parseMinutes(-5)).isNull()
        assertThat(PauseWindow.parseMinutes(1441)).isNull()
        assertThat(PauseWindow.parseMinutes(Long.MAX_VALUE)).isNull()
        assertThat(PauseWindow.parseMinutes("ten")).isNull()
        assertThat(PauseWindow.parseMinutes(15.0)).isNull()
        assertThat(PauseWindow.parseMinutes(null)).isNull()
    }
}
