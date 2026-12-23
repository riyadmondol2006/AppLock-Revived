package dev.riyadm.applock.services

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.database.ContentObserver
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dev.riyadm.applock.R
import dev.riyadm.applock.core.broadcast.DeviceAdmin
import dev.riyadm.applock.core.systemlock.HostedApps
import dev.riyadm.applock.core.systemlock.InstallerFlows
import dev.riyadm.applock.core.systemlock.SelfUpdateGrace
import dev.riyadm.applock.core.systemlock.SystemComponents
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.core.utils.enableAccessibilityServiceWithShizuku
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.features.admin.DeviceAdminController
import dev.riyadm.applock.features.lockscreen.ui.LockScreenOverlayManager
import dev.riyadm.applock.services.AppLockConstants.ACCESSIBILITY_SETTINGS_CLASSES
import dev.riyadm.applock.services.AppLockConstants.EXCLUDED_APPS
import dev.riyadm.applock.services.keepalive.ProcessHosts
import dev.riyadm.applock.services.recents.RecentsGuard
import dev.riyadm.applock.services.watchdog.ProtectionWatchdog
import rikka.shizuku.Shizuku

@SuppressLint("AccessibilityPolicy")
class AppLockAccessibilityService : AccessibilityService() {
    private val appLockRepository: AppLockRepository by lazy { applicationContext.appLockRepository() }
    private val config: LockConfig by lazy { LockConfig.get(this) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val appLabel: String by lazy { getString(R.string.app_name) }

    @Volatile
    private var keyboardPackages: Set<String> = emptySet()
    private var launcherPackages: Set<String> = emptySet()
    private var launcherPackagesLoadedAt = 0L

    /** Package of the last application window that came to the foreground. */
    private var lastForegroundPackage = ""
    private var triggeringPackage = ""

    private var overlayManager: LockScreenOverlayManager? = null

    /** Package the lock overlay currently protects (also while it is hidden for a biometric prompt). */
    private var overlayPackage: String? = null

    /** When the lock of [overlayPackage] was put up. */
    private var lockRaisedAt = 0L

    /**
     * Whether [overlayPackage] was itself seen as an app on screen. False for a lock that was only
     * raised for something floating: the quick settings tiles, an uninstall dialog, a Gemini
     * overlay, a bubble. Once that is gone there is nothing left to cover.
     */
    private var lockCoversApp = false

    /** When the app under the lock started to leave the screen (see [takeDownLock]); 0 if it isn't. */
    private var leavingSince = 0L

    /** When another window became the active one after that; 0 if none has yet. */
    private var leftAt = 0L

    /** Apps the user backed out of from the lock screen; scans don't re-lock them until reopened. */
    private val exitedPackages = mutableSetOf<String>()
    private var exitSuppressedUntil = 0L

    private var receiversRegistered = false
    private var observerRegistered = false

    /**
     * Hosted apps (Gemini inside the Google app): the locked entry the host's current activity
     * stands for, keyed by host package. Set from the activity class of the host's window events.
     */
    private val hostedActivityTargets = mutableMapOf<String, String>()

    /** A Gemini overlay (assist gesture) the host drew over another app, if one is believed on screen. */
    private var hostedOverlay: HostedOverlay? = null
    private val hostActivityClassCache = HashMap<String, Boolean>()

    /** Last Package installer activity on screen; tells an update dialog from an uninstall one. */
    private var lastInstallerActivity: String? = null

    /**
     * [reported]: the window is listed in [getWindows], so its presence can be checked. Voice
     * interaction windows are not listed; such an overlay is assumed present until the user
     * switches apps, closes the lock screen or the screen turns off.
     */
    private class HostedOverlay(val host: String, val target: String, val windowId: Int, val reported: Boolean)

    /** Spots the quick settings tiles / connectivity panel for "lock system components". */
    private val quickSettingsProbe by lazy { QuickSettingsProbe(this) }
    private var quickSettingsScanPending = false
    private val quickSettingsScanRunnable = Runnable {
        quickSettingsScanPending = false
        scanVisibleWindows()
    }

    /** Lock settings changed (e.g. the quick settings guard was switched): reconcile what is on screen. */
    private val configListener: () -> Unit = {
        quickSettingsProbe.invalidate()
        scheduleWindowScan()
        updateRecentsGuard()
    }

    /** Covers the previews of locked apps while the Recents screen is open. */
    private val recentsGuard by lazy {
        RecentsGuard(this, lockedPackages = { config.lockedApps() }, packagesToHide = ::packagesHiddenInRecents)
    }
    private var recentsLabelsFor: Set<String>? = null
    private var recentsLocales: LocaleList? = null

    enum class BiometricState {
        IDLE, AUTH_STARTED
    }

    companion object {
        private const val TAG = "AppLockAccessibility"
        private const val SETTINGS_PACKAGE = "com.android.settings"
        private val PACKAGE_INSTALLER_PACKAGES = InstallerFlows.PACKAGES
        private const val HOST_ACTIVITY_CACHE_LIMIT = 256
        private const val WINDOW_SCAN_DELAY_MS = 150L

        /** How often to look whether the app under the lock is gone, and for how long at most. */
        private const val LEAVING_CHECK_MS = 50L
        private const val MAX_LEAVING_MS = 10_000L

        /** How long an app can still be seen shrinking away after the home app became active. */
        private const val CLOSING_ANIMATION_MS = 350L

        /** How long after the first sign of an app its window may still be missing from the list. */
        private const val APP_START_MS = 1_000L

        /** Looks after a lock was taken down without being unlocked, or was kept after all. */
        private val LATE_SCAN_DELAYS_MS = longArrayOf(600L, 1_500L, 3_000L)

        @SuppressLint("InlinedApi")
        private const val TOP_WINDOW_CHANGES = AccessibilityEvent.WINDOWS_CHANGE_ADDED or
                AccessibilityEvent.WINDOWS_CHANGE_REMOVED or AccessibilityEvent.WINDOWS_CHANGE_LAYER or
                AccessibilityEvent.WINDOWS_CHANGE_ACTIVE or AccessibilityEvent.WINDOWS_CHANGE_FOCUSED
        private const val EXIT_SUPPRESSION_MS = 1_000L
        private const val EXIT_VERIFY_DELAY_MS = 1_200L
        private const val LAUNCHER_CACHE_MS = 60_000L
        private const val QUICK_SETTINGS_SCAN_DELAY_MS = 120L
        private const val UNINSTALL_BACK_DELAY_MS = 80L
        private val FLOATING_GUARD_KEYS = listOf(SystemComponents.QUICK_SETTINGS_KEY, SystemComponents.UNINSTALL_KEY)
        private const val MAX_PARENT_WALK = 40

        @Volatile
        var isServiceRunning = false

        @Volatile
        private var instance: AppLockAccessibilityService? = null

        /** Bound and connected, so able to lock apps (read by the watchdog). */
        val isConnected: Boolean get() = instance != null

        /**
         * Shows the lock overlay for [packageName] again, e.g. after a biometric prompt started
         * from the overlay was cancelled. Safe to call from any thread; does nothing if the app
         * was unlocked meanwhile or is no longer on screen. When the accessibility service is not
         * running, the lock-screen state is reset so a polling backend re-locks on its next tick.
         */
        fun requestRelock(packageName: String) {
            val service = instance
            if (service == null) {
                AppLockManager.reportBiometricAuthFinished()
                AppLockManager.isLockScreenShown.set(false)
                return
            }
            service.mainHandler.post { service.relock(packageName) }
        }

        /** Re-evaluates what is on screen, locking anything that is no longer unlocked. */
        fun recheckForegroundApp() {
            val service = instance ?: return
            service.mainHandler.post {
                service.scanVisibleWindows()
                // After a profile switch a lock that stays can ask for something else.
                service.overlayManager?.refreshPolicy()
            }
        }

        internal fun onAppUnlocked(packageName: String) {
            val service = instance ?: return
            service.mainHandler.post {
                if (service.overlayPackage == packageName) {
                    service.dismissOverlay()
                }
            }
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            try {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        LogUtils.d(TAG, "Screen off detected. Resetting AppLock state.")
                        AppLockManager.onScreenOff()
                        exitedPackages.clear()
                        clearHostedState()
                    }

                    Intent.ACTION_USER_PRESENT -> {
                        // An app opened from a lock-screen notification is already in the
                        // foreground once the keyguard goes away, without a new window event.
                        lastForegroundPackage = ""
                        scheduleWindowScan()
                    }
                }
            } catch (e: Exception) {
                logError("Error in screenStateReceiver", e)
            }
        }
    }

    private val imeObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refreshKeyboardPackages()
        }
    }

    private val windowScanRunnable = Runnable { scanVisibleWindows() }
    private val leavingCheck = Runnable { checkLeaving() }
    private val lateWindowScan = Runnable { if (instance === this) scanVisibleWindows() }

    override fun onCreate() {
        super.onCreate()
        try {
            isServiceRunning = true
            AppLockManager.reportBiometricAuthFinished()
            AppLockManager.isLockScreenShown.set(false)
            startPrimaryBackendService()

            overlayManager = LockScreenOverlayManager(this)

            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(
                this,
                screenStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiversRegistered = true
        } catch (e: Exception) {
            logError("Error in onCreate", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            serviceInfo = serviceInfo.apply {
                eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                        AccessibilityEvent.TYPE_WINDOWS_CHANGED
                feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
                packageNames = null
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                        AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }

            instance = this
            isServiceRunning = true
            ProcessHosts.set(ProcessHosts.Host.ACCESSIBILITY, true)
            refreshKeyboardPackages()
            registerImeObserver()
            NewAppAutoLocker.register(this, this)
            TrustedNetworkMonitor.register(this, this)
            config.addListener(configListener)
            updateRecentsGuard()

            Log.d(TAG, "Accessibility service connected")
            appLockRepository.setActiveBackend(BackendImplementation.ACCESSIBILITY)

            // A locked app may already be open (e.g. right after boot); check what is on screen.
            lastForegroundPackage = ""
            scheduleWindowScan()
            ProtectionWatchdog.requestCheck()
        } catch (e: Exception) {
            logError("Error in onServiceConnected", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        try {
            handleAccessibilityEvent(event)
        } catch (e: Exception) {
            logError("Unhandled error in onAccessibilityEvent", e)
        }
    }

    private fun handleAccessibilityEvent(event: AccessibilityEvent) {
        val packageName = event.packageName?.toString()
        if (packageName == null) {
            // These events carry no package. An app can come back on screen with nothing else: a
            // swipe to Recents that ends where it began takes its lock down, and the app then
            // gets no event of its own. A window that a lock covers can also go away like this
            // (an uninstall dialog that closes on its own, a Gemini overlay timing out).
            if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED && changesWhatIsOnTop(event) &&
                (overlayPackage != null || config.lockedApps().isNotEmpty())
            ) {
                scheduleWindowScan()
            }
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            trackInstallerFlow(event, packageName)
        }
        // Not tied to the detection method: the previews can only be covered from here.
        if (isRecentsGuardActive()) onRecentsCandidateEvent(event, packageName)

        // Guard the admin / uninstall screens only while anti-uninstall is on, and not during the
        // short grace period after the user authenticated to turn it off.
        var selfProtected = false
        if ((packageName == SETTINGS_PACKAGE || packageName in PACKAGE_INSTALLER_PACKAGES) &&
            config.antiUninstallEnabled && !DeviceAdminController.isDisableGraceActive()
        ) {
            selfProtected = checkForDeviceAdminDeactivation(event, packageName)
        }

        if (!config.protectEnabled || !shouldAccessibilityHandleLocking()) {
            dismissOverlay()
            return
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> scheduleWindowScan()
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                onWindowStateChanged(event, packageName)
                if (InstallerFlows.isInstallerPackage(packageName)) maybeGuardUninstall(packageName, selfProtected)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> onWindowContentChanged(event, packageName)
        }

        if (config.lockQuickSettings) onQuickSettingsCandidateEvent(event, packageName)
    }

    /**
     * The quick settings tiles live in SystemUI's shade, and the connectivity panels in a Settings
     * activity, so only their events can mean the panel appeared or went away. Settings is busy,
     * so it is only watched for new windows. Scans are throttled, not debounced: a shade being
     * pulled down streams events, and the lock has to come up while it is still moving.
     */
    private fun onQuickSettingsCandidateEvent(event: AccessibilityEvent, packageName: String) {
        val relevant = when (packageName) {
            SystemComponents.SYSTEMUI_PACKAGE -> true
            SystemComponents.SETTINGS_PACKAGE ->
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            else -> false
        }
        if (!relevant || quickSettingsScanPending) return
        quickSettingsScanPending = true
        mainHandler.postDelayed(quickSettingsScanRunnable, QUICK_SETTINGS_SCAN_DELAY_MS)
    }

    // --- Recents previews ---------------------------------------------------------------------

    private fun isRecentsGuardActive(): Boolean =
        config.hideInRecents && config.protectEnabled && config.lockedApps().isNotEmpty()

    private fun updateRecentsGuard() {
        val active = isRecentsGuardActive() && instance === this
        recentsGuard.setEnabled(active)
        if (!active) return
        // The set is replaced, never modified, on every edit (see LockConfig).
        val locked = config.lockedApps()
        if (locked != recentsLabelsFor) {
            recentsLabelsFor = locked
            recentsGuard.refreshLabels()
        }
    }

    private fun onRecentsCandidateEvent(event: AccessibilityEvent, packageName: String) {
        // Phones whose launcher has no Recents of its own use an activity of SystemUI.
        val isSystemRecents = packageName == SystemComponents.SYSTEMUI_PACKAGE &&
                event.className in AppLockConstants.KNOWN_RECENTS_CLASSES
        if (packageName !in recentsHosts() - SystemComponents.SYSTEMUI_PACKAGE && !isSystemRecents) return
        val newWindow = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val isLeaving = event.contentChangeTypes and
                AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED != 0
        val title = if (newWindow) event.text.firstOrNull()?.toString() else null
        recentsGuard.onLauncherEvent(
            newWindow = newWindow,
            title = title.takeUnless { isLeaving },
            closedTitle = title.takeIf { isLeaving },
            recentsHosts = recentsHosts(),
            onlyRecents = isSystemRecents || packageName == systemRecentsPackage && packageName != defaultHomePackage
        )
    }

    /** The apps that can show the Recents screen. */
    private fun recentsHosts(): Set<String> =
        launcherPackages() + setOfNotNull(systemRecentsPackage, SystemComponents.SYSTEMUI_PACKAGE)

    /** Locked apps that would ask for authentication if they were opened right now. */
    private fun packagesHiddenInRecents(): Set<String> {
        val trusted = TrustedNetworkMonitor.isTrusted()
        val now = lockClock()
        return config.lockedApps().filterTo(HashSet()) { pkg ->
            !AppLockManager.isWithinUnlockDuration(pkg, appLockRepository.getUnlockTimeDuration(pkg), now) &&
                    (!trusted || appLockRepository.policyFor(pkg).requireBoth)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The names on the cards follow the language.
        if (newConfig.locales != recentsLocales) {
            recentsLocales = newConfig.locales
            recentsGuard.refreshLabels()
        }
    }

    private fun onWindowStateChanged(event: AccessibilityEvent, packageName: String) {
        if (packageName in launcherPackages()) {
            scheduleWindowScan()
            // Home/recents reached: the exit is done, so returning to the app (e.g. from its
            // recents card) is a real reopen and must lock at once, not after the exit check.
            if (exitedPackages.isNotEmpty()) {
                exitedPackages.clear()
                exitSuppressedUntil = 0L
            }
            // Home reached: the host's Gemini screen is gone; its later windows (Discover) aren't Gemini.
            hostedActivityTargets.clear()
        }
        if (packageName == this.packageName) return
        if (handleDeviceLocked()) return
        if (HostedApps.isHostPackage(packageName)) {
            onHostWindowStateChanged(event, packageName)
            return
        }
        if (isIgnoredPackage(packageName) && !isLockedKeyboardScreen(event, packageName)) return

        val className = event.className?.toString().orEmpty()
        if (className.startsWith("android.widget.Toast")) return

        when (windowTypeOf(event.windowId)) {
            null, AccessibilityWindowInfo.TYPE_APPLICATION -> onForegroundChanged(packageName)

            AccessibilityWindowInfo.TYPE_SYSTEM -> {
                // Floating windows / overlays drawn by other apps: they never change the
                // foreground app, but a locked app must not show content in one either.
                if (packageName !in exitedPackages) maybeLock(packageName)
            }

            else -> Unit // keyboards, split-screen divider, other accessibility overlays
        }
    }

    /**
     * Content changes are by far the most frequent event, so everything that ends here for an
     * app that isn't locked, or is unlocked, only reads memory: no binder calls, no copies.
     */
    private fun onWindowContentChanged(event: AccessibilityEvent, eventPackage: String) {
        if (isLauncherPaneChange(event) && eventPackage in launcherPackages()) {
            scheduleWindowScan()
        }
        // The Google app is never locked itself, but its Gemini screens stand for Gemini.
        val packageName = if (HostedApps.isHostPackage(eventPackage)) {
            hostedTargetFor(eventPackage) ?: return
        } else {
            eventPackage
        }
        if (!config.isLocked(packageName)) return
        if (packageName == this.packageName || isIgnoredPackage(packageName)) return
        if (packageName in exitedPackages) return
        if (AppLockManager.isAppTemporarilyUnlocked(packageName)) return
        if (AppLockManager.isWithinUnlockDuration(
                packageName,
                appLockRepository.getUnlockTimeDuration(packageName),
                lockClock()
            )
        ) {
            return
        }
        if (packageName == overlayPackage && overlayManager?.isShowing == true) {
            // Already covered: only re-assert the overlay (cheap, no binder calls), e.g. after a
            // cancelled biometric prompt. The keyguard check below is not needed for that.
            maybeLock(packageName)
            return
        }
        // On a trusted network maybeLock would decline anyway; skip the binder calls below.
        if (TrustedNetworkMonitor.isTrusted() && !appLockRepository.policyFor(packageName).requireBoth) return
        if (handleDeviceLocked()) return

        // Stale events from an app that just left the screen must not lock the new foreground.
        if (packageName != lastForegroundPackage && packageName != overlayPackage) {
            val snapshot = visibleWindows()
            if (packageName !in snapshot.appPackages && packageName !in snapshot.floatingPackages) return
        }
        // A dialog over a locked app: the lock below covers both and stays (see onForegroundChanged).
        val overlay = overlayPackage
        if (overlay != null && overlay != packageName && isDialogOverHiddenApps(visibleWindows())) return
        maybeLock(packageName)
    }

    private fun onForegroundChanged(packageName: String) {
        val previous = lastForegroundPackage
        lastForegroundPackage = packageName
        if (previous != packageName) triggeringPackage = previous
        if (packageName == overlayPackage && previous in recentsHosts()) {
            // Opened again before its lock was down.
            leavingSince = 0L
            overlayManager?.regainFocus(reopened = true)
        }

        // Switching apps closes an assist overlay that the window list can't show us.
        hostedOverlay?.let {
            if (!it.reported && previous != packageName && packageName != it.target) hostedOverlay = null
        }

        if (packageName in exitedPackages && SystemClock.uptimeMillis() >= exitSuppressedUntil) {
            exitedPackages.remove(packageName)
        }

        val triggerExcluded = appLockRepository.getTriggerExcludedApps()
        if (previous != packageName && previous in triggerExcluded) {
            // Opened from a trigger-excluded app: don't lock it for this session.
            if (config.isLocked(packageName)) {
                AppLockManager.markUnlocked(packageName)
            }
            return
        }

        val unlocked = AppLockManager.unlockedAppsSnapshot() - packageName
        val overlay = overlayPackage
        var lockStaysBelow = false
        if ((unlocked.isNotEmpty() && packageName !in triggerExcluded) || (overlay != null && overlay != packageName)) {
            val snapshot = visibleWindows()
            if (snapshot.complete) {
                // Another app's dialog on top: the apps below are no longer listed, but they are
                // still to be seen around it. Nothing below was left, and a lock stays.
                val overDialog = packageName !in recentsHosts() && isDialogOverHiddenApps(snapshot)
                // A permission dialog, the chooser or the system UI on top doesn't mean the
                // user left the app below.
                if (!overDialog && packageName !in triggerExcluded && !isTransientWindow(packageName)) {
                    RelockRules.sessionsToEnd(unlocked, snapshot.appPackages, ::isTransientWindow)
                        .filter { !isFloatingGuardOnScreen(it, snapshot) }
                        .forEach(AppLockManager::revokeTemporaryUnlock)
                }
                if (overlay != null && overlay in snapshot.appPackages) lockCoversApp = true
                if (overlay != null && overlay != packageName && overlay !in snapshot.appPackages &&
                    !isFloatingGuardOnScreen(overlay, snapshot)
                ) {
                    if (overDialog && lockCoversApp) {
                        lockStaysBelow = true
                    } else {
                        takeDownLock(goingHome = packageName in recentsHosts())
                    }
                }
            }
            // Windows that are animating out are still listed; look again once they settle.
            scheduleWindowScan()
        }

        // The lock that stays covers the dialog as well. Moving it to the dialog's app would
        // show the app below as soon as that one is unlocked.
        if (packageName !in exitedPackages && !lockStaysBelow) {
            maybeLock(packageName)
        }
    }

    /** Shows the lock overlay for [packageName] if it is locked and not currently unlocked. */
    private fun maybeLock(packageName: String): Boolean {
        if (!config.isLocked(packageName)) return false
        if (AppLockManager.allowHostedPicker(packageName)) return false
        if (SelfUpdateGrace.allowInstaller(this, packageName)) return false
        if (AppLockManager.isBiometricAuthInProgress()) return false
        if (AppLockManager.isAppTemporarilyUnlocked(packageName)) return false
        // Back on screen within its relock window (or the post-unlock grace): resume the session.
        if (AppLockManager.resumeIfWithinUnlockDuration(
                packageName,
                appLockRepository.getUnlockTimeDuration(packageName),
                lockClock()
            )
        ) {
            return false
        }
        if (TrustedNetworkMonitor.isTrusted() && !appLockRepository.policyFor(packageName).requireBoth) return false
        showLockScreenOverlay(packageName)
        return true
    }

    /**
     * Whether a lock that is up for [packageName] has lost its reason: the app is no longer
     * locked (a profile or schedule switch, a guard switched off) or a trusted network now lets
     * it through. Mirrors what [maybeLock] checks before raising one; what only holds a new lock
     * back for a moment (a fingerprint prompt, a picker App Lock opened) doesn't count.
     */
    private fun isLockNoLongerNeeded(packageName: String): Boolean =
        !config.isLocked(packageName) ||
                (TrustedNetworkMonitor.isTrusted() && !appLockRepository.policyFor(packageName).requireBoth)

    private fun relock(packageName: String) {
        AppLockManager.reportBiometricAuthFinished()
        if (!config.protectEnabled || !shouldAccessibilityHandleLocking()) {
            AppLockManager.isLockScreenShown.set(false)
            return
        }
        if (AppLockManager.isAppTemporarilyUnlocked(packageName)) {
            if (overlayPackage == packageName) dismissOverlay()
            return
        }
        val snapshot = visibleWindows()
        val onScreen = packageName == lastForegroundPackage ||
                packageName in snapshot.appPackages ||
                packageName in snapshot.floatingPackages ||
                (packageName == overlayPackage && lockCoversApp && isDialogOverHiddenApps(snapshot))
        if (onScreen) {
            exitedPackages.remove(packageName)
            if (!maybeLock(packageName)) {
                AppLockManager.isLockScreenShown.set(false)
            }
        } else if (overlayPackage == packageName) {
            dismissOverlay()
        }
        // Otherwise the lock on screen belongs to another app: a late answer for this one
        // must not take it down.
    }

    private fun showLockScreenOverlay(packageName: String) {
        val manager = overlayManager ?: return
        val current = overlayPackage
        if (current != null && current != packageName) {
            // A different locked app came to the front while the overlay was up (e.g. rapid
            // recents switching): retarget so unlocking can't reveal the wrong app.
            manager.removeOverlay()
        }
        if (current != packageName) {
            LogUtils.d(TAG, "Showing overlay for: $packageName")
        }

        overlayPackage = packageName
        if (current != packageName) {
            leavingSince = 0L
            lockRaisedAt = SystemClock.uptimeMillis()
            lockCoversApp = packageName == lastForegroundPackage
        }
        AppLockManager.isLockScreenShown.set(true)
        manager.showOverlay(
            lockedPackageName = packageName,
            triggeringPackageName = triggeringPackage,
            onUnlock = {
                if (overlayPackage == packageName) overlayPackage = null
                leavingSince = 0L
                AppLockManager.unlockApp(packageName)
                AppLockManager.isLockScreenShown.set(false)
            },
            onExit = {
                if (overlayPackage == packageName) overlayPackage = null
                leavingSince = 0L
                exitedPackages.add(packageName)
                exitSuppressedUntil = SystemClock.uptimeMillis() + EXIT_SUPPRESSION_MS
                // Going home closes the Gemini overlay / screen this lock was raised for.
                if (hostedOverlay?.target == packageName) hostedOverlay = null
                hostedActivityTargets.values.removeAll { it == packageName }
                when (packageName) {
                    SystemComponents.QUICK_SETTINGS_KEY -> leaveQuickSettings()
                    SystemComponents.UNINSTALL_KEY -> cancelUninstallDialog()
                    else -> performGlobalAction(GLOBAL_ACTION_HOME)
                }
                mainHandler.postDelayed({
                    AppLockManager.isLockScreenShown.set(false)
                    verifyLeftAfterExit(packageName)
                }, EXIT_VERIFY_DELAY_MS)
            }
        )
    }

    /** If going home after "close" didn't work, the app is still focused: lock it again. */
    private fun verifyLeftAfterExit(packageName: String) {
        try {
            if (packageName == SystemComponents.QUICK_SETTINGS_KEY || packageName == SystemComponents.UNINSTALL_KEY) {
                if (packageName == SystemComponents.QUICK_SETTINGS_KEY) quickSettingsProbe.invalidate()
                if (packageName in visibleWindows().floatingPackages) {
                    exitedPackages.remove(packageName)
                    maybeLock(packageName)
                }
                return
            }
            val activePackage = rootInActiveWindow?.packageName?.toString()
            val activeTarget = if (HostedApps.isHostPackage(activePackage)) {
                activePackage?.let(::hostedTargetFor)
            } else {
                activePackage
            }
            if (activeTarget == packageName) {
                exitedPackages.remove(packageName)
                maybeLock(packageName)
            }
        } catch (e: Exception) {
            logError("Error verifying exit", e)
        }
    }

    /**
     * "Close" on the quick settings lock: collapse the shade (API 31+ can do that without a key
     * event, which the overlay would swallow) or, for a Settings connectivity panel and older
     * releases, go home, which closes both.
     */
    @SuppressLint("InlinedApi")
    private fun leaveQuickSettings() {
        if (!quickSettingsProbe.settingsPanelShown && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        } else {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    /**
     * "Close" on the uninstall lock: Back cancels the installer's dialog, leaving the user where
     * they started (App info, the launcher). The overlay holds input focus and swallows Back, so
     * it hands focus to the dialog first; it keeps covering it until it goes away.
     */
    private fun cancelUninstallDialog() {
        overlayManager?.releaseFocus()
        mainHandler.postDelayed({ performGlobalAction(GLOBAL_ACTION_BACK) }, UNINSTALL_BACK_DELAY_MS)
    }

    // --- Uninstall guard ("ask before uninstalling any app") ----------------------------------

    /** Whether the installer window of [installerPackage] is an uninstall dialog that must ask first. */
    private fun isGuardedUninstall(installerPackage: String, selfProtected: Boolean = false): Boolean =
        InstallerFlows.shouldGuardUninstall(
            guardEnabled = config.isSystemComponentLocked(SystemComponents.UNINSTALL_KEY),
            windowPackage = installerPackage,
            lastInstallerActivity = lastInstallerActivity,
            installerLocked = installerPackage in config.lockedApps(),
            blockedBySelfProtection = selfProtected
        )

    /**
     * An installer window changed: cover an uninstall confirmation (any app, from App info, the
     * launcher or another app) with the lock. A lock already on screen for something else stays.
     */
    private fun maybeGuardUninstall(installerPackage: String, selfProtected: Boolean) {
        val key = SystemComponents.UNINSTALL_KEY
        if (!isGuardedUninstall(installerPackage, selfProtected)) return
        if (key in exitedPackages || handleDeviceLocked()) return
        val overlay = overlayPackage
        if (overlay != null && overlay != key) return
        maybeLock(key)
    }

    /**
     * Guards that live in floating windows rather than app windows: the quick settings tiles, the
     * uninstall dialog and a Gemini overlay drawn over another app. They stay "on screen" while
     * that window is.
     */
    private fun isFloatingGuardOnScreen(packageName: String, snapshot: WindowSnapshot): Boolean =
        (packageName == SystemComponents.QUICK_SETTINGS_KEY || packageName == SystemComponents.UNINSTALL_KEY ||
                packageName == hostedOverlay?.target) &&
                packageName in snapshot.floatingPackages

    // --- Hosted apps (Gemini inside the Google app) -------------------------------------------

    /** The locked entry a window of [host] currently stands for (overlay first, then its activity). */
    private fun hostedTargetFor(host: String): String? =
        hostedOverlay?.takeIf { it.host == host }?.target ?: hostedActivityTargets[host]

    private fun clearHostedState() {
        hostedActivityTargets.clear()
        hostedOverlay = null
    }

    /**
     * A window of a host app (the Google app) changed. Ordinary host screens are ignored as
     * before; Gemini screens are handled as the locked Gemini entry: full-screen Gemini as an
     * app in the foreground, the Gemini overlay as a floating window over the current app.
     */
    private fun onHostWindowStateChanged(event: AccessibilityEvent, host: String) {
        val className = event.className?.toString()
        val windowType = windowTypeOf(event.windowId)
        val classTarget = HostedApps.lockTargetFor(host, className, config::isLocked)
        val isActivity = isHostActivity(host, className)

        if (windowType == AccessibilityWindowInfo.TYPE_APPLICATION || (windowType == null && isActivity)) {
            if (isActivity) {
                // The host navigated: its new screen decides what it stands for.
                if (classTarget != null) hostedActivityTargets[host] = classTarget else hostedActivityTargets.remove(host)
            } else if (classTarget != null) {
                hostedActivityTargets[host] = classTarget
            }
            // A dialog or pane inside the current host screen keeps that screen's target.
            val target = hostedActivityTargets[host] ?: return
            onForegroundChanged(target)
            return
        }
        // Keyboards, the split-screen divider and other overlays never stand for Gemini.
        if (windowType != null && windowType != AccessibilityWindowInfo.TYPE_SYSTEM) return

        // Windows the system doesn't list are voice interaction (assistant) windows; only trust
        // them as the Gemini overlay when the host is the assistant.
        val reported = windowType != null
        val target = classTarget
            ?: HostedApps.geminiTarget(config::isLocked)
                ?.takeIf { (reported || isAssistant(host)) && looksLikeGeminiWindow(event) }
            ?: return
        LogUtils.d(TAG, "Gemini overlay detected ($className), treating as $target")
        hostedOverlay = HostedOverlay(host, target, event.windowId, reported)
        if (target !in exitedPackages) maybeLock(target)
    }

    /**
     * Whether [host] is the device assistant (voice interaction service). Unknown (the setting
     * can't be read on this build) counts as yes, as the Gemini text check still has to match.
     */
    private fun isAssistant(host: String): Boolean {
        val values = listOf("voice_interaction_service", "assistant").map { key ->
            try {
                Settings.Secure.getString(contentResolver, key)
            } catch (_: Exception) {
                null
            }
        }
        if (values.all { it.isNullOrEmpty() }) return true
        return values.any { it?.startsWith("$host/") == true }
    }

    /** Whether a non-activity host window (the assist overlay) shows Gemini. Best effort. */
    private fun looksLikeGeminiWindow(event: AccessibilityEvent): Boolean {
        val texts = event.text + event.contentDescription
        if (HostedApps.mentionsGemini(texts)) return true
        return try {
            val window = windows.firstOrNull { it.id == event.windowId }
            if (HostedApps.mentionsGemini(listOf(window?.title))) return true
            var root = window?.root ?: event.source
            var depth = 0
            while (root != null && depth < MAX_PARENT_WALK) {
                root = root.parent ?: break
                depth++
            }
            root?.findAccessibilityNodeInfosByText(HostedApps.GEMINI_TEXT_MARKER)?.isNotEmpty() == true
        } catch (_: Exception) {
            false
        }
    }

    /** Whether [className] is one of [host]'s activities (as opposed to a dialog or view class). */
    private fun isHostActivity(host: String, className: String?): Boolean {
        if (className.isNullOrEmpty() || className.startsWith("android.")) return false
        val key = "$host/$className"
        hostActivityClassCache[key]?.let { return it }
        val isActivity = try {
            packageManager.getActivityInfo(ComponentName(host, className), PackageManager.MATCH_DISABLED_COMPONENTS)
            true
        } catch (_: Exception) {
            false
        }
        if (hostActivityClassCache.size >= HOST_ACTIVITY_CACHE_LIMIT) hostActivityClassCache.clear()
        hostActivityClassCache[key] = isActivity
        return isActivity
    }

    /** Remembers which installer flow (install / update vs. uninstall) is on screen. */
    private fun trackInstallerFlow(event: AccessibilityEvent, packageName: String) {
        when {
            InstallerFlows.isInstallerPackage(packageName) -> {
                val className = event.className?.toString()
                if (InstallerFlows.isInstallerActivity(className)) lastInstallerActivity = className
            }

            packageName == this.packageName ||
                    packageName == SystemComponents.SYSTEMUI_PACKAGE ||
                    packageName in keyboardPackages -> Unit

            else -> lastInstallerActivity = null
        }
    }

    private fun dismissOverlay() {
        val packageName = overlayPackage ?: return
        overlayPackage = null
        leavingSince = 0L
        mainHandler.removeCallbacks(leavingCheck)
        overlayManager?.removeOverlay()
        AppLockManager.isLockScreenShown.set(false)
        // Taken down because the app seemed to be gone. Make sure that it stays gone.
        mainHandler.removeCallbacks(lateWindowScan)
        if (!AppLockManager.isAppTemporarilyUnlocked(packageName)) scheduleLateScans()
    }

    private fun scheduleLateScans() {
        mainHandler.removeCallbacks(lateWindowScan)
        LATE_SCAN_DELAYS_MS.forEach { mainHandler.postDelayed(lateWindowScan, it) }
    }

    /**
     * The app under the lock is no longer in front. When it went to the launcher ([goingHome]) it
     * can still be visible: a swipe up drags the app along for as long as the finger stays down,
     * and may end in the app again. So the lock stays until the launcher is really active, or until
     * the app's card in Recents is covered.
     *
     * The system launcher becomes active once the app is gone. With any other home app, that app
     * and the separate Recents screen do so right away, with the app still shrinking on top.
     */
    private fun takeDownLock(goingHome: Boolean) {
        val packageName = overlayPackage ?: return
        if (!goingHome || packageName in FLOATING_GUARD_KEYS) {
            dismissOverlay()
            return
        }
        if (leavingSince != 0L) return
        leavingSince = SystemClock.uptimeMillis()
        leftAt = 0L
        // The overlay has the input focus, which would keep any other window from becoming active.
        overlayManager?.releaseFocus()
        if (isRecentsGuardActive()) recentsGuard.onLockedAppLeaving(recentsHosts())
        mainHandler.postDelayed(leavingCheck, LEAVING_CHECK_MS)
    }

    private fun checkLeaving() {
        val locked = overlayPackage
        if (locked == null || leavingSince == 0L) return
        val active = try {
            windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isActive || it.isFocused) }
                ?.root?.packageName?.toString()
                // The fingerprint prompt of the lock says nothing about the app under it.
                ?.takeUnless { it == packageName && AppLockManager.isBiometricAuthInProgress() }
        } catch (_: Exception) {
            null
        }
        val now = SystemClock.uptimeMillis()
        if (active == locked) {
            // It didn't leave after all, or it was opened again right away. It can also be active
            // for a moment on the way out, when a fingerprint prompt over it closes.
            leavingSince = 0L
            overlayManager?.regainFocus(reopened = leftAt != 0L)
            scheduleLateScans()
            return
        }
        if (active != null && leftAt == 0L) leftAt = now
        val mayStillShow = active in recentsHosts() && defaultHomePackage != systemRecentsPackage
        val isGone = active != null && (!mayStillShow || now - leftAt >= CLOSING_ANIMATION_MS)
        if (isGone || recentsGuard.isCovering(locked) || now - leavingSince >= MAX_LEAVING_MS) {
            dismissOverlay()
        } else {
            // A fingerprint prompt that ended on the way out gave the lock its focus back.
            overlayManager?.releaseFocus()
            mainHandler.postDelayed(leavingCheck, LEAVING_CHECK_MS)
        }
    }

    /** Whether a window came, went or got to the front, as opposed to merely moving or resizing. */
    private fun changesWhatIsOnTop(event: AccessibilityEvent): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.P || event.windowChanges and TOP_WINDOW_CHANGES != 0

    private fun scheduleWindowScan() {
        mainHandler.removeCallbacks(windowScanRunnable)
        mainHandler.postDelayed(windowScanRunnable, WINDOW_SCAN_DELAY_MS)
    }

    /**
     * Reconciles lock state with what is actually on screen. Handles multi-window, freeform and
     * picture-in-picture (every visible app window is checked, not only the focused one), apps
     * already open when the service connects or the keyguard goes away, and overlays left behind
     * after the protected app went away.
     */
    private fun scanVisibleWindows() {
        try {
            if (!config.protectEnabled || !shouldAccessibilityHandleLocking()) {
                dismissOverlay()
                return
            }
            if (handleDeviceLocked()) return

            val overlay = overlayPackage
            if (overlay != null &&
                (AppLockManager.isAppTemporarilyUnlocked(overlay) || isLockNoLongerNeeded(overlay))
            ) {
                dismissOverlay()
            }

            val snapshot = visibleWindows()
            if (lastForegroundPackage.isEmpty()) {
                val active = try {
                    rootInActiveWindow?.packageName?.toString()
                } catch (_: Exception) {
                    null
                }
                if (active != null && active != packageName && !isIgnoredPackage(active)) {
                    onForegroundChanged(active)
                }
            }

            if (!snapshot.complete) {
                // With the shade fully open SystemUI can be the only window listed, which never
                // counts as complete. The quick settings guard still has to come up then.
                val qs = SystemComponents.QUICK_SETTINGS_KEY
                if (qs in snapshot.floatingPackages && qs !in exitedPackages &&
                    overlayPackage == null && !AppLockManager.isBiometricAuthInProgress()
                ) {
                    maybeLock(qs)
                }
                return
            }

            // Once the tiles / the uninstall dialog are gone, closing their lock must not keep
            // suppressing the next one.
            if (SystemComponents.QUICK_SETTINGS_KEY !in snapshot.floatingPackages) {
                exitedPackages.remove(SystemComponents.QUICK_SETTINGS_KEY)
            }
            if (SystemComponents.UNINSTALL_KEY !in snapshot.floatingPackages) {
                exitedPackages.remove(SystemComponents.UNINSTALL_KEY)
            }

            val foreground = lastForegroundPackage
            val inExcludedApp = foreground in appLockRepository.getTriggerExcludedApps() &&
                    foreground in snapshot.appPackages
            // Under another app's dialog the apps below aren't listed, yet nobody left them.
            val overDialog = isDialogOverHiddenApps(snapshot)
            if (!inExcludedApp && !overDialog) {
                RelockRules.sessionsToEnd(
                    AppLockManager.unlockedAppsSnapshot(),
                    snapshot.appPackages,
                    ::isTransientWindow
                )
                    .filter { it !in snapshot.floatingPackages }
                    .forEach(AppLockManager::revokeTemporaryUnlock)
            }

            val currentOverlay = overlayPackage
            if (currentOverlay != null && currentOverlay in snapshot.appPackages) lockCoversApp = true
            if (currentOverlay != null && !(overDialog && lockCoversApp) &&
                currentOverlay !in snapshot.appPackages &&
                currentOverlay !in snapshot.floatingPackages
            ) {
                val top = snapshot.appPackages.firstOrNull()
                if (currentOverlay != foreground) {
                    takeDownLock(goingHome = foreground in recentsHosts())
                } else if (top != null && top in recentsHosts()) {
                    // The launcher can get to the front without an event of its own, when Home is
                    // pressed over a fingerprint prompt. An app that has just been opened isn't
                    // listed at first either, so don't be too quick about it.
                    val tooEarly = lockRaisedAt + APP_START_MS - SystemClock.uptimeMillis()
                    if (tooEarly <= 0) onForegroundChanged(top) else mainHandler.postDelayed(lateWindowScan, tooEarly)
                }
            }

            if (overlayPackage == null && !AppLockManager.isBiometricAuthInProgress()) {
                var locked = false
                for (pkg in snapshot.appPackages) {
                    if (pkg == packageName || isIgnoredPackage(pkg) || pkg in exitedPackages) continue
                    if (maybeLock(pkg)) {
                        lockCoversApp = true
                        locked = true
                        break
                    }
                }
                // Nothing else to protect on screen: guard the quick settings tiles or an uninstall
                // dialog, if one is up.
                for (key in FLOATING_GUARD_KEYS) {
                    if (locked) break
                    if (key in snapshot.floatingPackages && key !in exitedPackages) locked = maybeLock(key)
                }
            } else if (overlayPackage != null) {
                // Re-show after a cancelled biometric prompt; no-op while it is already visible.
                overlayPackage?.let { maybeLock(it) }
            }
        } catch (e: Exception) {
            logError("Error scanning windows", e)
        }
    }

    private class WindowSnapshot(
        val appPackages: List<String>,
        val floatingPackages: Set<String>,
        val complete: Boolean,
        /** Package of the app window in front when it is a dialog that hides the apps below from the list. */
        val dialogOnTop: String? = null
    )

    /**
     * Whether another app's dialog is in front, so that the apps below are still on screen
     * although they aren't listed (see [WindowCoverage]). The launcher and Recents never count:
     * once they are up the app is gone.
     */
    private fun isDialogOverHiddenApps(snapshot: WindowSnapshot): Boolean {
        val top = snapshot.dialogOnTop ?: return false
        return top != packageName && top !in recentsHosts()
    }

    private val windowBounds = Rect()
    private val displaySize = Point()

    @Suppress("DEPRECATION")
    private fun readDisplaySize(): Point {
        displaySize.set(0, 0)
        getSystemService<DisplayManager>()?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(displaySize)
        return displaySize
    }

    private fun visibleWindows(): WindowSnapshot {
        return try {
            val appPackages = mutableListOf<String>()
            val floating = mutableSetOf<String>()
            var complete = true
            var sawApplication = false
            val overlay = hostedOverlay
            var sawOverlayWindow = false
            val appBounds = ArrayList<WindowCoverage.Bounds>()
            var frontAppPackage: String? = null
            val windowList = windows
            for (window in windowList) {
                when (window.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> {
                        val pkg = window.root?.packageName?.toString()
                        if (!sawApplication) frontAppPackage = pkg
                        sawApplication = true
                        window.getBoundsInScreen(windowBounds)
                        appBounds.add(
                            WindowCoverage.Bounds(
                                windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom
                            )
                        )
                        if (pkg == null) {
                            complete = false
                        } else if (pkg !in appPackages) {
                            appPackages.add(pkg)
                        }
                    }

                    AccessibilityWindowInfo.TYPE_SYSTEM -> {
                        window.root?.packageName?.toString()?.let(floating::add)
                        if (overlay != null && overlay.reported && window.id == overlay.windowId) {
                            sawOverlayWindow = true
                            floating.add(overlay.target)
                        }
                    }
                }
            }
            // A host window showing Gemini counts as Gemini being on screen.
            if (hostedActivityTargets.isNotEmpty()) {
                if (complete && sawApplication) {
                    hostedActivityTargets.keys.retainAll(appPackages.toSet())
                }
                for (host in appPackages.filter(HostedApps::isHostPackage)) {
                    hostedActivityTargets[host]?.let { if (it !in appPackages) appPackages.add(it) }
                }
            }
            if (overlay != null) {
                when {
                    !overlay.reported -> floating.add(overlay.target)
                    !sawOverlayWindow -> hostedOverlay = null
                }
            }
            // The uninstall guard isn't a package either: it stands for the installer's uninstall
            // dialog while that is on screen.
            if (lastInstallerActivity != null && config.lockUninstall) {
                appPackages.firstOrNull(InstallerFlows::isInstallerPackage)
                    ?.takeIf { isGuardedUninstall(it) }
                    ?.let { floating.add(SystemComponents.UNINSTALL_KEY) }
            }
            if (config.isSystemComponentLocked(SystemComponents.QUICK_SETTINGS_KEY)) {
                // The quick settings guard is not a package: a pseudo package stands in for it
                // so that the unlock and overlay bookkeeping works the same way as for apps.
                if (quickSettingsProbe.isShown(windowList)) floating.add(SystemComponents.QUICK_SETTINGS_KEY)
            } else {
                quickSettingsProbe.invalidate()
            }
            val dialogOnTop = frontAppPackage?.takeIf {
                val display = readDisplaySize()
                WindowCoverage.frontWindowHidesOthers(appBounds, display.x, display.y)
            }
            WindowSnapshot(appPackages, floating, complete && sawApplication, dialogOnTop)
        } catch (e: Exception) {
            logError("Error reading windows", e)
            WindowSnapshot(emptyList(), emptySet(), false)
        }
    }

    private fun windowTypeOf(windowId: Int): Int? {
        if (windowId < 0) return null
        return try {
            windows.firstOrNull { it.id == windowId }?.type
        } catch (_: Exception) {
            null
        }
    }

    private fun handleDeviceLocked(): Boolean {
        if (!applicationContext.isDeviceLocked()) return false
        AppLockManager.forgetAllUnlocks()
        return true
    }

    /**
     * System windows that sit on top of an app without the user leaving it (see [RelockRules]).
     * A keyboard only becomes the foreground app with a screen of its own (see
     * [isLockedKeyboardScreen]), and then the user did leave the app before it.
     */
    private fun isTransientWindow(packageName: String): Boolean = RelockRules.isTransientSystemPackage(
        packageName,
        if (packageName == lastForegroundPackage) emptySet() else keyboardPackages
    )

    private fun isIgnoredPackage(packageName: String): Boolean {
        return packageName == this.packageName ||
                packageName in keyboardPackages ||
                packageName in EXCLUDED_APPS
    }

    /**
     * Whether a locked app that also has a keyboard switched on opened a screen of its own. Only
     * the event of the new window tells: in the window list a popup or dialog of the keyboard looks
     * like an app window too, and locking that would cover the app the user is typing in.
     */
    private fun isLockedKeyboardScreen(event: AccessibilityEvent, packageName: String): Boolean =
        packageName in keyboardPackages && packageName !in EXCLUDED_APPS && config.isLocked(packageName) &&
                isHostActivity(packageName, event.className?.toString())

    /** Selected, or standing in while the selected backend can't lock (see [ProtectionWatchdog]). */
    private fun shouldAccessibilityHandleLocking(): Boolean =
        ProtectionWatchdog.isActiveLocker(BackendImplementation.ACCESSIBILITY, config.backend)

    @SuppressLint("InlinedApi")
    private fun isLauncherPaneChange(event: AccessibilityEvent): Boolean {
        val types = event.contentChangeTypes
        return types and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED != 0 ||
                types and AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED != 0
    }

    /** Returns true when the event was an attempt to remove App Lock and is being blocked. */
    private fun checkForDeviceAdminDeactivation(event: AccessibilityEvent, packageName: String): Boolean {
        if (isDeactivationAttempt(event, packageName)) {
            Log.d(TAG, "Blocking accessibility service deactivation")
            // The uninstall lock must not sit on top: Back has to reach the dialog to close it.
            // Window scans mustn't raise it again while that dialog is still going away.
            if (config.lockUninstall) exitedPackages.add(SystemComponents.UNINSTALL_KEY)
            if (overlayPackage == SystemComponents.UNINSTALL_KEY) dismissOverlay()
            blockDeactivationAttempt()
            return true
        }

        if (packageName == SETTINGS_PACKAGE && isDeviceAdminPage(event)) {
            blockDeviceAdminDeactivation()
        }
        return false
    }

    private fun mentionsThisApp(event: AccessibilityEvent): Boolean {
        val texts = event.text.mapNotNull { it?.toString() } +
                listOfNotNull(event.contentDescription?.toString())
        return texts.any { it.contains(appLabel, ignoreCase = true) || it.contains("App Lock", ignoreCase = true) }
    }

    private fun isDeactivationAttempt(event: AccessibilityEvent, packageName: String): Boolean {
        val className = event.className?.toString() ?: return false
        val isSettingsPage = packageName == SETTINGS_PACKAGE &&
                (className in ACCESSIBILITY_SETTINGS_CLASSES || className == "com.android.settings.SubSettings")
        // The installer's update dialog for App Lock names it just like the uninstall one; only
        // let it through when a known install / update activity opened it.
        val isInstallerDialog = packageName in PACKAGE_INSTALLER_PACKAGES &&
                className == "android.app.AlertDialog" &&
                InstallerFlows.isUninstallDialog(lastInstallerActivity)
        return (isSettingsPage || isInstallerDialog) && mentionsThisApp(event)
    }

    @SuppressLint("InlinedApi")
    private fun blockDeactivationAttempt() {
        try {
            performGlobalAction(GLOBAL_ACTION_BACK)
            performGlobalAction(GLOBAL_ACTION_HOME)
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } catch (e: Exception) {
            logError("Error blocking deactivation attempt", e)
        }
    }

    private fun isDeviceAdminPage(event: AccessibilityEvent): Boolean {
        val className = event.className?.toString().orEmpty()
        val hasDeviceAdminDescription =
            event.contentDescription?.toString()?.contains("Device admin app", ignoreCase = true) == true &&
                    className == "android.widget.FrameLayout"
        val isAdminConfigClass =
            className.contains("DeviceAdminAdd") || className.contains("DeviceAdminSettings")
        return hasDeviceAdminDescription || isAdminConfigClass
    }

    @SuppressLint("InlinedApi")
    private fun blockDeviceAdminDeactivation() {
        try {
            val dpm: DevicePolicyManager? = getSystemService()
            val component = ComponentName(this, DeviceAdmin::class.java)

            if (dpm?.isAdminActive(component) == true) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                performGlobalAction(GLOBAL_ACTION_BACK)
                performGlobalAction(GLOBAL_ACTION_HOME)
                mainHandler.postDelayed({ performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }, 100)
                Toast.makeText(this, R.string.anti_uninstall_blocked_toast, Toast.LENGTH_LONG).show()
                Log.w(TAG, "Blocked device admin deactivation attempt.")
            }
        } catch (e: Exception) {
            logError("Error blocking device admin deactivation", e)
        }
    }

    private fun registerImeObserver() {
        if (observerRegistered) return
        try {
            contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS), false, imeObserver
            )
            contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, imeObserver
            )
            observerRegistered = true
        } catch (e: Exception) {
            logError("Error registering IME observer", e)
        }
    }

    private fun refreshKeyboardPackages() {
        keyboardPackages = try {
            getSystemService<InputMethodManager>()?.enabledInputMethodList
                ?.map { it.packageName }?.toSet() ?: emptySet()
        } catch (e: Exception) {
            logError("Error getting keyboard package names", e)
            emptySet()
        }
    }

    private var defaultHomePackage: String? = null

    /** The app Android opens for Recents. It stays the same when another home app is selected. */
    private val systemRecentsPackage: String? by lazy {
        try {
            val id = Resources.getSystem().getIdentifier("config_recentsComponentName", "string", "android")
            if (id == 0) null else ComponentName.unflattenFromString(resources.getString(id))?.packageName
        } catch (_: Exception) {
            null
        }
    }

    private fun launcherPackages(): Set<String> {
        val now = SystemClock.uptimeMillis()
        if (launcherPackages.isNotEmpty() && now - launcherPackagesLoadedAt < LAUNCHER_CACHE_MS) {
            return launcherPackages
        }
        launcherPackages = try {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val defaultHome = packageManager
                .resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
            val systemHome = packageManager
                .queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .firstOrNull {
                    (it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                            it.activityInfo.packageName != packageName
                }?.activityInfo?.packageName
            defaultHomePackage = defaultHome
            setOfNotNull(defaultHome, systemHome)
                .filter { it != packageName && it != "android" }
                .toSet()
        } catch (e: Exception) {
            logError("Error getting launcher packages", e)
            emptySet()
        }
        launcherPackagesLoadedAt = now
        return launcherPackages
    }

    private fun startPrimaryBackendService() {
        try {
            val serviceClass = when (appLockRepository.getBackendImplementation()) {
                BackendImplementation.SHIZUKU -> ShizukuAppLockService::class.java
                BackendImplementation.ROOT -> RootAppLockService::class.java
                BackendImplementation.USAGE_STATS -> UsageLockService::class.java
                BackendImplementation.ACCESSIBILITY -> null
            }
            // The selected backend may already be starting: leave it alone.
            AppLockManager.stopAllOtherServices(this, serviceClass ?: AppLockAccessibilityService::class.java)
            if (serviceClass == null) return

            val intent = Intent(this, serviceClass)
            try {
                startService(intent)
            } catch (_: IllegalStateException) {
                ContextCompat.startForegroundService(this, intent)
            }
        } catch (e: Exception) {
            logError("Error starting primary backend service", e)
        }
    }

    override fun onInterrupt() {
        LogUtils.d(TAG, "Accessibility service interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        return try {
            Log.d(TAG, "Accessibility service unbound")
            isServiceRunning = false
            if (instance === this) instance = null
            ProcessHosts.set(ProcessHosts.Host.ACCESSIBILITY, isConnected)
            dismissOverlay()
            recentsGuard.setEnabled(false)
            ProtectionWatchdog.requestCheck()

            if (Shizuku.pingBinder() && appLockRepository.isAntiUninstallEnabled()) {
                enableAccessibilityServiceWithShizuku(ComponentName(packageName, javaClass.name))
            }

            super.onUnbind(intent)
        } catch (e: Exception) {
            logError("Error in onUnbind", e)
            super.onUnbind(intent)
        }
    }

    override fun onDestroy() {
        try {
            isServiceRunning = false
            if (instance === this) instance = null
            ProcessHosts.set(ProcessHosts.Host.ACCESSIBILITY, isConnected)
            ProtectionWatchdog.requestCheck()
            LogUtils.d(TAG, "Accessibility service destroyed")

            mainHandler.removeCallbacksAndMessages(null)
            overlayManager?.removeOverlay()
            overlayPackage = null
            recentsGuard.setEnabled(false)

            if (receiversRegistered) {
                try {
                    unregisterReceiver(screenStateReceiver)
                } catch (_: IllegalArgumentException) {
                }
                receiversRegistered = false
            }
            if (observerRegistered) {
                contentResolver.unregisterContentObserver(imeObserver)
                observerRegistered = false
            }
            NewAppAutoLocker.unregister(this, this)
            TrustedNetworkMonitor.unregister(this)
            config.removeListener(configListener)

            AppLockManager.isLockScreenShown.set(false)
        } catch (e: Exception) {
            logError("Error in onDestroy", e)
        }
        super.onDestroy()
    }

    private fun logError(message: String, throwable: Throwable? = null) {
        Log.e(TAG, message, throwable)
    }
}
