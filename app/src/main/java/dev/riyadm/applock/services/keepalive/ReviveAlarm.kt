package dev.riyadm.applock.services.keepalive

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.getSystemService
import dev.riyadm.applock.core.broadcast.AppLockServiceStarter
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository

/**
 * Brings the lock service back after the app was stopped or killed.
 *
 * While a lock service runs it keeps pushing an alarm ahead of itself. Once nothing does that any
 * more the alarm goes off and starts the service again. Alarms survive the Stop button in "Active
 * apps" (but not a force stop from App info, which is meant to last).
 */
internal object ReviveAlarm {
    private const val TAG = "ReviveAlarm"
    private const val REQUEST_CODE = 0x4EA7

    /** How long after the last sign of life the app is started again. Android's minimum is 5 s. */
    private const val DELAY_MS = 5_000L

    /** How often to push the alarm ahead; has to stay well below [DELAY_MS]. */
    const val BEAT_MS = 2_500L

    fun push(context: Context) {
        val alarms = context.getSystemService<AlarmManager>() ?: return
        // Inexact alarms can be off by many minutes. Apps exempt from battery optimization, which
        // setup asks for, may always set exact ones.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) return
        try {
            // Not a wakeup alarm: with the screen off there is nothing to lock.
            alarms.setExact(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + DELAY_MS,
                operation(context)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't set the alarm", e)
        }
    }

    fun cancel(context: Context) {
        try {
            context.getSystemService<AlarmManager>()?.cancel(operation(context))
        } catch (_: Exception) {
        }
    }

    private fun operation(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, ReviveReceiver::class.java).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

/** The alarm of [ReviveAlarm] went off. */
class ReviveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Usually the process was just started for this. If the service is still running, the
        // screen is off or the process was frozen: let the service look after itself then.
        LogUtils.d("ReviveAlarm", "No sign of life; making sure the lock service runs")
        AppLockServiceStarter.startAppropriateServices(context, context.appLockRepository())
        ProcessHosts.notifyChanged()
    }
}
