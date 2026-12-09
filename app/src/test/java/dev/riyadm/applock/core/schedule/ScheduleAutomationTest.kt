package dev.riyadm.applock.core.schedule

import android.content.Context
import android.net.wifi.WifiInfo
import android.os.Build
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.trusted.NetworkProfileRule
import dev.riyadm.applock.core.trusted.NetworkProfileSettings
import dev.riyadm.applock.core.trusted.NetworkProfiles
import dev.riyadm.applock.core.trusted.NetworkSituation
import dev.riyadm.applock.core.trusted.TrustedBluetoothDevice
import dev.riyadm.applock.core.trusted.TrustedBluetoothSettings
import dev.riyadm.applock.core.trusted.TrustedNetwork
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor.CurrentWifi
import dev.riyadm.applock.data.repository.AppLockRepository
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Schedules together with network profiles, and how their settings are stored. */
@RunWith(RobolectricTestRunner::class)
class ScheduleAutomationTest {

    private lateinit var context: Context
    private val profiles = setOf("home", "work", "guest")
    private val sdk = Build.VERSION_CODES.S
    private val homeWifi = CurrentWifi("\"Home\"", "aa:bb:cc:dd:ee:01", WifiInfo.SECURITY_TYPE_PSK)
    private val cafeWifi = CurrentWifi("\"Cafe\"", "aa:bb:cc:dd:ee:02", WifiInfo.SECURITY_TYPE_PSK)
    private val networkRules = listOf(
        NetworkProfileRule(TrustedNetwork("\"Home\"", null, WifiInfo.SECURITY_TYPE_PSK, 0L), "home")
    )
    private val evening = ScheduleRule(
        id = "evening",
        days = DayOfWeek.entries.toSet(),
        startMinute = 20 * 60,
        endMinute = 23 * 60,
        profileId = "guest"
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private fun at(time: String) = ZonedDateTime.of(LocalDate.parse("2026-12-07"), LocalTime.parse(time), ZoneOffset.UTC)

    /** The profile both automations agree on for [wifi] (null: offline) at [time]. */
    private fun target(wifi: CurrentWifi?, time: String, networkDefault: String? = null, scheduleDefault: String? = null): String? {
        val situation = if (wifi == null) NetworkSituation.Offline else NetworkSituation.Wifi(listOf(wifi))
        val network = NetworkProfiles.decide(situation, networkRules, networkDefault, profiles, sdk)
        val schedule = ProfileSchedules.decide(listOf(evening), scheduleDefault, profiles, at(time))
        return ProfileAutomation.resolve(
            network.linkedProfileId,
            schedule.windowProfileId,
            network.defaultProfileId,
            schedule.fallbackProfileId
        )?.profileId
    }

    @Test
    fun aLinkedNetworkWinsWhileConnectedThenTheScheduleTakesOver() {
        assertThat(target(homeWifi, "21:00")).isEqualTo("home")
        assertThat(target(cafeWifi, "21:00")).isEqualTo("guest")
        assertThat(target(null, "21:00")).isEqualTo("guest")
    }

    @Test
    fun aRunningScheduleBeatsTheNetworkDefault() {
        assertThat(target(cafeWifi, "21:00", networkDefault = "work")).isEqualTo("guest")
        assertThat(target(cafeWifi, "12:00", networkDefault = "work", scheduleDefault = "home")).isEqualTo("work")
        assertThat(target(cafeWifi, "12:00", scheduleDefault = "home")).isEqualTo("home")
        assertThat(target(cafeWifi, "12:00")).isNull()
    }

    @Test
    fun networkDecisionsSayWhetherTheyComeFromALinkedNetwork() {
        val linked = NetworkProfiles.decide(NetworkSituation.Wifi(listOf(homeWifi)), networkRules, "work", profiles, sdk)
        assertThat(linked.linked).isTrue()
        assertThat(linked.linkedProfileId).isEqualTo("home")
        assertThat(linked.defaultProfileId).isNull()
        val other = NetworkProfiles.decide(NetworkSituation.Wifi(listOf(cafeWifi)), networkRules, "work", profiles, sdk)
        assertThat(other.linked).isFalse()
        assertThat(other.linkedProfileId).isNull()
        assertThat(other.defaultProfileId).isEqualTo("work")
    }

    @Test
    fun theLastLinkedNetworkIsRememberedWithItsConnection() {
        val settings = NetworkProfileSettings(context)
        settings.setLastKey("wifi:home", "home")
        assertThat(settings.getLastLinkedProfileId()).isEqualTo("home")
        settings.setLastKey("offline")
        assertThat(settings.getLastLinkedProfileId()).isNull()
        settings.setLastKey("wifi:home", "home")
        // Editing the rules forgets the connection, and with it the linked profile.
        settings.setDefaultProfileId("guest")
        assertThat(settings.getLastKey()).isNull()
        assertThat(settings.getLastLinkedProfileId()).isNull()
    }

    @Test
    fun rulesSurviveStorageAndEditsResetTheHandledWindow() {
        val settings = ScheduleSettings(context)
        assertThat(settings.isEnabled()).isFalse()
        settings.setRule(evening)
        val overnight = evening.copy(id = "night", startMinute = 23 * 60, endMinute = 6 * 60, days = setOf(DayOfWeek.FRIDAY))
        settings.setRule(overnight)
        assertThat(settings.getRules()).containsExactly(evening, overnight).inOrder()

        settings.setLastKey("rule:evening@2026-12-07")
        settings.setRule(evening.copy(profileId = "work"))
        assertThat(settings.getLastKey()).isNull()
        assertThat(settings.getRules().first().profileId).isEqualTo("work")

        settings.removeRule("night")
        assertThat(settings.getRules().map { it.id }).containsExactly("evening")
    }

    @Test
    fun corruptOrOutOfRangeRulesAreDropped() {
        val raw = """[
            {"id":"ok","days":[1,5],"start":540,"end":1020,"profile":"work"},
            {"id":"late","days":[1],"start":1440,"end":60,"profile":"work"},
            {"id":"noprofile","days":[1],"start":60,"end":120},
            {"id":"badday","days":[0,8,3],"start":60,"end":120,"profile":"home"},
            "garbage"
        ]"""
        val rules = ScheduleSettings.decodeRules(raw)
        assertThat(rules.map { it.id }).containsExactly("ok", "badday").inOrder()
        assertThat(rules.first().days).containsExactly(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)
        assertThat(rules.last().days).containsExactly(DayOfWeek.WEDNESDAY)
        assertThat(ScheduleSettings.decodeRules("not json")).isEmpty()
        assertThat(ScheduleSettings.decodeRules(ScheduleSettings.encodeRules(rules))).isEqualTo(rules)
    }

    @Test
    fun scheduleAndBluetoothSettingsStayOutOfBackups() {
        ScheduleSettings(context).apply {
            setEnabled(true)
            setRule(evening)
            setDefaultProfileId("home")
        }
        TrustedBluetoothSettings(context).apply {
            setEnabled(true)
            addDevice(TrustedBluetoothDevice("AA:BB:CC:DD:EE:FF", "Car", TrustedBluetoothDevice.CLASS_UNKNOWN, 0L))
        }
        val repository = AppLockRepository(context)
        val exported = repository.exportSettings().keys
        val automationKeys = setOf(
            ScheduleSettings.KEY_ENABLED,
            ScheduleSettings.KEY_RULES,
            ScheduleSettings.KEY_DEFAULT,
            TrustedBluetoothSettings.KEY_ENABLED,
            TrustedBluetoothSettings.KEY_DEVICES
        )
        assertThat(exported.intersect(automationKeys)).isEmpty()

        // A crafted backup can't turn them on either.
        ScheduleSettings(context).setEnabled(false)
        TrustedBluetoothSettings(context).setEnabled(false)
        val applied = repository.importSettings(
            mapOf(ScheduleSettings.KEY_ENABLED to true, TrustedBluetoothSettings.KEY_ENABLED to true)
        )
        assertThat(applied).isEqualTo(0)
        assertThat(ScheduleSettings(context).isEnabled()).isFalse()
        assertThat(TrustedBluetoothSettings(context).isEnabled()).isFalse()
    }
}
