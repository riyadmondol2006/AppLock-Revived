package dev.riyadm.applock.services.tasks

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.riyadm.applock.core.systemlock.HostedApps
import dev.riyadm.applock.core.systemlock.SelfUpdateGrace
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.features.lockscreen.ui.PasswordOverlayActivity
import dev.riyadm.applock.services.AppLockConstants
import dev.riyadm.applock.services.AppLockManager
import dev.riyadm.applock.services.LockConfig
import dev.riyadm.applock.services.RelockRules

/**
 * Locks apps from what [TaskMonitor] sees: ends the sessions of apps that left the screen and
 * opens the lock screen over a locked one. Shared by the Shizuku and root backends.
 */
internal class TaskLocker(
    private val context: Context,
    private val repository: AppLockRepository,
    private val config: LockConfig,
    /** Asks for the tasks on screen again after a delay. */
    private val checkAgainIn: (delayMs: Long) -> Unit,
) {
    private var previousForegroundPackage = ""
    private var previousVisiblePackages: List<String> = emptyList()

    /** Apps that were on screen when another one came to the front, and when that was. */
    private var leftPackages: Set<String> = emptySet()
    private var leftAt = 0L

    /** Forgets the foreground app, so the next one seen counts as newly opened. */
    fun reset() {
        previousForegroundPackage = ""
        previousVisiblePackages = emptyList()
        leftPackages = emptySet()
    }

    fun onVisibleTasks(top: ComponentName, visiblePackages: List<String>, timeMillis: Long) {
        // A Google app task showing Gemini stands for the locked Gemini entry.
        val packageName = HostedApps.lockTargetFor(top.packageName, top.className, config::isLocked)
            ?: top.packageName
        val previous = previousForegroundPackage
        previousForegroundPackage = packageName
        // An app that was left stays visible behind the next one until the animation ends, so it
        // can disappear without a change of the foreground app.
        val changed = packageName != previous || visiblePackages != previousVisiblePackages
        if (packageName != previous) {
            leftPackages = previousVisiblePackages.toSet() + previous
            leftAt = timeMillis
        }
        previousVisiblePackages = visiblePackages

        if (changed) {
            val triggerExclusions = repository.getTriggerExcludedApps()
            if (packageName != previous && previous in triggerExclusions) {
                LogUtils.d(TAG, "Trigger app $previous is excluded, not locking $packageName")
                if (config.isLocked(packageName)) {
                    AppLockManager.markUnlocked(packageName)
                }
            } else if (packageName !in triggerExclusions &&
                !RelockRules.isTransientSystemPackage(packageName)
            ) {
                // Apps that are no longer on screen end their unlocked session and start their
                // relock countdown. A permission dialog or the chooser on top doesn't count.
                RelockRules.sessionsToEnd(
                    AppLockManager.unlockedAppsSnapshot(),
                    visiblePackages,
                    RelockRules::isTransientSystemPackage
                ).forEach(AppLockManager::revokeTemporaryUnlock)
            }
        }

        // We only get here when our own lock screen is not on top. Android can refuse to open it
        // (START_ABORTED, seen now and then on Android 17) without telling the app: ask again.
        AppLockManager.resetLockScreenFlagIfStuck(LOCK_SCREEN_MISSING_MS, timeMillis)

        for (candidate in visiblePackages) {
            if (candidate == context.packageName || candidate in AppLockConstants.EXCLUDED_APPS) continue
            // Home was pressed on the lock screen: the app below it is still there until the
            // animation ends, and locking it again would put the lock screen over the home screen.
            // One that stays, such as the other half of a split screen, is locked a moment later.
            if (candidate != packageName && candidate in leftPackages && timeMillis - leftAt < LEAVING_MS) continue
            if (checkAndLockApp(candidate, previous, timeMillis)) break
        }
    }

    private fun checkAndLockApp(packageName: String, triggeringPackage: String, currentTime: Long): Boolean {
        if (!config.isLocked(packageName)) return false
        if (AppLockManager.allowHostedPicker(packageName)) return false
        if (SelfUpdateGrace.allowInstaller(context, packageName)) return false
        if (TrustedNetworkMonitor.isTrusted() && !repository.policyFor(packageName).requireBoth) return false
        if (AppLockManager.isAppTemporarilyUnlocked(packageName)) return false
        // Back within its relock window (or the post-unlock grace): resume the session.
        if (AppLockManager.resumeIfWithinUnlockDuration(
                packageName,
                repository.getUnlockTimeDuration(packageName),
                currentTime
            )
        ) {
            return false
        }
        if (AppLockManager.isBiometricAuthInProgress()) return false
        if (AppLockManager.isLockScreenShown.get()) return false

        LogUtils.d(TAG, "Locked app detected: $packageName. Showing overlay.")
        AppLockManager.markLockScreenRequested(currentTime)

        val intent = Intent(context, PasswordOverlayActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_FROM_BACKGROUND or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra("locked_package", packageName)
            putExtra("triggering_package", triggeringPackage)
        }

        return try {
            context.startActivity(intent)
            checkAgainIn(LOCK_SCREEN_CHECK_MS)
            true
        } catch (e: Exception) {
            AppLockManager.isLockScreenShown.set(false)
            Log.e(TAG, "Failed to start password overlay: ${e.message}", e)
            false
        }
    }

    private companion object {
        const val TAG = "TaskLocker"

        /** When to look whether the lock screen really came up. */
        const val LOCK_SCREEN_CHECK_MS = 500L

        /** Another app on top this long after the request means it didn't. */
        const val LOCK_SCREEN_MISSING_MS = 400L

        /** How long an app that is being left may stay on screen before it is locked again. */
        const val LEAVING_MS = 1_000L
    }
}
