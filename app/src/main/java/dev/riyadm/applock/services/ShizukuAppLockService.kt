package dev.riyadm.applock.services

import android.app.IActivityManager
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.riyadm.applock.R
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository.Companion.shouldStartService
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.services.keepalive.KeepAlivePolicy
import dev.riyadm.applock.services.keepalive.KeepAliveProvider
import dev.riyadm.applock.services.keepalive.ProcessHosts
import dev.riyadm.applock.services.keepalive.ServiceKeeper
import dev.riyadm.applock.services.tasks.TaskChangeEvents
import dev.riyadm.applock.services.tasks.TaskLocker
import dev.riyadm.applock.services.tasks.TaskMonitor
import dev.riyadm.applock.services.tasks.VisibleTaskReader
import dev.riyadm.applock.services.watchdog.ProtectionWatchdog
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/**
 * Shizuku backend. Shizuku (non-root) has to be restarted by the user after every reboot and can
 * die at any time, so instead of giving up when it isn't ready this service stays in the
 * foreground and resumes monitoring as soon as the Shizuku binder (re)appears.
 */
class ShizukuAppLockService : Service() {
    private val appLockRepository: AppLockRepository by lazy { applicationContext.appLockRepository() }
    private val config: LockConfig by lazy { LockConfig.get(this) }
    private val taskLocker: TaskLocker by lazy {
        TaskLocker(this, appLockRepository, config) { taskMonitor?.checkIn(it) }
    }
    @Volatile
    private var taskMonitor: TaskMonitor? = null
    private val taskEvents by lazy { TaskChangeEvents(::shizukuActivityManager) { taskMonitor?.onTasksChanged() } }
    private val keeper: ServiceKeeper by lazy {
        ServiceKeeper(this, NOTIFICATION_ID) { createNotification(waitingForShizuku) }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var listenersRegistered = false
    private var waitingForShizuku = false

    companion object {
        private const val TAG = "ShizukuAppLockService"
        private const val NOTIFICATION_ID = 112
        private const val CHANNEL_ID = "ShizukuAppLockServiceChannel"

        /** [TaskChangeEvents] report an opened app at once; this is the safety net. */
        private const val POLL_INTERVAL_MS = 500L
        private const val PER_USER_RANGE = 100_000

        /** Held by the system; dies with the process. */
        private val processToken = Binder()

        @Volatile
        var isServiceRunning = false

        /** Shizuku is running, granted and the foreground is being watched (read by the watchdog). */
        @Volatile
        var isMonitoring = false
            private set
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        mainHandler.post { tryStartMonitoring() }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        mainHandler.post {
            LogUtils.d(TAG, "Shizuku binder died; waiting for it to come back")
            stopMonitoring()
            setWaiting(true)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLockManager.isLockScreenShown.set(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Promote first: we may have been started with startForegroundService().
        val inForeground = startForegroundService(waiting = !isShizukuAvailable())

        if (!inForeground || !shouldStartService(appLockRepository, this::class.java)) {
            Log.e(TAG, "Service not needed or not allowed in foreground. Stopping service.")
            stopSelfCompletely()
            return START_NOT_STICKY
        }

        if (Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
        ) {
            Log.e(TAG, "Shizuku permission not granted. Stopping service.")
            stopSelfCompletely()
            return START_NOT_STICKY
        }

        isServiceRunning = true
        appLockRepository.setActiveBackend(BackendImplementation.SHIZUKU)
        AppLockManager.stopAllOtherServices(this, this::class.java)
        NewAppAutoLocker.register(this, this)
        TrustedNetworkMonitor.register(this, this)

        if (!listenersRegistered) {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener, mainHandler)
            Shizuku.addBinderDeadListener(binderDeadListener, mainHandler)
            listenersRegistered = true
        }
        tryStartMonitoring()

        return START_STICKY
    }

    private fun tryStartMonitoring() {
        if (taskMonitor != null) return
        if (!shouldStartService(appLockRepository, this::class.java)) {
            stopSelfCompletely()
            return
        }
        if (!Shizuku.pingBinder()) {
            setWaiting(true)
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "Shizuku permission revoked. Stopping service.")
            stopSelfCompletely()
            return
        }

        val monitor = createTaskMonitor()
        if (monitor.start()) {
            taskMonitor = monitor
            setKeptAlive(true)
            isMonitoring = true
            setWaiting(false)
            ProtectionWatchdog.requestCheck()
        } else {
            Log.e(TAG, "Shizuku monitoring failed to start; waiting for Shizuku")
            setWaiting(true)
        }
    }

    private fun stopMonitoring() {
        taskMonitor?.stop()
        taskMonitor = null
        if (isMonitoring) {
            isMonitoring = false
            // Lets another backend stand in while Shizuku is gone (see ProtectionWatchdog).
            ProtectionWatchdog.requestCheck()
        }
    }

    private fun setWaiting(waiting: Boolean) {
        if (waitingForShizuku == waiting) return
        waitingForShizuku = waiting
        keeper.updateNotification()
    }

    private fun stopSelfCompletely() {
        isServiceRunning = false
        stopMonitoring()
        keeper.stop()
        stopSelf()
    }

    override fun onDestroy() {
        LogUtils.d(TAG, "ShizukuAppLockService destroyed.")
        stopMonitoring()
        setKeptAlive(false)
        if (listenersRegistered) {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            listenersRegistered = false
        }
        NewAppAutoLocker.unregister(this, this)
        TrustedNetworkMonitor.unregister(this)
        mainHandler.removeCallbacksAndMessages(null)
        isServiceRunning = false
        keeper.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun isShizukuAvailable(): Boolean {
        return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }

    private fun startForegroundService(waiting: Boolean): Boolean {
        ServiceForeground.ensureChannel(this, CHANNEL_ID, getString(R.string.service_channel_name_shizuku))
        waitingForShizuku = waiting
        return keeper.start()
    }

    private fun createNotification(waiting: Boolean): Notification {
        val text = if (waiting) {
            R.string.service_notification_waiting_shizuku
        } else {
            R.string.service_notification_text_shizuku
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

    /**
     * Has the system keep this process running, so no foreground service is needed for that, or
     * ends it. Lasts until the process ends, even if Shizuku stops.
     */
    private fun setKeptAlive(keep: Boolean) {
        if (!KeepAlivePolicy.canAvoidForeground(Build.VERSION.SDK_INT)) return
        if (ProcessHosts.Host.SHIZUKU in ProcessHosts.active == keep) return
        try {
            val activityManager = shizukuActivityManager()
            val userId = Process.myUid() / PER_USER_RANGE
            if (keep) {
                if (!KeepAliveProvider.hold(activityManager, packageName, userId, processToken)) return
            } else {
                KeepAliveProvider.release(activityManager, packageName, userId, processToken)
            }
            ProcessHosts.set(ProcessHosts.Host.SHIZUKU, keep)
        } catch (e: Throwable) {
            Log.w(TAG, "Shizuku couldn't change how the process is kept alive", e)
        }
    }

    private fun shizukuActivityManager(): IActivityManager =
        IActivityManager.Stub.asInterface(ShizukuBinderWrapper(SystemServiceHelper.getSystemService("activity")))

    private fun createTaskMonitor(): TaskMonitor {
        val tasks = VisibleTaskReader { name -> ShizukuBinderWrapper(SystemServiceHelper.getSystemService(name)) }
        return TaskMonitor(
            context = this,
            backend = BackendImplementation.SHIZUKU,
            pollIntervalMs = POLL_INTERVAL_MS,
            // No Shizuku.pingBinder() per tick: with a dead binder this fails and returns nothing,
            // and the binder-dead listener stops monitoring.
            readTasks = { runCatching(tasks::read).getOrNull() },
            onActiveChanged = taskEvents::watch,
            onPaused = taskLocker::reset,
            onVisibleTasks = taskLocker::onVisibleTasks
        )
    }
}
