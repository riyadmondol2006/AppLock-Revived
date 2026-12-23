package dev.riyadm.applock.core.systemlock

import android.content.Context
import android.os.Process
import android.os.SystemClock
import dev.riyadm.applock.services.AppLockManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Knowledge about the system Package installer, which can be locked like any other app ("Package
 * installer" in the app list, shown with "Show system apps").
 *
 * Two things must keep working when it is locked:
 *  - anti-uninstall, which watches the installer's confirmation dialog for App Lock's own name.
 *    That dialog looks the same for "uninstall App Lock" and "update App Lock", so the flow is
 *    told apart by the installer activity that opened it;
 *  - App Lock's own update: installing it restarts App Lock, which forgets the unlock, and the
 *    installer's "App updated" screen would ask for authentication a second time.
 */
object InstallerFlows {

    val PACKAGES: Set<String> = setOf(
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
    )

    /** Both packages ship the AOSP classes, so the activity classes always start with this. */
    private const val ACTIVITY_CLASS_PREFIX = "com.android.packageinstaller."

    fun isInstallerPackage(packageName: String?): Boolean = packageName != null && packageName in PACKAGES

    /** Whether [className] is one of the installer's activities (not a dialog or view class). */
    fun isInstallerActivity(className: String?): Boolean =
        className != null && className.startsWith(ACTIVITY_CLASS_PREFIX)

    /** `UninstallerActivity`, `UninstallUninstalling`, `v2.ui.UninstallLaunch`, … */
    fun isUninstallActivity(className: String?): Boolean =
        isInstallerActivity(className) && className!!.contains("Uninstall", ignoreCase = true)

    /** `InstallStart`, `PackageInstallerActivity`, `InstallInstalling`, `v2.ui.InstallLaunch`, … */
    fun isInstallActivity(className: String?): Boolean =
        isInstallerActivity(className) && !isUninstallActivity(className) &&
                className!!.contains("Install", ignoreCase = true)

    /**
     * Whether an installer dialog that names App Lock must be treated as an uninstall attempt.
     * Only a dialog opened by a known install / update activity is let through; an unknown flow
     * is still blocked, as before.
     */
    fun isUninstallDialog(lastInstallerActivity: String?): Boolean = !isInstallActivity(lastInstallerActivity)

    /**
     * Whether a window of the installer must be covered by the "ask before uninstalling any app"
     * lock ([SystemComponents.UNINSTALL_KEY]).
     *
     * Unlike [isUninstallDialog] (anti-uninstall, which errs on the side of blocking), this needs
     * a known uninstall activity: install and update dialogs, and flows that can't be told apart,
     * never ask. Nothing is asked either when the Package installer is itself a locked app (its
     * own lock already covers the dialog), or when anti-uninstall just closed the dialog because
     * it was about App Lock itself.
     *
     * @param guardEnabled the setting is on and the accessibility backend is in use
     * @param windowPackage package of the window that changed or is on screen
     * @param lastInstallerActivity last installer activity seen, see [isInstallerActivity]
     * @param installerLocked the Package installer is locked like an app
     * @param blockedBySelfProtection anti-uninstall is closing this dialog right now
     */
    fun shouldGuardUninstall(
        guardEnabled: Boolean,
        windowPackage: String?,
        lastInstallerActivity: String?,
        installerLocked: Boolean,
        blockedBySelfProtection: Boolean = false,
    ): Boolean = guardEnabled &&
            isInstallerPackage(windowPackage) &&
            !installerLocked &&
            !blockedBySelfProtection &&
            isUninstallActivity(lastInstallerActivity)
}

/**
 * Right after App Lock itself was updated, the installer's "App updated" screen is still in
 * front, and the restarted App Lock no longer knows it was unlocked. It is let through once.
 */
object SelfUpdateGrace {
    const val WINDOW_MS = 2 * 60_000L

    private val consumed = AtomicBoolean(false)

    @Volatile
    private var lastUpdateTime: Long = -1L

    /** Pure rule: [lastUpdate] is a real update (not the first install) and happened within the window. */
    fun isWithinGrace(now: Long, firstInstall: Long, lastUpdate: Long): Boolean =
        lastUpdate > firstInstall && now - lastUpdate in 0..WINDOW_MS

    /**
     * Lets a locked Package installer through, once per process, when App Lock was updated
     * moments ago. The installer then counts as unlocked until it leaves the screen.
     */
    fun allowInstaller(context: Context, packageName: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!InstallerFlows.isInstallerPackage(packageName)) return false
        if (consumed.get()) return false
        // The update restarted App Lock. This clock can't be set, unlike the one the update time is
        // compared with.
        if (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() > WINDOW_MS) return false
        val info = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull() ?: return false
        if (lastUpdateTime < 0L) lastUpdateTime = info.lastUpdateTime
        if (!isWithinGrace(now, info.firstInstallTime, lastUpdateTime)) return false
        if (!consumed.compareAndSet(false, true)) return false
        AppLockManager.markUnlocked(packageName)
        return true
    }
}
