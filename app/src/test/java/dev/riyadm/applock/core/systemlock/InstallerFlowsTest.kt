package dev.riyadm.applock.core.systemlock

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InstallerFlowsTest {

    @Test
    fun installActivities_areRecognised() {
        listOf(
            "com.android.packageinstaller.InstallStart",
            "com.android.packageinstaller.InstallStaging",
            "com.android.packageinstaller.PackageInstallerActivity",
            "com.android.packageinstaller.InstallInstalling",
            "com.android.packageinstaller.InstallSuccess",
            "com.android.packageinstaller.v2.ui.InstallLaunch",
        ).forEach {
            assertThat(InstallerFlows.isInstallActivity(it)).isTrue()
            assertThat(InstallerFlows.isUninstallActivity(it)).isFalse()
            assertThat(InstallerFlows.isUninstallDialog(it)).isFalse()
        }
    }

    @Test
    fun uninstallActivities_areRecognised() {
        listOf(
            "com.android.packageinstaller.UninstallerActivity",
            "com.android.packageinstaller.UninstallUninstalling",
            "com.android.packageinstaller.v2.ui.UninstallLaunch",
        ).forEach {
            assertThat(InstallerFlows.isUninstallActivity(it)).isTrue()
            assertThat(InstallerFlows.isInstallActivity(it)).isFalse()
            assertThat(InstallerFlows.isUninstallDialog(it)).isTrue()
        }
    }

    @Test
    fun unknownFlow_isStillTreatedAsUninstall() {
        assertThat(InstallerFlows.isUninstallDialog(null)).isTrue()
        assertThat(InstallerFlows.isUninstallDialog("android.app.AlertDialog")).isTrue()
        assertThat(InstallerFlows.isUninstallDialog("com.example.InstallActivity")).isTrue()
    }

    @Test
    fun installerPackages() {
        assertThat(InstallerFlows.isInstallerPackage("com.google.android.packageinstaller")).isTrue()
        assertThat(InstallerFlows.isInstallerPackage("com.android.packageinstaller")).isTrue()
        assertThat(InstallerFlows.isInstallerPackage("com.android.settings")).isFalse()
        assertThat(InstallerFlows.isInstallerPackage(null)).isFalse()
    }

    @Test
    fun selfUpdateGrace_onlyRightAfterARealUpdate() {
        val installed = 1_000L
        val updated = 10_000_000L
        assertThat(SelfUpdateGrace.isWithinGrace(updated + 5_000, installed, updated)).isTrue()
        assertThat(SelfUpdateGrace.isWithinGrace(updated + SelfUpdateGrace.WINDOW_MS + 1, installed, updated)).isFalse()
        // First install, not an update.
        assertThat(SelfUpdateGrace.isWithinGrace(installed + 5_000, installed, installed)).isFalse()
        // Clock went backwards.
        assertThat(SelfUpdateGrace.isWithinGrace(updated - 1, installed, updated)).isFalse()
    }
}
