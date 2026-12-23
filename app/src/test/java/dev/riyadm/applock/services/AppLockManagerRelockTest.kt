package dev.riyadm.applock.services

import android.os.SystemClock
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppLockManagerRelockTest {

    private val app = "com.bank"
    private val minute = 60_000L

    @Before
    fun setUp() = AppLockManager.forgetAllUnlocks()

    @After
    fun tearDown() = AppLockManager.forgetAllUnlocks()

    @Test
    fun appInUse_staysUnlockedLongAfterItsDuration() {
        AppLockManager.unlockApp(app)
        val later = SystemClock.elapsedRealtime() + 30 * minute
        assertThat(AppLockManager.isWithinUnlockDuration(app, 1, later)).isTrue()
    }

    @Test
    fun countdownRunsFromTheExit() {
        AppLockManager.unlockApp(app)
        AppLockManager.revokeTemporaryUnlock(app)
        val leftAt = SystemClock.elapsedRealtime()
        assertThat(AppLockManager.isWithinUnlockDuration(app, 1, leftAt + 30_000L)).isTrue()
        assertThat(AppLockManager.isWithinUnlockDuration(app, 1, leftAt + 2 * minute)).isFalse()
    }

    @Test
    fun resumingWithinTheWindow_restoresTheSession() {
        AppLockManager.unlockApp(app)
        AppLockManager.revokeTemporaryUnlock(app)
        val now = SystemClock.elapsedRealtime()
        assertThat(AppLockManager.resumeIfWithinUnlockDuration(app, 5, now + minute)).isTrue()
        assertThat(AppLockManager.isAppTemporarilyUnlocked(app)).isTrue()
    }

    @Test
    fun immediately_requiresAuthOnceTheGraceIsOver() {
        AppLockManager.unlockApp(app)
        AppLockManager.revokeTemporaryUnlock(app)
        val now = SystemClock.elapsedRealtime()
        // Bouncing back right after the unlock (trampoline / second task) is let through...
        assertThat(AppLockManager.resumeIfWithinUnlockDuration(app, 0, now)).isTrue()
        AppLockManager.revokeTemporaryUnlock(app)
        // ...a real return later is not.
        assertThat(
            AppLockManager.resumeIfWithinUnlockDuration(app, 0, now + RelockRules.UNLOCK_GRACE_MS + 1_000L)
        ).isFalse()
        assertThat(AppLockManager.isAppTemporarilyUnlocked(app)).isFalse()
    }

    @Test
    fun screenOff_forgetsEverything_evenUntilScreenOff() {
        AppLockManager.unlockApp(app)
        AppLockManager.onScreenOff()
        val now = SystemClock.elapsedRealtime()
        assertThat(
            AppLockManager.isWithinUnlockDuration(app, AppLockConstants.UNLOCK_UNTIL_SCREEN_OFF_MINUTES, now)
        ).isFalse()
    }

    @Test
    fun untilScreenOff_survivesLeaving() {
        AppLockManager.unlockApp(app)
        AppLockManager.clearTemporarilyUnlockedApp()
        val later = SystemClock.elapsedRealtime() + 120 * minute
        assertThat(
            AppLockManager.resumeIfWithinUnlockDuration(app, AppLockConstants.UNLOCK_UNTIL_SCREEN_OFF_MINUTES, later)
        ).isTrue()
    }
}
