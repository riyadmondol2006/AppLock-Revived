package dev.riyadm.applock.services

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.riyadm.applock.R
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository.Companion.shouldStartService
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.root.RootConnection
import dev.riyadm.applock.root.RootRetry
import dev.riyadm.applock.services.keepalive.KeepAlivePolicy
import dev.riyadm.applock.services.keepalive.ServiceKeeper
import dev.riyadm.applock.services.tasks.TaskLocker
import dev.riyadm.applock.services.tasks.TaskMonitor
import dev.riyadm.applock.services.watchdog.ProtectionWatchdog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Root backend. Keeps the root helper running and locks apps from the tasks it reports. Like the
 * Shizuku backend it stays in the foreground while root isn't available and carries on as soon
 * as it is: a root manager can take the permission away, or come up late after a reboot.
 */
class RootAppLockService : Service() {
    private val appLockRepository: AppLockRepository by lazy { applicationContext.appLockRepository() }
    private val config: LockConfig by lazy { LockConfig.get(this) }
    private val taskLocker: TaskLocker by lazy {
        TaskLocker(this, appLockRepository, config) { taskMonitor?.checkIn(it) }
    }
    private var taskMonitor: TaskMonitor? = null
    private val keeper: ServiceKeeper by lazy {
        ServiceKeeper(this, NOTIFICATION_ID) { createNotification(waitingForRoot) }
    }

    private val scope: CoroutineScope = MainScope()
    private var stateJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val reconnect = Runnable { RootConnection.connect(this) }
    private var attempts = 0
    private var lastFailure: RootConnection.State? = null
    private var connectedAt = 0L
    private var waitingForRoot = false

    private val configListener: () -> Unit = {
        // Another method was picked: let go of root right away.
        if (config.backend != BackendImplementation.ROOT) mainHandler.post { stopSelfCompletely() }
    }

    companion object {
        private const val TAG = "RootAppLockService"
        private const val NOTIFICATION_ID = 115
        private const val CHANNEL_ID = "RootAppLockServiceChannel"

        /** The helper reports changes by itself; asking is the safety net and ends expired unlocks. */
        private const val POLL_INTERVAL_MS = 1_000L

        @Volatile
        var isServiceRunning = false
            private set

        /** The root helper is connected and the foreground is being watched (read by the watchdog). */
        @Volatile
        var isMonitoring = false
            private set
    }

    override fun onCreate() {
        super.onCreate()
        AppLockManager.isLockScreenShown.set(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Promote first: we may have been started with startForegroundService().
        val inForeground = startForegroundService(waiting = !RootConnection.isConnected)

        if (!inForeground || !shouldStartService(appLockRepository, this::class.java)) {
            Log.e(TAG, "Service not needed or not allowed in foreground. Stopping service.")
            stopSelfCompletely()
            return START_NOT_STICKY
        }

        isServiceRunning = true
        appLockRepository.setActiveBackend(BackendImplementation.ROOT)
        AppLockManager.stopAllOtherServices(this, this::class.java)
        NewAppAutoLocker.register(this, this)
        TrustedNetworkMonitor.register(this, this)

        if (stateJob == null) {
            config.addListener(configListener)
            RootConnection.onTasks = { taskMonitor?.onTasks(it) }
            stateJob = scope.launch { RootConnection.status.collect { onStateChanged(it.state) } }
        }
        mainHandler.removeCallbacks(reconnect)
        RootConnection.connect(this)

        return START_STICKY
    }

    private fun onStateChanged(state: RootConnection.State) {
        mainHandler.removeCallbacks(reconnect)
        when (state) {
            RootConnection.State.CONNECTED -> {
                connectedAt = SystemClock.elapsedRealtime()
                // Only a helper that keeps dying is retried more and more slowly.
                if (lastFailure != RootConnection.State.LOST) attempts = 0
                startMonitoring()
                if (KeepAlivePolicy.canAvoidForeground(Build.VERSION.SDK_INT)) {
                    scope.launch(Dispatchers.IO) { RootConnection.keepProcessAlive(packageName) }
                }
            }

            RootConnection.State.IDLE, RootConnection.State.CONNECTING -> {
                stopMonitoring()
                setWaiting(true)
            }

            RootConnection.State.LOST,
            RootConnection.State.NO_SU,
            RootConnection.State.DENIED,
            RootConnection.State.FAILED -> {
                stopMonitoring()
                setWaiting(true)
                if (state == RootConnection.State.LOST &&
                    SystemClock.elapsedRealtime() - connectedAt >= RootRetry.HEALTHY_AFTER_MS
                ) {
                    attempts = 0
                }
                // Failing to get it back is a new story with its own pace.
                if (lastFailure == RootConnection.State.LOST && state != RootConnection.State.LOST) attempts = 0
                lastFailure = state
                val delay = RootRetry.delayMs(state, attempts)
                LogUtils.d(TAG, "Root unavailable ($state), next try in ${delay ?: "-"} ms")
                if (delay != null) {
                    attempts++
                    mainHandler.postDelayed(reconnect, delay)
                }
            }
        }
    }

    private fun startMonitoring() {
        if (taskMonitor != null) return
        val monitor = TaskMonitor(
            context = this,
            backend = BackendImplementation.ROOT,
            pollIntervalMs = POLL_INTERVAL_MS,
            readTasks = {
                RootConnection.requestTasks()
                null
            },
            onActiveChanged = RootConnection::setWatching,
            onPaused = taskLocker::reset,
            onVisibleTasks = taskLocker::onVisibleTasks
        )
        if (!monitor.start()) return
        taskMonitor = monitor
        isMonitoring = true
        setWaiting(false)
        ProtectionWatchdog.requestCheck()
    }

    private fun stopMonitoring() {
        taskMonitor?.stop()
        taskMonitor = null
        if (isMonitoring) {
            isMonitoring = false
            // Lets another backend stand in while root is gone (see ProtectionWatchdog).
            ProtectionWatchdog.requestCheck()
        }
    }

    private fun setWaiting(waiting: Boolean) {
        if (waitingForRoot == waiting) return
        waitingForRoot = waiting
        keeper.updateNotification()
    }

    private fun release() {
        isServiceRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        stateJob?.let {
            it.cancel()
            stateJob = null
            config.removeListener(configListener)
            RootConnection.onTasks = null
        }
        stopMonitoring()
    }

    private fun stopSelfCompletely() {
        release()
        keeper.stop()
        stopSelf()
    }

    override fun onDestroy() {
        LogUtils.d(TAG, "RootAppLockService destroyed.")
        release()
        // Ends the helper process.
        RootConnection.disconnect()
        NewAppAutoLocker.unregister(this, this)
        TrustedNetworkMonitor.unregister(this)
        scope.cancel()
        keeper.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundService(waiting: Boolean): Boolean {
        ServiceForeground.ensureChannel(this, CHANNEL_ID, getString(R.string.service_channel_name_root))
        waitingForRoot = waiting
        return keeper.start()
    }

    private fun createNotification(waiting: Boolean): Notification {
        val text = if (waiting) {
            R.string.service_notification_waiting_root
        } else {
            R.string.service_notification_text_root
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(text))
            .setSmallIcon(R.drawable.baseline_shield_24)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            // Often there for a second only, until the service is kept alive in another way.
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
    }
}
