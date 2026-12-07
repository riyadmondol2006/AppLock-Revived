package dev.riyadm.applock.services

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RelockRulesTest {

    private val minute = 60_000L
    private val screenOff = AppLockConstants.UNLOCK_UNTIL_SCREEN_OFF_MINUTES

    // --- mayReturnWithoutAuth -------------------------------------------------------------------

    @Test
    fun neverUnlocked_alwaysAuthenticates() {
        assertThat(RelockRules.mayReturnWithoutAuth(null, null, 5, 1_000L)).isFalse()
        assertThat(RelockRules.mayReturnWithoutAuth(0L, null, screenOff, 1_000L)).isFalse()
    }

    @Test
    fun countdownStartsWhenTheAppIsLeft_notAtUnlock() {
        val unlockedAt = 1_000_000L
        // Used for 10 minutes with a 1 minute duration, then left.
        val leftAt = unlockedAt + 10 * minute
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 1, leftAt + 30_000L)).isTrue()
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 1, leftAt + minute - 1)).isTrue()
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 1, leftAt + minute)).isFalse()
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 1, leftAt + 5 * minute)).isFalse()
    }

    @Test
    fun missingExitTime_fallsBackToTheUnlockTime() {
        val unlockedAt = 1_000_000L
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, null, 5, unlockedAt + 4 * minute)).isTrue()
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, null, 5, unlockedAt + 5 * minute)).isFalse()
    }

    @Test
    fun immediately_locksOnReturnAfterTheGrace() {
        val unlockedAt = 1_000_000L
        val leftAt = unlockedAt + 10_000L
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 0, leftAt + 1)).isFalse()
    }

    @Test
    fun graceAfterUnlock_coversTrampolinesEvenWithImmediately() {
        val unlockedAt = 1_000_000L
        // The app bounced through a splash / second task right after the unlock.
        val leftAt = unlockedAt + 200L
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 0, unlockedAt + 800L)).isTrue()
        assertThat(
            RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 0, unlockedAt + RelockRules.UNLOCK_GRACE_MS)
        ).isTrue()
        assertThat(
            RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 0, unlockedAt + RelockRules.UNLOCK_GRACE_MS + 1)
        ).isFalse()
    }

    @Test
    fun graceIsShort() {
        assertThat(RelockRules.UNLOCK_GRACE_MS).isAtLeast(1_000L)
        assertThat(RelockRules.UNLOCK_GRACE_MS).isAtMost(2_000L)
    }

    @Test
    fun untilScreenOff_neverExpires() {
        val unlockedAt = 1_000_000L
        val leftAt = unlockedAt + minute
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, screenOff, leftAt + 1_000 * minute)).isTrue()
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, Int.MAX_VALUE, leftAt + 1_000 * minute)).isTrue()
    }

    @Test
    fun clockGoingBackwards_doesNotUnlock() {
        val unlockedAt = 1_000_000L
        val leftAt = unlockedAt + 10_000L
        assertThat(RelockRules.mayReturnWithoutAuth(unlockedAt, leftAt, 5, unlockedAt - 10_000L)).isFalse()
    }

    // --- effectiveMinutes -----------------------------------------------------------------------

    @Test
    fun appRuleWins_thenProfile_thenGlobal() {
        assertThat(RelockRules.effectiveMinutes(appRule = 0, profileOverride = 15, global = 5)).isEqualTo(0)
        assertThat(RelockRules.effectiveMinutes(appRule = Int.MAX_VALUE, profileOverride = 0, global = 0))
            .isEqualTo(Int.MAX_VALUE)
        assertThat(RelockRules.effectiveMinutes(appRule = null, profileOverride = 15, global = 5)).isEqualTo(15)
        assertThat(RelockRules.effectiveMinutes(appRule = null, profileOverride = null, global = 5)).isEqualTo(5)
    }

    // --- transient windows / sessionsToEnd ------------------------------------------------------

    @Test
    fun transientSystemWindows() {
        listOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.intentresolver",
            "com.android.systemui",
            "android",
            "com.google.android.documentsui",
            "com.google.android.providers.media.module",
        ).forEach { assertThat(RelockRules.isTransientSystemPackage(it)).isTrue() }
        assertThat(RelockRules.isTransientSystemPackage("com.google.android.inputmethod.latin")).isFalse()
        assertThat(
            RelockRules.isTransientSystemPackage(
                "com.google.android.inputmethod.latin",
                setOf("com.google.android.inputmethod.latin")
            )
        ).isTrue()
        assertThat(RelockRules.isTransientSystemPackage("com.android.chrome")).isFalse()
        assertThat(RelockRules.isTransientSystemPackage("com.google.android.apps.nexuslauncher")).isFalse()
    }

    private val transient: (String) -> Boolean = { RelockRules.isTransientSystemPackage(it) }

    @Test
    fun permissionDialogOnTop_endsNothing() {
        val ended = RelockRules.sessionsToEnd(
            setOf("com.bank"),
            listOf("com.android.permissioncontroller"),
            transient
        )
        assertThat(ended).isEmpty()
    }

    @Test
    fun anotherAppReplacingIt_endsTheSession() {
        val ended = RelockRules.sessionsToEnd(
            setOf("com.bank", "com.chat"),
            listOf("com.chat", "com.android.systemui"),
            transient
        )
        assertThat(ended).containsExactly("com.bank")
    }

    @Test
    fun appStillVisible_keepsItsSession() {
        val ended = RelockRules.sessionsToEnd(
            setOf("com.bank"),
            listOf("com.android.intentresolver", "com.bank"),
            transient
        )
        assertThat(ended).isEmpty()
    }

    @Test
    fun nothingVisible_endsEverything() {
        assertThat(RelockRules.sessionsToEnd(setOf("com.bank"), emptyList(), transient))
            .containsExactly("com.bank")
        assertThat(RelockRules.sessionsToEnd(emptySet(), listOf("com.chat"), transient)).isEmpty()
    }
}
