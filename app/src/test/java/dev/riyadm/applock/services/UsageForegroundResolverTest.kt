package dev.riyadm.applock.services

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.systemlock.HostedApps
import org.junit.Test

class UsageForegroundResolverTest {

    private val locked = mutableSetOf(BANK)
    private var homeReached = 0
    private var now = 1_000L
    private val resolver = UsageForegroundResolver(OWN, { it in locked }) { homeReached++ }

    /** One query: the resumed activities inside the window, oldest first. */
    private fun query(vararg events: Triple<String, String?, Long>): String? {
        resolver.begin(now)
        events.forEach { (pkg, cls, time) -> resolver.onActivityResumed(pkg, cls, time) }
        return resolver.foregroundPackage()
    }

    private fun resumed(pkg: String, time: Long, cls: String? = "$pkg.MainActivity") = Triple(pkg, cls, time)
    private fun home(time: Long) = Triple(LAUNCHER, AppLockConstants.LAUNCHER_ACTIVITY_CLASS, time)

    @Test
    fun theLastResumedActivityIsInFront() {
        assertThat(query(resumed(CHAT, 100), resumed(BANK, 200))).isEqualTo(BANK)
        assertThat(query()).isNull()
    }

    @Test
    fun ownScreensAndRecentsAreNothingToActOn() {
        assertThat(query(resumed(BANK, 100), resumed(OWN, 200))).isNull()
        val recents = AppLockConstants.KNOWN_RECENTS_CLASSES.first()
        assertThat(query(resumed(BANK, 100), resumed("com.android.systemui", 200, recents))).isNull()
    }

    @Test
    fun goingHomeEndsTheSessionsOnce_notOnEveryPollThatStillSeesTheEvent() {
        assertThat(query(resumed(BANK, 100), home(200))).isNull()
        assertThat(homeReached).isEqualTo(1)

        // The user opens the locked app and unlocks it; the launcher event is still in the window.
        assertThat(query(resumed(BANK, 100), home(200), resumed(BANK, 300))).isEqualTo(BANK)
        assertThat(query(home(200), resumed(BANK, 300))).isEqualTo(BANK)
        assertThat(homeReached).isEqualTo(1)
    }

    @Test
    fun goingHomeAgainEndsTheSessionsAgain() {
        query(home(200))
        query(home(200), resumed(BANK, 300), home(400))
        assertThat(homeReached).isEqualTo(2)
        query(resumed(BANK, 300), home(400))
        assertThat(homeReached).isEqualTo(2)
    }

    @Test
    fun goingHomeStillEndsTheSessionsAfterTheClockWasSetBack() {
        now = 90_000L
        query(home(80_000))
        now = 10_000L
        query(home(9_000))
        assertThat(homeReached).isEqualTo(2)
        query(home(9_000), resumed(BANK, 9_500))
        assertThat(homeReached).isEqualTo(2)
    }

    @Test
    fun aLauncherEventAtTheTimeOfTheAppInFrontIsNotGoingHome() {
        assertThat(query(resumed(BANK, 100), home(100))).isEqualTo(BANK)
        assertThat(homeReached).isEqualTo(0)
    }

    @Test
    fun aLockedAppWinsOverAnotherOneResumedAtTheSameTime() {
        assertThat(query(resumed(BANK, 100), resumed(CHAT, 100))).isEqualTo(BANK)
        assertThat(query(resumed(CHAT, 100), resumed(BANK, 100))).isEqualTo(BANK)
    }

    @Test
    fun aGeminiScreenOfTheGoogleAppStandsForLockedGemini() {
        locked += HostedApps.GEMINI_PACKAGE
        val google = HostedApps.GOOGLE_APP_PACKAGE
        val gemini = "com.google.android.apps.search.assistant.surfaces.voice.robin.main.MainActivity"

        assertThat(query(resumed(google, 100, gemini))).isEqualTo(HostedApps.GEMINI_PACKAGE)
        // An ordinary screen of the Google app afterwards is the Google app again.
        assertThat(query(resumed(google, 100, gemini), resumed(google, 200, "com.google.android.search.SearchActivity")))
            .isEqualTo(google)

        locked -= HostedApps.GEMINI_PACKAGE
        assertThat(query(resumed(google, 100, gemini))).isEqualTo(google)
    }

    private companion object {
        const val OWN = "dev.riyadm.applock"
        const val BANK = "com.example.bank"
        const val CHAT = "com.example.chat"
        const val LAUNCHER = "com.android.launcher3"
    }
}
