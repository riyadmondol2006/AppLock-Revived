package dev.riyadm.applock.services.tasks

import android.app.ActivityManager
import android.app.IActivityManager
import android.app.TaskStackListener
import android.util.Log

/**
 * Hears from the system when another task comes to the front, at the moment it is opened. Called on
 * a binder thread, often several times in a row. Its callbacks are kept in proguard-rules.pro.
 */
internal class TaskChangeListener(private val onChange: () -> Unit) : TaskStackListener() {
    override fun onTaskStackChanged() = onChange()
    override fun onTaskMovedToFront(taskInfo: ActivityManager.RunningTaskInfo?) = onChange()
    override fun onTaskFocusChanged(taskId: Int, focused: Boolean) {
        if (focused) onChange()
    }
}

/**
 * [TaskChangeListener] for a process that borrows its identity from Shizuku: [activityManager]
 * returns the activity manager wrapped with it. Without these events a locked app stays readable
 * until the next regular check.
 */
internal class TaskChangeEvents(
    private val activityManager: () -> IActivityManager,
    onChange: () -> Unit,
) {
    // One for good: the system knows it by its binder, so registering it again after Shizuku was
    // restarted doesn't add a second one.
    private val listener by lazy { TaskChangeListener(onChange) }

    fun watch(enabled: Boolean) {
        try {
            if (enabled) {
                activityManager().registerTaskStackListener(listener)
            } else {
                activityManager().unregisterTaskStackListener(listener)
            }
        } catch (e: Throwable) {
            // The regular checks go on without it.
            Log.w("TaskChangeEvents", "Couldn't ${if (enabled) "start" else "stop"} listening for task changes", e)
        }
    }
}
