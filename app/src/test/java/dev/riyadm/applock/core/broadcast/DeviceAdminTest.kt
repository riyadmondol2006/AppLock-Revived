package dev.riyadm.applock.core.broadcast

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import androidx.core.content.getSystemService
import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.features.admin.DeviceAdminController
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class DeviceAdminTest {

    private lateinit var context: Context
    private lateinit var repo: AppLockRepository
    private val receiver = DeviceAdmin()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        repo = AppLockRepository(context)
    }

    @After
    fun tearDown() {
        DeviceAdminController.endDisableGrace()
    }

    @Test
    fun adminRequestedFromTheSwitchTurnsAntiUninstallOn() {
        DeviceAdminController.markEnableRequested(context)
        receiver.onEnabled(context, Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED))

        assertThat(repo.isAntiUninstallEnabled()).isTrue()
        // The request is used up.
        assertThat(DeviceAdminController.consumeEnableRequest(context)).isFalse()
    }

    @Test
    fun adminGrantedFromSystemSettingsLeavesAntiUninstallOff() {
        receiver.onEnabled(context, Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_ENABLED))

        assertThat(repo.isAntiUninstallEnabled()).isFalse()
    }

    @Test
    fun disableRequestIsSilentWhileAntiUninstallIsOff() {
        repo.setAntiUninstallEnabled(false)

        assertThat(receiver.onDisableRequested(context, disableRequested())).isNull()
    }

    @Test
    fun disableRequestWarnsWhileAntiUninstallIsOn() {
        repo.setAntiUninstallEnabled(true)

        assertThat(receiver.onDisableRequested(context, disableRequested()).toString()).isNotEmpty()
    }

    @Test
    fun disableRequestIsSilentDuringTheGracePeriod() {
        repo.setAntiUninstallEnabled(true)
        DeviceAdminController.startDisableGrace()

        assertThat(DeviceAdminController.isDisableGraceActive()).isTrue()
        assertThat(receiver.onDisableRequested(context, disableRequested())).isNull()
    }

    @Test
    fun disablingClearsAntiUninstall() {
        repo.setAntiUninstallEnabled(true)
        DeviceAdminController.startDisableGrace()

        receiver.onDisabled(context, Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_DISABLED))

        assertThat(repo.isAntiUninstallEnabled()).isFalse()
        assertThat(DeviceAdminController.isDisableGraceActive()).isFalse()
    }

    @Test
    fun removeDropsTheActiveAdmin() = runBlocking {
        val dpm = context.getSystemService<DevicePolicyManager>()!!
        shadowOf(dpm).setActiveAdmin(DeviceAdminController.component(context))
        assertThat(DeviceAdminController.isActive(context)).isTrue()

        assertThat(DeviceAdminController.remove(context)).isTrue()
        assertThat(DeviceAdminController.isActive(context)).isFalse()
    }

    private fun disableRequested() = Intent(DeviceAdminReceiver.ACTION_DEVICE_ADMIN_DISABLE_REQUESTED)
}
