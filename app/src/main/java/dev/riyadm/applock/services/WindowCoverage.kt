package dev.riyadm.applock.services

/**
 * Tells whether the application windows the accessibility service is given leave part of the
 * screen to windows it is not given.
 *
 * A dialog of another app (a dialog-themed activity, a permission prompt) takes every touch
 * outside it, so Android stops listing the app below, although that app is still in plain view
 * around the dialog. "Not listed" then doesn't mean "gone". Kept free of framework classes so
 * the rule can be tested.
 */
internal object WindowCoverage {

    class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /**
     * A window this much narrower and lower than the display is a dialog, not an app's screen.
     * Dialogs on phones keep margins of 10% or more. An app that leaves room for the status bar
     * and a navigation bar at the side (landscape, an app that doesn't draw behind the bars)
     * still fills about 94% in both directions.
     */
    private const val FLOATING_MAX_PERCENT = 92

    /** Listed windows that fill this much of the display together leave nothing to see below. */
    private const val COVERED_PERCENT = 90

    /**
     * True when the window in front floats over something that isn't listed.
     *
     * The halves of a split screen and an app shown with bars beside it reach from one edge of
     * the display to the other in one direction, so they don't count as floating. A freeform or
     * picture-in-picture window does, but the windows around it are listed and fill the screen.
     *
     * @param appWindows the application windows as listed, the one in front first
     */
    fun frontWindowHidesOthers(appWindows: List<Bounds>, displayWidth: Int, displayHeight: Int): Boolean {
        val front = appWindows.firstOrNull() ?: return false
        if (displayWidth <= 0 || displayHeight <= 0) return false

        val width = visible(front.left, front.right, displayWidth)
        val height = visible(front.top, front.bottom, displayHeight)
        if (width <= 0 || height <= 0) return false
        if (width * 100L > displayWidth.toLong() * FLOATING_MAX_PERCENT) return false
        if (height * 100L > displayHeight.toLong() * FLOATING_MAX_PERCENT) return false

        var listedArea = 0L
        for (window in appWindows) {
            listedArea += visible(window.left, window.right, displayWidth).toLong() *
                    visible(window.top, window.bottom, displayHeight)
        }
        return listedArea * 100L < displayWidth.toLong() * displayHeight * COVERED_PERCENT
    }

    /** The part of [from]..[to] that is on a display [size] pixels long. */
    private fun visible(from: Int, to: Int, size: Int): Int =
        (to.coerceAtMost(size) - from.coerceAtLeast(0)).coerceAtLeast(0)
}
