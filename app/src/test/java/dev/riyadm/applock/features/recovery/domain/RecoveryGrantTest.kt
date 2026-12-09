package dev.riyadm.applock.features.recovery.domain

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test

class RecoveryGrantTest {

    @After
    fun tearDown() = RecoveryGrant.clear()

    @Test
    fun inactiveUntilGranted() {
        assertThat(RecoveryGrant.isActive(now = 1_000L)).isFalse()
    }

    @Test
    fun activeWithinValidity_thenExpires() {
        RecoveryGrant.grant(now = 5_000L)
        assertThat(RecoveryGrant.isActive(now = 5_000L)).isTrue()
        assertThat(RecoveryGrant.isActive(now = 5_000L + RecoveryGrant.VALIDITY_MS - 1)).isTrue()
        assertThat(RecoveryGrant.isActive(now = 5_000L + RecoveryGrant.VALIDITY_MS)).isFalse()
    }

    @Test
    fun clockBeforeGrant_isNotActive() {
        RecoveryGrant.grant(now = 5_000L)
        assertThat(RecoveryGrant.isActive(now = 4_999L)).isFalse()
    }

    @Test
    fun clear_endsTheGrant() {
        RecoveryGrant.grant(now = 5_000L)
        RecoveryGrant.clear()
        assertThat(RecoveryGrant.isActive(now = 5_001L)).isFalse()
    }
}
