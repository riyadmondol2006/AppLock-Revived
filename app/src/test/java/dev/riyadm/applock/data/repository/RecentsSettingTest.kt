package dev.riyadm.applock.data.repository

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RecentsSettingTest {

    private val repo = PreferencesRepository(RuntimeEnvironment.getApplication())

    @Test
    fun hidingInRecents_isOnByDefaultAndBackedUp() {
        assertThat(repo.isHideInRecentsEnabled()).isTrue()

        repo.setHideInRecentsEnabled(false)
        val exported = repo.exportSettings()
        assertThat(exported["hide_locked_in_recents"]).isEqualTo(false)

        repo.setHideInRecentsEnabled(true)
        repo.importSettings(exported)
        assertThat(repo.isHideInRecentsEnabled()).isFalse()
    }
}
