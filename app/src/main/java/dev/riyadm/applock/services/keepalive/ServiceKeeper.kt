package dev.riyadm.applock.services.keepalive

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.features.admin.DeviceAdminController
import dev.riyadm.applock.services.LockConfig
import dev.riyadm.applock.services.ServiceForeground
import java.io.File

/**
 * Keeps a lock service and its process alive.
 *
 * The service always starts as a foreground service. Once something else holds the process (see
 * [ProcessHosts]) it stops being one, which takes the app off the "Active apps" list and its
 * Stop button, and it becomes one again as soon as that ends. It doesn't take the host's word for
 * it: the process's real priority is read from the kernel, and if it is too low the service
 * returns to the foreground.
 *
 * Meanwhile it pushes [ReviveAlarm] ahead, so the app comes back if it is stopped anyway.
 *
 * Main thread only.
 */
internal class ServiceKeeper(
    private val service: Service,
    private val notificationId: Int,
    private val notification: () -> Notification,
) {
    private val config = LockConfig.get(service)
    private val powerManager: PowerManager? = service.getSystemService()
    private val handler = Handler(Looper.getMainLooper())

    private var running = false
    private var foreground = false
    private var adminWhenListed = false

    /** [ProcessHosts.generation] of hosts that didn't keep the process protected; -1 for none. */
    private var failedGeneration = -1
    private var beats = 0
    private var alarmSet = false

    private val evaluate = Runnable { evaluate() }
    private val hostsListener: () -> Unit = { evaluateIn(HOST_SETTLE_MS) }
    private val beat: Runnable = object : Runnable {
        override fun run() {
            if (!running || powerManager?.isInteractive == false) return
            // With nothing to lock there is no reason to come back.
            if (config.protectEnabled && config.hasLockedApps()) {
                ReviveAlarm.push(service)
                alarmSet = true
            } else if (alarmSet) {
                ReviveAlarm.cancel(service)
                alarmSet = false
            }
            // Without protection Android freezes the process after about 10 s, so look every time.
            val unprotected = !foreground && !KeepAlivePolicy.isProtected(readOomAdj())
            if (++beats % CHECK_EVERY_BEATS == 0 || unprotected) evaluate()
            handler.postDelayed(this, ReviveAlarm.BEAT_MS)
        }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            handler.removeCallbacks(beat)
            if (intent?.action == Intent.ACTION_SCREEN_ON) handler.post(beat)
        }
    }

    /**
     * Call first in every `onStartCommand`: the service may have been started with
     * `startForegroundService()`. Returns false when Android doesn't allow a foreground service.
     */
    fun start(): Boolean {
        if (!promote()) return false
        if (!running) {
            running = true
            ProcessHosts.addListener(hostsListener)
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(service, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            handler.post(beat)
        }
        evaluateIn(HOST_SETTLE_MS)
        return true
    }

    /** The service ends on purpose: nothing has to bring it back. */
    fun stop() {
        handler.removeCallbacks(beat)
        handler.removeCallbacks(evaluate)
        if (running) {
            running = false
            ProcessHosts.removeListener(hostsListener)
            try {
                service.unregisterReceiver(screenReceiver)
            } catch (_: IllegalArgumentException) {
            }
            ReviveAlarm.cancel(service)
        }
        foreground = false
        ServiceForeground.stop(service)
    }

    /** The content of the notification changed. There is none while the service isn't listed. */
    fun updateNotification() {
        if (!foreground) return
        try {
            service.getSystemService<NotificationManager>()?.notify(notificationId, notification())
        } catch (_: Exception) {
        }
    }

    private fun evaluateIn(delayMs: Long) {
        handler.removeCallbacks(evaluate)
        handler.postDelayed(evaluate, delayMs)
    }

    private fun evaluate() {
        if (!running) return
        val hosts = ProcessHosts.active
        val generation = ProcessHosts.generation
        if (!foreground && hosts.isNotEmpty() && !KeepAlivePolicy.isProtected(readOomAdj())) {
            Log.w(TAG, "Not protected by $hosts, back to a foreground service")
            failedGeneration = generation
        }

        val needed = KeepAlivePolicy.needsForeground(
            KeepAlivePolicy.Input(
                sdk = Build.VERSION.SDK_INT,
                batteryExempt = powerManager?.isIgnoringBatteryOptimizations(service.packageName) == true,
                hosts = hosts,
                // Another chance once any host comes or goes.
                hostsFailed = failedGeneration == generation,
            )
        )
        when {
            needed && !foreground -> {
                LogUtils.d(TAG, "Foreground service needed (hosts $hosts)")
                promote()
            }

            !needed && foreground -> {
                LogUtils.d(TAG, "Kept alive by $hosts, no foreground service needed")
                ServiceForeground.stop(service)
                foreground = false
                // See whether that is true.
                evaluateIn(VERIFY_MS)
            }

            needed -> relistIfAdminChanged()
        }
    }

    /**
     * Android leaves out the Stop button for a device admin, but only looks when the app is added
     * to the list. Leave it for a moment after the admin was turned on or off.
     */
    private fun relistIfAdminChanged() {
        if (!KeepAlivePolicy.canAvoidForeground(Build.VERSION.SDK_INT)) return
        if (DeviceAdminController.isActive(service) == adminWhenListed) return
        ServiceForeground.stop(service)
        promote()
    }

    private fun promote(): Boolean {
        adminWhenListed = DeviceAdminController.isActive(service)
        val promoted = ServiceForeground.start(service, notificationId, notification())
        if (promoted) foreground = true
        return promoted
    }

    /** How willing the system is to kill this process; null if it can't be read. */
    private fun readOomAdj(): Int? = try {
        File("/proc/self/oom_score_adj").readText().trim().toIntOrNull()
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TAG = "ServiceKeeper"

        /** Hosts come and go in quick succession while they start or reconnect. */
        const val HOST_SETTLE_MS = 1_000L

        /** How soon the new priority is checked after leaving the foreground. */
        const val VERIFY_MS = 2_000L

        /** Check everything else, like the device admin, every this many beats (20 s). */
        const val CHECK_EVERY_BEATS = 8
    }
}
