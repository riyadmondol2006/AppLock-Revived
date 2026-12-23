package dev.riyadm.applock.services

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import dev.riyadm.applock.core.systemlock.HostedPickerTracker
import dev.riyadm.applock.core.systemlock.SystemComponents
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.services.AppLockAccessibilityService.BiometricState
import dev.riyadm.applock.services.watchdog.ProtectionWatchdog
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object AppLockConstants {
    val KNOWN_RECENTS_CLASSES = setOf(
        "com.android.systemui.recents.RecentsActivity",
        "com.android.quickstep.RecentsActivity",
        "com.android.systemui.recents.RecentsView",
        "com.android.systemui.recents.RecentsPanelView",
    )

    val EXCLUDED_APPS = setOf(
        "com.android.systemui",
        "com.android.intentresolver",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "android.uid.system:1000",
        "com.google.android.googlequicksearchbox",
        "android",
        "com.google.android.gms",
        "com.google.android.webview"
    )

    val ACCESSIBILITY_SETTINGS_CLASSES = setOf(
        "com.android.settings.accessibility.AccessibilitySettings",
        "com.android.settings.accessibility.AccessibilityMenuActivity",
        "com.android.settings.accessibility.AccessibilityShortcutActivity",
        "com.android.settings.Settings\$AccessibilitySettingsActivity"
    )

    const val LAUNCHER_ACTIVITY_CLASS = "com.android.launcher3.uioverrides.QuickstepLauncher"

    /** Unlock durations at or above this value mean "until the screen turns off". */
    const val UNLOCK_UNTIL_SCREEN_OFF_MINUTES = 10_000
}

fun Context.isDeviceLocked(): Boolean {
    val keyguardManager = getSystemService(KeyguardManager::class.java)
    return keyguardManager?.isKeyguardLocked ?: false
}

@Suppress("DEPRECATION")
fun Context.isServiceRunning(serviceClass: Class<*>): Boolean {
    val manager = getSystemService(ActivityManager::class.java) ?: return false
    return manager.getRunningServices(Int.MAX_VALUE)
        .any { serviceClass.name == it.service.className }
}

/**
 * The clock of every unlock timer: relock windows, grace periods, stuck prompts. It keeps counting
 * in deep sleep and nobody can set it. With the wall clock, setting the time back would bring an
 * unlock window back that has already passed.
 */
internal fun lockClock(): Long = SystemClock.elapsedRealtime()

object AppLockManager {
    private const val TAG = "AppLockManager"

    /**
     * Apps that were unlocked and are still considered "in use". Several apps can be unlocked at
     * the same time in multi-window, so this is a set; [temporarilyUnlockedApp] is the most recent.
     */
    private val unlockedApps: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile
    var temporarilyUnlockedApp: String = ""
        private set

    /** Unlock and exit times; the relock countdown runs from the exit (see [RelockRules]). */
    private val timeline = UnlockTimeline()
    val isLockScreenShown = AtomicBoolean(false)

    /** Time at which a backend last requested the lock screen; used to detect a stuck flag. */
    private val lockScreenRequestedAt = AtomicLong(0L)
    private const val STUCK_LOCK_SCREEN_MS = 2_500L

    @Volatile
    var currentBiometricState: BiometricState? = null

    // Grace period tracking
    @Volatile
    private var recentlyLeftApp: String = ""

    @Volatile
    private var recentlyLeftTime: Long = 0L
    private const val GRACE_PERIOD_MS = 300L

    fun setRecentlyLeftApp(packageName: String) {
        recentlyLeftApp = packageName
        recentlyLeftTime = lockClock()
        LogUtils.d(TAG, "Left app $packageName at $recentlyLeftTime")
    }

    fun checkAndRestoreRecentlyLeftApp(packageName: String): Boolean {
        if (packageName == recentlyLeftApp && packageName.isNotEmpty()) {
            val elapsed = lockClock() - recentlyLeftTime
            if (elapsed <= GRACE_PERIOD_MS) {
                LogUtils.d(TAG, "Restoring unlock state for $packageName (elapsed: ${elapsed}ms)")
                markUnlocked(packageName)
                timeline.onReturned(packageName)
                recentlyLeftApp = ""
                recentlyLeftTime = 0L
                return true
            } else {
                recentlyLeftApp = ""
            }
        }
        return false
    }

    private val ALL_APP_LOCK_SERVICES = setOf(
        ShizukuAppLockService::class.java,
        RootAppLockService::class.java,
        UsageLockService::class.java
    )

    fun unlockApp(packageName: String) {
        val now = lockClock()
        markUnlocked(packageName)
        timeline.onUnlocked(packageName, now)
        isLockScreenShown.set(false)
        LogUtils.d(TAG, "App $packageName unlocked at $now")
        AppLockAccessibilityService.onAppUnlocked(packageName)
    }

    /** Marks an app as unlocked for the current session without starting an unlock-duration timer. */
    fun markUnlocked(packageName: String) {
        if (packageName.isEmpty()) return
        unlockedApps.add(packageName)
        temporarilyUnlockedApp = packageName
    }

    /**
     * True when [packageName] is a system picker that AppLock itself just opened (backup import /
     * export). It is let through and counted as unlocked for as long as it stays on screen, so a
     * file pick started inside AppLock is never interrupted by AppLock's own lock screen.
     */
    fun allowHostedPicker(packageName: String): Boolean {
        if (!SystemComponents.isPickerPackage(packageName)) return false
        if (!HostedPickerTracker.isHosted(lockClock())) return false
        markUnlocked(packageName)
        LogUtils.d(TAG, "Not locking $packageName: it was opened by AppLock itself")
        return true
    }

    fun temporarilyUnlockAppWithBiometrics(packageName: String) {
        unlockApp(packageName)
        reportBiometricAuthFinished()
    }

    @Volatile
    private var biometricStartedAt: Long = 0L
    private const val STUCK_BIOMETRIC_MS = 60_000L

    fun reportBiometricAuthStarted() {
        biometricStartedAt = lockClock()
        currentBiometricState = BiometricState.AUTH_STARTED
    }

    fun reportBiometricAuthFinished() {
        currentBiometricState = BiometricState.IDLE
    }

    /** True while a biometric prompt is up; a prompt that never reported back is ignored after a minute. */
    fun isBiometricAuthInProgress(): Boolean {
        if (currentBiometricState != BiometricState.AUTH_STARTED) return false
        if (lockClock() - biometricStartedAt > STUCK_BIOMETRIC_MS) {
            currentBiometricState = BiometricState.IDLE
            return false
        }
        return true
    }

    fun isAppTemporarilyUnlocked(packageName: String): Boolean =
        packageName.isNotEmpty() && packageName in unlockedApps

    fun unlockedAppsSnapshot(): Set<String> = unlockedApps.toSet()

    /**
     * Ends the unlocked session of a single app because it left the screen. It will need auth
     * again once its unlock duration, counted from now, has passed.
     */
    fun revokeTemporaryUnlock(packageName: String) {
        if (unlockedApps.remove(packageName)) {
            timeline.onLeft(packageName, lockClock())
            LogUtils.d(TAG, "Revoked temporary unlock for $packageName")
        }
        if (temporarilyUnlockedApp == packageName) {
            temporarilyUnlockedApp = unlockedApps.firstOrNull() ?: ""
        }
    }

    /** Ends every unlocked session (e.g. the home screen was reached); relock countdowns start now. */
    fun clearTemporarilyUnlockedApp() {
        val now = lockClock()
        unlockedApps.forEach { timeline.onLeft(it, now) }
        unlockedApps.clear()
        temporarilyUnlockedApp = ""
    }

    /** The device got locked: every unlock is forgotten. */
    fun forgetAllUnlocks() {
        clearTemporarilyUnlockedApp()
        timeline.clear()
    }

    fun clearAppUnlockState(packageName: String) {
        revokeTemporaryUnlock(packageName)
        timeline.forget(packageName)
        if (packageName == recentlyLeftApp) {
            recentlyLeftApp = ""
            recentlyLeftTime = 0L
        }
        LogUtils.d(TAG, "Cleared stale unlock state for $packageName")
    }

    /**
     * Forgets every unlock (session and unlock-duration timers) so each locked app requires
     * authentication again. Never disables protection.
     *
     * [closeApps] also closes locked apps (if the user opted in). Only pass true for an explicit
     * "lock all now" request; automatic re-locks (trust lost, profile switch, restore) must not
     * force-stop the app in use.
     */
    fun lockAllNow(closeApps: Boolean = false) {
        forgetAllUnlocks()
        recentlyLeftApp = ""
        recentlyLeftTime = 0L
        LogUtils.d(TAG, "All apps locked on request")
        AppLockAccessibilityService.recheckForegroundApp()
        // The app in front sends no new usage event, so this backend has to be told. Shizuku
        // and root read the tasks on screen on every check and see it on their own.
        UsageLockService.recheckForegroundApp()
        if (closeApps) dev.riyadm.applock.features.hardening.LockedAppCloser.onLockAllNow()
    }

    /**
     * True when [packageName] may be shown without authenticating: it is in use right now after
     * an unlock, or it left the screen less than [durationMinutes] ago (see [RelockRules]).
     * Read-only; lock backends use [resumeIfWithinUnlockDuration] instead.
     */
    fun isWithinUnlockDuration(packageName: String, durationMinutes: Int, now: Long): Boolean {
        if (!timeline.hasUnlock(packageName)) return false
        if (isAppTemporarilyUnlocked(packageName)) return true
        return timeline.mayReturnWithoutAuth(packageName, durationMinutes, now)
    }

    /**
     * For lock backends, when [packageName] is (back) on screen and not in an unlocked session:
     * returns true if it may stay unlocked, and then resumes its session so the countdown
     * pauses until it leaves again. An app in use is never locked because time passed.
     */
    fun resumeIfWithinUnlockDuration(packageName: String, durationMinutes: Int, now: Long): Boolean {
        if (!timeline.mayReturnWithoutAuth(packageName, durationMinutes, now, forgetExpired = true)) {
            return false
        }
        timeline.onReturned(packageName)
        markUnlocked(packageName)
        LogUtils.d(TAG, "Resumed unlocked session for $packageName")
        return true
    }

    /** Called by polling backends right before launching the lock screen activity. */
    fun markLockScreenRequested(now: Long = lockClock()) {
        lockScreenRequestedAt.set(now)
        isLockScreenShown.set(true)
    }

    /**
     * A polling backend sees a foreign app in the foreground while [isLockScreenShown] is set.
     * If the lock screen was requested long enough ago it never appeared (e.g. the background
     * activity start was blocked) or it died without resetting the flag, so reset it.
     *
     * [afterMs] is how long after the request the backend can still be behind: usage events lag,
     * while a backend that reads the tasks knows almost at once that the lock screen isn't there.
     */
    fun resetLockScreenFlagIfStuck(
        afterMs: Long = STUCK_LOCK_SCREEN_MS,
        now: Long = lockClock(),
    ): Boolean {
        if (!isLockScreenShown.get() || isBiometricAuthInProgress()) return false
        val requestedAt = lockScreenRequestedAt.get()
        if (now - requestedAt < afterMs) return false
        LogUtils.d(TAG, "Lock screen flag was stuck, resetting")
        isLockScreenShown.set(false)
        return true
    }

    fun onScreenOff() {
        isLockScreenShown.set(false)
        forgetAllUnlocks()
    }

    /**
     * Stops every polling lock service except [excludeService]. A service standing in for a
     * backend that can't lock is left to the [ProtectionWatchdog], which stops it on hand-back.
     *
     * One that was only just started isn't touched: Android kills the app when a service is
     * stopped between startForegroundService() and startForeground(). It checks whether it is
     * needed as soon as it is up, and stops itself if not.
     */
    fun stopAllOtherServices(context: Context, excludeService: Class<*>) {
        val fallbackService = ProtectionWatchdog.fallbackServiceClass()
        ALL_APP_LOCK_SERVICES
            .filter { it != excludeService && it != fallbackService && isUp(it) }
            .forEach {
                context.stopService(Intent(context, it))
            }
        LogUtils.d(TAG, "Stopped all main app lock services except ${excludeService.simpleName}.")
    }

    private fun isUp(service: Class<*>): Boolean = when (service) {
        UsageLockService::class.java -> UsageLockService.isServiceRunning
        ShizukuAppLockService::class.java -> ShizukuAppLockService.isServiceRunning
        RootAppLockService::class.java -> RootAppLockService.isServiceRunning
        else -> true
    }
}
