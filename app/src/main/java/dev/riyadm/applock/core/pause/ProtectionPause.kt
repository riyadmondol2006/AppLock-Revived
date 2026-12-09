package dev.riyadm.applock.core.pause

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.getSystemService
import dev.riyadm.applock.core.tile.LockNowTileService
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.services.AppLockManager

/**
 * "Pause protection for N minutes": protection counts as off until the pause ends, then comes
 * back on by itself, so a pause can't be forgotten the way switching protection off can.
 *
 * - Starting a pause turns protection off, so it is only offered in authenticated UI (the home
 *   screen of the app) and to automation apps that may also turn protection off.
 * - Resuming early only makes things stricter, so it needs no authentication (notification
 *   action, Quick Settings tile).
 * - [dev.riyadm.applock.services.LockConfig] reads the end from the clock on every lock decision
 *   and posts a callback for it while the process runs; an exact alarm (inexact when exact alarms
 *   aren't allowed) ends it otherwise. A reboot always ends it.
 */
object ProtectionPause {
    private const val TAG = "ProtectionPause"
    private const val REQUEST_EXPIRED = 0x9A05

    fun clock(context: Context): PauseClock = PauseClock(
        wallMs = System.currentTimeMillis(),
        elapsedMs = SystemClock.elapsedRealtime(),
        bootCount = bootCount(context)
    )

    /** Milliseconds left of the running pause, or 0 when there is none. */
    fun remainingMs(context: Context): Long = context.appLockRepository().getProtectionPauseRemainingMs()

    fun isPaused(context: Context): Boolean = remainingMs(context) > 0L

    /**
     * Starts a pause of [minutes], replacing a running one. Only call this from authenticated UI
     * or from an automation command that is allowed to turn protection off. Returns false (and
     * changes nothing) for an invalid duration or while protection is switched off anyway.
     */
    fun start(context: Context, minutes: Int): Boolean {
        if (!PauseWindow.isValidMinutes(minutes)) return false
        val app = context.applicationContext
        val repository = app.appLockRepository()
        if (!repository.isProtectEnabled()) return false
        val window = PauseWindow.start(minutes, clock(app))
        repository.setProtectionPause(window)
        val remaining = minutes * 60_000L
        scheduleExpiry(app, remaining)
        PauseNotifier.show(app, remaining)
        LockNowTileService.requestUpdate(app)
        LogUtils.d(TAG, "Protection paused for $minutes min")
        return true
    }

    /** Ends a running pause now and locks every app again. Needs no authentication. */
    fun resume(context: Context) = end(context, relock = true)

    /** The expiry alarm or callback fired. */
    fun onExpired(context: Context) {
        val remaining = remainingMs(context)
        if (remaining > 0L) {
            // Fired early (inexact alarm batching, or the pause was replaced): re-arm.
            scheduleExpiry(context.applicationContext, remaining)
            return
        }
        end(context, relock = true)
    }

    /** Forgets a pause without locking anything, e.g. after a reboot or when protection was switched off. */
    fun clear(context: Context) = end(context, relock = false)

    private fun end(context: Context, relock: Boolean) {
        val app = context.applicationContext
        val repository = app.appLockRepository()
        val hadPause = repository.getProtectionPause() != null
        if (hadPause) repository.clearProtectionPause()
        cancelExpiry(app)
        PauseNotifier.cancel(app)
        if (!hadPause) return
        LockNowTileService.requestUpdate(app)
        LogUtils.d(TAG, "Protection pause ended")
        // Apps opened during the pause were never unlocked: put the lock back on whatever is open.
        if (relock) AppLockManager.lockAllNow()
    }

    private fun scheduleExpiry(context: Context, remainingMs: Long) {
        val alarms = context.getSystemService<AlarmManager>() ?: return
        val at = SystemClock.elapsedRealtime() + remainingMs
        val operation = expiryIntent(context)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Exact alarm refused, using an inexact one", e)
            try {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
            } catch (e2: Exception) {
                Log.e(TAG, "Couldn't schedule the end of the pause", e2)
            }
        }
    }

    private fun cancelExpiry(context: Context) {
        try {
            context.getSystemService<AlarmManager>()?.cancel(expiryIntent(context))
        } catch (_: Exception) {
        }
    }

    private fun expiryIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_EXPIRED,
        Intent(context, PauseReceiver::class.java).setAction(PauseReceiver.ACTION_EXPIRED),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun bootCount(context: Context): Int = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: Exception) {
        -1
    }
}

/**
 * End of a pause (alarm) and "Resume now" (notification action). Not exported: only App Lock's
 * own pending intents reach it.
 */
class PauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_RESUME -> ProtectionPause.resume(context)
            ACTION_EXPIRED -> ProtectionPause.onExpired(context)
        }
    }

    companion object {
        const val ACTION_RESUME = "dev.riyadm.applock.action.RESUME_PROTECTION"
        const val ACTION_EXPIRED = "dev.riyadm.applock.action.PAUSE_EXPIRED"
    }
}
