package dev.riyadm.applock.data.repository

import android.content.Context
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.schedule.ScheduleClockStore
import dev.riyadm.applock.features.intruder.data.IntruderPhotoStore
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Setting the date by hand must not delete the unlock history or the intruder photos. */
@RunWith(RobolectricTestRunner::class)
class EvidenceRetentionTest {

    private val day = 24L * 60 * 60 * 1000
    private lateinit var context: Context
    private lateinit var log: UnlockLogRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        log = UnlockLogRepository(context)
        ScheduleClockStore(context).trust()
    }

    /**
     * The clock of the test can't be set, so the other end is moved: from now on it counts as set
     * [days] ahead by hand, and the real time is that much earlier.
     */
    private fun dateWasSetAhead(days: Int) {
        context.getSharedPreferences("profile_schedule_clock", Context.MODE_PRIVATE)
            .edit().putLong("offset", days * day).commit()
    }

    private fun storeEntry(packageName: String, timestamp: Long) {
        context.getSharedPreferences("unlock_log", Context.MODE_PRIVATE).edit()
            .putString("entries", """[{"t":$timestamp,"p":"$packageName","s":false,"m":"PIN"}]""").commit()
    }

    private fun loggedApps() = log.getEntries().map { it.packageName }

    @Test
    fun history_isKeptWhenTheDateIsSetAhead() {
        storeEntry("com.yesterday", System.currentTimeMillis() - 366 * day)
        dateWasSetAhead(365)

        log.add("com.now", false, UnlockLogRepository.Method.PIN)
        log.prune()
        assertThat(loggedApps()).containsExactly("com.now", "com.yesterday").inOrder()
    }

    @Test
    fun history_recordsAttemptsMadeWithTheDateSetBack() {
        dateWasSetAhead(-365)

        log.add("com.now", false, UnlockLogRepository.Method.PIN)
        log.prune()
        assertThat(loggedApps()).containsExactly("com.now")
        // With the real time, so it stays after the date is set right again.
        assertThat(log.getEntries().single().timestamp).isAtLeast(System.currentTimeMillis() + 364 * day)
    }

    @Test
    fun history_stillExpires() {
        storeEntry("com.old", System.currentTimeMillis() - 366 * day)
        log.add("com.now", false, UnlockLogRepository.Method.PIN)
        assertThat(loggedApps()).containsExactly("com.now")
    }

    @Test
    fun photos_areKeptWhenTheDateIsSetAheadOrBack() {
        val now = System.currentTimeMillis()
        IntruderPhotoStore.save(context, byteArrayOf(1), "com.yesterday", 2, now - 366 * day)
        dateWasSetAhead(365)
        IntruderPhotoStore.save(context, byteArrayOf(1), "com.now", 2, now)
        IntruderPhotoStore.applyRetention(context, retentionDays = 30)
        assertThat(IntruderPhotoStore.list(context).map { it.packageName })
            .containsExactly("com.now", "com.yesterday").inOrder()

        IntruderPhotoStore.deleteAll(context)
        dateWasSetAhead(-365)
        IntruderPhotoStore.save(context, byteArrayOf(1), "com.now", 2, now)
        IntruderPhotoStore.applyRetention(context, retentionDays = 30)
        assertThat(IntruderPhotoStore.list(context)).hasSize(1)
    }

    @Test
    fun photos_stillExpire() {
        IntruderPhotoStore.save(context, byteArrayOf(1), "com.old", 2, System.currentTimeMillis() - 31 * day)
        IntruderPhotoStore.applyRetention(context, retentionDays = 30)
        assertThat(IntruderPhotoStore.list(context)).isEmpty()
    }
}
