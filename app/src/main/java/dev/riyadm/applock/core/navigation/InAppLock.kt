package dev.riyadm.applock.core.navigation

/**
 * Whether App Lock's own lock is closed, and which screens may be in front meanwhile.
 *
 * The lock is a screen on the same back stack as the pages it protects. A tap or a Back that
 * arrives while it is still coming up acts on the page below: it can take the lock off the stack
 * again or open another page on top of it. So being locked is remembered here, apart from the back
 * stack, and MainActivity puts the lock back whenever [mustCover] says that a page got past it.
 *
 * Kept free of framework classes so the rules can be tested. Main thread only.
 */
class InAppLock(isLocked: Boolean, isResetAllowed: Boolean = false) {

    /** True from the moment the lock comes up until [unlock]. */
    var isLocked = isLocked
        private set

    /** A correct recovery code was entered: the screen for a new credential may be shown. */
    var isResetAllowed = isResetAllowed
        private set

    /** The lock comes up, or is in front again. A recovery that was left half done starts over. */
    fun lock() {
        isLocked = true
        isResetAllowed = false
    }

    /** Only call this after authentication, or once a recovery has set a new credential. */
    fun unlock() {
        isLocked = false
        isResetAllowed = false
    }

    /** Only call this after a correct recovery code. */
    fun allowReset() {
        isResetAllowed = true
    }

    /** Whether the screen [route] must not be in front now and has to be covered by the lock. */
    fun mustCover(route: String?): Boolean = when {
        !isLocked || route == null -> false
        route in PRE_AUTH_ROUTES -> false
        route == Screen.ResetCredential.route -> !isResetAllowed
        else -> true
    }

    companion object {
        /** Screens shown before authentication; nothing may ever be put on top of them. */
        val PRE_AUTH_ROUTES = setOf(
            Screen.PasswordOverlay.route,
            Screen.RecoverCredential.route
        )
    }
}
