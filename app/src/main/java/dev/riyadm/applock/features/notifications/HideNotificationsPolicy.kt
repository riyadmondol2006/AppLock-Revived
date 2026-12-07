package dev.riyadm.applock.features.notifications

import android.app.Notification
import android.app.NotificationManager

/** What happens to a locked app's notification once every per-app setting is applied. */
enum class HideAction {
    /** Leave the notification alone. */
    SHOW,

    /** Replace it with a redacted "Notification hidden" placeholder. */
    HIDE_CONTENT,

    /** Drop it without a placeholder. */
    HIDE_COMPLETELY,
}

/** The per-app choice for a locked app. [id] is what gets persisted, so it must never change. */
enum class AppHideMode(val id: String) {
    DEFAULT("default"),
    DONT_HIDE("show"),
    HIDE_CONTENT("content"),
    HIDE_COMPLETELY("hide");

    companion object {
        fun fromId(id: String?): AppHideMode? = entries.firstOrNull { it.id == id }
    }
}

/** How [RecentNotificationKeys] has seen a notification before. */
enum class Seen {
    /** First time this key shows up (recently). */
    NEW,

    /** The same key again with a newer post time: the app updated or re-posted the notification. */
    UPDATE,

    /** The exact same post again (a repeated callback); already handled. */
    DUPLICATE,
}

/** What the system would have done with the original notification, as far as a listener can tell. */
data class AlertSignals(
    /** Effective importance from the ranking (user changes included); null if no ranking was available. */
    val importance: Int?,
    /** False if Do Not Disturb would have silenced it. */
    val matchesInterruptionFilter: Boolean,
    /** The channel has a sound or vibration; null if it could not be read. */
    val channelMakesNoise: Boolean?,
    val onlyAlertOnce: Boolean,
    val isGroupSummary: Boolean,
    val hasGroup: Boolean,
    /** [Notification.getGroupAlertBehavior]. */
    val groupAlertBehavior: Int,
)

/**
 * Pure decision logic for hiding the notifications of locked apps, kept free of Android services
 * so it can be unit tested.
 */
internal object HideNotificationsPolicy {

    /** Notification categories that must keep working (calls, navigation, media, alarms). */
    private val EXEMPT_CATEGORIES = setOf(
        Notification.CATEGORY_CALL,
        Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_TRANSPORT,
        Notification.CATEGORY_ALARM,
    )

    private const val EXEMPT_FLAGS =
        Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_ONGOING_EVENT

    /** Placeholder alerts of one app closer together than this are merged into one sound. */
    const val ALERT_COALESCE_MS = 1_500L

    /**
     * Foreground-service, ongoing, call, media, navigation and alarm notifications are left alone:
     * the system refuses to dismiss some of them, and replacing the rest would break their controls.
     */
    fun isExempt(flags: Int, category: String?): Boolean =
        flags and EXEMPT_FLAGS != 0 || category in EXEMPT_CATEGORIES

    /**
     * @param withinUnlockWindow the app was unlocked and its unlock duration is still running.
     */
    fun shouldHide(
        enabled: Boolean,
        ownPackage: String,
        postedBy: String,
        lockedApps: Set<String>,
        withinUnlockWindow: Boolean,
        exempt: Boolean,
    ): Boolean = enabled &&
        postedBy != ownPackage &&
        postedBy in lockedApps &&
        !withinUnlockWindow &&
        !exempt

    /** The global "how to hide them" choice, overridden by the app's own choice if it has one. */
    fun resolveAction(globalMute: Boolean, appMode: AppHideMode?): HideAction = when (appMode) {
        AppHideMode.DONT_HIDE -> HideAction.SHOW
        AppHideMode.HIDE_CONTENT -> HideAction.HIDE_CONTENT
        AppHideMode.HIDE_COMPLETELY -> HideAction.HIDE_COMPLETELY
        AppHideMode.DEFAULT, null -> if (globalMute) HideAction.HIDE_COMPLETELY else HideAction.HIDE_CONTENT
    }

    /**
     * True if the original notification would have made a sound or vibrated, so its placeholder
     * should too. Mirrors the system's rules as far as a listener can see them: channel importance,
     * Do Not Disturb, "only alert once" on updates and the group alert behaviour.
     */
    fun wouldHaveAlerted(signals: AlertSignals, seen: Seen): Boolean {
        if (seen == Seen.DUPLICATE) return false
        // Without a ranking nothing is known about the channel; staying quiet is the safe default.
        val importance = signals.importance ?: return false
        if (importance < NotificationManager.IMPORTANCE_DEFAULT) return false
        if (!signals.matchesInterruptionFilter) return false
        if (signals.channelMakesNoise == false) return false
        if (signals.onlyAlertOnce && seen == Seen.UPDATE) return false
        if (signals.hasGroup) {
            val behavior = signals.groupAlertBehavior
            if (signals.isGroupSummary && behavior == Notification.GROUP_ALERT_CHILDREN) return false
            if (!signals.isGroupSummary && behavior == Notification.GROUP_ALERT_SUMMARY) return false
        }
        return true
    }

    /**
     * Apps often post a group summary and its child together; both would update the same placeholder,
     * so only the first alert in a short burst actually sounds.
     */
    fun shouldSoundNow(lastAlertAt: Long?, now: Long): Boolean =
        lastAlertAt == null || now - lastAlertAt !in 0 until ALERT_COALESCE_MS

    const val PLACEHOLDER_TAG_PREFIX = "hidden:"

    /** One placeholder per locked app: later notifications update it instead of stacking up. */
    fun placeholderTag(packageName: String): String = PLACEHOLDER_TAG_PREFIX + packageName

    fun packageOfPlaceholderTag(tag: String?): String? =
        tag?.takeIf { it.startsWith(PLACEHOLDER_TAG_PREFIX) }?.removePrefix(PLACEHOLDER_TAG_PREFIX)

    /**
     * Placeholders that should no longer be shown: all of them when the feature is off, otherwise
     * those of apps that are not locked any more or no longer use "hide content".
     */
    fun stalePlaceholderPackages(
        placeholderPackages: Collection<String>,
        lockedApps: Set<String>,
        enabled: Boolean,
        actionOf: (String) -> HideAction = { HideAction.HIDE_CONTENT },
    ): List<String> =
        if (!enabled) placeholderPackages.toList()
        else placeholderPackages.filter { it !in lockedApps || actionOf(it) != HideAction.HIDE_CONTENT }

    private val PACKAGE_NAME = Regex("[A-Za-z0-9_][A-Za-z0-9_.]{0,254}")

    /**
     * Per-app modes as stored in the preferences: `pkg=mode` pairs separated by `;`. Package
     * names cannot contain either character. "Use default" entries are not stored.
     */
    fun encodeAppModes(modes: Map<String, AppHideMode>): String =
        modes.filter { (pkg, mode) -> mode != AppHideMode.DEFAULT && PACKAGE_NAME.matches(pkg) }
            .toSortedMap()
            .entries
            .joinToString(";") { (pkg, mode) -> "$pkg=${mode.id}" }

    /** Lenient: anything malformed is skipped, so a bad value only loses that one app's choice. */
    fun decodeAppModes(raw: String?): Map<String, AppHideMode> {
        if (raw.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, AppHideMode>()
        raw.split(';').forEach { entry ->
            val pkg = entry.substringBefore('=', "").trim()
            val mode = AppHideMode.fromId(entry.substringAfter('=', "").trim())
            if (mode != null && mode != AppHideMode.DEFAULT && PACKAGE_NAME.matches(pkg)) result[pkg] = mode
        }
        return result
    }
}

/** Remembers the notifications handled recently so a repeated callback is processed only once. */
internal class RecentNotificationKeys(private val capacity: Int = 256) {
    private val seen = object : LinkedHashMap<String, Long>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > capacity
    }

    /** Records [key] with [postTime] and says whether it is new, an update or a repeat. */
    @Synchronized
    fun record(key: String, postTime: Long): Seen {
        val previous = seen[key]
        if (previous == postTime) return Seen.DUPLICATE
        seen[key] = postTime
        return if (previous == null) Seen.NEW else Seen.UPDATE
    }

    /** True the first time a key is seen with this post time; an update has a newer post time. */
    fun markIfNew(key: String, postTime: Long): Boolean = record(key, postTime) != Seen.DUPLICATE

    @Synchronized
    fun clear() = seen.clear()
}

/** When each app's placeholder last made a sound, for [HideNotificationsPolicy.shouldSoundNow]. */
internal class AlertClock {
    private val lastAlert = HashMap<String, Long>()

    /** True (and remembered) if the placeholder of [packageName] may sound at [now]. */
    @Synchronized
    fun tryAlert(packageName: String, now: Long): Boolean {
        if (!HideNotificationsPolicy.shouldSoundNow(lastAlert[packageName], now)) return false
        lastAlert[packageName] = now
        return true
    }

    @Synchronized
    fun clear() = lastAlert.clear()
}
