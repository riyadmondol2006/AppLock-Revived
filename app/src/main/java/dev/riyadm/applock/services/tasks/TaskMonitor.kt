package dev.riyadm.applock.services.tasks

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.riyadm.applock.core.broadcast.DeviceUnlockReceiver
import dev.riyadm.applock.core.systemlock.HostedApps
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.services.HandlerPollScheduler
import dev.riyadm.applock.services.LockConfig
import dev.riyadm.applock.services.PollingController
import dev.riyadm.applock.services.isDeviceLocked
import dev.riyadm.applock.services.lockClock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watches which tasks are on screen for a backend that can read them ([backend] is Shizuku or
 * root). Only runs while it can matter (see [PollingController]). Main thread only.
 */
internal class TaskMonitor(
    private val context: Context,
    private val backend: BackendImplementation,
    pollIntervalMs: Long,
    /**
     * Reads the top activity of every task on screen, the focused one first, or returns null when
     * the answer comes later through [onTasks].
     */
    private val readTasks: () -> List<ComponentName>?,
    /** Whether the tasks on screen matter right now; false while the screen is off etc. */
    private val onActiveChanged: (active: Boolean) -> Unit = {},
    /** The foreground app is no longer known: watching paused or the screen went off. */
    private val onPaused: () -> Unit = {},
    /**
     * Called with the top (focused) activity and the packages of every visible task, top first.
     * Not called while our own lock screen is on top.
     */
    private val onVisibleTasks: (top: ComponentName, visiblePackages: List<String>, timeMillis: Long) -> Unit,
) {
    private val config = LockConfig.get(context)
    private val powerManager: PowerManager? = context.getSystemService(PowerManager::class.java)
    private var deviceUnlockReceiver: DeviceUnlockReceiver? = null
    private var started = false

    private val handler = Handler(Looper.getMainLooper())
    private val tick: Runnable = Runnable {
        try {
            if (isNeeded()) readTasks()?.let(::handle)
        } catch (e: Exception) {
            LogUtils.e(TAG, "Unhandled exception in foreground monitor", e)
        } finally {
            polling.onTickFinished()
        }
    }
    private val polling: PollingController =
        PollingController(pollIntervalMs, HandlerPollScheduler(handler, tick))
    private val configListener: () -> Unit = { refreshPolling() }
    private val checkSoon = Runnable { polling.tickNow() }

    /** A task change was reported and not looked at yet. */
    private val changePending = AtomicBoolean()
    private val checkSettled = Runnable { polling.tickNow() }
    private val checkChange = Runnable {
        changePending.set(false)
        polling.tickNow()
        // The report can come just before the new task counts as visible, so look again.
        handler.removeCallbacks(checkSettled)
        handler.postDelayed(checkSettled, SETTLE_MS)
    }

    fun start(): Boolean {
        if (started) return true
        return try {
            registerEventReceivers()
            started = true
            config.addListener(configListener)
            refreshPolling()
            Log.d(TAG, "Foreground app monitoring started ($backend)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start monitoring", e)
            false
        }
    }

    fun stop() {
        started = false
        config.removeListener(configListener)
        refreshPolling()
        handler.removeCallbacks(tick)
        handler.removeCallbacks(checkSoon)
        handler.removeCallbacks(checkChange)
        handler.removeCallbacks(checkSettled)
        changePending.set(false)

        deviceUnlockReceiver?.let { receiver ->
            try {
                context.unregisterReceiver(receiver)
            } catch (e: Exception) {
                Log.e(TAG, "Error unregistering device unlock receiver", e)
            }
            deviceUnlockReceiver = null
        }
        Log.d(TAG, "Foreground app monitoring stopped ($backend)")
    }

    /** Looks at the screen again in [delayMs] instead of waiting for the next regular check. */
    fun checkIn(delayMs: Long) {
        handler.removeCallbacks(checkSoon)
        handler.postDelayed(checkSoon, delayMs)
    }

    /** The system reported that something changed (see [TaskChangeEvents]). Any thread. */
    fun onTasksChanged() {
        if (changePending.compareAndSet(false, true)) handler.post(checkChange)
    }

    /** The tasks on screen, for backends that report them on their own. */
    fun onTasks(activities: List<ComponentName>) {
        if (!started || !polling.isActive || !isNeeded()) return
        try {
            handle(activities)
        } catch (e: Exception) {
            LogUtils.e(TAG, "Unhandled exception in foreground monitor", e)
        }
    }

    private fun registerEventReceivers() {
        val unlockFilter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val receiver = DeviceUnlockReceiver(
            onDeviceUnlocked = {
                refreshPolling()
                polling.tickNow()
            },
            onScreenOff = {
                onPaused()
                refreshPolling()
            },
            onScreenOn = ::refreshPolling
        )
        ContextCompat.registerReceiver(
            context,
            receiver,
            unlockFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        deviceUnlockReceiver = receiver
    }

    /** Main thread: polls only while the screen is on, protection is enabled and an app is locked. */
    private fun refreshPolling() {
        val transition = if (started) {
            polling.update(
                interactive = powerManager?.isInteractive ?: true,
                protectEnabled = config.protectEnabled && config.backend == backend,
                hasLockedApps = config.hasLockedApps()
            )
        } else {
            polling.update(interactive = false, protectEnabled = false, hasLockedApps = false)
        }
        when (transition) {
            PollingController.Transition.RESUMED -> onActiveChanged(true)
            PollingController.Transition.PAUSED -> {
                onActiveChanged(false)
                onPaused()
            }

            PollingController.Transition.NONE -> Unit
        }
    }

    private fun isNeeded(): Boolean =
        config.protectEnabled && config.backend == backend && !context.isDeviceLocked()

    private fun handle(activities: List<ComponentName>) {
        // Only the first visible task is the focused one. Treating every visible task as if it
        // were the foreground made the tracked app alternate in split-screen / PiP / freeform.
        val focused = activities.firstOrNull() ?: return
        if (focused.packageName == context.packageName) return

        val packages = ArrayList<String>(activities.size)
        for (activity in activities) {
            // Hosted apps (Gemini inside the Google app) are reported as the locked entry.
            val pkg = HostedApps.lockTargetFor(activity.packageName, activity.className, config::isLocked)
                ?: activity.packageName
            if (pkg !in packages) packages.add(pkg)
        }
        onVisibleTasks(focused, packages, lockClock())
    }

    private companion object {
        const val TAG = "TaskMonitor"
        const val SETTLE_MS = 150L
    }
}
