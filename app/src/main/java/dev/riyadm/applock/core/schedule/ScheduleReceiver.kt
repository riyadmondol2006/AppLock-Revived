package dev.riyadm.applock.core.schedule

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles the schedule's boundary alarm and everything that can move or clear it: boot, an app
 * update, clock, date and time zone changes, and "Alarms & reminders" access being granted.
 * Not exported; the system delivers its own broadcasts to it and the alarm is explicit.
 */
class ScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ScheduleProfileSwitcher.ACTION_BOUNDARY -> ScheduleProfileSwitcher.onAlarm(context, intent)

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> ScheduleProfileSwitcher.sync(context)
        }
    }
}
