package dev.riyadm.applock.services.keepalive

import android.os.Build

/**
 * Decides whether a lock service has to be a foreground service.
 *
 * From Android 13 on, quick settings list every app with a foreground service under "Active
 * apps", with a Stop button that ends the whole app: one tap, and locked apps open without
 * asking. So a lock service is only one while nothing else keeps the process alive. Pure.
 */
internal object KeepAlivePolicy {

    /**
     * The worst `oom_score_adj` that still counts as protected: "perceptible", which is also what
     * a foreground service gets, plus the steps some versions put right after it. A service
     * without any protection is at 500 and more.
     */
    const val MAX_PROTECTED_ADJ = 250

    data class Input(
        val sdk: Int,
        /**
         * Exempt from battery optimization. Without it Android stops a background service after a
         * minute, and wouldn't let it become a foreground service again when a host goes away.
         */
        val batteryExempt: Boolean,
        val hosts: Set<ProcessHosts.Host>,
        /** The process turned out not to be protected although [hosts] said so. */
        val hostsFailed: Boolean,
    )

    /** Before Android 13 nobody can stop the app from quick settings: leave what works alone. */
    fun canAvoidForeground(sdk: Int): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU

    fun needsForeground(input: Input): Boolean =
        !canAvoidForeground(input.sdk) ||
                !input.batteryExempt ||
                input.hosts.isEmpty() ||
                input.hostsFailed

    /** [adj] is null when it can't be read; nothing is proven then, so it doesn't count. */
    fun isProtected(adj: Int?): Boolean = adj != null && adj <= MAX_PROTECTED_ADJ
}
