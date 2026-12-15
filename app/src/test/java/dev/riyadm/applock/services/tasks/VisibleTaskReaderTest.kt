package dev.riyadm.applock.services.tasks

import android.app.ActivityManager
import android.content.ComponentName
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.IInterface
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

/**
 * Runs against the real framework classes of each Android version, whose getTasks() differ: a
 * call that doesn't exist on one of them throws here just like on the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 28, 30, 31, 34, 36])
class VisibleTaskReaderTest {

    private val browser = ComponentName("com.example.browser", "com.example.browser.Main")
    private val video = ComponentName("com.example.video", "com.example.video.Player")
    private val home = ComponentName("com.example.home", "com.example.home.Launcher")
    private val calls = mutableListOf<String>()

    private fun task(activity: ComponentName?, visible: Boolean, running: Boolean = true) =
        ActivityManager.RunningTaskInfo().apply {
            topActivity = activity
            setIfPresent(this, "isRunning", running)
            setIfPresent(this, "isVisible", visible)
        }

    private fun setIfPresent(task: ActivityManager.RunningTaskInfo, name: String, value: Boolean) {
        generateSequence<Class<*>>(task.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { it.name == name }
            ?.let {
                it.isAccessible = true
                it.setBoolean(task, value)
            }
    }

    /** A binder whose local interface is the framework's own one, answering getTasks() with [tasks]. */
    private fun service(interfaceName: String, tasks: () -> List<ActivityManager.RunningTaskInfo>): IBinder {
        val type = Class.forName(interfaceName)
        val binder = Binder()
        val handler = InvocationHandler { _, method, _ ->
            check(method.name == "getTasks") { method.name }
            calls += interfaceName.substringAfterLast('.')
            tasks()
        }
        val proxy = Proxy.newProxyInstance(type.classLoader, arrayOf(type), handler)
        binder.attachInterface(proxy as IInterface, interfaceName)
        return binder
    }

    private fun reader(tasks: () -> List<ActivityManager.RunningTaskInfo>) = VisibleTaskReader { name ->
        when (name) {
            "activity" -> service("android.app.IActivityManager", tasks)
            "activity_task" -> {
                check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "No activity_task before Android 10" }
                service("android.app.IActivityTaskManager", tasks)
            }

            else -> error(name)
        }
    }

    @Test
    fun readsTheForegroundAppOnEveryVersion() {
        val reader = reader { listOf(task(browser, visible = true), task(home, visible = false)) }
        assertThat(reader.read()).containsExactly(browser)
        assertThat(reader.read()).containsExactly(browser)
        assertThat(calls).hasSize(2)
    }

    @Test
    @Config(sdk = [31, 34, 36])
    fun keepsOnlyWhatIsOnScreen() {
        val reader = reader {
            listOf(
                task(browser, visible = true),
                task(null, visible = true),
                task(video, visible = true),
                task(home, visible = true, running = false),
                task(home, visible = false),
            )
        }
        assertThat(reader.read()).containsExactly(browser, video).inOrder()
    }

    @Test
    fun nothingRunning() {
        assertThat(reader { emptyList() }.read()).isEmpty()
    }

    @Test
    fun aRefusedCallIsNotAnEmptyScreen() {
        val reader = reader { throw SecurityException("not allowed") }
        assertThrows(SecurityException::class.java) { reader.read() }
    }
}
