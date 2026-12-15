package dev.riyadm.applock.services.tasks

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.IActivityManager
import android.app.IActivityTaskManager
import android.content.ComponentName
import android.os.Build
import android.os.IBinder
import android.view.Display
import java.lang.reflect.Field

/**
 * Reads the tasks on screen through the system's hidden task API. It needs the identity of a
 * privileged caller: [systemService] either wraps the binders with Shizuku, or returns them as
 * they are in a process that runs as root (the root helper, which has no Context).
 *
 * The API changed with almost every Android version, so the call is picked by version and, where
 * a security patch changed it, by trying.
 */
internal class VisibleTaskReader(private val systemService: (name: String) -> IBinder) {

    // Not `by lazy`: IActivityTaskManager doesn't exist before Android 10, and merely creating
    // a lambda that mentions it can fail there.
    private var activityTaskManager: IActivityTaskManager? = null
    private var activityManager: IActivityManager? = null

    /** getTasks() without a display id: Android 12 and the first releases of Android 13. */
    private var withoutDisplayId = false

    /** The top activity of every task on screen, the focused one first. Throws if it can't be read. */
    fun read(): List<ComponentName> {
        val tasks = runningTasks()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            // No visibility flag before Android 12; the first task is the one in the foreground.
            return listOfNotNull(tasks.firstOrNull()?.topActivity)
        }
        return tasks.mapNotNull { task -> task.topActivity.takeIf { task.isRunning && isVisible(task) } }
    }

    private fun isVisible(task: ActivityManager.RunningTaskInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            task.isVisible
        } else {
            VISIBLE_FIELD.getBoolean(task)
        }

    private fun runningTasks(): List<ActivityManager.RunningTaskInfo> = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.P -> activityManager().getTasks(MAX_TASKS, 0)
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> activityManager().getTasks(MAX_TASKS)
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> activityTaskManager().getTasks(MAX_TASKS)
        withoutDisplayId -> activityTaskManager().getTasks(MAX_TASKS, false, false)
        else -> try {
            activityTaskManager().getTasks(MAX_TASKS, false, false, Display.INVALID_DISPLAY)
        } catch (_: NoSuchMethodError) {
            withoutDisplayId = true
            activityTaskManager().getTasks(MAX_TASKS, false, false)
        }
    }

    private fun activityTaskManager(): IActivityTaskManager = activityTaskManager
        ?: IActivityTaskManager.Stub.asInterface(systemService("activity_task")).also { activityTaskManager = it }

    private fun activityManager(): IActivityManager = activityManager
        ?: IActivityManager.Stub.asInterface(systemService("activity")).also { activityManager = it }

    private companion object {
        const val MAX_TASKS = 8

        /** Android 12 and 13 have no method for it. The app and the root helper may use hidden APIs. */
        val VISIBLE_FIELD: Field by lazy @SuppressLint("BlockedPrivateApi") {
            Class.forName("android.app.TaskInfo").getDeclaredField("isVisible").apply { isAccessible = true }
        }
    }
}
