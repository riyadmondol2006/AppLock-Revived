package dev.riyadm.applock.services

import android.content.Context
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.pause.PauseWindow
import dev.riyadm.applock.core.pause.ProtectionPause
import dev.riyadm.applock.core.systemlock.SystemComponents
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.BackendImplementation
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class LockConfigPauseTest {

    private lateinit var context: Context
    private lateinit var repo: AppLockRepository
    private lateinit var config: LockConfig
    private var expiries = 0

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        repo = AppLockRepository(context)
        expiries = 0
        config = LockConfig(context, repo, onPauseExpired = {
            expiries++
            repo.clearProtectionPause()
        })
    }

    @Test
    fun timedPause_turnsProtectionOffUntilItEnds() {
        assertThat(config.protectEnabled).isTrue()

        repo.setProtectionPause(PauseWindow.start(5, ProtectionPause.clock(context)))
        ShadowLooper.idleMainLooper()
        assertThat(config.isPaused()).isTrue()
        assertThat(config.protectEnabled).isFalse()
        assertThat(repo.getProtectionPauseRemainingMs()).isGreaterThan(0L)

        ShadowLooper.idleMainLooper(4, TimeUnit.MINUTES)
        assertThat(config.protectEnabled).isFalse()
        assertThat(expiries).isEqualTo(0)

        ShadowLooper.idleMainLooper(1, TimeUnit.MINUTES)
        assertThat(expiries).isEqualTo(1)
        assertThat(config.isPaused()).isFalse()
        assertThat(config.protectEnabled).isTrue()
        assertThat(repo.getProtectionPause()).isNull()
    }

    @Test
    fun resumingEarly_cancelsTheExpiryCallback() {
        repo.setProtectionPause(PauseWindow.start(15, ProtectionPause.clock(context)))
        ShadowLooper.idleMainLooper()
        assertThat(config.protectEnabled).isFalse()

        repo.clearProtectionPause()
        ShadowLooper.idleMainLooper()
        assertThat(config.protectEnabled).isTrue()

        ShadowLooper.idleMainLooper(20, TimeUnit.MINUTES)
        assertThat(expiries).isEqualTo(0)
    }

    @Test
    fun pauseEndingWhileProtectionIsSwitchedOff_keepsItOff() {
        repo.setProtectEnabled(false)
        repo.setProtectionPause(PauseWindow.start(5, ProtectionPause.clock(context)))
        ShadowLooper.idleMainLooper(6, TimeUnit.MINUTES)
        assertThat(config.protectEnabled).isFalse()
    }

    @Test
    fun listenersHearAboutThePause() {
        var calls = 0
        config.addListener { calls++ }
        repo.setProtectionPause(PauseWindow.start(5, ProtectionPause.clock(context)))
        ShadowLooper.idleMainLooper()
        assertThat(calls).isAtLeast(1)
    }

    @Test
    fun uninstallGuard_followsItsSettingAndNeedsAccessibility() {
        val key = SystemComponents.UNINSTALL_KEY
        assertThat(config.isLocked(key)).isFalse()

        repo.setLockUninstallEnabled(true)
        ShadowLooper.idleMainLooper()
        assertThat(config.lockUninstall).isTrue()
        assertThat(config.isLocked(key)).isTrue()
        // Polling backends can't see the dialog, so it gives them nothing to poll for.
        assertThat(config.hasLockedApps()).isFalse()

        repo.setBackendImplementation(BackendImplementation.USAGE_STATS)
        ShadowLooper.idleMainLooper()
        assertThat(config.isLocked(key)).isFalse()
    }
}
