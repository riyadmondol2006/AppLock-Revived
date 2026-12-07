package dev.riyadm.applock.services

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UnlockTimelineTest {

    private val minute = 60_000L
    private val timeline = UnlockTimeline()
    private val app = "com.bank"

    /** Wall-clock base; 0 would mean "never unlocked". */
    private val t0 = 1_700_000_000_000L

    @Test
    fun appInUse_neverExpiresBecauseTimePassed() {
        timeline.onUnlocked(app, t0)
        // An hour of use without leaving: the countdown hasn't started.
        timeline.onLeft(app, t0 + 60 * minute)
        assertThat(timeline.mayReturnWithoutAuth(app, 1, t0 + 60 * minute + 30_000L)).isTrue()
        assertThat(timeline.mayReturnWithoutAuth(app, 1, t0 + 61 * minute + 1)).isFalse()
    }

    @Test
    fun returningPausesTheCountdown_untilTheNextExit() {
        timeline.onUnlocked(app, t0)
        timeline.onLeft(app, t0 + 10_000L)
        assertThat(timeline.mayReturnWithoutAuth(app, 1, t0 + 40_000L)).isTrue()
        timeline.onReturned(app)
        // In use again for 5 minutes, then left: a fresh minute from that exit.
        timeline.onLeft(app, t0 + 40_000L + 5 * minute)
        assertThat(timeline.mayReturnWithoutAuth(app, 1, t0 + 40_000L + 5 * minute + 59_000L)).isTrue()
    }

    @Test
    fun expiredWindow_isForgottenWhenAsked() {
        timeline.onUnlocked(app, t0)
        timeline.onLeft(app, t0 + 10_000L)
        assertThat(timeline.mayReturnWithoutAuth(app, 1, t0 + 10_000L + 2 * minute, forgetExpired = true)).isFalse()
        assertThat(timeline.hasUnlock(app)).isFalse()
        // A longer duration set afterwards can't revive the stale unlock.
        assertThat(timeline.mayReturnWithoutAuth(app, 60, t0 + 10_000L + 2 * minute)).isFalse()
    }

    @Test
    fun readOnlyCheck_keepsTheEntry() {
        timeline.onUnlocked(app, t0)
        timeline.onLeft(app, t0 + 10_000L)
        assertThat(timeline.mayReturnWithoutAuth(app, 1, t0 + 10_000L + 2 * minute)).isFalse()
        assertThat(timeline.hasUnlock(app)).isTrue()
    }

    @Test
    fun leavingWithoutAnUnlock_isIgnored() {
        timeline.onLeft(app, t0 + 10_000L)
        assertThat(timeline.hasUnlock(app)).isFalse()
        assertThat(timeline.mayReturnWithoutAuth(app, 5, t0 + 20_000L)).isFalse()
    }

    @Test
    fun newUnlock_clearsThePreviousExit() {
        timeline.onUnlocked(app, t0)
        timeline.onLeft(app, t0 + 1_000L)
        timeline.onUnlocked(app, t0 + 10 * minute)
        // No exit since the new unlock: it falls back to the unlock time.
        assertThat(timeline.mayReturnWithoutAuth(app, 5, t0 + 14 * minute)).isTrue()
    }

    @Test
    fun graceAfterUnlock_appliesToImmediately() {
        timeline.onUnlocked(app, t0)
        timeline.onLeft(app, t0 + 300L)
        assertThat(timeline.mayReturnWithoutAuth(app, 0, t0 + 900L, forgetExpired = true)).isTrue()
        timeline.onLeft(app, t0 + 5_000L)
        assertThat(timeline.mayReturnWithoutAuth(app, 0, t0 + 5_100L, forgetExpired = true)).isFalse()
    }

    @Test
    fun forgetAndClear() {
        timeline.onUnlocked(app, t0)
        timeline.onUnlocked("com.other", t0)
        timeline.forget(app)
        assertThat(timeline.hasUnlock(app)).isFalse()
        assertThat(timeline.hasUnlock("com.other")).isTrue()
        timeline.clear()
        assertThat(timeline.hasUnlock("com.other")).isFalse()
    }
}
