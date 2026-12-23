package dev.riyadm.applock.core.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InAppLockTest {

    private val protectedRoutes = listOf(
        Screen.Main,
        Screen.Settings,
        Screen.SettingsCategory,
        Screen.ChangePassword,
        Screen.RecoveryCode,
        Screen.UnlockHistory,
        Screen.IntruderPhotos,
        Screen.Profiles
    ).map { it.route } + Screen.TrustedNetworks.pattern

    @Test
    fun whileLocked_everyPageIsCovered() {
        val lock = InAppLock(isLocked = true)
        protectedRoutes.forEach { assertThat(lock.mustCover(it)).isTrue() }
    }

    @Test
    fun whileLocked_theLockAndTheRecoveryCodeEntryStay() {
        val lock = InAppLock(isLocked = true)
        assertThat(lock.mustCover(Screen.PasswordOverlay.route)).isFalse()
        assertThat(lock.mustCover(Screen.RecoverCredential.route)).isFalse()
        // Nothing on the back stack yet.
        assertThat(lock.mustCover(null)).isFalse()
    }

    @Test
    fun afterAuthentication_nothingIsCovered() {
        val lock = InAppLock(isLocked = true)
        lock.unlock()
        assertThat(lock.isLocked).isFalse()
        protectedRoutes.forEach { assertThat(lock.mustCover(it)).isFalse() }

        lock.lock()
        protectedRoutes.forEach { assertThat(lock.mustCover(it)).isTrue() }
    }

    @Test
    fun firstSetup_isNeverCovered() {
        // No credential yet, and none is asked for once it has been created on the way.
        val lock = InAppLock(isLocked = false)
        listOf(Screen.AppIntro, Screen.SetPassword, Screen.Main).forEach {
            assertThat(lock.mustCover(it.route)).isFalse()
        }
    }

    @Test
    fun aCorrectRecoveryCode_opensOnlyTheResetScreen() {
        val lock = InAppLock(isLocked = true)
        assertThat(lock.mustCover(Screen.ResetCredential.route)).isTrue()

        lock.allowReset()
        assertThat(lock.mustCover(Screen.ResetCredential.route)).isFalse()
        assertThat(lock.isLocked).isTrue()
        protectedRoutes.forEach { assertThat(lock.mustCover(it)).isTrue() }
    }

    @Test
    fun goingBackToTheLock_endsTheReset() {
        val lock = InAppLock(isLocked = true)
        lock.allowReset()
        lock.lock()
        assertThat(lock.mustCover(Screen.ResetCredential.route)).isTrue()
    }

    @Test
    fun aRotation_keepsAResetThatIsUnderWay() {
        val lock = InAppLock(isLocked = true)
        lock.allowReset()
        val restored = InAppLock(lock.isLocked, lock.isResetAllowed)
        assertThat(restored.mustCover(Screen.ResetCredential.route)).isFalse()
        assertThat(restored.mustCover(Screen.Main.route)).isTrue()
    }
}
