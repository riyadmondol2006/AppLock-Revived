package dev.riyadm.applock.data.repository

import android.content.Context
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.utils.SecurityUtils
import dev.riyadm.applock.features.recovery.domain.RecoveryCode
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RecoveryCodeStorageTest {

    private lateinit var context: Context
    private lateinit var repo: AppLockRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        repo = AppLockRepository(context)
    }

    private fun storedHash(): String? =
        context.getSharedPreferences("app_lock_prefs", Context.MODE_PRIVATE)
            .getString("recovery_code_hash", null)

    @Test
    fun noCodeByDefault() {
        assertThat(repo.hasRecoveryCode()).isFalse()
        assertThat(repo.verifyRecoveryCode("ABCD-EFGH-JKMN-PQRS")).isFalse()
    }

    @Test
    fun createdCode_verifiesAndOnlyItsHashIsStored() {
        val code = repo.createRecoveryCode()
        assertThat(RecoveryCode.isWellFormed(code)).isTrue()
        assertThat(repo.hasRecoveryCode()).isTrue()
        assertThat(repo.verifyRecoveryCode(code)).isTrue()
        assertThat(repo.verifyRecoveryCode(RecoveryCode.format(code).lowercase())).isTrue()

        val hash = storedHash()!!
        assertThat(SecurityUtils.isPbkdf2Hash(hash)).isTrue()
        assertThat(hash).doesNotContain(code)
    }

    @Test
    fun newCode_invalidatesTheOldOne() {
        val first = repo.createRecoveryCode()
        val second = repo.createRecoveryCode()
        assertThat(second).isNotEqualTo(first)
        assertThat(repo.verifyRecoveryCode(first)).isFalse()
        assertThat(repo.verifyRecoveryCode(second)).isTrue()
    }

    @Test
    fun codeIsSeparateFromTheCredential() {
        repo.setPassword("1234")
        val code = repo.createRecoveryCode()
        assertThat(repo.validatePassword(code)).isFalse()
        assertThat(repo.verifyRecoveryCode("1234")).isFalse()
        repo.setPassword("5678")
        assertThat(repo.verifyRecoveryCode(code)).isTrue()
    }

    @Test
    fun backup_neverContainsTheCodeOrItsHash() {
        val code = repo.createRecoveryCode()
        val hash = storedHash()!!
        val backup = BackupRepository(context, repo)

        assertThat(repo.exportSettings().keys.none { it.contains("recovery") }).isTrue()
        val text = backup.exportToString()
        assertThat(text).doesNotContain("recovery")
        assertThat(text).doesNotContain(hash.split(":")[3])
        assertThat(text).doesNotContain(code)
    }

    @Test
    fun backupImport_cannotPlantACode() {
        val planted = RecoveryCode.generate()
        val applied = repo.importSettings(
            mapOf("recovery_code_hash" to RecoveryCode.hash(planted), "recovery_code_prompt_dismissed" to true)
        )
        assertThat(applied).isEqualTo(0)
        assertThat(repo.hasRecoveryCode()).isFalse()
        assertThat(repo.verifyRecoveryCode(planted)).isFalse()
    }

    @Test
    fun wrongCodes_countTowardsTheLockout() {
        repeat(repo.getMaxFailedAttempts()) {
            repo.recordUnlockAttempt(context.packageName, false, UnlockLogRepository.Method.RECOVERY_CODE)
        }
        assertThat(repo.getRemainingLockoutMs()).isGreaterThan(0L)
    }

    @Test
    fun promptDismissal_isRemembered() {
        assertThat(repo.isRecoveryPromptDismissed()).isFalse()
        repo.setRecoveryPromptDismissed(true)
        assertThat(AppLockRepository(context).isRecoveryPromptDismissed()).isTrue()
    }

    @Test
    fun invisiblePattern_defaultsOffAndIsBackedUp() {
        assertThat(repo.isInvisiblePatternEnabled()).isFalse()
        repo.setInvisiblePatternEnabled(true)
        assertThat(repo.exportSettings()["invisible_pattern"]).isEqualTo(true)

        repo.setInvisiblePatternEnabled(false)
        assertThat(repo.importSettings(mapOf("invisible_pattern" to true))).isEqualTo(1)
        assertThat(repo.isInvisiblePatternEnabled()).isTrue()
        // Wrongly typed values are ignored.
        assertThat(repo.importSettings(mapOf("invisible_pattern" to "false"))).isEqualTo(0)
        assertThat(repo.isInvisiblePatternEnabled()).isTrue()
    }
}
