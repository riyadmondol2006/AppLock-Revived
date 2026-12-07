package dev.riyadm.applock.features.applist.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LockEligibilityTest {

    private val self = "dev.riyadm.applock"
    private val launchers = setOf("com.google.android.apps.nexuslauncher")
    private val keyboards = setOf("com.google.android.inputmethod.latin")

    private fun reason(pkg: String) = LockEligibility.blockReason(pkg, self, launchers, keyboards)

    @Test
    fun coreComponents_cantBeLocked() {
        assertThat(reason(self)).isEqualTo(LockBlockReason.SELF)
        assertThat(reason("com.android.systemui")).isEqualTo(LockBlockReason.SYSTEM_UI)
        assertThat(reason("com.google.android.permissioncontroller")).isEqualTo(LockBlockReason.PERMISSION_CONTROLLER)
        assertThat(reason("com.android.permissioncontroller")).isEqualTo(LockBlockReason.PERMISSION_CONTROLLER)
        assertThat(reason("com.google.android.apps.nexuslauncher")).isEqualTo(LockBlockReason.LAUNCHER)
        assertThat(reason("com.google.android.inputmethod.latin")).isEqualTo(LockBlockReason.KEYBOARD)
        assertThat(reason("com.google.android.googlequicksearchbox")).isEqualTo(LockBlockReason.GOOGLE_APP)
        assertThat(reason("com.google.android.gms")).isEqualTo(LockBlockReason.CORE_SYSTEM)
        assertThat(reason("android")).isEqualTo(LockBlockReason.CORE_SYSTEM)
    }

    @Test
    fun requestedSystemApps_canBeLocked() {
        listOf(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.google.android.apps.wallpaper",
            "com.android.wallpaper",
            "com.android.settings",
            "com.google.android.apps.bard",
            "applock.hosted.gemini",
        ).forEach { assertThat(reason(it)).isNull() }
    }

    @Test
    fun blockReasons_onlyListsBlockedPackages() {
        val reasons = LockEligibility.blockReasons(
            listOf(self, "com.android.settings", "com.android.systemui"),
            self,
            launchers,
            keyboards
        )
        assertThat(reasons).containsExactly(
            self, LockBlockReason.SELF,
            "com.android.systemui", LockBlockReason.SYSTEM_UI
        )
    }
}
