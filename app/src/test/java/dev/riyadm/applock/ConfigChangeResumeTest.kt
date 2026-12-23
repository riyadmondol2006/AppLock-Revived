package dev.riyadm.applock

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConfigChangeResumeTest {

    @Test
    fun recreationRightAfterAConfigChange_skipsTheLock() {
        assertThat(MainActivity.isFreshConfigChange(savedAt = 50_000L, now = 50_000L)).isTrue()
        assertThat(MainActivity.isFreshConfigChange(savedAt = 50_000L, now = 50_400L)).isTrue()
        assertThat(MainActivity.isFreshConfigChange(savedAt = 50_000L, now = 60_000L)).isTrue()
    }

    @Test
    fun noConfigChangeSaved_locks() {
        assertThat(MainActivity.isFreshConfigChange(savedAt = 0L, now = 50_000L)).isFalse()
        assertThat(MainActivity.isFreshConfigChange(savedAt = -1L, now = 50_000L)).isFalse()
    }

    @Test
    fun stateRestoredLongAfterTheChange_locks() {
        assertThat(MainActivity.isFreshConfigChange(savedAt = 50_000L, now = 60_001L)).isFalse()
        assertThat(MainActivity.isFreshConfigChange(savedAt = 50_000L, now = 3_600_000L)).isFalse()
    }

    @Test
    fun stateFromBeforeAReboot_locks() {
        // The elapsed clock started again, so the saved time lies in the future.
        assertThat(MainActivity.isFreshConfigChange(savedAt = 50_000L, now = 4_000L)).isFalse()
    }
}
