package dev.riyadm.applock.core.trusted

import android.content.Context
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.AppPolicyRepository
import dev.riyadm.applock.data.repository.SecurityLevel
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** "Fingerprint only on trusted Wi-Fi": anywhere else the credential is asked for. */
@RunWith(RobolectricTestRunner::class)
class BiometricOnTrustedWifiTest {

    private lateinit var context: Context
    private var onTrustedWifi = false
    private var profileLevel = SecurityLevel.DEFAULT
    private lateinit var policies: AppPolicyRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        policies = AppPolicyRepository(
            context,
            globalBiometricEnabled = { true },
            globalAutoPrompt = { true },
            profileLevel = { profileLevel },
            biometricAllowedHere = { onTrustedWifi }
        )
    }

    @Test
    fun awayFromTheNetworkOnlyTheCredentialUnlocks() {
        val away = policies.policyFor(APP)
        assertThat(away.allowBiometric).isFalse()
        assertThat(away.allowCredential).isTrue()
        assertThat(away.autoPromptBiometric).isFalse()

        onTrustedWifi = true
        assertThat(policies.policyFor(APP).allowBiometric).isTrue()
        assertThat(policies.policyFor(APP).autoPromptBiometric).isTrue()
    }

    @Test
    fun fingerprintOnlyAppsAskForTheCredentialAway() {
        policies.setLevel(APP, SecurityLevel.BIOMETRIC_ONLY)
        val away = policies.policyFor(APP)
        assertThat(away.allowBiometric).isFalse()
        assertThat(away.allowCredential).isTrue()

        onTrustedWifi = true
        assertThat(policies.policyFor(APP).allowCredential).isFalse()
    }

    @Test
    fun twoStepStillAsksForBothAway() {
        policies.setLevel(APP, SecurityLevel.TWO_STEP)
        assertThat(policies.policyFor(APP).requireBoth).isTrue()
        assertThat(policies.policyFor(APP).allowBiometric).isTrue()
    }

    @Test
    fun appLockItselfFollowsTheRuleToo() {
        assertThat(policies.policyFor(context.packageName).allowBiometric).isFalse()
        profileLevel = SecurityLevel.BIOMETRIC_ONLY
        assertThat(policies.policyFor(context.packageName).allowBiometric).isFalse()
        assertThat(policies.policyFor(context.packageName).allowCredential).isTrue()
    }

    @Test
    fun whileNothingFollowsTheConnectionTheCredentialIsAskedFor() {
        val repository = AppLockRepository(context)
        repository.setBiometricAuthEnabled(true)
        assertThat(repository.policyFor(APP).allowBiometric).isTrue()

        val settings = TrustedNetworkSettings(context)
        assertThat(settings.isBiometricLimited()).isFalse()
        settings.setBiometricLimited(true)
        assertThat(TrustedNetworkMonitor.mayUseBiometrics()).isFalse()
        assertThat(repository.policyFor(APP).allowBiometric).isFalse()
    }

    private companion object {
        const val APP = "com.example.notes"
    }
}
