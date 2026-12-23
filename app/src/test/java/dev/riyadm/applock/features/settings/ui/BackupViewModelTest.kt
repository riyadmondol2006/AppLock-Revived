package dev.riyadm.applock.features.settings.ui

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.data.repository.AppLockRepository
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The password of an encrypted export while the file picker is open. */
@RunWith(RobolectricTestRunner::class)
class BackupViewModelTest {

    private lateinit var model: BackupViewModel

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        model = BackupViewModel(context, AppLockRepository(context))
    }

    @Test
    fun theHeldPassword_isHandedOverOnce() {
        model.holdExportPassword("secret".toCharArray())
        assertThat(model.takeExportPassword()).isEqualTo("secret".toCharArray())
        assertThat(model.takeExportPassword()).isNull()
    }

    @Test
    fun aPasswordThatIsNoLongerNeeded_isWiped() {
        val first = "secret".toCharArray()
        val second = "other".toCharArray()
        model.holdExportPassword(first)
        model.holdExportPassword(second)
        assertThat(first.all { it == '\u0000' }).isTrue()

        model.holdExportPassword(null)
        assertThat(second.all { it == '\u0000' }).isTrue()
        assertThat(model.takeExportPassword()).isNull()
    }
}
