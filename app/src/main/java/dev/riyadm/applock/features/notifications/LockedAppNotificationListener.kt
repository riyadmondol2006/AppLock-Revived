package dev.riyadm.applock.features.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.services.AppLockManager
import dev.riyadm.applock.services.keepalive.KeepAliveSettings
import dev.riyadm.applock.services.keepalive.ProcessHosts
import dev.riyadm.applock.services.lockClock

/**
 * Hides the notifications of locked apps. A listener cannot edit another app's notification, so
 * the original is dismissed and, for "hide content", replaced by a redacted placeholder from this
 * app (see [HiddenNotificationPlaceholder]). Each locked app can override the global choice.
 *
 * Android shows a notification (and its heads-up pop-up) before any listener hears of it, so the
 * original is cancelled first, before anything slower happens; the placeholder then takes over the
 * pop-up and, if the original would have made a sound, plays one in its place.
 *
 * The system only binds this service while the user has granted notification access, and it
 * unbinds itself again when the setting is off, so it costs nothing in the default configuration.
 */
class LockedAppNotificationListener : NotificationListenerService() {

    private val recentKeys = RecentNotificationKeys()
    private val alertClock = AlertClock()

    override fun onListenerConnected() {
        val repo = applicationContext.appLockRepository()
        connected = this
        if (!repo.isHideLockedNotificationsEnabled()) {
            HiddenNotificationPlaceholder.cancelAll(this)
            // Nothing to do; stop receiving every notification on the device until it is turned
            // on, unless being bound is what keeps the app alive (see ServiceKeeper).
            if (KeepAliveSettings.isListenerHostEnabled(this)) {
                ProcessHosts.set(ProcessHosts.Host.NOTIFICATION_LISTENER, true)
            } else {
                requestUnbind()
            }
            return
        }
        ProcessHosts.set(ProcessHosts.Host.NOTIFICATION_LISTENER, true)
        recentKeys.clear()
        alertClock.clear()
        removeStalePlaceholders()
        try {
            // Notifications that were already there are hidden without any sound.
            activeNotifications?.forEach { hideIfLocked(it, ranking = null, mayAlert = false) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the active notifications", e)
        }
    }

    override fun onListenerDisconnected() = onGone()

    override fun onDestroy() {
        onGone()
        super.onDestroy()
    }

    private fun onGone() {
        if (connected !== this) return
        connected = null
        ProcessHosts.set(ProcessHosts.Host.NOTIFICATION_LISTENER, false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        // Cheap way out for a listener that is only bound to keep the app alive.
        if (!applicationContext.appLockRepository().isHideLockedNotificationsEnabled()) return
        if (sbn == null) return
        val ranking = try {
            val r = Ranking()
            if (rankingMap?.getRanking(sbn.key, r) == true) r else currentRanking?.let { map ->
                Ranking().takeIf { map.getRanking(sbn.key, it) }
            }
        } catch (_: Exception) {
            null
        }
        hideIfLocked(sbn, ranking, mayAlert = true)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Only reached on systems that never call the two-argument version.
        if (sbn != null) hideIfLocked(sbn, ranking = null, mayAlert = true)
    }

    private fun hideIfLocked(sbn: StatusBarNotification, ranking: Ranking?, mayAlert: Boolean) {
        try {
            val repo = applicationContext.appLockRepository()
            val enabled = repo.isHideLockedNotificationsEnabled()
            val pkg = sbn.packageName ?: return
            // Cheap, in-memory checks first: this runs for every notification on the device.
            if (!enabled || pkg == packageName) return
            val locked = repo.getLockedApps()
            if (pkg !in locked) return

            val notification = sbn.notification
            val withinWindow = AppLockManager.isWithinUnlockDuration(
                pkg, repo.getUnlockTimeDuration(pkg), lockClock()
            )
            val exempt = HideNotificationsPolicy.isExempt(notification.flags, notification.category)
            if (!HideNotificationsPolicy.shouldHide(enabled, packageName, pkg, locked, withinWindow, exempt)) return

            val action = HideNotificationsPolicy.resolveAction(
                repo.isHideLockedNotificationsMute(),
                repo.getHideNotificationsAppModes()[pkg]
            )
            if (action == HideAction.SHOW) return

            val seen = recentKeys.record(sbn.key, sbn.postTime)
            if (seen == Seen.DUPLICATE) return

            // Read what the system would have done before the original is gone.
            val signals = if (mayAlert) alertSignals(notification, ranking) else null

            // Privacy first: the original goes before the (slower) placeholder is built, which also
            // takes its heads-up pop-up off the screen as early as possible.
            cancelNotification(sbn.key)

            if (action == HideAction.HIDE_CONTENT) {
                val alert = signals != null &&
                    HideNotificationsPolicy.wouldHaveAlerted(signals, seen) &&
                    alertClock.tryAlert(pkg, lockClock())
                HiddenNotificationPlaceholder.post(applicationContext, pkg, sbn.postTime, alert)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not hide a notification", e)
        }
    }

    private fun alertSignals(notification: Notification, ranking: Ranking?): AlertSignals {
        val channel = ranking?.channel
        return AlertSignals(
            importance = ranking?.importance,
            matchesInterruptionFilter = ranking?.matchesInterruptionFilter() ?: true,
            channelMakesNoise = channel?.let { it.sound != null || it.shouldVibrate() },
            onlyAlertOnce = notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0,
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            hasGroup = notification.group != null,
            groupAlertBehavior = notification.groupAlertBehavior,
        )
    }

    /** Placeholders of apps that were unlocked for good or no longer hide content, or all if off. */
    private fun removeStalePlaceholders() = onModesChanged(this)

    companion object {
        private const val TAG = "LockedAppNotifListener"

        @Volatile
        private var connected: LockedAppNotificationListener? = null

        /** Lets go of the listener if neither hiding notifications nor staying alive needs it. */
        fun unbindIfUnused(context: Context) {
            if (context.appLockRepository().isHideLockedNotificationsEnabled()) return
            if (KeepAliveSettings.isListenerHostEnabled(context)) return
            try {
                connected?.requestUnbind()
            } catch (e: Exception) {
                Log.w(TAG, "Could not unbind", e)
            }
        }

        /** True while the user has granted this app notification access. */
        fun hasAccess(context: Context): Boolean =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        /**
         * Asks the system to bind the listener again after it unbound itself while the feature
         * was off. Does nothing without notification access.
         */
        fun requestRebindIfPossible(context: Context) {
            if (!hasAccess(context)) return
            try {
                NotificationListenerService.requestRebind(ComponentName(context, LockedAppNotificationListener::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not request a rebind", e)
            }
        }

        /** Removes the placeholders (originals that were dismissed cannot be restored). */
        fun onDisabled(context: Context) {
            HiddenNotificationPlaceholder.cancelAll(context.applicationContext)
            unbindIfUnused(context)
        }

        /** Drops the placeholders that the current global and per-app choices no longer want. */
        fun onModesChanged(context: Context) {
            val app = context.applicationContext
            val repo = app.appLockRepository()
            val globalMute = repo.isHideLockedNotificationsMute()
            val modes = repo.getHideNotificationsAppModes()
            val stale = HideNotificationsPolicy.stalePlaceholderPackages(
                HiddenNotificationPlaceholder.shownPackages(app),
                repo.getLockedApps(),
                repo.isHideLockedNotificationsEnabled()
            ) { HideNotificationsPolicy.resolveAction(globalMute, modes[it]) }
            HiddenNotificationPlaceholder.cancel(app, stale)
        }
    }
}
