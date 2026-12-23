package dev.riyadm.applock.core.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.content.getSystemService
import dev.riyadm.applock.core.trusted.NetworkProfileDecision
import dev.riyadm.applock.core.trusted.NetworkProfileSettings
import dev.riyadm.applock.core.trusted.NetworkProfiles
import dev.riyadm.applock.core.trusted.NetworkSituation
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import java.time.Instant

/**
 * Switches the active lock profile at schedule boundaries, if the user turned on schedules.
 *
 * An alarm is armed for the next time any window starts or ends; when it fires (and after boot,
 * a time or time zone change, an app update, a rule edit or app start) the schedule is applied
 * and the following boundary armed. A window is applied once: the last handled window is
 * remembered, so a profile the user picks by hand stays until the next boundary. Windows that
 * began while the phone was off are applied at boot.
 *
 * Network profiles are folded in with [ProfileAutomation], so a linked network keeps its profile
 * while connected even when a window starts.
 *
 * All times here are schedule time ([ScheduleClock]), not the phone's clock, which anyone holding
 * the phone can set.
 *
 * Every entry point runs on the main thread (receivers, the settings observer, the UI and the
 * network switcher).
 */
internal object ScheduleProfileSwitcher {
    private const val TAG = "ScheduleProfileSwitcher"
    const val ACTION_BOUNDARY = "dev.riyadm.applock.action.PROFILE_SCHEDULE_BOUNDARY"
    private const val EXTRA_AT = "at"
    private const val REQUEST_BOUNDARY = 0x5C4E
    /** An alarm may fire a moment before its time; it is then handled as if it were on time. */
    private const val EARLY_TOLERANCE_MS = 5_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Applies the schedule as of now and arms the alarm for the boundary after it. */
    fun sync(context: Context) = sync(context, due = null)

    /** [due] is the boundary an alarm was set for, in case it fires a moment early. */
    private fun sync(context: Context, due: Long?) {
        val app = context.applicationContext
        val clock = ScheduleClockStore(app).look()
        val now = clock.toScheduleMs(System.currentTimeMillis())
        val at = if (due != null && due in now..(now + EARLY_TOLERANCE_MS)) due else now
        try {
            evaluate(app, clock, at)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to apply the profile schedule", e)
        }
        try {
            arm(app, clock, at)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to arm the profile schedule", e)
        }
    }

    /** For app start: catches up on a boundary missed while the app was stopped, off the startup path. */
    fun syncSoon(context: Context) {
        val app = context.applicationContext
        mainHandler.post { sync(app) }
    }

    /**
     * For app start, once per process: looks at the clock whenever automatic time or time zone is
     * switched on or off. The system sends no broadcast for that, and a change made by hand while
     * they are off can only be told from one made by the phone if switching them off was seen.
     */
    fun watchAutomaticTime(context: Context) {
        val app = context.applicationContext
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) = sync(app)
        }
        try {
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.AUTO_TIME), false, observer
            )
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.AUTO_TIME_ZONE), false, observer
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to watch the automatic time settings", e)
        }
    }

    fun onAlarm(context: Context, intent: Intent) = sync(context, intent.getLongExtra(EXTRA_AT, 0L))

    /**
     * The owner unlocked App Lock: a date, time or time zone that was set by hand counts from now
     * on. Only call this after authentication.
     */
    fun trustClock(context: Context) {
        val app = context.applicationContext
        ScheduleClockStore(app).trust()
        sync(app)
    }

    /** What the schedule wants now, or null when schedules are off. Used by the network switcher. */
    fun currentDecision(context: Context, existingProfileIds: Set<String>): ScheduleDecision? {
        val settings = ScheduleSettings(context)
        if (!settings.isEnabled()) return null
        val clock = ScheduleClockStore(context).look()
        val now = clock.at(clock.toScheduleMs(System.currentTimeMillis()))
        return ProfileSchedules.decide(settings.getRules(), settings.getDefaultProfileId(), existingProfileIds, now)
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return try {
            context.getSystemService<AlarmManager>()?.canScheduleExactAlarms() == true
        } catch (_: Exception) {
            false
        }
    }

    private fun evaluate(context: Context, clock: ScheduleClock, at: Long) {
        val settings = ScheduleSettings(context)
        if (!settings.isEnabled()) return
        val repository = context.appLockRepository()
        val state = repository.profiles.state.value
        val existing = state.profiles.mapTo(HashSet()) { it.id }
        val schedule = ProfileSchedules.decide(settings.getRules(), settings.getDefaultProfileId(), existing, clock.at(at))
        val lastKey = settings.getLastKey()
        if (schedule.situationKey == lastKey) return

        val network = networkDecision(context, existing)
        val target = ProfileAutomation.resolve(
            linkedNetworkProfileId = network?.linkedProfileId,
            scheduleProfileId = schedule.windowProfileId,
            networkDefaultProfileId = network?.defaultProfileId,
            scheduleDefaultProfileId = schedule.fallbackProfileId
        )
        when (ProfileSchedules.plan(schedule.situationKey, target?.profileId, lastKey, state.activeId)) {
            AutomationAction.NONE -> Unit
            AutomationAction.REMEMBER -> settings.setLastKey(schedule.situationKey)
            AutomationAction.SWITCH -> {
                val id = target?.profileId ?: return
                if (repository.switchProfile(id)) {
                    LogUtils.d(TAG, "Switched profile for the schedule (${target.source})")
                    settings.setLastKey(schedule.situationKey)
                }
            }
        }
    }

    /**
     * The network profiles' view of the current connection, or null when they are off. While
     * the connection can't be read (monitor not running, name redacted), the connection last
     * handled is assumed, so a linked network keeps winning.
     */
    private fun networkDecision(context: Context, existing: Set<String>): NetworkProfileDecision? {
        val settings = NetworkProfileSettings(context)
        if (!settings.isEnabled()) return null
        val situation = TrustedNetworkMonitor.currentNetworkSituation()
            ?.takeUnless { it == NetworkSituation.Unreadable }
        if (situation != null) {
            return NetworkProfiles.decide(
                situation = situation,
                rules = settings.getRules(),
                defaultProfileId = settings.getDefaultProfileId(),
                existingProfileIds = existing,
                sdkInt = Build.VERSION.SDK_INT
            )
        }
        val lastKey = settings.getLastKey() ?: return null
        val linked = settings.getLastLinkedProfileId()?.takeIf { it in existing }
        return if (linked != null) {
            NetworkProfileDecision(lastKey, linked, linked = true)
        } else {
            NetworkProfileDecision(lastKey, settings.getDefaultProfileId()?.takeIf { it in existing })
        }
    }

    private fun arm(context: Context, clock: ScheduleClock, from: Long) {
        val alarmManager = context.getSystemService<AlarmManager>() ?: return
        val settings = ScheduleSettings(context)
        val next = if (settings.isEnabled()) {
            val existing = context.appLockRepository().profiles.state.value.profiles.mapTo(HashSet()) { it.id }
            ProfileSchedules.nextBoundary(ProfileSchedules.liveRules(settings.getRules(), existing), clock.at(from))
        } else {
            null
        }
        if (next == null) {
            existingAlarm(context)?.let { alarmManager.cancel(it) }
            return
        }
        val boundary = next.toInstant().toEpochMilli()
        val triggerAt = clock.toWallMs(boundary)
        val operation = PendingIntent.getBroadcast(
            context,
            REQUEST_BOUNDARY,
            boundaryIntent(context).putExtra(EXTRA_AT, boundary),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val exact = canScheduleExact(context) && try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            true
        } catch (_: SecurityException) {
            false
        }
        // Without "Alarms & reminders" access the boundary may be handled a few minutes late.
        if (!exact) alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, operation)
        Log.d(TAG, "Next schedule boundary at ${Instant.ofEpochMilli(triggerAt)} (exact=$exact)")
    }

    private fun existingAlarm(context: Context): PendingIntent? = PendingIntent.getBroadcast(
        context,
        REQUEST_BOUNDARY,
        boundaryIntent(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
    )

    private fun boundaryIntent(context: Context): Intent =
        Intent(context, ScheduleReceiver::class.java).setAction(ACTION_BOUNDARY)
}
