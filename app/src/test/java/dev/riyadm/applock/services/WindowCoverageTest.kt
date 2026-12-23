package dev.riyadm.applock.services

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.services.WindowCoverage.Bounds
import org.junit.Test

class WindowCoverageTest {

    private val width = 1080
    private val height = 2400
    private val fullScreen = Bounds(0, 0, width, height)
    private val dialog = Bounds(64, 900, 1016, 1500)

    private fun hidesOthers(vararg windows: Bounds) =
        WindowCoverage.frontWindowHidesOthers(windows.toList(), width, height)

    @Test
    fun aDialogAloneHidesTheAppBelowIt() {
        assertThat(hidesOthers(dialog)).isTrue()
    }

    @Test
    fun aFullScreenAppHidesNothingThatCanStillBeSeen() {
        assertThat(hidesOthers(fullScreen)).isFalse()
        // Bounds that reach past the display are those of a full-screen window too.
        assertThat(hidesOthers(Bounds(-10, -10, width + 10, height + 10))).isFalse()
    }

    @Test
    fun noWindowsOrAnUnknownDisplayHideNothing() {
        assertThat(hidesOthers()).isFalse()
        assertThat(WindowCoverage.frontWindowHidesOthers(listOf(dialog), 0, 0)).isFalse()
    }

    @Test
    fun splitScreenHalvesAreNotDialogs() {
        val top = Bounds(0, 0, width, 1190)
        val bottom = Bounds(0, 1210, width, height)
        assertThat(hidesOthers(top, bottom)).isFalse()
        assertThat(hidesOthers(bottom, top)).isFalse()
        // Nor is one of them alone, while the other isn't listed yet.
        assertThat(hidesOthers(top)).isFalse()
    }

    @Test
    fun anAppWithBarsBesideItIsNotADialog() {
        assertThat(hidesOthers(Bounds(0, 600, width, 1800))).isFalse()
        assertThat(WindowCoverage.frontWindowHidesOthers(listOf(Bounds(800, 0, 1600, 1080)), 2400, 1080)).isFalse()
    }

    @Test
    fun anAppBesideTheSystemBarsInLandscapeIsNotADialog() {
        // Status bar above and a navigation bar at the side, on a 2400 x 1080 display.
        assertThat(WindowCoverage.frontWindowHidesOthers(listOf(Bounds(0, 63, 2274, 1080)), 2400, 1080)).isFalse()
        assertThat(WindowCoverage.frontWindowHidesOthers(listOf(Bounds(126, 63, 2400, 1080)), 2400, 1080)).isFalse()
    }

    @Test
    fun aSmallWindowOverListedWindowsThatFillTheScreenHidesNothing() {
        val pictureInPicture = Bounds(600, 1700, 1040, 1950)
        assertThat(hidesOthers(pictureInPicture, fullScreen)).isFalse()
        assertThat(hidesOthers(pictureInPicture, Bounds(0, 0, width, 1190), Bounds(0, 1210, width, height))).isFalse()
    }

    @Test
    fun aDialogOverOneHalfOfASplitScreenHidesTheAppInThatHalf() {
        val dialogInTopHalf = Bounds(64, 300, 1016, 800)
        assertThat(hidesOthers(dialogInTopHalf, Bounds(0, 1210, width, height))).isTrue()
    }

    @Test
    fun aDialogThatFillsNearlyAllOfTheScreenCountsAsCoveringIt() {
        assertThat(hidesOthers(Bounds(10, 40, 1070, 2360))).isFalse()
    }
}
