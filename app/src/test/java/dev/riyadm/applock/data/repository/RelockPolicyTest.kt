package dev.riyadm.applock.data.repository

import android.content.Context
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RelockPolicyTest {

    private lateinit var context: Context
    private lateinit var repo: AppLockRepository
    private lateinit var backup: BackupRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        repo = AppLockRepository(context)
        backup = BackupRepository(context, repo)
    }

    @Test
    fun appRule_winsOverProfileAndGlobal() {
        repo.setUnlockTimeDuration(5)
        repo.profiles.setUnlockDuration(LockProfilesRepository.ID_WORK, 15)
        repo.switchProfile(LockProfilesRepository.ID_WORK)
        repo.appPolicies.setRelockMinutes("com.bank", 0)
        repo.appPolicies.setRelockMinutes("com.telecom", Int.MAX_VALUE)

        assertThat(repo.getUnlockTimeDuration("com.bank")).isEqualTo(0)
        assertThat(repo.getUnlockTimeDuration("com.telecom")).isEqualTo(Int.MAX_VALUE)
        assertThat(repo.getUnlockTimeDuration("com.other")).isEqualTo(15)

        repo.switchProfile(LockProfilesRepository.ID_HOME)
        assertThat(repo.getUnlockTimeDuration("com.other")).isEqualTo(5)
        assertThat(repo.getUnlockTimeDuration("com.bank")).isEqualTo(0)
    }

    @Test
    fun clearingTheRule_fallsBackToTheDefault() {
        repo.setUnlockTimeDuration(1)
        repo.appPolicies.setRelockMinutes("com.bank", 30)
        assertThat(repo.appPolicies.relockRules.value).containsExactly("com.bank", 30)
        repo.appPolicies.setRelockMinutes("com.bank", null)
        assertThat(repo.appPolicies.relockRules.value).isEmpty()
        assertThat(repo.getUnlockTimeDuration("com.bank")).isEqualTo(1)
    }

    @Test
    fun rulesSurviveANewRepositoryInstance() {
        repo.appPolicies.setRelockMinutes("com.bank", 60)
        assertThat(AppLockRepository(context).appPolicies.relockMinutesFor("com.bank")).isEqualTo(60)
    }

    @Test
    fun backupRoundTrip_restoresRelockRules() {
        repo.appPolicies.setRelockMinutes("com.bank", 0)
        repo.appPolicies.setRelockMinutes("com.telecom", Int.MAX_VALUE)
        val text = backup.exportToString()

        repo.appPolicies.setRelockMinutes("com.bank", null)
        repo.appPolicies.setRelockMinutes("com.other", 5)

        val result = backup.importFromString(text)
        assertThat(result.relockRules).isEqualTo(2)
        assertThat(repo.appPolicies.relockRules.value)
            .containsExactly("com.bank", 0, "com.telecom", Int.MAX_VALUE)
    }

    @Test
    fun backupWithoutRelockRules_keepsTheCurrentOnes() {
        repo.appPolicies.setRelockMinutes("com.bank", 5)
        val json = JSONObject(backup.exportToString())
        json.remove("appRelockRules")

        backup.importFromString(json.toString())
        assertThat(repo.appPolicies.relockRules.value).containsExactly("com.bank", 5)
    }

    @Test
    fun invalidEntries_areSkipped() {
        val json = JSONObject(backup.exportToString())
        json.put(
            "appRelockRules",
            JSONObject()
                .put("com.ok", 15)
                .put("com.negative", -1)
                .put("com.fraction", 1.5)
                .put("com.text", "5")
        )
        val result = backup.importFromString(json.toString())
        assertThat(result.relockRules).isEqualTo(1)
        assertThat(repo.appPolicies.relockRules.value).containsExactly("com.ok", 15)
    }
}
