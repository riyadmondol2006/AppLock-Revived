package dev.riyadm.applock.features.recovery.domain

import android.os.SystemClock

/**
 * Remembers, in memory only, that a recovery code was just entered correctly, so the reset
 * screen may skip asking for the forgotten credential. It runs out after [VALIDITY_MS], is gone
 * if the process dies, and is cleared once the new credential is saved.
 */
object RecoveryGrant {

    const val VALIDITY_MS = 10 * 60 * 1000L

    @Volatile
    private var grantedAt = NONE

    fun grant(now: Long = SystemClock.elapsedRealtime()) {
        grantedAt = now
    }

    fun isActive(now: Long = SystemClock.elapsedRealtime()): Boolean {
        val at = grantedAt
        return at != NONE && now >= at && now - at < VALIDITY_MS
    }

    fun clear() {
        grantedAt = NONE
    }

    private const val NONE = Long.MIN_VALUE
}
