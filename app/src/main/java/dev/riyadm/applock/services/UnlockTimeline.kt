package dev.riyadm.applock.services

import dev.riyadm.applock.core.systemlock.SystemComponents
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure decision logic for when an unlocked app has to be locked again.
 *
 * The unlock duration ("relock after N minutes") counts from the moment the app *left the
 * screen*, never from the moment it was unlocked: an app the user keeps using is never locked
 * in their face because time passed. While an app is on screen it holds an unlocked session
 * (see [AppLockManager]); the countdown starts when that session ends.
 */
internal object RelockRules {

    /**
     * After a successful unlock, the same app reappearing within this window is never locked
     * again, whatever the unlock duration. Apps that bounce through a splash / trampoline
     * activity, a second task, another process or a brief window of another package right after
     * the unlock would otherwise loop on "lock immediately".
     */
    const val UNLOCK_GRACE_MS = 1_500L

    /**
     * System windows that show up on top of an app without the user leaving it: permission
     * dialogs, the share sheet / chooser, the system UI (shade, biometric prompt, volume
     * dialog). They never end the session of the app below. Keyboards are passed in separately,
     * and the system photo / document pickers an app opens count too (see [isTransientSystemPackage]).
     */
    val TRANSIENT_SYSTEM_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.intentresolver",
    )

    fun isTransientSystemPackage(packageName: String, keyboardPackages: Set<String> = emptySet()): Boolean =
        packageName in TRANSIENT_SYSTEM_PACKAGES ||
                packageName in keyboardPackages ||
                SystemComponents.isPickerPackage(packageName)

    /**
     * The unlock duration in effect for one app: its own rule if it has one, else the active
     * profile's override, else the global setting.
     */
    fun effectiveMinutes(appRule: Int?, profileOverride: Int?, global: Int): Int =
        appRule ?: profileOverride ?: global

    /**
     * True when an app that is not in an unlocked session may come back without authenticating.
     *
     * @param unlockedAt when the app was last unlocked, or null if it never was (or was forgotten)
     * @param leftAt when the app last left the screen after that unlock, or null if not recorded
     */
    fun mayReturnWithoutAuth(
        unlockedAt: Long?,
        leftAt: Long?,
        durationMinutes: Int,
        now: Long,
    ): Boolean {
        if (unlockedAt == null || unlockedAt <= 0L) return false
        val sinceUnlock = now - unlockedAt
        if (sinceUnlock in 0..UNLOCK_GRACE_MS) return true
        if (durationMinutes <= 0) return false
        if (durationMinutes >= AppLockConstants.UNLOCK_UNTIL_SCREEN_OFF_MINUTES) return true
        // A missing exit time falls back to the unlock time: never longer than intended.
        val since = leftAt ?: unlockedAt
        return now - since in 0 until durationMinutes.toLong() * 60_000L
    }

    /**
     * Unlocked apps whose session ends because of what is on screen now: those no longer
     * visible, but only once a real app replaced them. When the only app windows left are
     * transient system windows (a permission dialog, the chooser...), nothing ends.
     */
    fun sessionsToEnd(
        unlocked: Set<String>,
        visible: Collection<String>,
        isTransient: (String) -> Boolean,
    ): Set<String> {
        if (unlocked.isEmpty()) return emptySet()
        if (visible.isNotEmpty() && visible.all(isTransient)) return emptySet()
        return unlocked.filterTo(HashSet()) { it !in visible }
    }
}

/**
 * Unlock and exit times per app. Thread safe; times come from the caller ([lockClock]) so the logic
 * is testable with a fake clock.
 */
internal class UnlockTimeline {
    private val unlockedAt = ConcurrentHashMap<String, Long>()
    private val leftAt = ConcurrentHashMap<String, Long>()

    /** The user authenticated for [packageName]. */
    fun onUnlocked(packageName: String, now: Long) {
        unlockedAt[packageName] = now
        leftAt.remove(packageName)
    }

    /** [packageName] left the screen: its relock countdown starts now. */
    fun onLeft(packageName: String, now: Long) {
        if (unlockedAt.containsKey(packageName)) leftAt[packageName] = now
    }

    /** [packageName] is back on screen within its window: the countdown stops until it leaves again. */
    fun onReturned(packageName: String) {
        leftAt.remove(packageName)
    }

    fun hasUnlock(packageName: String): Boolean = unlockedAt.containsKey(packageName)

    /**
     * See [RelockRules.mayReturnWithoutAuth]. With [forgetExpired] the app is forgotten once its
     * window has passed, so a later, longer duration setting can't bring a stale unlock back.
     */
    fun mayReturnWithoutAuth(
        packageName: String,
        durationMinutes: Int,
        now: Long,
        forgetExpired: Boolean = false,
    ): Boolean {
        val unlocked = unlockedAt[packageName] ?: return false
        if (RelockRules.mayReturnWithoutAuth(unlocked, leftAt[packageName], durationMinutes, now)) return true
        if (forgetExpired) forget(packageName)
        return false
    }

    fun forget(packageName: String) {
        unlockedAt.remove(packageName)
        leftAt.remove(packageName)
    }

    fun clear() {
        unlockedAt.clear()
        leftAt.clear()
    }
}
