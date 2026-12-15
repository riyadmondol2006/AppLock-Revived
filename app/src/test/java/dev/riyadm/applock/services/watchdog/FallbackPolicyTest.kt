package dev.riyadm.applock.services.watchdog

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.data.repository.BackendImplementation.ACCESSIBILITY
import dev.riyadm.applock.data.repository.BackendImplementation.ROOT
import dev.riyadm.applock.data.repository.BackendImplementation.SHIZUKU
import dev.riyadm.applock.data.repository.BackendImplementation.USAGE_STATS
import dev.riyadm.applock.services.watchdog.FallbackPolicy.ALERT_DELAY_MS
import dev.riyadm.applock.services.watchdog.FallbackPolicy.Alert
import dev.riyadm.applock.services.watchdog.FallbackPolicy.DEGRADED_RECHECK_MS
import dev.riyadm.applock.services.watchdog.FallbackPolicy.FALLBACK_DELAY_MS
import dev.riyadm.applock.services.watchdog.FallbackPolicy.STARTUP_GRACE_MS
import dev.riyadm.applock.services.watchdog.FallbackPolicy.Status
import org.junit.Test

class FallbackPolicyTest {

    private fun health(
        accessibility: Boolean = false,
        usageGranted: Boolean = false,
        usageRunning: Boolean = false,
        shizuku: Boolean = false,
        root: Boolean = false,
    ) = BackendHealth(
        accessibilityConnected = accessibility,
        usageAccessGranted = usageGranted,
        usageServiceRunning = usageRunning,
        shizukuMonitoring = shizuku,
        rootMonitoring = root,
    )

    /** Long past the startup grace and every delay unless stated otherwise. */
    private fun decide(
        selected: BackendImplementation,
        health: BackendHealth,
        protectEnabled: Boolean = true,
        hasLockedApps: Boolean = true,
        fallbackEnabled: Boolean = true,
        degradedForMs: Long = ALERT_DELAY_MS,
        sinceStartMs: Long = STARTUP_GRACE_MS,
    ) = FallbackPolicy.decide(
        FallbackPolicy.Input(
            selected = selected,
            protectEnabled = protectEnabled,
            hasLockedApps = hasLockedApps,
            fallbackEnabled = fallbackEnabled,
            health = health,
            degradedForMs = degradedForMs,
            sinceStartMs = sinceStartMs,
        )
    )

    @Test
    fun healthySelectedBackendLocksAloneWithoutAlert() {
        val all = health(accessibility = true, usageGranted = true, usageRunning = true, shizuku = true, root = true)
        for (selected in BackendImplementation.entries) {
            val decision = decide(selected, all, degradedForMs = 0L)
            assertThat(decision.status).isEqualTo(Status.HEALTHY)
            assertThat(decision.fallback).isNull()
            assertThat(decision.alert).isEqualTo(Alert.NONE)
            assertThat(decision.recheckInMs).isNull()
        }
    }

    @Test
    fun pausedProtectionNeverFallsBackOrAlerts() {
        val decision = decide(SHIZUKU, health(accessibility = true, usageGranted = true), protectEnabled = false)
        assertThat(decision.status).isEqualTo(Status.PAUSED)
        assertThat(decision.fallback).isNull()
        assertThat(decision.alert).isEqualTo(Alert.NONE)
    }

    @Test
    fun deadShizukuFallsBackToConnectedAccessibilityFirst() {
        val decision = decide(SHIZUKU, health(accessibility = true, usageGranted = true))
        assertThat(decision.status).isEqualTo(Status.FALLBACK)
        assertThat(decision.fallback).isEqualTo(ACCESSIBILITY)
        assertThat(decision.alert).isEqualTo(Alert.FALLBACK)
    }

    @Test
    fun lostRootFallsBackAndComesBackWithoutAlert() {
        val lost = decide(ROOT, health(usageGranted = true))
        assertThat(lost.status).isEqualTo(Status.FALLBACK)
        assertThat(lost.fallback).isEqualTo(USAGE_STATS)
        assertThat(lost.alert).isEqualTo(Alert.FALLBACK)

        val back = decide(ROOT, health(usageGranted = true, usageRunning = true, root = true), degradedForMs = 0L)
        assertThat(back.status).isEqualTo(Status.HEALTHY)
        assertThat(back.fallback).isNull()
    }

    @Test
    fun rootNeverStandsInForAnotherBackend() {
        val decision = decide(SHIZUKU, health(root = true))
        assertThat(decision.status).isEqualTo(Status.UNPROTECTED)
        assertThat(decision.fallback).isNull()
        assertThat(decision.alert).isEqualTo(Alert.OFF)
    }

    @Test
    fun deadShizukuFallsBackToUsageStatsWhenAccessibilityIsOff() {
        val decision = decide(SHIZUKU, health(usageGranted = true))
        assertThat(decision.status).isEqualTo(Status.FALLBACK)
        assertThat(decision.fallback).isEqualTo(USAGE_STATS)
        assertThat(decision.alert).isEqualTo(Alert.FALLBACK)
    }

    @Test
    fun usageStatsCanStandInBeforeItsServiceRuns() {
        // The watchdog starts the service; only the permission is required to pick it.
        assertThat(FallbackPolicy.canTakeOver(USAGE_STATS, health(usageGranted = true))).isTrue()
        assertThat(FallbackPolicy.canLock(USAGE_STATS, health(usageGranted = true))).isFalse()
        assertThat(FallbackPolicy.canLock(USAGE_STATS, health(usageGranted = true, usageRunning = true))).isTrue()
    }

    @Test
    fun nothingAvailableMeansUnprotectedWithHighAlert() {
        val decision = decide(SHIZUKU, health())
        assertThat(decision.status).isEqualTo(Status.UNPROTECTED)
        assertThat(decision.fallback).isNull()
        assertThat(decision.alert).isEqualTo(Alert.OFF)
        assertThat(decision.recheckInMs).isEqualTo(DEGRADED_RECHECK_MS)
    }

    @Test
    fun shizukuNeverStandsIn() {
        val decision = decide(ACCESSIBILITY, health(shizuku = true))
        assertThat(decision.fallback).isNull()
        assertThat(decision.alert).isEqualTo(Alert.OFF)
    }

    @Test
    fun selectedBackendIsNeverItsOwnFallback() {
        // Usage access is granted but its service is down: it can't stand in for itself.
        val decision = decide(USAGE_STATS, health(usageGranted = true))
        assertThat(decision.fallback).isNull()
        assertThat(decision.status).isEqualTo(Status.UNPROTECTED)

        val withAccessibility = decide(USAGE_STATS, health(usageGranted = true, accessibility = true))
        assertThat(withAccessibility.fallback).isEqualTo(ACCESSIBILITY)
    }

    @Test
    fun deadAccessibilityFallsBackToUsageStats() {
        val decision = decide(ACCESSIBILITY, health(usageGranted = true, shizuku = true))
        assertThat(decision.fallback).isEqualTo(USAGE_STATS)
    }

    @Test
    fun revokedUsageAccessFallsBackToAccessibility() {
        val decision = decide(USAGE_STATS, health(usageRunning = true, accessibility = true))
        assertThat(decision.fallback).isEqualTo(ACCESSIBILITY)
    }

    @Test
    fun disabledAutomaticFallbackOnlyAlerts() {
        val decision = decide(SHIZUKU, health(accessibility = true, usageGranted = true), fallbackEnabled = false)
        assertThat(decision.status).isEqualTo(Status.UNPROTECTED)
        assertThat(decision.fallback).isNull()
        assertThat(decision.alert).isEqualTo(Alert.OFF)
    }

    @Test
    fun fallbackWaitsForTheSelectedBackendToStayDown() {
        val early = decide(SHIZUKU, health(accessibility = true), degradedForMs = FALLBACK_DELAY_MS - 500)
        assertThat(early.fallback).isNull()
        assertThat(early.status).isEqualTo(Status.UNPROTECTED)
        assertThat(early.alert).isEqualTo(Alert.NONE)
        assertThat(early.recheckInMs).isEqualTo(500L)

        val due = decide(SHIZUKU, health(accessibility = true), degradedForMs = FALLBACK_DELAY_MS)
        assertThat(due.fallback).isEqualTo(ACCESSIBILITY)
    }

    @Test
    fun alertWaitsUntilTheOutageSettles() {
        val decision = decide(SHIZUKU, health(usageGranted = true), degradedForMs = FALLBACK_DELAY_MS)
        assertThat(decision.fallback).isEqualTo(USAGE_STATS)
        assertThat(decision.alert).isEqualTo(Alert.NONE)
        assertThat(decision.recheckInMs).isEqualTo(ALERT_DELAY_MS - FALLBACK_DELAY_MS)
    }

    @Test
    fun noAlertDuringStartupGraceButFallbackStillLocks() {
        // Right after boot Shizuku isn't started yet: lock with accessibility, but stay quiet.
        val sinceStart = 5_000L
        val decision = decide(
            SHIZUKU,
            health(accessibility = true),
            degradedForMs = sinceStart,
            sinceStartMs = sinceStart
        )
        assertThat(decision.fallback).isEqualTo(ACCESSIBILITY)
        assertThat(decision.alert).isEqualTo(Alert.NONE)
        assertThat(decision.recheckInMs).isEqualTo(ALERT_DELAY_MS - sinceStart)

        val unprotected = decide(SHIZUKU, health(), degradedForMs = 30_000L, sinceStartMs = 30_000L)
        assertThat(unprotected.alert).isEqualTo(Alert.NONE)
        assertThat(unprotected.recheckInMs).isEqualTo(STARTUP_GRACE_MS - 30_000L)

        val afterGrace = decide(SHIZUKU, health(), degradedForMs = STARTUP_GRACE_MS, sinceStartMs = STARTUP_GRACE_MS)
        assertThat(afterGrace.alert).isEqualTo(Alert.OFF)
    }

    @Test
    fun nothingLockedMeansNoFallbackServiceAndNoAlert() {
        val decision = decide(SHIZUKU, health(usageGranted = true), hasLockedApps = false)
        assertThat(decision.fallback).isNull()
        assertThat(decision.alert).isEqualTo(Alert.NONE)
    }

    @Test
    fun recoveredBackendHandsBack() {
        val degraded = decide(SHIZUKU, health(accessibility = true))
        assertThat(degraded.fallback).isEqualTo(ACCESSIBILITY)

        val recovered = decide(SHIZUKU, health(accessibility = true, shizuku = true), degradedForMs = 0L)
        assertThat(recovered.status).isEqualTo(Status.HEALTHY)
        assertThat(recovered.fallback).isNull()
        assertThat(recovered.alert).isEqualTo(Alert.NONE)
    }

    @Test
    fun neverMoreThanOneLocker() {
        // Exhaustive: whatever the inputs, the fallback is never the selected backend, and a
        // fallback is only chosen while the selected backend can't lock.
        val bools = listOf(false, true)
        for (selected in BackendImplementation.entries)
            for (a in bools) for (ug in bools) for (ur in bools) for (s in bools)
                for (fallbackEnabled in bools) for (degraded in listOf(0L, FALLBACK_DELAY_MS, ALERT_DELAY_MS)) {
                    val h = health(a, ug, ur, s)
                    val decision = decide(selected, h, fallbackEnabled = fallbackEnabled, degradedForMs = degraded)
                    assertThat(decision.fallback).isNotEqualTo(selected)
                    if (FallbackPolicy.canLock(selected, h)) assertThat(decision.fallback).isNull()
                    if (decision.fallback != null) {
                        assertThat(FallbackPolicy.canTakeOver(decision.fallback!!, h)).isTrue()
                        assertThat(decision.status).isEqualTo(Status.FALLBACK)
                    }
                }
    }
}
