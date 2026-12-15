package dev.riyadm.applock.root

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.root.RootConnection.State
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RootConnectionTest {

    private fun awaitOutcome(): RootConnection.Status = runBlocking {
        withTimeout(10_000L) { RootConnection.status.first { it.state != State.CONNECTING } }
    }

    @After
    fun tearDown() = RootConnection.disconnect()

    @Test
    fun twoFailuresInARowAreTwoChanges() {
        RootConnection.connect(listOf("this-command-does-not-exist"))
        val first = awaitOutcome()
        RootConnection.connect(listOf("this-command-does-not-exist"))
        val second = awaitOutcome()

        assertThat(first.state).isEqualTo(State.NO_SU)
        assertThat(second.state).isEqualTo(State.NO_SU)
        // A StateFlow drops a value equal to the last one, and the next retry with it.
        assertThat(second).isNotEqualTo(first)
    }

    @Test
    fun remembersAFailureUntilRootWorks() {
        RootConnection.connect(listOf("sh", "-c", "exit 1"))
        assertThat(awaitOutcome().state).isEqualTo(State.DENIED)
        assertThat(RootConnection.lastFailure).isEqualTo(State.DENIED)

        val helper = "echo applock:granted; echo applock:ready 0; cat > /dev/null"
        RootConnection.connect(listOf("sh", "-c", helper))
        assertThat(awaitOutcome().state).isEqualTo(State.CONNECTED)
        assertThat(RootConnection.lastFailure).isNull()

        RootConnection.disconnect()
        assertThat(RootConnection.state).isEqualTo(State.IDLE)
        assertThat(RootConnection.act(RootProtocol.Action.FORCE_STOP, "com.example")).isNull()
    }

    @Test
    fun startsTheHelperFromTheAppsOwnApk() {
        val command = RootConnection.suCommand("/data/app/~~aB3==/dev.riyadm.applock-x_==/base.apk", "dev.riyadm.applock")
        assertThat(command.take(2)).containsExactly("su", "-c").inOrder()
        assertThat(command).hasSize(3)
        assertThat(command[2]).startsWith("echo applock:granted; exec /system/bin/app_process ")
        assertThat(command[2]).contains("-Djava.class.path='/data/app/~~aB3==/dev.riyadm.applock-x_==/base.apk' ")
        assertThat(command[2]).endsWith(" dev.riyadm.applock.root.RootHelperMain")
    }

    @Test
    fun aQuoteInThePathStaysInThePath() {
        val script = RootConnection.suCommand("/mnt/a'; reboot; '/base.apk", "p")[2]
        val quoted = script.substringAfter("-Djava.class.path=").substringBefore(" /system/bin --nice-name")
        val shown = ProcessBuilder("sh", "-c", "printf %s $quoted").start().inputStream.bufferedReader().readText()
        assertThat(shown).isEqualTo("/mnt/a'; reboot; '/base.apk")
    }
}
