package dev.riyadm.applock.services.tasks

import android.app.Application
import android.content.ComponentName
import android.os.SystemClock
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.features.lockscreen.ui.PasswordOverlayActivity
import dev.riyadm.applock.services.AppLockManager
import dev.riyadm.applock.services.LockConfig
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class TaskLockerTest {

    private val chat = "com.example.chat"
    private val mail = "com.example.mail"
    private val home = "com.example.launcher"

    private lateinit var app: Application
    private lateinit var repo: AppLockRepository
    private lateinit var locker: TaskLocker
    private var now = SystemClock.elapsedRealtime()
    private val checks = mutableListOf<Long>()

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        repo = AppLockRepository(app)
        repo.addLockedApp(chat)
        repo.addLockedApp(mail)
        AppLockManager.onScreenOff()
        locker = TaskLocker(app, repo, LockConfig(app, repo)) { checks += it }
    }

    @After
    fun tearDown() = AppLockManager.onScreenOff()

    /** [visible] top first, a minute after the last report unless told otherwise. */
    private fun show(vararg visible: String, laterMs: Long = 60_000L) {
        now += laterMs
        locker.onVisibleTasks(ComponentName(visible.first(), "Main"), visible.toList(), now)
    }

    /** The app the lock screen was opened for since the last call, or null. */
    private fun lockShownFor(): String? {
        val intent = shadowOf(app).nextStartedActivity ?: return null
        assertThat(intent.component?.className).isEqualTo(PasswordOverlayActivity::class.java.name)
        return intent.getStringExtra("locked_package")
    }

    @Test
    fun locksALockedAppOnce() {
        show(home)
        assertThat(lockShownFor()).isNull()
        show(chat, home)
        assertThat(lockShownFor()).isEqualTo(chat)
        show(chat, laterMs = 10L)
        assertThat(lockShownFor()).isNull()
    }

    @Test
    fun aLockScreenThatNeverCameUpIsOpenedAgain() {
        show(chat)
        assertThat(lockShownFor()).isEqualTo(chat)
        // It looks again soon by itself, without waiting for the next regular check.
        assertThat(checks).hasSize(1)
        assertThat(checks.single()).isAtMost(500L)

        show(chat, laterMs = 200L)
        assertThat(lockShownFor()).isNull()
        show(chat, laterMs = 300L)
        assertThat(lockShownFor()).isEqualTo(chat)
    }

    @Test
    fun leavingAnUnlockedAppEndsItsSession() {
        AppLockManager.unlockApp(chat)
        show(chat)
        assertThat(lockShownFor()).isNull()
        assertThat(AppLockManager.isAppTemporarilyUnlocked(chat)).isTrue()

        show(home)
        assertThat(AppLockManager.isAppTemporarilyUnlocked(chat)).isFalse()
        show(chat)
        assertThat(lockShownFor()).isEqualTo(chat)
    }

    @Test
    fun anAppThatFadesOutBehindTheLauncherEndsItsSessionToo() {
        AppLockManager.unlockApp(chat)
        show(chat)
        // During the animation both are visible; the top app doesn't change when it ends.
        show(home, chat, laterMs = 20L)
        assertThat(AppLockManager.isAppTemporarilyUnlocked(chat)).isTrue()
        show(home, laterMs = 300L)
        assertThat(AppLockManager.isAppTemporarilyUnlocked(chat)).isFalse()

        show(chat, home)
        assertThat(lockShownFor()).isEqualTo(chat)
    }

    @Test
    fun bothHalvesOfASplitScreenStayUnlocked() {
        AppLockManager.unlockApp(chat)
        AppLockManager.unlockApp(mail)
        show(chat, mail)
        show(mail, chat)
        show(chat, mail)
        assertThat(lockShownFor()).isNull()

        show(chat)
        assertThat(AppLockManager.isAppTemporarilyUnlocked(chat)).isTrue()
        assertThat(AppLockManager.isAppTemporarilyUnlocked(mail)).isFalse()
    }

    @Test
    fun homeOnTheLockScreenDoesntBringItBackWhileTheAppFadesOut() {
        show(chat, home)
        assertThat(lockShownFor()).isEqualTo(chat)
        // Several reports arrive during the animation.
        show(home, chat, laterMs = 3_000L)
        show(home, chat, laterMs = 150L)
        show(home, chat, laterMs = 500L)
        assertThat(lockShownFor()).isNull()
        show(home, laterMs = 100L)
        assertThat(lockShownFor()).isNull()

        show(chat, home, laterMs = 100L)
        assertThat(lockShownFor()).isEqualTo(chat)
    }

    @Test
    fun anAppThatStaysOnScreenWithoutTheFocusIsLockedAfterAll() {
        show(chat)
        assertThat(lockShownFor()).isEqualTo(chat)
        show(home, chat, laterMs = 3_000L)
        assertThat(lockShownFor()).isNull()
        show(home, chat, laterMs = 1_200L)
        assertThat(lockShownFor()).isEqualTo(chat)
    }

    @Test
    fun theOtherHalfOfANewSplitScreenIsLockedAtOnce() {
        AppLockManager.unlockApp(chat)
        show(chat)
        show(chat, mail, laterMs = 500L)
        assertThat(lockShownFor()).isEqualTo(mail)
    }
}
