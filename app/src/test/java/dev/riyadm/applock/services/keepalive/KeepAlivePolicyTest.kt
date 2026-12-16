package dev.riyadm.applock.services.keepalive

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.services.keepalive.ProcessHosts.Host
import org.junit.Test

class KeepAlivePolicyTest {

    private fun needsForeground(
        sdk: Int = 35,
        batteryExempt: Boolean = true,
        hosts: Set<Host> = setOf(Host.ROOT),
        hostsFailed: Boolean = false,
    ) = KeepAlivePolicy.needsForeground(KeepAlivePolicy.Input(sdk, batteryExempt, hosts, hostsFailed))

    @Test
    fun anyHostIsEnough() {
        for (host in Host.entries) assertThat(needsForeground(hosts = setOf(host))).isFalse()
    }

    @Test
    fun withoutAHostItStaysAForegroundService() {
        assertThat(needsForeground(hosts = emptySet())).isTrue()
    }

    @Test
    fun aHostThatDoesntProtectTheProcessDoesntCount() {
        assertThat(needsForeground(hosts = Host.entries.toSet(), hostsFailed = true)).isTrue()
    }

    @Test
    fun withBatteryOptimizationAndroidWouldStopABackgroundService() {
        assertThat(needsForeground(batteryExempt = false)).isTrue()
    }

    @Test
    fun beforeAndroid13ThereIsNoStopButtonToAvoid() {
        assertThat(needsForeground(sdk = 32)).isTrue()
        assertThat(needsForeground(sdk = 33)).isFalse()
    }

    @Test
    fun tellsAProtectedProcessFromOneThatIsFairGame() {
        // Foreground app, visible, foreground service or "important".
        for (adj in listOf(0, 50, 100, 200, 225, 250)) assertThat(KeepAlivePolicy.isProtected(adj)).isTrue()
        // Plain service, previous app, cached. And unknown.
        for (adj in listOf(500, 700, 800, 900, 999, null)) assertThat(KeepAlivePolicy.isProtected(adj)).isFalse()
    }
}
