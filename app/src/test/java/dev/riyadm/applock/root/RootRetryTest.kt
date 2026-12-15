package dev.riyadm.applock.root

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.root.RootConnection.State
import org.junit.Test

class RootRetryTest {

    @Test
    fun aLostHelperComesBackAtOnceUnlessItKeepsDying() {
        val delays = (0..10).map { RootRetry.delayMs(State.LOST, it)!! }
        assertThat(delays).isInOrder()
        assertThat(delays.first()).isEqualTo(0L)
        assertThat(delays.last()).isEqualTo(60_000L)
    }

    @Test
    fun missingRootIsLookedForSoonThenRarely() {
        for (state in listOf(State.NO_SU, State.FAILED)) {
            val delays = (0..10).map { RootRetry.delayMs(state, it)!! }
            assertThat(delays).isInOrder()
            assertThat(delays.first()).isAtMost(1_000L)
            assertThat(delays.last()).isEqualTo(300_000L)
        }
    }

    @Test
    fun neverAsksAgainAfterADenial() {
        assertThat(RootRetry.delayMs(State.DENIED, 0)).isNull()
        for (state in listOf(State.IDLE, State.CONNECTING, State.CONNECTED)) {
            assertThat(RootRetry.delayMs(state, 0)).isNull()
        }
    }
}
