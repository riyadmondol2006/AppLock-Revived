package dev.riyadm.applock.services.keepalive

import android.app.AlarmManager
import android.app.Application
import android.os.SystemClock
import androidx.core.content.getSystemService
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class ReviveAlarmTest {

    private lateinit var app: Application
    private lateinit var alarms: ShadowAlarmManager

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        alarms = shadowOf(app.getSystemService<AlarmManager>()!!)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test
    fun isPushedAheadInsteadOfPilingUp() {
        ReviveAlarm.push(app)
        val first = alarms.scheduledAlarms.single().triggerAtMs
        SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 4_000L)
        ReviveAlarm.push(app)
        assertThat(alarms.scheduledAlarms.single().triggerAtMs).isGreaterThan(first)

        ReviveAlarm.cancel(app)
        assertThat(alarms.scheduledAlarms).isEmpty()
    }

    @Test
    fun neverGoesOffWhileTheServiceGivesSignsOfLife() {
        ReviveAlarm.push(app)
        val left = alarms.scheduledAlarms.single().triggerAtMs - SystemClock.elapsedRealtime()
        assertThat(Duration.ofMillis(left)).isGreaterThan(Duration.ofMillis(ReviveAlarm.BEAT_MS + 1_000L))
    }

    @Test
    fun doesNothingWhenExactAlarmsArentAllowed() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        ReviveAlarm.push(app)
        assertThat(alarms.scheduledAlarms).isEmpty()
    }
}
