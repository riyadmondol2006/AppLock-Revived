package dev.riyadm.applock.services

import dev.riyadm.applock.core.systemlock.HostedApps

/**
 * Works out the app in front from the "activity resumed" usage events of one query, fed oldest
 * first. Kept free of framework classes so the rules can be tested. Not thread-safe.
 *
 * Only resumed activities count. Android also reports an interaction with a package when the
 * user expands its notification, taps one of its actions or replies inline, without any of its
 * activities coming to the front; taking those for the foreground app locked the app the user
 * was really in.
 */
internal class UsageForegroundResolver(
    private val ownPackage: String,
    private val isLocked: (String) -> Boolean,
    /** The home screen was reached: every unlocked session ends. */
    private val onHomeReached: () -> Unit,
) {
    private var recentPackage: String? = null
    private var recentTime = 0L

    /**
     * Time of the last launcher event that ended the sessions. The same event is read again on
     * every poll while it is inside the query window, and must not end the session of an app
     * that was unlocked after it.
     */
    private var lastHomeEventTime = 0L

    /** Starts a new query at wall time [now], the clock the events carry. */
    fun begin(now: Long) {
        // The clock was set back: events are older than the last one from now on, and going home
        // has to end the sessions all the same.
        if (lastHomeEventTime > now) lastHomeEventTime = 0L
        recentPackage = null
        recentTime = 0L
    }

    fun onActivityResumed(packageName: String?, className: String?, timeStamp: Long) {
        if (packageName == null) return
        if (packageName == ownPackage || className in AppLockConstants.KNOWN_RECENTS_CLASSES) {
            recentPackage = null
            return
        }

        if (className == AppLockConstants.LAUNCHER_ACTIVITY_CLASS && timeStamp != recentTime) {
            recentPackage = null
            if (timeStamp > lastHomeEventTime) {
                lastHomeEventTime = timeStamp
                onHomeReached()
            }
            return
        }

        if (recentTime == timeStamp && recentPackage?.let(isLocked) == true) return

        recentTime = timeStamp
        // A Google app activity showing Gemini stands for the locked Gemini entry.
        recentPackage = HostedApps.lockTargetFor(packageName, className, isLocked) ?: packageName
    }

    /** The app in front, or null if the query showed nothing to act on. */
    fun foregroundPackage(): String? = recentPackage
}
