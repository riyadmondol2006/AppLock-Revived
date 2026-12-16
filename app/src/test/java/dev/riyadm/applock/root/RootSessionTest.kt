package dev.riyadm.applock.root

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs sessions against shell scripts that behave like `su` and the helper. */
class RootSessionTest {

    private val tasks = LinkedBlockingQueue<List<String>>()
    private val output = LinkedBlockingQueue<String>()
    private val ready = CountDownLatch(1)
    private var granted = false
    private val ends = LinkedBlockingQueue<RootSession.End>()
    private var session: RootSession? = null

    private val listener = object : RootSession.Listener {
        override fun onGranted() {
            granted = true
        }

        override fun onReady() = ready.countDown()
        override fun onTasks(activities: List<String>) {
            tasks.add(activities)
        }

        override fun onOutput(line: String) {
            output.add(line)
        }
    }

    private fun start(vararg command: String): RootSession {
        val started = RootSession(command.toList(), listener)
        session = started
        thread(isDaemon = true) { ends.add(started.run()) }
        return started
    }

    private fun startScript(script: String) = start("sh", "-c", script)

    private fun awaitEnd() = ends.poll(10, TimeUnit.SECONDS)
    private fun awaitReady() = assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()

    @After
    fun tearDown() {
        session?.close()
    }

    @Test
    fun noSuOnThePhone() {
        start("this-command-does-not-exist")
        assertThat(awaitEnd()).isEqualTo(RootSession.End.NO_SU)
    }

    @Test
    fun refusedByTheRootManager() {
        startScript("echo 'Permission denied' >&2; exit 1")
        assertThat(awaitEnd()).isEqualTo(RootSession.End.DENIED)
        assertThat(granted).isFalse()
        assertThat(output.poll(10, TimeUnit.SECONDS)).isEqualTo("Permission denied")
    }

    @Test
    fun grantedButTheHelperCantStart() {
        startScript("echo applock:granted; echo 'app_process: not found'; exit 127")
        assertThat(awaitEnd()).isEqualTo(RootSession.End.FAILED)
        assertThat(granted).isTrue()
    }

    @Test
    fun aHelperWithoutPrivilegesIsNoUse() {
        startScript("echo applock:granted; echo applock:ready 10234; cat > /dev/null")
        assertThat(awaitEnd()).isEqualTo(RootSession.End.FAILED)
        assertThat(ready.count).isEqualTo(1)
    }

    @Test
    fun reportsTasksUntilTheHelperDies() {
        val running = startScript(
            "echo applock:granted; echo noise; echo applock:ready 0; read line; " +
                    "echo \"applock:tasks com.a/.Main com.b/.Main\"; read line; exit 1"
        )
        awaitReady()
        running.requestTasks()
        assertThat(tasks.poll(10, TimeUnit.SECONDS)).containsExactly("com.a/.Main", "com.b/.Main").inOrder()
        assertThat(output).contains("noise")

        running.requestTasks()
        assertThat(awaitEnd()).isEqualTo(RootSession.End.LOST)
        // Nobody is left to answer: no hanging, no exception.
        assertThat(running.act(RootProtocol.Action.FORCE_STOP, 0, "com.a")).isNull()
    }

    @Test
    fun answersReachTheirCaller() {
        // Succeeds for com.good, fails for anything else.
        val running = startScript(
            "echo applock:granted; echo applock:ready 0; " +
                    "while read cmd id action user pkg; do " +
                    "case \$pkg in com.good) echo \"applock:result \$id true\";; " +
                    "*) echo \"applock:result \$id failed\";; esac; done"
        )
        awaitReady()
        assertThat(running.act(RootProtocol.Action.FORCE_STOP, 0, "com.good")).isTrue()
        assertThat(running.act(RootProtocol.Action.FORCE_STOP, 0, "com.bad")).isNull()
        assertThat(running.act(RootProtocol.Action.FORCE_STOP, 0, "com.good; reboot")).isNull()
        assertThat(running.act(RootProtocol.Action.IS_UNINSTALL_BLOCKED, 0, "com.good")).isTrue()
    }

    @Test
    fun keepsTheProcessAliveOnlyWhenTheHelperSaysSo() {
        val running = startScript(
            "echo applock:granted; echo applock:ready 0; " +
                    "while read cmd id user pkg; do " +
                    "case \$pkg in com.good) echo \"applock:result \$id true\";; " +
                    "*) echo \"applock:result \$id failed\";; esac; done"
        )
        awaitReady()
        assertThat(running.keepAlive(0, "com.good")).isTrue()
        assertThat(running.keepAlive(0, "com.bad")).isFalse()
        running.close()
        assertThat(running.keepAlive(0, "com.good")).isFalse()
    }

    @Test
    fun closingEndsTheHelper() {
        // Like the real helper, this one only goes away when its input closes.
        val running = startScript("trap '' TERM; echo applock:granted; echo applock:ready 0; cat > /dev/null; echo bye >&2")
        awaitReady()
        running.close()
        assertThat(awaitEnd()).isEqualTo(RootSession.End.LOST)
    }
}
