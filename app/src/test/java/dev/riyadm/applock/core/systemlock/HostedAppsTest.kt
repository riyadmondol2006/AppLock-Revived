package dev.riyadm.applock.core.systemlock

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.systemlock.HostedApps.GEMINI_IN_GOOGLE_APP_KEY
import dev.riyadm.applock.core.systemlock.HostedApps.GEMINI_PACKAGE
import dev.riyadm.applock.core.systemlock.HostedApps.GOOGLE_APP_PACKAGE
import org.junit.Test

class HostedAppsTest {

    private val geminiActivities = listOf(
        "com.google.android.apps.search.assistant.surfaces.voice.robin.ui.RobinActivity",
        "com.google.android.apps.search.assistant.surfaces.voice.robin.main.MainActivity",
        "com.google.android.apps.search.assistant.surfaces.voice.deeplinks.handlers.gateway.impl.GeminiGatewayActivity",
        "com.google.android.apps.bard.shellapp.BardEntryPointActivity",
    )

    private val ordinaryGoogleAppClasses = listOf(
        "com.google.android.apps.search.googleapp.activity.GoogleAppActivity",
        "com.google.android.apps.gsa.searchnow.SearchNowActivity",
        "com.google.android.apps.gsa.velour.dynamichosts.TransparentVelvetDynamicHostActivity",
        "com.google.android.apps.search.lens.LensActivity",
        "android.widget.FrameLayout",
        "android.app.Dialog",
    )

    @Test
    fun geminiClasses_match() {
        geminiActivities.forEach { assertThat(HostedApps.isGeminiClass(it)).isTrue() }
    }

    @Test
    fun ordinaryGoogleAppClasses_doNotMatch() {
        ordinaryGoogleAppClasses.forEach { assertThat(HostedApps.isGeminiClass(it)).isFalse() }
        assertThat(HostedApps.isGeminiClass(null)).isFalse()
        assertThat(HostedApps.isGeminiClass("")).isFalse()
    }

    @Test
    fun markerOutsideGooglePackages_doesNotMatch() {
        assertThat(HostedApps.isGeminiClass("org.example.GeminiActivity")).isFalse()
        assertThat(HostedApps.isGeminiClass("android.view.RobinView")).isFalse()
    }

    @Test
    fun nestedClassName_isMatchedBySimpleName() {
        assertThat(HostedApps.isGeminiClass("com.google.android.apps.search.Outer\$GeminiPane")).isTrue()
    }

    @Test
    fun lockTarget_prefersInstalledGeminiPackage() {
        val locked = setOf(GEMINI_PACKAGE, GEMINI_IN_GOOGLE_APP_KEY)
        assertThat(HostedApps.lockTargetFor(GOOGLE_APP_PACKAGE, geminiActivities[0], locked::contains))
            .isEqualTo(GEMINI_PACKAGE)
    }

    @Test
    fun lockTarget_fallsBackToPseudoPackage() {
        val locked = setOf(GEMINI_IN_GOOGLE_APP_KEY)
        assertThat(HostedApps.lockTargetFor(GOOGLE_APP_PACKAGE, geminiActivities[2], locked::contains))
            .isEqualTo(GEMINI_IN_GOOGLE_APP_KEY)
    }

    @Test
    fun lockTarget_isNullWhenGeminiIsNotLocked() {
        assertThat(HostedApps.lockTargetFor(GOOGLE_APP_PACKAGE, geminiActivities[0]) { false }).isNull()
    }

    @Test
    fun lockTarget_isNullForOrdinaryGoogleAppScreens() {
        val locked = setOf(GEMINI_PACKAGE, GEMINI_IN_GOOGLE_APP_KEY)
        ordinaryGoogleAppClasses.forEach {
            assertThat(HostedApps.lockTargetFor(GOOGLE_APP_PACKAGE, it, locked::contains)).isNull()
        }
    }

    @Test
    fun lockTarget_onlyForTheHostPackage() {
        val locked = setOf(GEMINI_PACKAGE)
        assertThat(HostedApps.lockTargetFor("com.example.app", geminiActivities[0], locked::contains)).isNull()
        assertThat(HostedApps.lockTargetFor(null, geminiActivities[0], locked::contains)).isNull()
    }

    @Test
    fun mentionsGemini_isCaseInsensitiveAndNullSafe() {
        assertThat(HostedApps.mentionsGemini(listOf(null, "Ask Gemini"))).isTrue()
        assertThat(HostedApps.mentionsGemini(listOf("GEMINI"))).isTrue()
        assertThat(HostedApps.mentionsGemini(listOf("Search", null))).isFalse()
        assertThat(HostedApps.mentionsGemini(emptyList())).isFalse()
    }

    @Test
    fun hostedKey_isOnlyThePseudoPackage() {
        assertThat(HostedApps.isHostedKey(GEMINI_IN_GOOGLE_APP_KEY)).isTrue()
        assertThat(HostedApps.isHostedKey(GEMINI_PACKAGE)).isFalse()
        assertThat(HostedApps.isHostPackage(GOOGLE_APP_PACKAGE)).isTrue()
        assertThat(HostedApps.isHostPackage(GEMINI_PACKAGE)).isFalse()
    }

    @Test
    fun pseudoEntry_offeredOnlyWithoutTheGeminiApp() {
        assertThat(HostedApps.shouldOfferGeminiInGoogleApp(true, false, true, false)).isTrue()
        assertThat(HostedApps.shouldOfferGeminiInGoogleApp(true, true, true, false)).isFalse()
        assertThat(HostedApps.shouldOfferGeminiInGoogleApp(false, false, true, false)).isFalse()
        assertThat(HostedApps.shouldOfferGeminiInGoogleApp(true, false, false, false)).isFalse()
        // Once locked it stays listed so it can be unlocked.
        assertThat(HostedApps.shouldOfferGeminiInGoogleApp(true, true, false, true)).isTrue()
    }
}
