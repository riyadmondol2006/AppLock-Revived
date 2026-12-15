package dev.riyadm.applock.services.watchdog

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dev.riyadm.applock.core.broadcast.AppLockServiceStarter
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.core.utils.hasUsagePermission
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.services.AppLockAccessibilityService
import dev.riyadm.applock.services.LockConfig
import dev.riyadm.applock.services.RootAppLockService
import dev.riyadm.applock.services.ShizukuAppLockService
import dev.riyadm.applock.services.UsageLockService
import dev.riyadm.applock.services.watchdog.FallbackPolicy.Alert
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

/**
 * Notices when the selected lock backend stops being able to lock apps (Shizuku died or lost its
 * permission, root was taken away, the accessibility service was unbound, usage access was revoked), lets another
 * backend the user already allowed stand in, hands back once the selected one recovers, and
 * tells the user when protection is degraded. Decisions are made by [FallbackPolicy].
 *
 * Only one backend ever locks at a time: the accessibility service locks only while it is
 * selected or the fallback, the Usage Stats service runs as a fallback only while [fallbackBackend]
 * says so (and stops itself otherwise), and switching the fallback off first takes its overlay
 * down. Everything runs on the main thread; backends report changes through [requestCheck].
 */
internal object ProtectionWatchdog {
    private const val TAG = "ProtectionWatchdog"

    /** Least time between attempts to (re)start a service that should be running but isn't. */
    private const val RESTART_INTERVAL_MS = 30_000L

    data class State(
        val selected: BackendImplementation,
        val status: FallbackPolicy.Status,
        val fallback: BackendImplementation?,
    )

    private val _state = MutableStateFlow<State?>(null)

    /** The latest decision; null until the first check ran. */
    val state: StateFlow<State?> = _state.asStateFlow()

    /** The backend standing in for the selected one, or null. Read by the backends on any thread. */
    @Volatile
    var fallbackBackend: BackendImplementation? = null
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val immediateCheck = Runnable { evaluate() }
    private val scheduledCheck = Runnable { evaluate() }

    @Volatile
    private var appContext: Context? = null
    private var startedAt = 0L
    private var degradedSince = 0L
    private var degradedBackend: BackendImplementation? = null
    private var lastAlert: Triple<Alert, BackendImplementation, BackendImplementation?>? = null
    private var lastFallbackStartAt = 0L
    private var lastPrimaryStartAt = 0L

    /** True when [backend] should lock apps right now: it is selected, or it stands in for the selected one. */
    fun isActiveLocker(backend: BackendImplementation, selected: BackendImplementation): Boolean =
        backend == selected || fallbackBackend == backend

    /** The lock service running as a fallback, which backend switches must leave to the watchdog. */
    fun fallbackServiceClass(): Class<*>? =
        if (fallbackBackend == BackendImplementation.USAGE_STATS) UsageLockService::class.java else null

    /** Starts watching; safe to call more than once. */
    fun start(context: Context) {
        val app = context.applicationContext
        mainHandler.post {
            if (appContext != null) return@post
            appContext = app
            startedAt = SystemClock.elapsedRealtime()
            registerListeners(app)
            evaluate()
        }
    }

    /** Something that affects a backend changed; re-evaluate soon. Safe to call from any thread. */
    fun requestCheck() {
        if (appContext == null) return
        mainHandler.removeCallbacks(immediateCheck)
        mainHandler.post(immediateCheck)
    }

    private fun registerListeners(context: Context) {
        LockConfig.get(context).addListener { requestCheck() }

        try {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) = requestCheck()
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "Can't watch accessibility settings", e)
        }

        try {
            context.getSystemService<AppOpsManager>()?.startWatchingMode(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                context.packageName
            ) { _, _ -> requestCheck() }
        } catch (e: Exception) {
            Log.w(TAG, "Can't watch usage access", e)
        }

        try {
            Shizuku.addBinderReceivedListenerSticky({ requestCheck() }, mainHandler)
            Shizuku.addBinderDeadListener({ requestCheck() }, mainHandler)
        } catch (e: Throwable) {
            Log.w(TAG, "Can't watch Shizuku", e)
        }
    }

    private fun evaluate() {
        val context = appContext ?: return
        try {
            val config = LockConfig.get(context)
            val now = SystemClock.elapsedRealtime()
            val selected = config.backend
            val health = readHealth(context)
            val primaryOk = FallbackPolicy.canLock(selected, health)

            if (primaryOk || degradedBackend != selected) {
                degradedSince = 0L
                degradedBackend = null
            }
            if (!primaryOk && degradedBackend == null) {
                degradedSince = now
                degradedBackend = selected
            }

            val decision = FallbackPolicy.decide(
                FallbackPolicy.Input(
                    selected = selected,
                    protectEnabled = config.protectEnabled,
                    hasLockedApps = config.hasLockedApps(),
                    fallbackEnabled = WatchdogSettings.isAutoFallbackEnabled(context),
                    health = health,
                    degradedForMs = if (primaryOk) 0L else now - degradedSince,
                    sinceStartMs = now - startedAt,
                )
            )

            applyFallback(context, selected, decision.fallback, now)
            if (!primaryOk && config.protectEnabled) restartPrimaryIfPossible(context, selected, health, now)
            updateAlert(context, selected, decision)

            _state.value = State(selected, decision.status, decision.fallback)

            mainHandler.removeCallbacks(scheduledCheck)
            decision.recheckInMs?.let { mainHandler.postDelayed(scheduledCheck, it) }
        } catch (e: Exception) {
            Log.e(TAG, "Watchdog check failed", e)
        }
    }

    private fun readHealth(context: Context) = BackendHealth(
        accessibilityConnected = AppLockAccessibilityService.isConnected,
        usageAccessGranted = context.hasUsagePermission(),
        usageServiceRunning = UsageLockService.isServiceRunning,
        shizukuMonitoring = ShizukuAppLockService.isMonitoring,
        rootMonitoring = RootAppLockService.isMonitoring,
    )

    private fun applyFallback(
        context: Context,
        selected: BackendImplementation,
        target: BackendImplementation?,
        now: Long,
    ) {
        val previous = fallbackBackend
        if (target == previous) {
            // The fallback service may have been killed; bring it back, but not in a loop.
            if (target == BackendImplementation.USAGE_STATS && !UsageLockService.isServiceRunning &&
                now - lastFallbackStartAt >= RESTART_INTERVAL_MS
            ) {
                startUsageFallback(context, now)
            }
            return
        }

        // Set before starting or stopping anything: the services read it to know their role.
        fallbackBackend = target
        LogUtils.d(TAG, "Fallback ${previous ?: "none"} -> ${target ?: "none"} (selected $selected)")

        // One that is still starting sees that it isn't needed and stops itself; stopping it from
        // here before it called startForeground() would crash the app.
        if (previous == BackendImplementation.USAGE_STATS && selected != BackendImplementation.USAGE_STATS &&
            UsageLockService.isServiceRunning
        ) {
            try {
                context.stopService(Intent(context, UsageLockService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't stop the Usage Stats fallback", e)
            }
        }
        // Takes the accessibility overlay down when it stops standing in, or locks what is on
        // screen right away when it starts.
        if (previous == BackendImplementation.ACCESSIBILITY || target == BackendImplementation.ACCESSIBILITY) {
            AppLockAccessibilityService.recheckForegroundApp()
        }
        if (target == BackendImplementation.USAGE_STATS) startUsageFallback(context, now)
    }

    private fun startUsageFallback(context: Context, now: Long) {
        lastFallbackStartAt = now
        val intent = Intent(context, UsageLockService::class.java)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException: the alert still tells the user.
            Log.e(TAG, "Couldn't start the Usage Stats fallback", e)
        }
    }

    /**
     * The selected backend is down but could run (Shizuku is back and granted, usage access is
     * granted) while its service isn't running, e.g. after it was killed: start it again.
     */
    private fun restartPrimaryIfPossible(
        context: Context,
        selected: BackendImplementation,
        health: BackendHealth,
        now: Long,
    ) {
        if (now - lastPrimaryStartAt < RESTART_INTERVAL_MS) return
        val startable = when (selected) {
            BackendImplementation.SHIZUKU -> !ShizukuAppLockService.isServiceRunning && isShizukuReady()
            BackendImplementation.USAGE_STATS -> !UsageLockService.isServiceRunning && health.usageAccessGranted
            // While it runs it gets root back by itself.
            BackendImplementation.ROOT -> !RootAppLockService.isServiceRunning
            // The system binds it whenever it is enabled; it can't be started from here.
            BackendImplementation.ACCESSIBILITY -> false
        }
        if (!startable) return
        lastPrimaryStartAt = now
        LogUtils.d(TAG, "Restarting the $selected service")
        AppLockServiceStarter.startAppropriateServices(context, context.appLockRepository())
    }

    private fun isShizukuReady(): Boolean = runCatching {
        Shizuku.pingBinder() && !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun updateAlert(context: Context, selected: BackendImplementation, decision: FallbackPolicy.Decision) {
        val key = if (decision.alert == Alert.NONE) null else Triple(decision.alert, selected, decision.fallback)
        if (key == lastAlert) return
        lastAlert = key
        if (key == null) {
            WatchdogNotifier.cancel(context)
        } else {
            LogUtils.d(TAG, "Alert ${decision.alert}: $selected can't lock, fallback ${decision.fallback}")
            WatchdogNotifier.show(context, decision.alert, selected, decision.fallback)
        }
    }
}
