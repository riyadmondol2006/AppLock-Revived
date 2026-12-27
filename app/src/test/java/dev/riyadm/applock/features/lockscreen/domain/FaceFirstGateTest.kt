package dev.riyadm.applock.features.lockscreen.domain

import androidx.biometric.BiometricPrompt
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.data.repository.AppLockPolicy
import dev.riyadm.applock.data.repository.AppPolicyRepository
import dev.riyadm.applock.data.repository.SecurityLevel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** "Face, then fingerprint" */
@RunWith(RobolectricTestRunner::class)
class FaceFirstGateTest {

    private fun policy(level: SecurityLevel): AppLockPolicy = AppPolicyRepository(
        RuntimeEnvironment.getApplication(),
        globalBiometricEnabled = { true },
        globalAutoPrompt = { true },
        profileLevel = { level },
        faceCheckEnabled = { true }
    ).policyFor("com.example.notes")

    @Test
    fun aFingerprintWithoutTheFaceDoesntUnlock() {
        val gate = PolicyUnlockGate(policy(SecurityLevel.DEFAULT))
        assertThat(gate.needsFace).isTrue()
        assertThat(gate.onBiometricSucceeded()).isFalse()
        assertThat(gate.isSatisfied).isFalse()

        gate.onFacePassed()
        assertThat(gate.needsFace).isFalse()
        assertThat(gate.isSatisfied).isFalse()
        assertThat(gate.onBiometricSucceeded()).isTrue()
    }

    @Test
    fun aFaceOnlyCountsForOneTry() {
        val gate = PolicyUnlockGate(policy(SecurityLevel.DEFAULT))
        gate.onFacePassed()
        gate.onBiometricError(BiometricPrompt.ERROR_USER_CANCELED)
        assertThat(gate.needsFace).isTrue()
        assertThat(gate.onBiometricSucceeded()).isFalse()
    }

    @Test
    fun theCredentialStillUnlocksOnItsOwn() {
        assertThat(PolicyUnlockGate(policy(SecurityLevel.DEFAULT)).onCredentialSucceeded()).isTrue()
    }

    @Test
    fun fingerprintOnlyAppsOfferTheCredentialOnlyOnceTheFaceCheckFailed() {
        val gate = PolicyUnlockGate(policy(SecurityLevel.BIOMETRIC_ONLY))
        assertThat(gate.policy.requireFace).isTrue()
        gate.onBiometricError(BiometricPrompt.ERROR_NEGATIVE_BUTTON)
        assertThat(gate.showCredentialInput).isFalse()
        gate.onBiometricError(PolicyUnlockGate.ERROR_FACE_CHECK)
        assertThat(gate.showCredentialInput).isTrue()
        assertThat(gate.onCredentialSucceeded()).isTrue()
    }

    @Test
    fun twoStepAndCredentialOnlyDontAskForTheFace() {
        assertThat(policy(SecurityLevel.TWO_STEP).requireFace).isFalse()
        assertThat(policy(SecurityLevel.CREDENTIAL_ONLY).requireFace).isFalse()
    }

    @Test
    fun ifTheFaceCantBeCheckedTheFingerprintIsNotOffered() {
        for (level in listOf(SecurityLevel.DEFAULT, SecurityLevel.BIOMETRIC_ONLY)) {
            val resolved = policy(level).resolve(biometricAvailable = true, faceAvailable = false)
            assertThat(resolved.allowBiometric).isFalse()
            assertThat(resolved.allowCredential).isTrue()
            val gate = PolicyUnlockGate(resolved)
            gate.onFacePassed()
            assertThat(gate.onBiometricSucceeded()).isFalse()
        }
        assertThat(policy(SecurityLevel.DEFAULT).resolve(true, faceAvailable = true).allowBiometric).isTrue()
    }
}
