package dev.riyadm.applock.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.riyadm.applock.core.lockout.LockoutWindow
import dev.riyadm.applock.core.pause.PauseClock
import dev.riyadm.applock.core.pause.PauseWindow
import dev.riyadm.applock.core.pause.ProtectionPause
import dev.riyadm.applock.core.utils.SecurityUtils
import dev.riyadm.applock.features.notifications.AppHideMode
import dev.riyadm.applock.features.notifications.HideNotificationsPolicy
import dev.riyadm.applock.features.recovery.domain.RecoveryCode

/**
 * Repository for managing application preferences and settings.
 * Handles all SharedPreferences operations with proper separation of concerns.
 */
class PreferencesRepository(
    context: Context,
    /** The clocks the failed-attempt lockout is measured with; replaced in tests. */
    private val clock: () -> PauseClock = { ProtectionPause.clock(context) }
) {

    private val appLockPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME_APP_LOCK, Context.MODE_PRIVATE)

    private val settingsPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME_SETTINGS, Context.MODE_PRIVATE)

    fun setPassword(password: String) {
        appLockPrefs.edit(commit = true) {
            putString(KEY_PASSWORD, SecurityUtils.hashPassword(password))
        }
    }

    fun getPassword(): String? {
        return appLockPrefs.getString(KEY_PASSWORD, null)
    }

    fun validatePassword(input: String): Boolean {
        val stored = getPassword()
        if (stored.isNullOrBlank()) return false

        val sanitizedInput = SecurityUtils.sanitizePassword(input)
        // Input made only of control characters sanitizes to nothing; never accept it.
        if (sanitizedInput.isEmpty()) return false

        if (SecurityUtils.isHashed(stored)) {
            val valid = SecurityUtils.verifyPassword(sanitizedInput, stored)
            if (valid && SecurityUtils.needsRehash(stored)) setPassword(sanitizedInput)
            return valid
        }

        // Legacy plaintext storage from very old versions
        if (stored == input || stored == sanitizedInput) {
            setPassword(sanitizedInput)
            return true
        }

        return false
    }

    fun setPattern(pattern: String) {
        appLockPrefs.edit(commit = true) {
            putString(KEY_PATTERN, SecurityUtils.hashPassword(pattern))
        }
    }

    fun getPattern(): String? {
        return appLockPrefs.getString(KEY_PATTERN, null)
    }

    fun validatePattern(inputPattern: String): Boolean {
        val stored = getPattern()
        if (stored.isNullOrEmpty() || inputPattern.isEmpty()) return false

        if (SecurityUtils.isHashed(stored)) {
            val valid = SecurityUtils.verifyPassword(inputPattern, stored)
            if (valid && SecurityUtils.needsRehash(stored)) setPattern(inputPattern)
            return valid
        }

        // Patterns used to be stored in plaintext; migrate on first successful unlock
        if (inputPattern == stored) {
            setPattern(inputPattern)
            return true
        }
        return false
    }

    // Recovery code: only its PBKDF2 hash is kept, next to the credential, and never exported.
    fun hasRecoveryCode(): Boolean = !appLockPrefs.getString(KEY_RECOVERY_CODE, null).isNullOrBlank()

    /**
     * Creates a new recovery code, replacing (and so invalidating) any earlier one, and returns
     * it. The plain code is not kept anywhere; the caller shows it once.
     */
    @Synchronized
    fun createRecoveryCode(): String {
        val code = RecoveryCode.generate()
        appLockPrefs.edit(commit = true) { putString(KEY_RECOVERY_CODE, RecoveryCode.hash(code)) }
        return code
    }

    fun verifyRecoveryCode(input: String): Boolean =
        RecoveryCode.verify(input, appLockPrefs.getString(KEY_RECOVERY_CODE, null))

    fun isRecoveryPromptDismissed(): Boolean = settingsPrefs.getBoolean(KEY_RECOVERY_PROMPT_DISMISSED, false)
    fun setRecoveryPromptDismissed(dismissed: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_RECOVERY_PROMPT_DISMISSED, dismissed) }

    fun setLockType(lockType: String) {
        settingsPrefs.edit(commit = true) { putString(KEY_LOCK_TYPE, lockType) }
    }

    fun getLockType(): String {
        return settingsPrefs.getString(KEY_LOCK_TYPE, LOCK_TYPE_PIN) ?: LOCK_TYPE_PIN
    }

    fun setBiometricAuthEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_BIOMETRIC_AUTH_ENABLED, enabled) }
    }

    fun isBiometricAuthEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_BIOMETRIC_AUTH_ENABLED, false)
    }

    fun setUseMaxBrightness(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_USE_MAX_BRIGHTNESS, enabled) }
    }

    fun shouldUseMaxBrightness(): Boolean {
        return settingsPrefs.getBoolean(KEY_USE_MAX_BRIGHTNESS, false)
    }

    fun setDisableHaptics(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_DISABLE_HAPTICS, enabled) }
    }

    fun shouldDisableHaptics(): Boolean {
        return settingsPrefs.getBoolean(KEY_DISABLE_HAPTICS, false)
    }

    fun setShowSystemApps(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_SHOW_SYSTEM_APPS, enabled) }
    }

    fun shouldShowSystemApps(): Boolean {
        return settingsPrefs.getBoolean(KEY_SHOW_SYSTEM_APPS, false)
    }

    fun setAntiUninstallEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_ANTI_UNINSTALL, enabled) }
    }

    fun isAntiUninstallEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_ANTI_UNINSTALL, false)
    }

    fun setProtectEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_APPLOCK_ENABLED, enabled) }
    }

    fun isProtectEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_APPLOCK_ENABLED, DEFAULT_PROTECT_ENABLED)
    }

    fun setUnlockTimeDuration(minutes: Int) {
        settingsPrefs.edit { putInt(KEY_UNLOCK_TIME_DURATION, minutes) }
    }

    fun getUnlockTimeDuration(): Int {
        return settingsPrefs.getInt(KEY_UNLOCK_TIME_DURATION, DEFAULT_UNLOCK_DURATION)
    }

    fun setAutoUnlockEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_AUTO_UNLOCK, enabled) }
    }

    fun isAutoUnlockEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_AUTO_UNLOCK, false)
    }

    fun setBackendImplementation(backend: BackendImplementation) {
        settingsPrefs.edit { putString(KEY_BACKEND_IMPLEMENTATION, backend.name) }
    }

    fun getBackendImplementation(): BackendImplementation {
        val backend = settingsPrefs.getString(
            KEY_BACKEND_IMPLEMENTATION,
            BackendImplementation.ACCESSIBILITY.name
        )
        return try {
            BackendImplementation.valueOf(backend ?: BackendImplementation.ACCESSIBILITY.name)
        } catch (_: IllegalArgumentException) {
            BackendImplementation.ACCESSIBILITY
        }
    }

    fun isShowCommunityLink(): Boolean {
        return !settingsPrefs.getBoolean(KEY_COMMUNITY_LINK_SHOWN, false)
    }

    fun setCommunityLinkShown(shown: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_COMMUNITY_LINK_SHOWN, shown) }
    }

    fun isShowDonateLink(context: Context): Boolean {
        return settingsPrefs.getBoolean(KEY_SHOW_DONATE_LINK, false)
    }

    fun setShowDonateLink(context: Context, show: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_SHOW_DONATE_LINK, show) }
    }

    fun isLoggingEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_LOGGING_ENABLED, false)
    }

    fun setLoggingEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_LOGGING_ENABLED, enabled) }
    }

    // Appearance
    fun getThemeMode(): String = settingsPrefs.getString(KEY_THEME_MODE, THEME_SYSTEM) ?: THEME_SYSTEM
    fun setThemeMode(mode: String) = settingsPrefs.edit { putString(KEY_THEME_MODE, mode) }
    fun isDynamicColorEnabled(): Boolean = settingsPrefs.getBoolean(KEY_DYNAMIC_COLOR, true)
    fun setDynamicColorEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_DYNAMIC_COLOR, enabled) }

    fun isAmoledBlackEnabled(): Boolean = settingsPrefs.getBoolean(KEY_AMOLED_BLACK, false)
    fun setAmoledBlackEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_AMOLED_BLACK, enabled) }

    // Lock screen behaviour
    fun isScrambleKeypadEnabled(): Boolean = settingsPrefs.getBoolean(KEY_SCRAMBLE_KEYPAD, false)
    fun setScrambleKeypadEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_SCRAMBLE_KEYPAD, enabled) }

    /** Pattern lock screens hide the drawn path and highlighted dots. */
    fun isInvisiblePatternEnabled(): Boolean = settingsPrefs.getBoolean(KEY_INVISIBLE_PATTERN, false)
    fun setInvisiblePatternEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_INVISIBLE_PATTERN, enabled) }

    fun isBiometricAutoPromptEnabled(): Boolean =
        settingsPrefs.getBoolean(KEY_BIOMETRIC_AUTO_PROMPT, true)

    fun setBiometricAutoPromptEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_BIOMETRIC_AUTO_PROMPT, enabled) }

    fun isAutoLockNewAppsEnabled(): Boolean = settingsPrefs.getBoolean(KEY_AUTO_LOCK_NEW_APPS, false)
    fun setAutoLockNewAppsEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_AUTO_LOCK_NEW_APPS, enabled) }

    /** Opt-in: hide notifications posted by locked apps (needs notification access). */
    fun isHideLockedNotificationsEnabled(): Boolean =
        settingsPrefs.getBoolean(KEY_HIDE_LOCKED_NOTIFICATIONS, false)

    fun setHideLockedNotificationsEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_HIDE_LOCKED_NOTIFICATIONS, enabled) }

    /** True to drop locked apps' notifications entirely instead of leaving a redacted placeholder. */
    fun isHideLockedNotificationsMute(): Boolean =
        settingsPrefs.getBoolean(KEY_HIDE_LOCKED_NOTIFICATIONS_MUTE, false)

    fun setHideLockedNotificationsMute(mute: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_HIDE_LOCKED_NOTIFICATIONS_MUTE, mute) }

    /** Per-app overrides of the hiding mode, encoded by [HideNotificationsPolicy.encodeAppModes]. */
    fun getHideNotificationsAppModes(): Map<String, AppHideMode> =
        HideNotificationsPolicy.decodeAppModes(settingsPrefs.getString(KEY_HIDE_NOTIFICATIONS_APP_MODES, null))

    fun setHideNotificationsAppModes(modes: Map<String, AppHideMode>) {
        val encoded = HideNotificationsPolicy.encodeAppModes(modes)
        settingsPrefs.edit {
            if (encoded.isEmpty()) remove(KEY_HIDE_NOTIFICATIONS_APP_MODES)
            else putString(KEY_HIDE_NOTIFICATIONS_APP_MODES, encoded)
        }
    }

    /** On by default: cover the previews of locked apps on the Recents screen. */
    fun isHideInRecentsEnabled(): Boolean = settingsPrefs.getBoolean(KEY_HIDE_IN_RECENTS, true)
    fun setHideInRecentsEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_HIDE_IN_RECENTS, enabled) }

    // System components: locked on their own, without being picked in the app list
    fun isLockSystemPickersEnabled(): Boolean = settingsPrefs.getBoolean(KEY_LOCK_SYSTEM_PICKERS, false)
    fun setLockSystemPickersEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_LOCK_SYSTEM_PICKERS, enabled) }

    fun isLockQuickSettingsEnabled(): Boolean = settingsPrefs.getBoolean(KEY_LOCK_QUICK_SETTINGS, false)
    fun setLockQuickSettingsEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_LOCK_QUICK_SETTINGS, enabled) }

    fun isLockUninstallEnabled(): Boolean = settingsPrefs.getBoolean(KEY_LOCK_UNINSTALL, false)
    fun setLockUninstallEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_LOCK_UNINSTALL, enabled) }

    /** The running timed pause, if any (it may already be over; see [PauseWindow.remainingMs]). Never backed up. */
    fun getProtectionPause(): PauseWindow? {
        if (!settingsPrefs.contains(KEY_PAUSE_UNTIL)) return null
        return try {
            PauseWindow(
                untilWallMs = settingsPrefs.getLong(KEY_PAUSE_UNTIL, 0L),
                untilElapsedMs = settingsPrefs.getLong(KEY_PAUSE_UNTIL_ELAPSED, 0L),
                bootCount = settingsPrefs.getInt(KEY_PAUSE_BOOT_COUNT, -1)
            )
        } catch (_: ClassCastException) {
            null
        }
    }

    fun setProtectionPause(window: PauseWindow) = settingsPrefs.edit(commit = true) {
        putLong(KEY_PAUSE_UNTIL, window.untilWallMs)
        putLong(KEY_PAUSE_UNTIL_ELAPSED, window.untilElapsedMs)
        putInt(KEY_PAUSE_BOOT_COUNT, window.bootCount)
    }

    fun clearProtectionPause() = settingsPrefs.edit(commit = true) {
        remove(KEY_PAUSE_UNTIL)
        remove(KEY_PAUSE_UNTIL_ELAPSED)
        remove(KEY_PAUSE_BOOT_COUNT)
    }

    fun isUnlockLogEnabled(): Boolean = settingsPrefs.getBoolean(KEY_UNLOCK_LOG, false)
    fun setUnlockLogEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_UNLOCK_LOG, enabled) }

    // Brute-force protection. 0 attempts = disabled.
    fun getMaxFailedAttempts(): Int =
        settingsPrefs.getInt(KEY_MAX_FAILED_ATTEMPTS, DEFAULT_MAX_FAILED_ATTEMPTS)

    fun setMaxFailedAttempts(attempts: Int) =
        settingsPrefs.edit { putInt(KEY_MAX_FAILED_ATTEMPTS, attempts) }

    fun getLockoutDurationSeconds(): Int =
        settingsPrefs.getInt(KEY_LOCKOUT_DURATION, DEFAULT_LOCKOUT_SECONDS)

    fun setLockoutDurationSeconds(seconds: Int) =
        settingsPrefs.edit { putInt(KEY_LOCKOUT_DURATION, seconds) }

    fun getFailedAttemptCount(): Int = appLockPrefs.getInt(KEY_FAILED_ATTEMPTS, 0)
    fun getLockoutUntil(): Long = appLockPrefs.getLong(KEY_LOCKOUT_UNTIL, 0L)

    /** Records a failed attempt and returns the lockout end time (0 if not locked out). */
    @Synchronized
    fun registerFailedAttempt(): Long {
        val max = getMaxFailedAttempts()
        val count = getFailedAttemptCount() + 1
        if (max > 0 && count >= max) {
            // Each further lockout in the same streak doubles, capped at 16x
            val streak = appLockPrefs.getInt(KEY_LOCKOUT_STREAK, 0)
            val multiplier = 1L shl streak.coerceAtMost(4)
            val window = LockoutWindow.start(getLockoutDurationSeconds() * 1000L * multiplier, clock())
            appLockPrefs.edit(commit = true) {
                putInt(KEY_FAILED_ATTEMPTS, 0)
                putInt(KEY_LOCKOUT_STREAK, streak + 1)
                putLockout(window)
            }
            return window?.untilWallMs ?: 0L
        }
        appLockPrefs.edit(commit = true) { putInt(KEY_FAILED_ATTEMPTS, count) }
        return 0L
    }

    @Synchronized
    fun resetFailedAttempts() {
        appLockPrefs.edit(commit = true) {
            putInt(KEY_FAILED_ATTEMPTS, 0)
            putInt(KEY_LOCKOUT_STREAK, 0)
            putLockout(null)
        }
    }

    /**
     * Remaining lockout in milliseconds, or 0 if input is allowed. Measured on the elapsed clock
     * (see [LockoutWindow]), so changing the date neither skips a lockout nor stretches it.
     */
    @Synchronized
    fun getRemainingLockoutMs(): Long {
        val untilWall = getLockoutUntil()
        if (untilWall <= 0L) return 0L
        val now = clock()
        val cap = getLockoutDurationSeconds().coerceAtLeast(0) * 1000L * 16
        val stored = try {
            if (appLockPrefs.contains(KEY_LOCKOUT_DURATION_MS)) {
                LockoutWindow(
                    untilWallMs = untilWall,
                    untilElapsedMs = appLockPrefs.getLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L),
                    bootCount = appLockPrefs.getInt(KEY_LOCKOUT_BOOT_COUNT, -1),
                    durationMs = appLockPrefs.getLong(KEY_LOCKOUT_DURATION_MS, 0L)
                )
            } else {
                // Stored by a version that only kept the wall clock end.
                null
            }
        } catch (_: ClassCastException) {
            null
        }
        val current = if (stored != null) stored.at(now) else LockoutWindow.fromWallClock(untilWall, cap, now)
        // Written back when it ended, so a reboot much later doesn't start it again, and when it
        // was restarted after a reboot or taken over from the old format.
        if (stored == null || current != stored) appLockPrefs.edit { putLockout(current) }
        return current?.remainingMs(now)?.coerceAtMost(cap) ?: 0L
    }

    private fun SharedPreferences.Editor.putLockout(window: LockoutWindow?) {
        if (window == null) {
            putLong(KEY_LOCKOUT_UNTIL, 0L)
            remove(KEY_LOCKOUT_UNTIL_ELAPSED)
            remove(KEY_LOCKOUT_BOOT_COUNT)
            remove(KEY_LOCKOUT_DURATION_MS)
        } else {
            putLong(KEY_LOCKOUT_UNTIL, window.untilWallMs)
            putLong(KEY_LOCKOUT_UNTIL_ELAPSED, window.untilElapsedMs)
            putInt(KEY_LOCKOUT_BOOT_COUNT, window.bootCount)
            putLong(KEY_LOCKOUT_DURATION_MS, window.durationMs)
        }
    }

    // Update checks (the only network access the app makes)
    fun isUpdateCheckEnabled(): Boolean = settingsPrefs.getBoolean(KEY_UPDATE_CHECK, true)
    fun setUpdateCheckEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_UPDATE_CHECK, enabled) }

    fun getLastUpdateCheck(): Long = settingsPrefs.getLong(KEY_LAST_UPDATE_CHECK, 0L)
    fun setLastUpdateCheck(timestamp: Long) =
        settingsPrefs.edit { putLong(KEY_LAST_UPDATE_CHECK, timestamp) }

    fun getSkippedUpdateVersion(): String? = settingsPrefs.getString(KEY_SKIPPED_UPDATE, null)
    fun setSkippedUpdateVersion(version: String?) =
        settingsPrefs.edit { putString(KEY_SKIPPED_UPDATE, version) }

    fun getLastNotifiedUpdateVersion(): String? = settingsPrefs.getString(KEY_NOTIFIED_UPDATE, null)
    fun setLastNotifiedUpdateVersion(version: String?) =
        settingsPrefs.edit { putString(KEY_NOTIFIED_UPDATE, version) }

    /** Raw access used by settings backup/restore. Credentials are never exported. */
    internal fun exportSettings(): Map<String, Any?> = settingsPrefs.all.filterKeys {
        it in EXPORTABLE_SETTINGS_KEYS
    }

    /**
     * Imports settings from a backup. Every value is type- and range-checked, because a
     * wrongly typed preference makes the getters throw and could silently disable locking.
     * Returns the number of settings applied.
     */
    internal fun importSettings(values: Map<String, Any?>): Int {
        var applied = 0
        settingsPrefs.edit(commit = true) {
            values.forEach { (key, value) ->
                when (key) {
                    in BOOLEAN_SETTINGS_KEYS -> (value as? Boolean)?.let { putBoolean(key, it) }
                    KEY_UNLOCK_TIME_DURATION -> value.toIntIn(0..Int.MAX_VALUE)?.let { putInt(key, it) }
                    KEY_MAX_FAILED_ATTEMPTS -> value.toIntIn(0..100)?.let { putInt(key, it) }
                    KEY_LOCKOUT_DURATION -> value.toIntIn(1..3600)?.let { putInt(key, it) }
                    KEY_THEME_MODE -> (value as? String)
                        ?.takeIf { it in setOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK) }
                        ?.let { putString(key, it) }

                    // Re-encoded so only valid entries are stored.
                    KEY_HIDE_NOTIFICATIONS_APP_MODES -> (value as? String)
                        ?.let { HideNotificationsPolicy.encodeAppModes(HideNotificationsPolicy.decodeAppModes(it)) }
                        ?.let { putString(key, it) }

                    KEY_BACKEND_IMPLEMENTATION -> (value as? String)
                        ?.takeIf { name -> BackendImplementation.entries.any { it.name == name } }
                        ?.let { putString(key, it) }

                    else -> null
                }?.also { applied++ }
            }
        }
        return applied
    }

    private fun Any?.toIntIn(range: IntRange): Int? {
        val number = (this as? Number) ?: return null
        val long = number.toLong()
        if (number.toDouble() != long.toDouble()) return null
        return long.takeIf { it in range.first..range.last }?.toInt()
    }

    companion object {
        private const val PREFS_NAME_APP_LOCK = "app_lock_prefs"
        private const val PREFS_NAME_SETTINGS = "app_lock_settings"

        private const val KEY_PASSWORD = "password"
        private const val KEY_PATTERN = "pattern"
        private const val KEY_BIOMETRIC_AUTH_ENABLED = "use_biometric_auth"
        private const val KEY_DISABLE_HAPTICS = "disable_haptics"
        private const val KEY_USE_MAX_BRIGHTNESS = "use_max_brightness"
        private const val KEY_ANTI_UNINSTALL = "anti_uninstall"
        private const val KEY_UNLOCK_TIME_DURATION = "unlock_time_duration"
        private const val KEY_BACKEND_IMPLEMENTATION = "backend_implementation"
        private const val KEY_COMMUNITY_LINK_SHOWN = "community_link_shown"
        private const val KEY_SHOW_DONATE_LINK = "show_donate_link"
        private const val KEY_LOGGING_ENABLED = "logging_enabled"
        private const val LAST_VERSION_CODE = "last_version_code"
        private const val KEY_APPLOCK_ENABLED = "applock_enabled"
        private const val KEY_AUTO_UNLOCK = "auto_unlock"
        private const val KEY_SHOW_SYSTEM_APPS = "show_system_apps"
        private const val KEY_LOCK_TYPE = "lock_type"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_AMOLED_BLACK = "amoled_black"
        private const val KEY_SCRAMBLE_KEYPAD = "scramble_keypad"
        private const val KEY_INVISIBLE_PATTERN = "invisible_pattern"
        private const val KEY_RECOVERY_CODE = "recovery_code_hash"
        private const val KEY_RECOVERY_PROMPT_DISMISSED = "recovery_code_prompt_dismissed"
        private const val KEY_BIOMETRIC_AUTO_PROMPT = "biometric_auto_prompt"
        private const val KEY_AUTO_LOCK_NEW_APPS = "auto_lock_new_apps"
        private const val KEY_UNLOCK_LOG = "unlock_log_enabled"
        private const val KEY_HIDE_LOCKED_NOTIFICATIONS = "hide_locked_notifications"
        private const val KEY_HIDE_LOCKED_NOTIFICATIONS_MUTE = "hide_locked_notifications_mute"
        private const val KEY_HIDE_NOTIFICATIONS_APP_MODES = "hide_notifications_app_modes"
        private const val KEY_HIDE_IN_RECENTS = "hide_locked_in_recents"

        /** Keys also read directly by [dev.riyadm.applock.services.LockConfig]. */
        internal const val KEY_LOCK_SYSTEM_PICKERS = "lock_system_pickers"
        internal const val KEY_LOCK_QUICK_SETTINGS = "lock_quick_settings"
        internal const val KEY_LOCK_UNINSTALL = "lock_uninstall_dialogs"

        // Timed pause: wall-clock end (display), elapsed-realtime end (decides) and the boot it belongs to.
        private const val KEY_PAUSE_UNTIL = "protection_pause_until"
        private const val KEY_PAUSE_UNTIL_ELAPSED = "protection_pause_until_elapsed"
        private const val KEY_PAUSE_BOOT_COUNT = "protection_pause_boot_count"
        private const val KEY_MAX_FAILED_ATTEMPTS = "max_failed_attempts"
        private const val KEY_LOCKOUT_DURATION = "lockout_duration_seconds"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_STREAK = "lockout_streak"
        private const val KEY_LOCKOUT_UNTIL = "lockout_until"
        private const val KEY_LOCKOUT_UNTIL_ELAPSED = "lockout_until_elapsed"
        private const val KEY_LOCKOUT_BOOT_COUNT = "lockout_boot_count"
        private const val KEY_LOCKOUT_DURATION_MS = "lockout_duration_ms"
        private const val KEY_UPDATE_CHECK = "update_check_enabled"
        private const val KEY_LAST_UPDATE_CHECK = "last_update_check"
        private const val KEY_SKIPPED_UPDATE = "skipped_update_version"
        private const val KEY_NOTIFIED_UPDATE = "notified_update_version"

        private val BOOLEAN_SETTINGS_KEYS = setOf(
            KEY_BIOMETRIC_AUTH_ENABLED, KEY_DISABLE_HAPTICS, KEY_USE_MAX_BRIGHTNESS,
            KEY_APPLOCK_ENABLED, KEY_AUTO_UNLOCK, KEY_SHOW_SYSTEM_APPS, KEY_DYNAMIC_COLOR,
            KEY_AMOLED_BLACK, KEY_SCRAMBLE_KEYPAD, KEY_INVISIBLE_PATTERN, KEY_BIOMETRIC_AUTO_PROMPT,
            KEY_AUTO_LOCK_NEW_APPS, KEY_UNLOCK_LOG, KEY_UPDATE_CHECK,
            KEY_HIDE_LOCKED_NOTIFICATIONS, KEY_HIDE_LOCKED_NOTIFICATIONS_MUTE,
            KEY_LOCK_SYSTEM_PICKERS, KEY_LOCK_QUICK_SETTINGS, KEY_LOCK_UNINSTALL, KEY_HIDE_IN_RECENTS
        )

        // Settings that are safe to export. Lock type is excluded because the
        // credential itself is never exported, so restoring it could lock the user out.
        private val EXPORTABLE_SETTINGS_KEYS = setOf(
            KEY_BIOMETRIC_AUTH_ENABLED, KEY_DISABLE_HAPTICS, KEY_USE_MAX_BRIGHTNESS,
            KEY_UNLOCK_TIME_DURATION, KEY_BACKEND_IMPLEMENTATION, KEY_APPLOCK_ENABLED,
            KEY_AUTO_UNLOCK, KEY_SHOW_SYSTEM_APPS, KEY_THEME_MODE, KEY_DYNAMIC_COLOR,
            KEY_AMOLED_BLACK, KEY_SCRAMBLE_KEYPAD, KEY_INVISIBLE_PATTERN, KEY_BIOMETRIC_AUTO_PROMPT,
            KEY_AUTO_LOCK_NEW_APPS, KEY_UNLOCK_LOG, KEY_MAX_FAILED_ATTEMPTS,
            KEY_LOCKOUT_DURATION, KEY_UPDATE_CHECK,
            KEY_HIDE_LOCKED_NOTIFICATIONS, KEY_HIDE_LOCKED_NOTIFICATIONS_MUTE, KEY_HIDE_NOTIFICATIONS_APP_MODES,
            KEY_LOCK_SYSTEM_PICKERS, KEY_LOCK_QUICK_SETTINGS, KEY_LOCK_UNINSTALL, KEY_HIDE_IN_RECENTS
        )

        private const val DEFAULT_PROTECT_ENABLED = true
        private const val DEFAULT_UNLOCK_DURATION = 0
        private const val DEFAULT_MAX_FAILED_ATTEMPTS = 5
        private const val DEFAULT_LOCKOUT_SECONDS = 30

        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"

        const val LOCK_TYPE_PIN = "pin"
        const val LOCK_TYPE_PATTERN = "pattern"
        const val LOCK_TYPE_PASSWORD = "password"
    }
}
