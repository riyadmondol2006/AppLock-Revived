package dev.riyadm.applock.root

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.services.keepalive.ProcessHosts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * The app's connection to its root helper ([RootHelperMain]). Opened when the user picks the Root
 * method (which makes the root manager ask, if it does that) and kept by `RootAppLockService`.
 *
 * Each connection is one `su` process; the helper lives exactly as long as it does.
 */
internal object RootConnection {
    private const val TAG = "RootConnection"
    private const val PER_USER_RANGE = 100_000

    /** How long the root manager's prompt may stay unanswered. */
    private const val GRANT_TIMEOUT_MS = 60_000L

    /** How long the helper may take to start once root was granted. */
    private const val START_TIMEOUT_MS = 20_000L

    enum class State {
        IDLE,

        /** Asking for root, or starting the helper. */
        CONNECTING,
        CONNECTED,

        /** There is no `su` this app can run (no root, or not allowed in KernelSU / APatch). */
        NO_SU,

        /** The root manager refused, or nobody answered its prompt. */
        DENIED,

        /** Root was given, but the helper couldn't start or read tasks. */
        FAILED,

        /** The helper was working and went away. */
        LOST,
    }

    /**
     * [attempt] counts the tries. Without it a try that fails as fast as the one before would look
     * like no change at all to a collector, and whoever waits to try again would wait forever.
     */
    data class Status(val state: State, val attempt: Int)

    private val _status = MutableStateFlow(Status(State.IDLE, 0))
    val status: StateFlow<Status> = _status.asStateFlow()

    val state: State get() = _status.value.state

    val isConnected: Boolean get() = state == State.CONNECTED

    /**
     * Why the last try failed, until one works. Unlike [state] it stays set while the next try
     * is under way, so the app doesn't look protected in between.
     */
    @Volatile
    var lastFailure: State? = null
        private set

    /** Receives the tasks on screen, on the main thread: answers to [requestTasks] and changes. */
    var onTasks: ((List<ComponentName>) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    // Guarded by lock, like every change of the state.
    private var session: RootSession? = null
    private var watching = false
    private var timeout: Runnable? = null

    /** The newest report; an older one that wasn't handled yet is worthless. */
    private val latestTasks = AtomicReference<List<String>?>()
    private val deliverTasks = Runnable {
        val activities = latestTasks.getAndSet(null) ?: return@Runnable
        onTasks?.invoke(activities.mapNotNull(ComponentName::unflattenFromString))
    }

    /** Starts connecting unless that is under way or done. The result arrives through [status]. */
    fun connect(context: Context) = connect(suCommand(context.applicationInfo.sourceDir, context.packageName))

    internal fun connect(command: List<String>) {
        synchronized(lock) {
            if (session != null) return
            val callbacks = SessionListener()
            val newSession = RootSession(command, callbacks)
            callbacks.session = newSession
            session = newSession
            _status.value = Status(State.CONNECTING, _status.value.attempt + 1)
            startTimeout(newSession, GRANT_TIMEOUT_MS, State.DENIED)
            thread(name = "root-connection", isDaemon = true) {
                val end = newSession.run()
                LogUtils.d(TAG, "Root helper ended: $end")
                finish(
                    newSession,
                    when (end) {
                        RootSession.End.NO_SU -> State.NO_SU
                        RootSession.End.DENIED -> State.DENIED
                        RootSession.End.FAILED -> State.FAILED
                        RootSession.End.LOST -> State.LOST
                    }
                )
            }
        }
    }

    /** Asks for root if needed and waits for the outcome. */
    suspend fun request(context: Context): State {
        connect(context)
        return status.first { it.state != State.CONNECTING }.state
    }

    fun disconnect() {
        synchronized(lock) { session }?.let { finish(it, State.IDLE) }
        synchronized(lock) {
            watching = false
            if (session == null) {
                lastFailure = null
                setState(State.IDLE)
            }
        }
    }

    /** Whether the helper should report every change of the tasks on screen. Survives reconnects. */
    fun setWatching(enabled: Boolean) {
        val current = synchronized(lock) {
            watching = enabled
            session.takeIf { isConnected }
        }
        current?.setWatching(enabled)
    }

    fun requestTasks() {
        connected()?.requestTasks()
    }

    /** Runs [action] for this Android user; null when it failed or there is no connection. Blocks. */
    fun act(action: RootProtocol.Action, packageName: String): Boolean? =
        connected()?.act(action, Process.myUid() / PER_USER_RANGE, packageName)

    /**
     * Has the helper keep this process alive, so no foreground service is needed for that. Lasts
     * as long as the connection. Blocks.
     */
    fun keepProcessAlive(packageName: String) {
        val current = connected() ?: return
        if (!current.keepAlive(Process.myUid() / PER_USER_RANGE, packageName)) return
        synchronized(lock) { if (session === current) ProcessHosts.set(ProcessHosts.Host.ROOT, true) }
    }

    private fun connected(): RootSession? = synchronized(lock) { session.takeIf { isConnected } }

    private fun finish(ended: RootSession, newState: State) {
        synchronized(lock) {
            if (session !== ended) return
            session = null
            ProcessHosts.set(ProcessHosts.Host.ROOT, false)
            timeout?.let(mainHandler::removeCallbacks)
            timeout = null
            when (newState) {
                State.NO_SU, State.DENIED, State.FAILED -> lastFailure = newState
                State.IDLE -> lastFailure = null
                State.CONNECTING, State.CONNECTED, State.LOST -> Unit
            }
            setState(newState)
        }
        latestTasks.set(null)
        ended.close()
    }

    /** Must be called with [lock] held. */
    private fun setState(newState: State) {
        _status.value = _status.value.copy(state = newState)
    }

    /** Must be called with [lock] held. */
    private fun startTimeout(current: RootSession, delayMs: Long, outcome: State) {
        timeout?.let(mainHandler::removeCallbacks)
        timeout = Runnable { finish(current, outcome) }.also { mainHandler.postDelayed(it, delayMs) }
    }

    private class SessionListener : RootSession.Listener {
        lateinit var session: RootSession

        override fun onGranted() {
            synchronized(lock) {
                if (RootConnection.session === session) startTimeout(session, START_TIMEOUT_MS, State.FAILED)
            }
        }

        override fun onReady() {
            val watch = synchronized(lock) {
                if (RootConnection.session !== session) return
                timeout?.let(mainHandler::removeCallbacks)
                timeout = null
                lastFailure = null
                setState(State.CONNECTED)
                watching
            }
            LogUtils.d(TAG, "Root helper connected")
            if (watch) session.setWatching(true)
        }

        override fun onTasks(activities: List<String>) {
            if (synchronized(lock) { RootConnection.session !== session }) return
            if (latestTasks.getAndSet(activities) == null) mainHandler.post(deliverTasks)
        }

        override fun onOutput(line: String) = LogUtils.d(TAG, "su: $line")
    }

    /**
     * Runs the helper from this app's own APK. `echo` tells a refused request from a helper that
     * can't start; `exec` leaves no shell behind.
     */
    internal fun suCommand(apkPath: String, packageName: String): List<String> {
        val apk = "'" + apkPath.replace("'", "'\\''") + "'"
        return listOf(
            "su", "-c",
            "echo ${RootProtocol.GRANTED_LINE}; " +
                    "exec /system/bin/app_process -Djava.class.path=$apk /system/bin " +
                    "--nice-name=$packageName:root ${RootHelperMain::class.java.name}"
        )
    }
}
