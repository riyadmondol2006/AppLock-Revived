package dev.riyadm.applock.data.repository

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.riyadm.applock.core.pause.PauseWindow
import dev.riyadm.applock.core.pause.ProtectionPause
import dev.riyadm.applock.core.systemlock.SystemComponents
import dev.riyadm.applock.core.tile.ProfileTileService
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.trusted.TrustedNetworkSettings
import dev.riyadm.applock.core.update.UpdateCheckJobService
import dev.riyadm.applock.data.manager.BackendServiceManager
import dev.riyadm.applock.features.face.FaceUnlock
import dev.riyadm.applock.features.intruder.capture.IntruderCapture
import dev.riyadm.applock.features.notifications.AppHideMode
import dev.riyadm.applock.services.AppLockManager
import dev.riyadm.applock.services.RelockRules

/**
 * Main repository that coordinates between different specialized repositories and managers.
 * Provides a unified interface for all app lock functionality.
 */
class AppLockRepository(private val context: Context) {

    private val preferencesRepository = PreferencesRepository(context)
    private val lockedAppsRepository = LockedAppsRepository(context)
    private val backendServiceManager = BackendServiceManager()
    val unlockLog = UnlockLogRepository(context)
    val profiles = LockProfilesRepository(context)
    private val trustedNetworks = TrustedNetworkSettings(context)
    private val faceUnlock = FaceUnlock(context)
    val appPolicies = AppPolicyRepository(
        context,
        globalBiometricEnabled = ::isBiometricAuthEnabled,
        globalAutoPrompt = ::isBiometricAutoPromptEnabled,
        profileLevel = profiles::activeSecurityLevel,
        biometricAllowedHere = {
            !trustedNetworks.isBiometricLimited() || TrustedNetworkMonitor.mayUseBiometrics()
        },
        faceCheckEnabled = faceUnlock::isEnabled
    )

    fun getLockedApps(): Set<String> = lockedAppsRepository.getLockedApps()
    fun addLockedApp(packageName: String) {
        lockedAppsRepository.addLockedApp(packageName)
        AppLockManager.clearAppUnlockState(packageName)
    }

    fun addMultipleLockedApps(packageNames: Set<String>) {
        lockedAppsRepository.addMultipleLockedApps(packageNames)
        packageNames.forEach(AppLockManager::clearAppUnlockState)
    }
    fun removeLockedApp(packageName: String) = lockedAppsRepository.removeLockedApp(packageName)
    fun isAppLocked(packageName: String): Boolean = lockedAppsRepository.isAppLocked(packageName)

    fun getTriggerExcludedApps(): Set<String> = lockedAppsRepository.getTriggerExcludedApps()
    fun addTriggerExcludedApp(packageName: String) =
        lockedAppsRepository.addTriggerExcludedApp(packageName)

    fun removeTriggerExcludedApp(packageName: String) =
        lockedAppsRepository.removeTriggerExcludedApp(packageName)

    fun isAppTriggerExcluded(packageName: String): Boolean =
        lockedAppsRepository.isAppTriggerExcluded(packageName)

    fun getAntiUninstallApps(): Set<String> = lockedAppsRepository.getAntiUninstallApps()
    fun addAntiUninstallApp(packageName: String) =
        lockedAppsRepository.addAntiUninstallApp(packageName)

    fun removeAntiUninstallApp(packageName: String) =
        lockedAppsRepository.removeAntiUninstallApp(packageName)

    fun isAppAntiUninstall(packageName: String): Boolean =
        lockedAppsRepository.isAppAntiUninstall(packageName)

    fun getPassword(): String? = preferencesRepository.getPassword()
    fun setPassword(password: String) = preferencesRepository.setPassword(password)

    /** False during a lockout even for the right credential, whatever the calling screen checks. */
    fun validatePassword(inputPassword: String): Boolean =
        getRemainingLockoutMs() <= 0L && preferencesRepository.validatePassword(inputPassword)

    fun getPattern(): String? = preferencesRepository.getPattern()
    fun setPattern(pattern: String) = preferencesRepository.setPattern(pattern)

    /** See [validatePassword]. */
    fun validatePattern(inputPattern: String): Boolean =
        getRemainingLockoutMs() <= 0L && preferencesRepository.validatePattern(inputPattern)

    // Recovery code for a forgotten credential
    fun hasRecoveryCode(): Boolean = preferencesRepository.hasRecoveryCode()

    /** Creates a new recovery code (invalidating the old one) and returns it for one-time display. */
    fun createRecoveryCode(): String = preferencesRepository.createRecoveryCode()
    fun verifyRecoveryCode(input: String): Boolean = preferencesRepository.verifyRecoveryCode(input)
    fun isRecoveryPromptDismissed(): Boolean = preferencesRepository.isRecoveryPromptDismissed()
    fun setRecoveryPromptDismissed(dismissed: Boolean) =
        preferencesRepository.setRecoveryPromptDismissed(dismissed)

    fun setLockType(lockType: String) = preferencesRepository.setLockType(lockType)
    fun getLockType(): String = preferencesRepository.getLockType()

    fun setBiometricAuthEnabled(enabled: Boolean) =
        preferencesRepository.setBiometricAuthEnabled(enabled)

    fun isBiometricAuthEnabled(): Boolean = preferencesRepository.isBiometricAuthEnabled()

    fun setUseMaxBrightness(enabled: Boolean) = preferencesRepository.setUseMaxBrightness(enabled)
    fun shouldUseMaxBrightness(): Boolean = preferencesRepository.shouldUseMaxBrightness()
    fun setDisableHaptics(enabled: Boolean) = preferencesRepository.setDisableHaptics(enabled)
    fun shouldDisableHaptics(): Boolean = preferencesRepository.shouldDisableHaptics()
    fun setShowSystemApps(enabled: Boolean) = preferencesRepository.setShowSystemApps(enabled)
    fun shouldShowSystemApps(): Boolean = preferencesRepository.shouldShowSystemApps()

    fun setAntiUninstallEnabled(enabled: Boolean) =
        preferencesRepository.setAntiUninstallEnabled(enabled)

    fun isAntiUninstallEnabled(): Boolean = preferencesRepository.isAntiUninstallEnabled()
    fun setProtectEnabled(enabled: Boolean) = preferencesRepository.setProtectEnabled(enabled)
    fun isProtectEnabled(): Boolean = preferencesRepository.isProtectEnabled()

    fun setUnlockTimeDuration(minutes: Int) = preferencesRepository.setUnlockTimeDuration(minutes)

    /** Unlock duration in effect: the active profile's override, else the global setting. */
    fun getUnlockTimeDuration(): Int =
        profiles.activeUnlockDurationOverride() ?: preferencesRepository.getUnlockTimeDuration()

    /**
     * Unlock duration in effect for [packageName]: its own relock rule, else the active
     * profile's override, else the global setting.
     */
    fun getUnlockTimeDuration(packageName: String): Int = RelockRules.effectiveMinutes(
        appRule = appPolicies.relockMinutesFor(packageName),
        profileOverride = profiles.activeUnlockDurationOverride(),
        global = preferencesRepository.getUnlockTimeDuration()
    )

    fun getGlobalUnlockTimeDuration(): Int = preferencesRepository.getUnlockTimeDuration()
    fun setAutoUnlockEnabled(enabled: Boolean) = preferencesRepository.setAutoUnlockEnabled(enabled)
    fun isAutoUnlockEnabled(): Boolean = preferencesRepository.isAutoUnlockEnabled()

    fun setBackendImplementation(backend: BackendImplementation) =
        preferencesRepository.setBackendImplementation(backend)

    fun getBackendImplementation(): BackendImplementation =
        preferencesRepository.getBackendImplementation()

    fun isShowCommunityLink(): Boolean = preferencesRepository.isShowCommunityLink()
    fun setCommunityLinkShown(shown: Boolean) = preferencesRepository.setCommunityLinkShown(shown)
    fun isShowDonateLink(): Boolean = preferencesRepository.isShowDonateLink(context)
    fun setShowDonateLink(show: Boolean) = preferencesRepository.setShowDonateLink(context, show)

    fun isLoggingEnabled(): Boolean = preferencesRepository.isLoggingEnabled()
    fun setLoggingEnabled(enabled: Boolean) = preferencesRepository.setLoggingEnabled(enabled)

    // Appearance
    fun getThemeMode(): String = preferencesRepository.getThemeMode()
    fun setThemeMode(mode: String) = preferencesRepository.setThemeMode(mode)
    fun isDynamicColorEnabled(): Boolean = preferencesRepository.isDynamicColorEnabled()
    fun setDynamicColorEnabled(enabled: Boolean) =
        preferencesRepository.setDynamicColorEnabled(enabled)

    fun isAmoledBlackEnabled(): Boolean = preferencesRepository.isAmoledBlackEnabled()
    fun setAmoledBlackEnabled(enabled: Boolean) =
        preferencesRepository.setAmoledBlackEnabled(enabled)

    // Hide notifications of locked apps
    fun isHideLockedNotificationsEnabled(): Boolean =
        preferencesRepository.isHideLockedNotificationsEnabled()

    fun setHideLockedNotificationsEnabled(enabled: Boolean) =
        preferencesRepository.setHideLockedNotificationsEnabled(enabled)

    fun isHideLockedNotificationsMute(): Boolean =
        preferencesRepository.isHideLockedNotificationsMute()

    fun setHideLockedNotificationsMute(mute: Boolean) =
        preferencesRepository.setHideLockedNotificationsMute(mute)

    fun getHideNotificationsAppModes(): Map<String, AppHideMode> =
        preferencesRepository.getHideNotificationsAppModes()

    fun setHideNotificationsAppMode(packageName: String, mode: AppHideMode) {
        val modes = getHideNotificationsAppModes().toMutableMap()
        if (mode == AppHideMode.DEFAULT) modes.remove(packageName) else modes[packageName] = mode
        preferencesRepository.setHideNotificationsAppModes(modes)
    }

    // Lock screen behaviour
    fun isScrambleKeypadEnabled(): Boolean = preferencesRepository.isScrambleKeypadEnabled()
    fun setScrambleKeypadEnabled(enabled: Boolean) =
        preferencesRepository.setScrambleKeypadEnabled(enabled)

    fun isInvisiblePatternEnabled(): Boolean = preferencesRepository.isInvisiblePatternEnabled()
    fun setInvisiblePatternEnabled(enabled: Boolean) =
        preferencesRepository.setInvisiblePatternEnabled(enabled)

    fun isBiometricAutoPromptEnabled(): Boolean =
        preferencesRepository.isBiometricAutoPromptEnabled()

    fun setBiometricAutoPromptEnabled(enabled: Boolean) =
        preferencesRepository.setBiometricAutoPromptEnabled(enabled)

    fun isAutoLockNewAppsEnabled(): Boolean = preferencesRepository.isAutoLockNewAppsEnabled()
    fun setAutoLockNewAppsEnabled(enabled: Boolean) =
        preferencesRepository.setAutoLockNewAppsEnabled(enabled)

    fun isHideInRecentsEnabled(): Boolean = preferencesRepository.isHideInRecentsEnabled()
    fun setHideInRecentsEnabled(enabled: Boolean) = preferencesRepository.setHideInRecentsEnabled(enabled)

    // System components (photo / file pickers, quick settings)
    fun isLockSystemPickersEnabled(): Boolean = preferencesRepository.isLockSystemPickersEnabled()
    fun setLockSystemPickersEnabled(enabled: Boolean) {
        preferencesRepository.setLockSystemPickersEnabled(enabled)
        // A picker unlocked earlier must not stay unlocked for a policy that just got stricter.
        if (enabled) SystemComponents.PICKER_PACKAGES.forEach(AppLockManager::clearAppUnlockState)
    }

    fun isLockQuickSettingsEnabled(): Boolean = preferencesRepository.isLockQuickSettingsEnabled()
    fun setLockQuickSettingsEnabled(enabled: Boolean) {
        preferencesRepository.setLockQuickSettingsEnabled(enabled)
        AppLockManager.clearAppUnlockState(SystemComponents.QUICK_SETTINGS_KEY)
    }

    /** "Ask before uninstalling any app": the installer's uninstall confirmation asks for authentication. */
    fun isLockUninstallEnabled(): Boolean = preferencesRepository.isLockUninstallEnabled()
    fun setLockUninstallEnabled(enabled: Boolean) {
        preferencesRepository.setLockUninstallEnabled(enabled)
        AppLockManager.clearAppUnlockState(SystemComponents.UNINSTALL_KEY)
    }

    // Timed pause (see ProtectionPause, which also schedules its end)
    fun getProtectionPause(): PauseWindow? = preferencesRepository.getProtectionPause()
    fun setProtectionPause(window: PauseWindow) = preferencesRepository.setProtectionPause(window)
    fun clearProtectionPause() = preferencesRepository.clearProtectionPause()

    /** Milliseconds left of a running pause; 0 when there is none, it ran out or the phone rebooted since. */
    fun getProtectionPauseRemainingMs(): Long =
        getProtectionPause()?.remainingMs(ProtectionPause.clock(context)) ?: 0L

    fun isUnlockLogEnabled(): Boolean = preferencesRepository.isUnlockLogEnabled()
    fun setUnlockLogEnabled(enabled: Boolean) {
        preferencesRepository.setUnlockLogEnabled(enabled)
        if (!enabled) unlockLog.clear()
    }

    // Brute-force protection
    fun getMaxFailedAttempts(): Int = preferencesRepository.getMaxFailedAttempts()
    fun setMaxFailedAttempts(attempts: Int) = preferencesRepository.setMaxFailedAttempts(attempts)
    fun getLockoutDurationSeconds(): Int = preferencesRepository.getLockoutDurationSeconds()
    fun setLockoutDurationSeconds(seconds: Int) =
        preferencesRepository.setLockoutDurationSeconds(seconds)

    fun getRemainingLockoutMs(): Long = preferencesRepository.getRemainingLockoutMs()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lockoutCheck: Runnable = Runnable { forgetLockoutWhenOver() }

    /**
     * Reads the lockout again when it ends, which clears it. One that nobody looked at after its
     * end would still be stored at the next reboot and then run once more in full.
     */
    private fun forgetLockoutWhenOver() {
        mainHandler.removeCallbacks(lockoutCheck)
        val remaining = getRemainingLockoutMs()
        if (remaining > 0L) mainHandler.postDelayed(lockoutCheck, remaining)
    }

    /** For app start: the process may have ended before a lockout did. Off the startup path. */
    fun forgetOldLockoutSoon() {
        mainHandler.post(lockoutCheck)
    }

    /**
     * Single entry point for lock screens to report the outcome of a credential attempt.
     * Handles lockout bookkeeping and the unlock history.
     * Returns the lockout end timestamp after a failure (0 if no lockout started).
     */
    fun recordUnlockAttempt(
        packageName: String,
        success: Boolean,
        method: UnlockLogRepository.Method
    ): Long {
        if (isUnlockLogEnabled()) unlockLog.add(packageName, success, method)
        IntruderCapture.onUnlockAttempt(context, packageName, success, method)
        return if (success) {
            preferencesRepository.resetFailedAttempts()
            0L
        } else if (method == UnlockLogRepository.Method.BIOMETRIC) {
            // The system biometric prompt has its own throttling
            0L
        } else {
            val until = preferencesRepository.registerFailedAttempt()
            if (until > 0L) forgetLockoutWhenOver()
            until
        }
    }

    /**
     * Records a factor that passed without completing the unlock (the biometric step of a two-step
     * unlock). It only goes into the unlock history; the failed-attempt lockout and the intruder
     * streak are cleared by the final unlock alone.
     */
    fun recordIntermediateFactor(packageName: String, method: UnlockLogRepository.Method) {
        if (isUnlockLogEnabled()) unlockLog.add(packageName, true, method)
    }

    // Per-app security level and lock profiles
    fun policyFor(packageName: String): AppLockPolicy = appPolicies.policyFor(packageName)

    fun getActiveProfile(): LockProfile = profiles.active()

    /**
     * Activates a profile and forgets every running unlock, so all apps of the new profile ask
     * for authentication again. Only call this from authenticated UI.
     */
    fun switchProfile(id: String): Boolean {
        if (profiles.switchTo(id) == null) return false
        AppLockManager.lockAllNow()
        ProfileTileService.requestUpdate(context)
        return true
    }

    fun setProfileMembership(profileId: String, packageName: String, member: Boolean) {
        if (profileId == profiles.active().id) {
            if (member) addLockedApp(packageName) else removeLockedApp(packageName)
        } else {
            profiles.setStoredMembership(profileId, packageName, member)
        }
    }

    // Update checks
    fun isUpdateCheckEnabled(): Boolean = preferencesRepository.isUpdateCheckEnabled()
    fun setUpdateCheckEnabled(enabled: Boolean) {
        preferencesRepository.setUpdateCheckEnabled(enabled)
        UpdateCheckJobService.sync(context, enabled)
    }
    fun getLastUpdateCheck(): Long = preferencesRepository.getLastUpdateCheck()
    fun setLastUpdateCheck(timestamp: Long) = preferencesRepository.setLastUpdateCheck(timestamp)
    fun getSkippedUpdateVersion(): String? = preferencesRepository.getSkippedUpdateVersion()
    fun setSkippedUpdateVersion(version: String?) =
        preferencesRepository.setSkippedUpdateVersion(version)

    fun getLastNotifiedUpdateVersion(): String? = preferencesRepository.getLastNotifiedUpdateVersion()
    fun setLastNotifiedUpdateVersion(version: String?) =
        preferencesRepository.setLastNotifiedUpdateVersion(version)

    // Backup
    internal fun exportSettings(): Map<String, Any?> = preferencesRepository.exportSettings()
    internal fun importSettings(values: Map<String, Any?>): Int =
        preferencesRepository.importSettings(values)

    internal fun replaceAppLists(locked: Set<String>, excluded: Set<String>, antiUninstall: Set<String>) =
        lockedAppsRepository.replaceAll(locked, excluded, antiUninstall)

    /** Restores profiles from a backup; every running unlock is forgotten if the active one changed. */
    internal fun restoreProfiles(profiles: List<LockProfile>, activeId: String, activeApps: Set<String>): Boolean {
        val previousActive = this.profiles.snapshot().activeId
        if (!this.profiles.restore(profiles, activeId, activeApps)) return false
        if (previousActive != activeId) AppLockManager.lockAllNow()
        ProfileTileService.requestUpdate(context)
        return true
    }

    fun setActiveBackend(backend: BackendImplementation) =
        backendServiceManager.setActiveBackend(backend)

    companion object {
        private const val TAG = "AppLockRepository"

        fun shouldStartService(repository: AppLockRepository, serviceClass: Class<*>): Boolean {
            return repository.backendServiceManager.shouldStartService(
                serviceClass,
                repository.getBackendImplementation()
            )
        }
    }
}

enum class BackendImplementation {
    ACCESSIBILITY,
    USAGE_STATS,
    SHIZUKU,
    ROOT
}
