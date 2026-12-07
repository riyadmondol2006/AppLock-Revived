package dev.riyadm.applock.features.notifications

import android.app.Notification
import android.app.NotificationManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HideNotificationsPolicyTest {

    private val locked = setOf("com.chat", "com.bank")

    private fun hide(
        enabled: Boolean = true,
        postedBy: String = "com.chat",
        locked: Set<String> = this.locked,
        withinWindow: Boolean = false,
        exempt: Boolean = false,
    ) = HideNotificationsPolicy.shouldHide(enabled, "dev.riyadm.applock", postedBy, locked, withinWindow, exempt)

    @Test
    fun hidesNotificationsOfLockedApps() {
        assertThat(hide()).isTrue()
        assertThat(hide(postedBy = "com.bank")).isTrue()
    }

    @Test
    fun leavesUnlockedAppsAlone() {
        assertThat(hide(postedBy = "com.maps")).isFalse()
        assertThat(hide(locked = emptySet())).isFalse()
    }

    @Test
    fun doesNothingWhenDisabled() {
        assertThat(hide(enabled = false)).isFalse()
    }

    @Test
    fun neverTouchesItsOwnNotifications() {
        assertThat(hide(postedBy = "dev.riyadm.applock", locked = locked + "dev.riyadm.applock")).isFalse()
    }

    @Test
    fun respectsTheUnlockWindow() {
        assertThat(hide(withinWindow = true)).isFalse()
    }

    @Test
    fun exemptNotificationsAreKept() {
        assertThat(hide(exempt = true)).isFalse()
    }

    @Test
    fun exemptionCoversServicesOngoingAndCalls() {
        assertThat(HideNotificationsPolicy.isExempt(Notification.FLAG_FOREGROUND_SERVICE, null)).isTrue()
        assertThat(HideNotificationsPolicy.isExempt(Notification.FLAG_ONGOING_EVENT, null)).isTrue()
        assertThat(HideNotificationsPolicy.isExempt(0, Notification.CATEGORY_CALL)).isTrue()
        assertThat(HideNotificationsPolicy.isExempt(0, Notification.CATEGORY_TRANSPORT)).isTrue()
        assertThat(HideNotificationsPolicy.isExempt(0, Notification.CATEGORY_MESSAGE)).isFalse()
        assertThat(HideNotificationsPolicy.isExempt(Notification.FLAG_AUTO_CANCEL, null)).isFalse()
        assertThat(HideNotificationsPolicy.isExempt(Notification.FLAG_GROUP_SUMMARY, null)).isFalse()
    }

    @Test
    fun placeholderTagRoundTrips() {
        val tag = HideNotificationsPolicy.placeholderTag("com.chat")
        assertThat(HideNotificationsPolicy.packageOfPlaceholderTag(tag)).isEqualTo("com.chat")
        assertThat(HideNotificationsPolicy.packageOfPlaceholderTag("other")).isNull()
        assertThat(HideNotificationsPolicy.packageOfPlaceholderTag(null)).isNull()
    }

    @Test
    fun stalePlaceholders() {
        val shown = listOf("com.chat", "com.old")
        assertThat(HideNotificationsPolicy.stalePlaceholderPackages(shown, locked, enabled = true))
            .containsExactly("com.old")
        assertThat(HideNotificationsPolicy.stalePlaceholderPackages(shown, locked, enabled = false))
            .containsExactly("com.chat", "com.old")
    }

    @Test
    fun recentKeysDedupeByKeyAndPostTime() {
        val keys = RecentNotificationKeys(capacity = 2)
        assertThat(keys.markIfNew("a", 1)).isTrue()
        assertThat(keys.markIfNew("a", 1)).isFalse()
        assertThat(keys.markIfNew("a", 2)).isTrue() // an update of the same notification
        assertThat(keys.markIfNew("b", 1)).isTrue()
        assertThat(keys.markIfNew("c", 1)).isTrue() // evicts the oldest entry ("a")
        assertThat(keys.markIfNew("a", 2)).isTrue()
        assertThat(keys.markIfNew("c", 1)).isFalse()
    }

    // Per-app mode resolution

    @Test
    fun defaultModeFollowsTheGlobalChoice() {
        assertThat(HideNotificationsPolicy.resolveAction(globalMute = false, appMode = null))
            .isEqualTo(HideAction.HIDE_CONTENT)
        assertThat(HideNotificationsPolicy.resolveAction(globalMute = true, appMode = null))
            .isEqualTo(HideAction.HIDE_COMPLETELY)
        assertThat(HideNotificationsPolicy.resolveAction(globalMute = false, appMode = AppHideMode.DEFAULT))
            .isEqualTo(HideAction.HIDE_CONTENT)
        assertThat(HideNotificationsPolicy.resolveAction(globalMute = true, appMode = AppHideMode.DEFAULT))
            .isEqualTo(HideAction.HIDE_COMPLETELY)
    }

    @Test
    fun appModeOverridesTheGlobalChoice() {
        for (mute in listOf(true, false)) {
            assertThat(HideNotificationsPolicy.resolveAction(mute, AppHideMode.DONT_HIDE)).isEqualTo(HideAction.SHOW)
            assertThat(HideNotificationsPolicy.resolveAction(mute, AppHideMode.HIDE_CONTENT))
                .isEqualTo(HideAction.HIDE_CONTENT)
            assertThat(HideNotificationsPolicy.resolveAction(mute, AppHideMode.HIDE_COMPLETELY))
                .isEqualTo(HideAction.HIDE_COMPLETELY)
        }
    }

    @Test
    fun appModesRoundTrip() {
        val modes = mapOf(
            "com.chat" to AppHideMode.DONT_HIDE,
            "com.bank" to AppHideMode.HIDE_COMPLETELY,
            "org.mail_app" to AppHideMode.HIDE_CONTENT,
        )
        val encoded = HideNotificationsPolicy.encodeAppModes(modes)
        assertThat(HideNotificationsPolicy.decodeAppModes(encoded)).isEqualTo(modes)
    }

    @Test
    fun defaultEntriesAreNotStored() {
        val encoded = HideNotificationsPolicy.encodeAppModes(
            mapOf("com.chat" to AppHideMode.DEFAULT, "com.bank" to AppHideMode.DONT_HIDE)
        )
        assertThat(encoded).isEqualTo("com.bank=show")
        assertThat(HideNotificationsPolicy.encodeAppModes(mapOf("com.chat" to AppHideMode.DEFAULT))).isEmpty()
    }

    @Test
    fun persistedIdsNeverChange() {
        assertThat(AppHideMode.entries.map { it.id })
            .containsExactly("default", "show", "content", "hide").inOrder()
    }

    @Test
    fun malformedAppModesAreSkipped() {
        assertThat(HideNotificationsPolicy.decodeAppModes(null)).isEmpty()
        assertThat(HideNotificationsPolicy.decodeAppModes("")).isEmpty()
        assertThat(
            HideNotificationsPolicy.decodeAppModes(
                "com.ok=hide;broken;=show;com.bad=nope;bad pkg=show;com.default=default;com.ok2=content"
            )
        ).containsExactly("com.ok", AppHideMode.HIDE_COMPLETELY, "com.ok2", AppHideMode.HIDE_CONTENT)
        // Characters that would break the encoding are refused rather than stored.
        assertThat(HideNotificationsPolicy.encodeAppModes(mapOf("a=b;c" to AppHideMode.DONT_HIDE))).isEmpty()
    }

    @Test
    fun stalePlaceholdersFollowPerAppModes() {
        val shown = listOf("com.chat", "com.bank", "com.old")
        val stale = HideNotificationsPolicy.stalePlaceholderPackages(shown, locked, enabled = true) {
            if (it == "com.bank") HideAction.HIDE_COMPLETELY else HideAction.HIDE_CONTENT
        }
        assertThat(stale).containsExactly("com.bank", "com.old")
    }

    // Whether the placeholder should alert

    private fun signals(
        importance: Int? = NotificationManager.IMPORTANCE_DEFAULT,
        matchesFilter: Boolean = true,
        noisy: Boolean? = true,
        onlyAlertOnce: Boolean = false,
        summary: Boolean = false,
        group: Boolean = false,
        groupAlert: Int = Notification.GROUP_ALERT_ALL,
    ) = AlertSignals(importance, matchesFilter, noisy, onlyAlertOnce, summary, group, groupAlert)

    @Test
    fun alertsWhenTheOriginalWouldHave() {
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(), Seen.NEW)).isTrue()
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(importance = NotificationManager.IMPORTANCE_HIGH), Seen.NEW)
        ).isTrue()
        // An update without "only alert once" alerts again, like the original would.
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(), Seen.UPDATE)).isTrue()
    }

    @Test
    fun quietChannelsDoNotAlert() {
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(importance = NotificationManager.IMPORTANCE_LOW), Seen.NEW)
        ).isFalse()
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(importance = NotificationManager.IMPORTANCE_MIN), Seen.NEW)
        ).isFalse()
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(noisy = false), Seen.NEW)).isFalse()
        // Unknown channel sound: importance decides.
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(noisy = null), Seen.NEW)).isTrue()
    }

    @Test
    fun noRankingMeansNoAlert() {
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(importance = null), Seen.NEW)).isFalse()
    }

    @Test
    fun doNotDisturbIsRespected() {
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(matchesFilter = false), Seen.NEW)).isFalse()
    }

    @Test
    fun onlyAlertOnceSilencesUpdatesOnly() {
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(onlyAlertOnce = true), Seen.NEW)).isTrue()
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(onlyAlertOnce = true), Seen.UPDATE)).isFalse()
    }

    @Test
    fun repeatedCallbacksNeverAlert() {
        assertThat(HideNotificationsPolicy.wouldHaveAlerted(signals(), Seen.DUPLICATE)).isFalse()
    }

    @Test
    fun groupAlertBehaviourIsRespected() {
        val alertChildren = Notification.GROUP_ALERT_CHILDREN
        val alertSummary = Notification.GROUP_ALERT_SUMMARY
        // Summary silenced when only children alert, and vice versa.
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(group = true, summary = true, groupAlert = alertChildren), Seen.NEW)
        ).isFalse()
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(group = true, summary = false, groupAlert = alertChildren), Seen.NEW)
        ).isTrue()
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(group = true, summary = false, groupAlert = alertSummary), Seen.NEW)
        ).isFalse()
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(group = true, summary = true, groupAlert = alertSummary), Seen.NEW)
        ).isTrue()
        // Without a group the behaviour has no effect.
        assertThat(
            HideNotificationsPolicy.wouldHaveAlerted(signals(group = false, groupAlert = alertSummary), Seen.NEW)
        ).isTrue()
    }

    @Test
    fun alertBurstsAreCoalescedPerApp() {
        val clock = AlertClock()
        assertThat(clock.tryAlert("com.chat", 10_000)).isTrue()
        assertThat(clock.tryAlert("com.chat", 10_500)).isFalse() // summary + child posted together
        assertThat(clock.tryAlert("com.bank", 10_500)).isTrue() // other apps are independent
        assertThat(clock.tryAlert("com.chat", 10_000 + HideNotificationsPolicy.ALERT_COALESCE_MS)).isTrue()
        // A clock that went backwards does not block alerts forever.
        assertThat(clock.tryAlert("com.chat", 1_000)).isTrue()
    }

    @Test
    fun recentKeysTellNewUpdatesAndRepeatsApart() {
        val keys = RecentNotificationKeys()
        assertThat(keys.record("a", 1)).isEqualTo(Seen.NEW)
        assertThat(keys.record("a", 1)).isEqualTo(Seen.DUPLICATE)
        assertThat(keys.record("a", 2)).isEqualTo(Seen.UPDATE)
        assertThat(keys.record("b", 2)).isEqualTo(Seen.NEW)
    }
}
