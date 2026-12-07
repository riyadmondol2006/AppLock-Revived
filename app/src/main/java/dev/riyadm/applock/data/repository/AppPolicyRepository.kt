package dev.riyadm.applock.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How a single locked app is unlocked. There is still only one credential and the device biometrics. */
enum class SecurityLevel {
    /** Follow the global biometric settings. */
    DEFAULT,

    /** Fingerprint / face. Falls back to the credential when biometrics can't be used. */
    BIOMETRIC_ONLY,

    /** PIN / pattern / password only, no biometric prompt. */
    CREDENTIAL_ONLY,

    /** Biometrics and then the credential, both required. */
    TWO_STEP;

    companion object {
        fun fromName(name: String?): SecurityLevel =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * What a lock screen may offer for one app. Use [resolve] with the current biometric availability
 * before acting on it: an unusable biometric factor always falls back to the credential,
 * never to "no authentication".
 */
@Immutable
data class AppLockPolicy(
    val level: SecurityLevel,
    val allowBiometric: Boolean,
    val allowCredential: Boolean,
    val requireBoth: Boolean,
    val autoPromptBiometric: Boolean,
) {
    /** True when the credential input is hidden until biometrics fail or turn out to be unusable. */
    val biometricFirst: Boolean get() = allowBiometric && (!allowCredential || requireBoth)

    /**
     * Adjusts the policy to what the device can do right now. Without usable biometrics the
     * credential is always required.
     */
    fun resolve(biometricAvailable: Boolean): AppLockPolicy =
        if (biometricAvailable || !allowBiometric) {
            this
        } else {
            copy(
                allowBiometric = false,
                allowCredential = true,
                requireBoth = false,
                autoPromptBiometric = false
            )
        }

    companion object {
        fun from(
            level: SecurityLevel,
            globalBiometricEnabled: Boolean,
            globalAutoPrompt: Boolean,
        ): AppLockPolicy = when (level) {
            SecurityLevel.DEFAULT -> AppLockPolicy(
                level = level,
                allowBiometric = globalBiometricEnabled,
                allowCredential = true,
                requireBoth = false,
                autoPromptBiometric = globalBiometricEnabled && globalAutoPrompt
            )

            SecurityLevel.BIOMETRIC_ONLY -> AppLockPolicy(
                level = level,
                allowBiometric = true,
                allowCredential = false,
                requireBoth = false,
                autoPromptBiometric = true
            )

            SecurityLevel.CREDENTIAL_ONLY -> AppLockPolicy(
                level = level,
                allowBiometric = false,
                allowCredential = true,
                requireBoth = false,
                autoPromptBiometric = false
            )

            SecurityLevel.TWO_STEP -> AppLockPolicy(
                level = level,
                allowBiometric = true,
                allowCredential = true,
                requireBoth = true,
                autoPromptBiometric = true
            )
        }
    }
}

/**
 * Per-app [SecurityLevel]s and relock rules, each stored in their own preferences file. Apps
 * without an entry use [SecurityLevel.DEFAULT] and the profile / global unlock duration.
 */
class AppPolicyRepository(
    context: Context,
    private val globalBiometricEnabled: () -> Boolean,
    private val globalAutoPrompt: () -> Boolean,
) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val relockPreferences: SharedPreferences =
        context.getSharedPreferences(RELOCK_PREFS_NAME, Context.MODE_PRIVATE)

    private val _levels = MutableStateFlow(readAll())
    private val _relockRules = MutableStateFlow(readRelockRules())

    /**
     * Every app with its own relock rule, in unlock-duration minutes: 0 locks immediately,
     * values at or above [dev.riyadm.applock.services.AppLockConstants.UNLOCK_UNTIL_SCREEN_OFF_MINUTES]
     * keep it unlocked until the screen turns off. Apps without an entry use the default.
     */
    val relockRules: StateFlow<Map<String, Int>> = _relockRules.asStateFlow()

    /** The app's own relock rule in minutes, or null to use the profile / global duration. */
    fun relockMinutesFor(packageName: String): Int? = _relockRules.value[packageName]

    fun setRelockMinutes(packageName: String, minutes: Int?) {
        if (packageName.isBlank()) return
        synchronized(this) {
            relockPreferences.edit(commit = true) {
                if (minutes == null || minutes < 0) remove(packageName) else putInt(packageName, minutes)
            }
            _relockRules.value = readRelockRules()
        }
    }

    /** Replaces every relock rule, e.g. from a backup. */
    fun replaceAllRelockRules(rules: Map<String, Int>) {
        synchronized(this) {
            relockPreferences.edit(commit = true) {
                clear()
                rules.forEach { (pkg, minutes) ->
                    if (pkg.isNotBlank() && minutes >= 0) putInt(pkg, minutes)
                }
            }
            _relockRules.value = readRelockRules()
        }
    }

    /** Every app with a non-default level. */
    val levels: StateFlow<Map<String, SecurityLevel>> = _levels.asStateFlow()

    fun levelFor(packageName: String): SecurityLevel = _levels.value[packageName] ?: SecurityLevel.DEFAULT

    fun policyFor(packageName: String): AppLockPolicy =
        AppLockPolicy.from(levelFor(packageName), globalBiometricEnabled(), globalAutoPrompt())

    fun setLevel(packageName: String, level: SecurityLevel) {
        if (packageName.isBlank()) return
        synchronized(this) {
            preferences.edit(commit = true) {
                if (level == SecurityLevel.DEFAULT) remove(packageName) else putString(packageName, level.name)
            }
            _levels.value = readAll()
        }
    }

    /** Replaces every level, e.g. from a backup. */
    fun replaceAll(levels: Map<String, SecurityLevel>) {
        synchronized(this) {
            preferences.edit(commit = true) {
                clear()
                levels.forEach { (pkg, level) ->
                    if (pkg.isNotBlank() && level != SecurityLevel.DEFAULT) putString(pkg, level.name)
                }
            }
            _levels.value = readAll()
        }
    }

    private fun readAll(): Map<String, SecurityLevel> =
        preferences.all.mapNotNull { (key, value) ->
            val level = SecurityLevel.fromName(value as? String)
            if (level == SecurityLevel.DEFAULT) null else key to level
        }.toMap()

    private fun readRelockRules(): Map<String, Int> =
        relockPreferences.all.mapNotNull { (key, value) ->
            (value as? Int)?.takeIf { it >= 0 }?.let { key to it }
        }.toMap()

    private companion object {
        const val PREFS_NAME = "app_lock_policies"
        const val RELOCK_PREFS_NAME = "app_relock_rules"
    }
}
