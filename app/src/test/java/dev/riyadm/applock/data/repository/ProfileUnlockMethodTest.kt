package dev.riyadm.applock.data.repository

import android.content.Context
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.features.lockscreen.domain.PolicyUnlockGate
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Each profile can have its own unlock method (#13). */
@RunWith(RobolectricTestRunner::class)
class ProfileUnlockMethodTest {

    private lateinit var context: Context
    private lateinit var repo: AppLockRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        repo = AppLockRepository(context)
        repo.setBiometricAuthEnabled(true)
    }

    private fun setMethod(level: SecurityLevel) =
        repo.profiles.setSecurityLevel(LockProfilesRepository.ID_HOME, level)

    @Test
    fun withoutOneTheBiometricSettingsCount() {
        val policy = repo.policyFor(APP)
        assertThat(policy.allowBiometric).isTrue()
        assertThat(policy.allowCredential).isTrue()
    }

    @Test
    fun theActiveProfileDecides_andSwitchingChangesIt() {
        setMethod(SecurityLevel.CREDENTIAL_ONLY)
        repo.profiles.setSecurityLevel(LockProfilesRepository.ID_WORK, SecurityLevel.BIOMETRIC_ONLY)
        assertThat(repo.policyFor(APP).allowBiometric).isFalse()

        repo.switchProfile(LockProfilesRepository.ID_WORK)
        assertThat(repo.policyFor(APP).allowBiometric).isTrue()
        assertThat(repo.policyFor(APP).allowCredential).isFalse()

        repo.switchProfile(LockProfilesRepository.ID_GUEST)
        assertThat(repo.policyFor(APP).level).isEqualTo(SecurityLevel.DEFAULT)
    }

    @Test
    fun anAppsOwnMethodWins() {
        setMethod(SecurityLevel.CREDENTIAL_ONLY)
        repo.appPolicies.setLevel(APP, SecurityLevel.TWO_STEP)
        assertThat(repo.policyFor(APP).requireBoth).isTrue()
    }

    @Test
    fun appLocksOwnScreenFollowsTheProfile_butNeverAsksForBoth() {
        setMethod(SecurityLevel.CREDENTIAL_ONLY)
        assertThat(repo.policyFor(context.packageName).allowBiometric).isFalse()
        setMethod(SecurityLevel.TWO_STEP)
        assertThat(repo.policyFor(APP).requireBoth).isTrue()
        assertThat(repo.policyFor(context.packageName).requireBoth).isFalse()
        assertThat(repo.policyFor(context.packageName).allowBiometric).isFalse()
        assertThat(repo.policyFor(context.packageName).allowCredential).isTrue()
    }

    @Test
    fun biometricOnlyAsksForAFingerFirstInAppLock_butTheCredentialOpensItToo() {
        setMethod(SecurityLevel.BIOMETRIC_ONLY)
        assertThat(repo.policyFor(APP).allowCredential).isFalse()

        val gate = PolicyUnlockGate(repo.policyFor(context.packageName))
        assertThat(gate.shouldAutoPromptBiometric).isTrue()
        assertThat(gate.showCredentialInput).isTrue()
        assertThat(gate.onCredentialSucceeded()).isTrue()
        // The prompt offers the credential instead of "Cancel".
        assertThat(gate.policy.biometricFirst).isFalse()
    }

    @Test
    fun appLockTakesTheCredentialWithEveryMethod() {
        SecurityLevel.entries.forEach { level ->
            setMethod(level)
            val policy = repo.policyFor(context.packageName)
            assertThat(policy.allowCredential).isTrue()
            assertThat(policy.requireBoth).isFalse()
        }
    }

    @Test
    fun itIsStoredCopiedToNewProfilesAndInTheBackup() {
        setMethod(SecurityLevel.CREDENTIAL_ONLY)
        assertThat(repo.profiles.create("Night").securityLevel).isEqualTo(SecurityLevel.CREDENTIAL_ONLY)
        assertThat(LockProfilesRepository(context).activeSecurityLevel()).isEqualTo(SecurityLevel.CREDENTIAL_ONLY)

        val backup = BackupRepository(context, repo)
        val text = backup.exportToString()
        setMethod(SecurityLevel.DEFAULT)
        backup.importFromString(text)
        assertThat(repo.profiles.activeSecurityLevel()).isEqualTo(SecurityLevel.CREDENTIAL_ONLY)
        // An older or damaged file means the default, never an error.
        backup.importFromString(text.replace("CREDENTIAL_ONLY", "SOMETHING"))
        assertThat(repo.profiles.activeSecurityLevel()).isEqualTo(SecurityLevel.DEFAULT)
    }

    private companion object {
        const val APP = "com.example.app"
    }
}
