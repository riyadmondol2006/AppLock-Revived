package dev.riyadm.applock.root

import dev.riyadm.applock.root.RootConnection.State

/** When the root backend tries to get its helper back after losing it or failing to start it. */
internal object RootRetry {
    /** It just worked, and nothing locks apps until it is back: start again right away. */
    private val LOST_DELAYS_MS = longArrayOf(0L, 500L, 1_000L, 2_000L, 5_000L, 15_000L, 60_000L)

    /** Root isn't there (yet): look again soon, then only now and then. */
    private val FAILED_DELAYS_MS = longArrayOf(1_000L, 5_000L, 15_000L, 60_000L, 60_000L, 300_000L)

    /** A helper that ran this long was healthy: the next failure starts over with a short delay. */
    const val HEALTHY_AFTER_MS = 15_000L

    /**
     * The delay before retry number [attempt] (from 0), or null to wait for the user. After a
     * denial nothing is retried: each attempt could show the root manager's prompt again.
     */
    fun delayMs(state: State, attempt: Int): Long? {
        val delays = when (state) {
            State.LOST -> LOST_DELAYS_MS
            State.NO_SU, State.FAILED -> FAILED_DELAYS_MS
            State.DENIED, State.IDLE, State.CONNECTING, State.CONNECTED -> return null
        }
        return delays[attempt.coerceIn(0, delays.lastIndex)]
    }
}
