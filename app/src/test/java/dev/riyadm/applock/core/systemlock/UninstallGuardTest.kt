package dev.riyadm.applock.core.systemlock

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UninstallGuardTest {

    private val installer = "com.google.android.packageinstaller"

    private val uninstallActivities = listOf(
        "com.android.packageinstaller.UninstallerActivity",
        "com.android.packageinstaller.UninstallUninstalling",
        "com.android.packageinstaller.v2.ui.UninstallLaunch",
    )

    private val installActivities = listOf(
        "com.android.packageinstaller.InstallStart",
        "com.android.packageinstaller.PackageInstallerActivity",
        "com.android.packageinstaller.InstallInstalling",
        "com.android.packageinstaller.v2.ui.InstallLaunch",
    )

    private fun guard(
        lastActivity: String?,
        enabled: Boolean = true,
        windowPackage: String? = installer,
        installerLocked: Boolean = false,
        selfProtected: Boolean = false,
    ) = InstallerFlows.shouldGuardUninstall(enabled, windowPackage, lastActivity, installerLocked, selfProtected)

    @Test
    fun uninstallDialog_ofAnyApp_asks() {
        uninstallActivities.forEach { assertThat(guard(it)).isTrue() }
        assertThat(guard(uninstallActivities[0], windowPackage = "com.android.packageinstaller")).isTrue()
    }

    @Test
    fun installAndUpdateDialogs_neverAsk() {
        installActivities.forEach { assertThat(guard(it)).isFalse() }
    }

    @Test
    fun unknownFlow_doesNotAsk() {
        // Anti-uninstall blocks unknown flows; this convenience lock must not get in the way of installs.
        assertThat(guard(null)).isFalse()
        assertThat(guard("android.app.AlertDialog")).isFalse()
        assertThat(guard("com.example.UninstallActivity")).isFalse()
    }

    @Test
    fun onlyTheInstallersWindowsCount() {
        assertThat(guard(uninstallActivities[0], windowPackage = "com.android.settings")).isFalse()
        assertThat(guard(uninstallActivities[0], windowPackage = "com.android.vending")).isFalse()
        assertThat(guard(uninstallActivities[0], windowPackage = null)).isFalse()
    }

    @Test
    fun settingOff_doesNotAsk() {
        assertThat(guard(uninstallActivities[0], enabled = false)).isFalse()
    }

    @Test
    fun lockedPackageInstaller_isNotAskedTwice() {
        assertThat(guard(uninstallActivities[0], installerLocked = true)).isFalse()
    }

    @Test
    fun antiUninstallClosingTheDialog_winsOverTheLock() {
        assertThat(guard(uninstallActivities[0], selfProtected = true)).isFalse()
    }

    @Test
    fun uninstallKey_isAPseudoPackageGuardedOnlyWithItsToggleAndAccessibility() {
        val key = SystemComponents.UNINSTALL_KEY
        assertThat(SystemComponents.isPseudoPackage(key)).isTrue()
        assertThat(SystemComponents.isPickerPackage(key)).isFalse()
        assertThat(SystemComponents.isGuarded(key, false, false, accessibilityBackend = true, lockUninstall = true)).isTrue()
        assertThat(SystemComponents.isGuarded(key, false, false, accessibilityBackend = false, lockUninstall = true)).isFalse()
        assertThat(SystemComponents.isGuarded(key, true, true, accessibilityBackend = true, lockUninstall = false)).isFalse()
        // The uninstall toggle never locks anything else.
        assertThat(SystemComponents.isGuarded(installer, false, false, accessibilityBackend = true, lockUninstall = true)).isFalse()
        assertThat(
            SystemComponents.isGuarded(SystemComponents.QUICK_SETTINGS_KEY, false, false, true, lockUninstall = true)
        ).isFalse()
    }
}
