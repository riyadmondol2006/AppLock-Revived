package dev.riyadm.applock.core.pause

/**
 * One reading of the clocks a timed pause depends on.
 *
 * @param wallMs `System.currentTimeMillis()`: shown to the user ("until 10:35"), and compared with
 *   the elapsed clock to notice that it restarted.
 * @param elapsedMs `SystemClock.elapsedRealtime()`: decides when the pause ends. It keeps counting
 *   in deep sleep and can't be changed by the user, so moving the clock back never extends a pause.
 *   It restarts at zero on every boot.
 * @param bootCount `Settings.Global.BOOT_COUNT`, or -1 when it can't be read.
 */
data class PauseClock(val wallMs: Long, val elapsedMs: Long, val bootCount: Int)

/**
 * A timed "pause protection" as it is stored: protection counts as off until it ends. A pause
 * never outlives a reboot, and it never lasts longer than it was started for, whatever happens
 * to the wall clock. Free of Android state so the timing rules can be unit-tested.
 */
data class PauseWindow(val untilWallMs: Long, val untilElapsedMs: Long, val bootCount: Int) {

    /** Milliseconds left, or 0 when the pause is over or was started before the last reboot. */
    fun remainingMs(now: PauseClock): Long {
        if (untilWallMs <= 0L || untilElapsedMs <= 0L) return 0L
        if (bootCount >= 0 && now.bootCount >= 0 && bootCount != now.bootCount) return 0L
        val byElapsed = untilElapsedMs - now.elapsedMs
        if (byElapsed <= 0L) return 0L
        // The elapsed clock restarts at boot, which makes an old pause look longer than any pause
        // can be, or much longer than the wall clock says. Without a boot count that's the only
        // sign of a reboot. A wall clock moved forward lands here too: ending early is the safe side.
        if (byElapsed > MAX_PAUSE_MS) return 0L
        if (byElapsed > untilWallMs - now.wallMs + CLOCK_SLACK_MS) return 0L
        return byElapsed
    }

    companion object {
        /** Durations offered in the app. */
        val CHOICES_MINUTES = listOf(5, 15, 30, 60)

        /** Longest pause an automation command can ask for. */
        const val MAX_MINUTES = 24 * 60
        const val MAX_PAUSE_MS = MAX_MINUTES * 60_000L

        /** How far the wall clock may drift from the elapsed clock before a pause is dropped. */
        const val CLOCK_SLACK_MS = 2 * 60_000L

        fun isValidMinutes(minutes: Int): Boolean = minutes in 1..MAX_MINUTES

        fun start(minutes: Int, now: PauseClock): PauseWindow {
            require(isValidMinutes(minutes)) { "Pause must be 1..$MAX_MINUTES minutes, was $minutes" }
            val duration = minutes * 60_000L
            return PauseWindow(
                untilWallMs = now.wallMs + duration,
                untilElapsedMs = now.elapsedMs + duration,
                bootCount = now.bootCount
            )
        }

        /**
         * Minutes from an automation extra. Automation apps send numbers as Int, Long or String
         * depending on the app, so all three are accepted; anything else, or out of range, is null.
         */
        fun parseMinutes(value: Any?): Int? {
            val minutes = when (value) {
                is Int -> value.toLong()
                is Long -> value
                is Short -> value.toLong()
                is String -> value.trim().toLongOrNull()
                else -> null
            } ?: return null
            return minutes.takeIf { it in 1L..MAX_MINUTES.toLong() }?.toInt()
        }
    }
}
