package dev.riyadm.applock.core.schedule

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.data.repository.LockProfilesRepository
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.util.TimeZone

/** The steps of #17: another time zone must not bring the profile of other hours. */
@RunWith(RobolectricTestRunner::class)
class ScheduleClockSwitchTest {

    private lateinit var context: Context
    private val zoneBefore = TimeZone.getDefault()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        setTelephony(true)
        // A profile for the hours that are twelve time zones away from now.
        val other = (ZonedDateTime.now().hour + 12) % 24
        ScheduleSettings(context).apply {
            setRule(
                ScheduleRule(
                    id = "night",
                    days = DayOfWeek.entries.toSet(),
                    startMinute = (other + 22) % 24 * 60,
                    endMinute = (other + 3) % 24 * 60,
                    profileId = LockProfilesRepository.ID_GUEST
                )
            )
            setDefaultProfileId(LockProfilesRepository.ID_WORK)
            setEnabled(true)
        }
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_WORK)
    }

    @After
    fun tearDown() = TimeZone.setDefault(zoneBefore)

    /** The profile the schedule asks for now. Looks at the phone's clock, like every switch does. */
    private fun scheduledProfile(): String? {
        val profiles = setOf(LockProfilesRepository.ID_WORK, LockProfilesRepository.ID_GUEST)
        val decision = ScheduleProfileSwitcher.currentDecision(context, profiles) ?: return null
        return decision.windowProfileId ?: decision.fallbackProfileId
    }

    private fun setTelephony(present: Boolean) =
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, present)

    private fun setAutomaticZone(on: Boolean) {
        Settings.Global.putInt(context.contentResolver, Settings.Global.AUTO_TIME_ZONE, if (on) 1 else 0)
    }

    private fun setOtherZone() = TimeZone.setDefault(TimeZone.getTimeZone("GMT+12:00"))

    @Test
    fun aTimeZonePickedByHandDoesntSwitchTheProfile_untilTheOwnerUnlocksAppLock() {
        setOtherZone()
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_WORK)

        ScheduleProfileSwitcher.trustClock(context)
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_GUEST)
    }

    @Test
    fun aTimeZoneSetByThePhoneSwitchesIt() {
        setAutomaticZone(true)
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_WORK)

        setOtherZone()
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_GUEST)
    }

    @Test
    fun withoutTelephonyTheTimeZoneIsAlwaysPickedByHand_whateverTheSettingSays() {
        setTelephony(false)
        setAutomaticZone(true)
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_WORK)

        setOtherZone()
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_WORK)
    }

    @Test
    fun switchingAutomaticOffIsNoticed_soSwitchingItOnAgainHidesNothing() {
        setAutomaticZone(true)
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_WORK)
        ScheduleProfileSwitcher.watchAutomaticTime(context)

        setAutomaticZone(false)
        context.contentResolver.notifyChange(Settings.Global.getUriFor(Settings.Global.AUTO_TIME_ZONE), null)
        shadowOf(Looper.getMainLooper()).idle()

        setOtherZone()
        setAutomaticZone(true)
        assertThat(scheduledProfile()).isEqualTo(LockProfilesRepository.ID_WORK)
    }
}
