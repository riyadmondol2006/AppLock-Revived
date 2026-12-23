package dev.riyadm.applock.core.lockout

import dev.riyadm.applock.core.pause.PauseClock

/**
 * A brute-force lockout as it is stored: no credential is accepted until it ends. The elapsed
 * clock decides when that is, so setting the wall clock forward doesn't skip a lockout and setting
 * it back doesn't stretch one. A reboot restarts the elapsed clock, and how long the phone was off
 * can't be known without trusting the wall clock, so a lockout that was still stored then runs
 * once more in full ([durationMs]) instead of being dropped. Free of Android state so the timing
 * rules can be unit-tested.
 *
 * @param untilWallMs the end by `System.currentTimeMillis()`; only kept for older versions of the
 *   app and as the marker that a lockout is stored (0 means none).
 */
data class LockoutWindow(
    val untilWallMs: Long,
    val untilElapsedMs: Long,
    val bootCount: Int,
    val durationMs: Long
) {

    /**
     * The lockout as it counts at [now]: this one while it runs, a new one of the same length
     * after a reboot (to be stored in place of this one), or null once it is over.
     */
    fun at(now: PauseClock): LockoutWindow? {
        if (untilWallMs <= 0L || durationMs <= 0L) return null
        val rebooted = bootCount >= 0 && now.bootCount >= 0 && bootCount != now.bootCount
        if (!rebooted) {
            val byElapsed = untilElapsedMs - now.elapsedMs
            if (byElapsed <= 0L) return null
            if (byElapsed <= durationMs) return this
            // More left than the lockout ever lasted: the elapsed clock restarted. Without a boot
            // count that's the only sign of a reboot.
        }
        return start(durationMs, now)
    }

    /** Milliseconds left at [now], or 0 when input is allowed again. */
    fun remainingMs(now: PauseClock): Long {
        val current = at(now) ?: return 0L
        return (current.untilElapsedMs - now.elapsedMs).coerceIn(0L, current.durationMs)
    }

    companion object {
        /** A lockout of [durationMs] from [now], or null when the duration isn't positive. */
        fun start(durationMs: Long, now: PauseClock): LockoutWindow? {
            if (durationMs <= 0L) return null
            return LockoutWindow(
                untilWallMs = saturatingAdd(now.wallMs, durationMs),
                untilElapsedMs = saturatingAdd(now.elapsedMs, durationMs),
                bootCount = now.bootCount,
                durationMs = durationMs
            )
        }

        /**
         * A lockout stored by a version that only knew the wall clock end. What the wall clock
         * says is left of it, at most [capMs], runs from [now] on the elapsed clock.
         */
        fun fromWallClock(untilWallMs: Long, capMs: Long, now: PauseClock): LockoutWindow? {
            if (untilWallMs <= now.wallMs) return null
            return start((untilWallMs - now.wallMs).coerceAtMost(capMs), now)
        }

        private fun saturatingAdd(a: Long, b: Long): Long {
            val sum = a + b
            return if (a > 0L && b > 0L && sum < 0L) Long.MAX_VALUE else sum
        }
    }
}
