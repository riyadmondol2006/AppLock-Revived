package dev.riyadm.applock.services.watchdog

import dev.riyadm.applock.data.repository.BackendImplementation

/** What the watchdog knows about each lock backend at one moment. */
internal data class BackendHealth(
    /** The accessibility service is bound and connected. */
    val accessibilityConnected: Boolean,
    /** Usage access is granted, so the Usage Stats service can see the foreground app. */
    val usageAccessGranted: Boolean,
    /** The Usage Stats service is running. */
    val usageServiceRunning: Boolean,
    /** The Shizuku service is monitoring: Shizuku is running and the permission is granted. */
    val shizukuMonitoring: Boolean,
    /** The root service is monitoring: root was granted and its helper is connected. */
    val rootMonitoring: Boolean,
)

/**
 * Decides which backend locks apps right now, whether protection is degraded and whether the user
 * has to be told. Pure: no Android calls, every input (including elapsed times) is passed in.
 *
 * The selected backend locks whenever it can. When it can't, another backend the user already
 * allowed takes over ([FALLBACK_ORDER]) until it recovers. A fallback only starts once the
 * selected backend has been down for [FALLBACK_DELAY_MS], so a service that is merely restarting
 * (or connecting right after the process started) doesn't make two backends hand over back and
 * forth. Alerts wait longer ([ALERT_DELAY_MS]) and never fire during [STARTUP_GRACE_MS], which
 * covers the minutes after boot before Shizuku is started.
 */
internal object FallbackPolicy {
    const val FALLBACK_DELAY_MS = 2_000L
    const val ALERT_DELAY_MS = 10_000L
    const val STARTUP_GRACE_MS = 45_000L

    /** While degraded, look again this often (a fallback may become available, the primary may recover). */
    const val DEGRADED_RECHECK_MS = 60_000L

    /**
     * Backends that may stand in, most preferred first. Accessibility costs nothing extra when it
     * is already connected; Usage Stats only needs usage access. Shizuku never stands in: it is
     * the backend most likely to be gone, and it can't be started without the user. Neither does
     * root: trying it could make the root manager ask the user out of nowhere.
     */
    val FALLBACK_ORDER = listOf(BackendImplementation.ACCESSIBILITY, BackendImplementation.USAGE_STATS)

    enum class Status {
        /** The selected backend is locking apps. */
        HEALTHY,

        /** The user paused protection; nothing to watch. */
        PAUSED,

        /** The selected backend can't lock; another one does it for now. */
        FALLBACK,

        /** Nothing can lock apps. */
        UNPROTECTED,
    }

    enum class Alert { NONE, FALLBACK, OFF }

    data class Input(
        val selected: BackendImplementation,
        val protectEnabled: Boolean,
        val hasLockedApps: Boolean,
        val fallbackEnabled: Boolean,
        val health: BackendHealth,
        /** How long the selected backend has been unable to lock; 0 while it can. */
        val degradedForMs: Long,
        /** Time since the watchdog started in this process (i.e. since boot or the app's start). */
        val sinceStartMs: Long,
    )

    data class Decision(
        val status: Status,
        /** The backend standing in for the selected one, or null. Never the selected backend. */
        val fallback: BackendImplementation?,
        val alert: Alert,
        /** When to evaluate again even if nothing reports a change; null if not needed. */
        val recheckInMs: Long?,
    )

    /** True when [backend] is able to lock apps right now. */
    fun canLock(backend: BackendImplementation, health: BackendHealth): Boolean = when (backend) {
        BackendImplementation.ACCESSIBILITY -> health.accessibilityConnected
        BackendImplementation.USAGE_STATS -> health.usageAccessGranted && health.usageServiceRunning
        BackendImplementation.SHIZUKU -> health.shizukuMonitoring
        BackendImplementation.ROOT -> health.rootMonitoring
    }

    /** True when [backend] could stand in: it is connected, or it can be started without the user. */
    fun canTakeOver(backend: BackendImplementation, health: BackendHealth): Boolean = when (backend) {
        BackendImplementation.ACCESSIBILITY -> health.accessibilityConnected
        BackendImplementation.USAGE_STATS -> health.usageAccessGranted
        BackendImplementation.SHIZUKU, BackendImplementation.ROOT -> false
    }

    /** The first backend in [FALLBACK_ORDER] other than [selected] that could stand in, or null. */
    fun fallbackCandidate(selected: BackendImplementation, health: BackendHealth): BackendImplementation? =
        FALLBACK_ORDER.firstOrNull { it != selected && canTakeOver(it, health) }

    fun decide(input: Input): Decision {
        if (!input.protectEnabled) return Decision(Status.PAUSED, null, Alert.NONE, null)
        if (canLock(input.selected, input.health)) return Decision(Status.HEALTHY, null, Alert.NONE, null)

        val degradedFor = input.degradedForMs.coerceAtLeast(0L)
        val candidate = if (input.fallbackEnabled) fallbackCandidate(input.selected, input.health) else null
        val fallbackDue = degradedFor >= FALLBACK_DELAY_MS
        // With nothing locked there is nothing to protect: don't start another service for it.
        val fallback = candidate?.takeIf { fallbackDue && input.hasLockedApps }
        val status = if (fallback != null) Status.FALLBACK else Status.UNPROTECTED

        val graceLeft = STARTUP_GRACE_MS - input.sinceStartMs
        val settleLeft = ALERT_DELAY_MS - degradedFor
        val alertDue = graceLeft <= 0L && settleLeft <= 0L
        val alert = when {
            !alertDue || !input.hasLockedApps -> Alert.NONE
            fallback != null -> Alert.FALLBACK
            else -> Alert.OFF
        }

        // Wake up when the next threshold passes; otherwise keep an eye on it at a slow pace.
        val pending = listOfNotNull(
            (FALLBACK_DELAY_MS - degradedFor).takeIf { candidate != null && !fallbackDue },
            settleLeft.takeIf { it > 0L },
            graceLeft.takeIf { it > 0L },
        )
        val recheck = (pending + DEGRADED_RECHECK_MS).min()
        return Decision(status, fallback, alert, recheck)
    }
}
