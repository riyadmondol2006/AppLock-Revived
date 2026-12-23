package dev.riyadm.applock.features.applist.domain

import android.content.Context
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Only a keyboard that is switched on can't be locked; many apps ship one nobody uses (#14). */
@RunWith(RobolectricTestRunner::class)
class KeyboardAppsTest {

    private fun ime(packageName: String) = InputMethodInfo(packageName, "$packageName.Keyboard", packageName, null)

    @Test
    fun anAppWithAnUnusedKeyboardCanBeLocked() {
        val context: Context = RuntimeEnvironment.getApplication()
        val shadow = shadowOf(context.getSystemService(InputMethodManager::class.java))
        val gboard = ime(GBOARD)
        shadow.setInputMethodInfoList(listOf(gboard, ime(VENICE)))
        shadow.setEnabledInputMethodInfoList(listOf(gboard))

        assertThat(HostedAppEntries.lockBlocksFor(context, listOf(GBOARD, VENICE)))
            .containsExactly(GBOARD, LockBlockReason.KEYBOARD)
    }

    private companion object {
        const val GBOARD = "com.google.android.inputmethod.latin"
        const val VENICE = "ai.venice.app"
    }
}
