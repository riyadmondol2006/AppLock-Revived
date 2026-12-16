package dev.riyadm.applock.root

import dev.riyadm.applock.root.RootProtocol.Action
import dev.riyadm.applock.root.RootProtocol.Command
import dev.riyadm.applock.root.RootProtocol.Message
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * One run of the root helper: starts [command] (`su`, which starts [RootHelperMain]) and talks to
 * it over its pipes. [run] blocks until the helper is gone; everything else can be called from
 * any thread.
 */
internal class RootSession(
    private val command: List<String>,
    private val listener: Listener,
) {
    interface Listener {
        /** Root access was granted; the helper is starting. */
        fun onGranted()

        /** The helper is ready for requests. */
        fun onReady()

        /** The flattened top activities of the visible tasks, the focused one first. */
        fun onTasks(activities: List<String>)

        /** Something `su` or the helper printed, for the debug log. */
        fun onOutput(line: String)
    }

    /** Why a session ended. */
    enum class End {
        /** There is no `su` this app can run: no root, or a manager that hides it until allowed. */
        NO_SU,

        /** `su` ran, but didn't give root. */
        DENIED,

        /** Root was given, but the helper couldn't start. */
        FAILED,

        /** The helper was working and went away. */
        LOST,
    }

    private val lock = Any()
    private var process: Process? = null
    private var output: OutputStream? = null
    private var closed = false

    private val nextId = AtomicInteger()
    private val pending = ConcurrentHashMap<Int, CompletableFuture<Boolean?>>()

    fun run(): End {
        val started = try {
            ProcessBuilder(command).start()
        } catch (e: IOException) {
            listener.onOutput(e.message ?: "su can't be started")
            return End.NO_SU
        }
        synchronized(lock) {
            process = started
            output = started.outputStream
            // Closed while it was starting.
            if (closed) closeProcess()
        }
        val errors = thread(name = "root-errors", isDaemon = true) {
            readLines(started.errorStream.bufferedReader()::readLine, listener::onOutput)
        }

        var granted = false
        var ready = false
        readLines(started.inputStream.bufferedReader()::readLine) { line ->
            when (val message = RootProtocol.parseMessage(line)) {
                Message.Granted -> {
                    granted = true
                    listener.onGranted()
                }

                is Message.Ready -> if (message.uid in PRIVILEGED_UIDS) {
                    ready = true
                    listener.onReady()
                } else {
                    listener.onOutput("The helper runs as uid ${message.uid}")
                    close()
                }

                is Message.Tasks -> listener.onTasks(message.activities)
                is Message.Result -> pending.remove(message.id)?.complete(message.value)
                null -> listener.onOutput(line)
            }
        }
        // Let the last words, often the reason, reach the log before closing.
        errors.join(ERROR_OUTPUT_TIMEOUT_MS)
        close()
        return when {
            ready -> End.LOST
            granted -> End.FAILED
            else -> End.DENIED
        }
    }

    fun requestTasks() = send(Command.ReadTasks)

    fun setWatching(enabled: Boolean) = send(Command.Watch(enabled))

    /** Waits for the helper to do [action]; null when it couldn't. Not on the main thread. */
    fun act(action: Action, userId: Int, packageName: String): Boolean? {
        if (!RootProtocol.isValidPackage(packageName)) return null
        return ask { id -> Command.Act(id, action, userId, packageName) }
    }

    /** Waits until the system keeps [packageName]'s process running. Not on the main thread. */
    fun keepAlive(userId: Int, packageName: String): Boolean =
        ask { id -> Command.KeepAlive(id, userId, packageName) } == true

    private fun ask(command: (id: Int) -> Command): Boolean? {
        val id = nextId.incrementAndGet()
        val result = CompletableFuture<Boolean?>()
        pending[id] = result
        return try {
            if (send(command(id))) {
                result.get(ACTION_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            pending.remove(id)
        }
    }

    /** Ends the helper: it exits when its input closes. */
    fun close() {
        synchronized(lock) {
            closed = true
            closeProcess()
        }
        pending.values.forEach { it.complete(null) }
    }

    private fun closeProcess() {
        try {
            output?.close()
        } catch (_: IOException) {
        }
        output = null
        // Only ends `su` itself; the helper runs as another user and exits on its own.
        process?.destroyForcibly()
    }

    private fun send(command: Command): Boolean = synchronized(lock) {
        val stream = output ?: return false
        try {
            stream.write((RootProtocol.encode(command) + "\n").toByteArray())
            stream.flush()
            true
        } catch (_: IOException) {
            false
        }
    }

    private inline fun readLines(next: () -> String?, onLine: (String) -> Unit) {
        try {
            while (true) onLine(next() ?: return)
        } catch (_: IOException) {
            // Closed.
        }
    }

    private companion object {
        /** root, system and shell: each may read tasks. */
        val PRIVILEGED_UIDS = setOf(0, 1000, 2000)
        const val ACTION_TIMEOUT_MS = 5_000L
        const val ERROR_OUTPUT_TIMEOUT_MS = 500L
    }
}
