package dev.riyadm.applock.data.repository

import android.content.Context
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.pause.PauseWindow
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PauseAndUninstallSettingsTest {

    private lateinit var repo: PreferencesRepository

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        repo = PreferencesRepository(context)
    }

    @Test
    fun uninstallGuard_isOffByDefaultAndBackedUp() {
        assertThat(repo.isLockUninstallEnabled()).isFalse()
        repo.setLockUninstallEnabled(true)
        assertThat(repo.exportSettings()["lock_uninstall_dialogs"]).isEqualTo(true)

        repo.setLockUninstallEnabled(false)
        repo.importSettings(mapOf("lock_uninstall_dialogs" to true))
        assertThat(repo.isLockUninstallEnabled()).isTrue()
        repo.importSettings(mapOf("lock_uninstall_dialogs" to "yes"))
        assertThat(repo.isLockUninstallEnabled()).isTrue()
    }

    @Test
    fun pause_roundTripsAndIsNeverBackedUp() {
        assertThat(repo.getProtectionPause()).isNull()
        val pause = PauseWindow(untilWallMs = 2_000_000L, untilElapsedMs = 900_000L, bootCount = 7)
        repo.setProtectionPause(pause)
        assertThat(repo.getProtectionPause()).isEqualTo(pause)
        assertThat(repo.exportSettings().keys.none { it.startsWith("protection_pause") }).isTrue()

        repo.clearProtectionPause()
        assertThat(repo.getProtectionPause()).isNull()
    }

    @Test
    fun importingAPause_isIgnored() {
        repo.importSettings(mapOf("protection_pause_until" to 5_000_000L))
        assertThat(repo.getProtectionPause()).isNull()
    }
}
