package dev.riyadm.applock.root

import android.app.ActivityManager
import android.app.IActivityManager
import android.app.TaskStackListener
import android.content.ComponentName
import android.content.pm.IPackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Process
import dev.riyadm.applock.root.RootProtocol.Action
import dev.riyadm.applock.root.RootProtocol.Command
import dev.riyadm.applock.root.RootProtocol.Message
import dev.riyadm.applock.services.keepalive.KeepAliveProvider
import dev.riyadm.applock.services.tasks.VisibleTaskReader
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Entry point of the root helper, a small process started with `su` and `app_process` by
 * [RootConnection]. It runs outside the app: no Application, no Context, only what is used here.
 *
 * It obeys nothing but the pipe it was started with, and ends when that closes, so it never
 * outlives the app. Kept by name in proguard-rules.pro.
 */
internal object RootHelperMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val out = FileOutputStream(FileDescriptor.out)
        // Whatever the framework prints must not end up between the protocol's lines.
        System.setOut(System.err)
        val code = try {
            RootHelper(out).run(System.`in`)
            0
        } catch (e: Throwable) {
            e.printStackTrace()
            1
        }
        exitProcess(code)
    }
}

private class RootHelper(private val out: OutputStream) {
    private val tasks = VisibleTaskReader(::systemService)
    private val activityManager by lazy { IActivityManager.Stub.asInterface(systemService("activity")) }
    private val packageManager by lazy { IPackageManager.Stub.asInterface(systemService("package")) }

    /** Reads and reports tasks. Separate from [actions], which can take long. */
    private val taskThread = newThread("tasks")
    private val actions = newThread("actions")

    /** The last report; only used on [taskThread]. */
    private var lastReport: List<String>? = null

    private var listener: TaskStackListener? = null
    private var settling: ScheduledFuture<*>? = null
    private val changePending = AtomicBoolean()

    private val token = Binder()

    fun run(input: InputStream) {
        // Fails here, before it claims to be ready, if this Android version can't be read.
        tasks.read()
        send(Message.Ready(Process.myUid()))

        input.bufferedReader().forEachLine { line ->
            when (val command = RootProtocol.parseCommand(line)) {
                Command.ReadTasks -> taskThread.execute { report(onlyIfChanged = false) }
                is Command.Watch -> taskThread.execute { watch(command.enabled) }
                is Command.Act -> actions.execute { send(Message.Result(command.id, perform(command))) }
                is Command.KeepAlive -> actions.execute { send(Message.Result(command.id, keepAlive(command))) }
                null -> Unit
            }
        }
    }

    private fun watch(enabled: Boolean) {
        lastReport = null
        if (enabled == (listener != null)) return
        // Without these events the app still asks for the tasks at its own pace.
        try {
            if (enabled) {
                val newListener = TaskChangeListener(::onTasksChanged)
                activityManager.registerTaskStackListener(newListener)
                listener = newListener
            } else {
                activityManager.unregisterTaskStackListener(listener)
                listener = null
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    /** Called on a binder thread, often several times in a row. */
    private fun onTasksChanged() {
        if (!changePending.compareAndSet(false, true)) return
        taskThread.execute {
            changePending.set(false)
            report(onlyIfChanged = true)
            // The event can come just before the new task counts as visible, so look again.
            settling?.cancel(false)
            settling = taskThread.schedule({ report(onlyIfChanged = true) }, SETTLE_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun report(onlyIfChanged: Boolean) {
        val activities = try {
            tasks.read().map(ComponentName::flattenToString)
        } catch (e: Throwable) {
            e.printStackTrace()
            return
        }
        if (onlyIfChanged && activities == lastReport) return
        lastReport = activities
        send(Message.Tasks(activities))
    }

    private fun perform(command: Command.Act): Boolean? = try {
        val name = command.packageName
        val user = command.userId
        when (command.action) {
            Action.FORCE_STOP -> {
                activityManager.forceStopPackage(name, user)
                true
            }

            Action.BLOCK_UNINSTALL -> setUninstallBlocked(name, user, true)
            Action.ALLOW_UNINSTALL -> setUninstallBlocked(name, user, false)
            Action.IS_UNINSTALL_BLOCKED -> packageManager.getBlockUninstallForUser(name, user)
        }
    } catch (e: Throwable) {
        e.printStackTrace()
        null
    }

    /** The system drops this when [token] dies, that is with this process. */
    private fun keepAlive(command: Command.KeepAlive): Boolean? = try {
        KeepAliveProvider.hold(activityManager, command.packageName, command.userId, token)
    } catch (e: Throwable) {
        e.printStackTrace()
        null
    }

    private fun setUninstallBlocked(packageName: String, userId: Int, blocked: Boolean): Boolean {
        packageManager.setBlockUninstallForUser(packageName, blocked, userId)
        return packageManager.getBlockUninstallForUser(packageName, userId) == blocked
    }

    private fun send(message: Message) {
        val line = (RootProtocol.encode(message) + "\n").toByteArray()
        try {
            synchronized(out) { out.write(line) }
        } catch (_: IOException) {
            // The app is gone.
            exitProcess(0)
        }
    }

    private fun newThread(name: String): ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, name).apply { isDaemon = true } }

    private companion object {
        const val SETTLE_MS = 150L
    }
}

private class TaskChangeListener(private val onChange: () -> Unit) : TaskStackListener() {
    override fun onTaskStackChanged() = onChange()
    override fun onTaskMovedToFront(taskInfo: ActivityManager.RunningTaskInfo?) = onChange()
    override fun onTaskFocusChanged(taskId: Int, focused: Boolean) {
        if (focused) onChange()
    }
}

private fun systemService(name: String): IBinder =
    Class.forName("android.os.ServiceManager")
        .getMethod("getService", String::class.java)
        .invoke(null, name) as? IBinder
        ?: error("No system service: $name")
