package dev.riyadm.applock.features.recovery.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.riyadm.appintro.MorphingHero
import dev.riyadm.applock.R
import dev.riyadm.applock.features.recovery.domain.RecoveryCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Holds a freshly created recovery code while it is on screen. It lives with the navigation entry,
 * so the code is still there after the in-app lock screen was shown over it on resume, but only in
 * memory: it is never written to saved state.
 */
class RecoveryCodeHolder : ViewModel() {
    var code by mutableStateOf<String?>(null)

    /** A [store] is still writing. */
    var storing by mutableStateOf(false)
        private set

    /** A [store] has finished and the screen hasn't reacted to it yet (see [takeStored]). */
    var stored by mutableStateOf(false)
        private set

    /** A new code is on its way or waits to be noted down: leaving the screen now would lose it. */
    val mustStay: Boolean get() = storing || code != null

    /**
     * Runs [write], which saves a credential and/or a new recovery code, and keeps the code it
     * returns in [code]. Writing and keeping are one step that nothing can split: a new code
     * that is stored but never shown would leave the user without a working one. So this runs
     * here instead of in the screen, which goes away when the activity is recreated or the lock
     * screen is put over it.
     */
    fun store(write: () -> String?) {
        if (storing) return
        storing = true
        viewModelScope.launch {
            withContext(NonCancellable) {
                try {
                    code = withContext(Dispatchers.Default) { write() }
                    stored = true
                } finally {
                    storing = false
                }
            }
        }
    }

    /** True once per finished [store], for the screen to show its confirmation and move on. */
    fun takeStored(): Boolean = stored.also { stored = false }
}

/**
 * Shows a new recovery code once, with a copy button and an "I saved it" confirmation.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecoveryCodePanel(code: String, onSaved: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val formatted = RecoveryCode.format(code)
    val groups = formatted.split('-')
    val spoken = stringResource(R.string.recovery_code_cd, code.toList().joinToString(" "))

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MorphingHero(
            shape = MaterialShapes.Cookie9Sided,
            icon = Icons.Rounded.Key,
            containerColor = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
            size = 88.dp
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.recovery_show_title),
            style = MaterialTheme.typography.headlineMediumEmphasized,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.recovery_show_desc),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surfaceContainerHigh,
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = spoken }
        ) {
            Column(
                modifier = Modifier.padding(vertical = 20.dp, horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groups.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        row.forEach { group ->
                            Text(
                                text = group,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 28.sp,
                                letterSpacing = 2.sp,
                                color = colors.onSurface
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(
            onClick = { copyRecoveryCode(context, formatted) },
            shapes = ButtonDefaults.shapes()
        ) {
            Icon(
                Icons.Rounded.ContentCopy,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = ButtonDefaults.IconSpacing)
                    .size(ButtonDefaults.IconSize)
            )
            Text(stringResource(R.string.recovery_copy))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.recovery_show_tip),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onSaved,
            shapes = ButtonDefaults.shapes(),
            contentPadding = ButtonDefaults.MediumContentPadding,
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .height(ButtonDefaults.MediumContainerHeight)
        ) {
            Text(
                stringResource(R.string.recovery_saved_button),
                style = MaterialTheme.typography.titleMediumEmphasized
            )
        }
    }
}

/** Copies the code, flagged as sensitive so Android 13+ doesn't show it in the clipboard preview. */
private fun copyRecoveryCode(context: Context, formatted: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(context.getString(R.string.recovery_settings_title), formatted)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    clipboard.setPrimaryClip(clip)
    // Android 13+ shows its own confirmation.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.recovery_copied, Toast.LENGTH_SHORT).show()
    }
}
