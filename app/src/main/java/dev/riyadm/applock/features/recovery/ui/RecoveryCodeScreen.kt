package dev.riyadm.applock.features.recovery.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.features.lockscreen.ui.LockScreen
import dev.riyadm.applock.features.lockscreen.ui.LockScreenSpec
import dev.riyadm.applock.ui.components.SecureWindowEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Creates a new recovery code from settings (or the home screen prompt). The current credential
 * is asked for first, biometrics not accepted, so an unlocked phone alone can't be used to mint a
 * code that would later reset the lock. The old code stops working as soon as the new one exists.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecoveryCodeScreen(navController: NavController) {
    val context = LocalContext.current
    val repository = remember { context.appLockRepository() }
    val holder: RecoveryCodeHolder = viewModel()
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }

    SecureWindowEffect()

    val code = holder.code
    if (code == null) {
        LockScreen(
            spec = LockScreenSpec(
                packageName = context.packageName,
                title = stringResource(R.string.recovery_reauth_title),
                subtitle = stringResource(R.string.recovery_reauth_subtitle),
                fallbackIcon = Icons.Rounded.Key,
                onClose = dropUnlessResumed { navController.popBackStack() },
                closeIcon = Icons.AutoMirrored.Rounded.ArrowBack,
                closeContentDescription = stringResource(R.string.intro_back),
                onSuccess = {
                    if (!creating) {
                        creating = true
                        scope.launch {
                            holder.code = withContext(Dispatchers.Default) { repository.createRecoveryCode() }
                            creating = false
                        }
                    }
                }
            )
        )
        return
    }

    // The old code is already gone; leaving without saving the new one would leave none usable.
    BackHandler {
        Toast.makeText(context, R.string.recovery_confirm_saved_toast, Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.recovery_settings_title),
                        style = MaterialTheme.typography.titleLargeEmphasized
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        RecoveryCodePanel(
            code = code,
            onSaved = dropUnlessResumed {
                holder.code = null
                navController.popBackStack()
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        )
    }
}

/**
 * Home screen card for users who set up App Lock before recovery codes existed. Hidden once a
 * code exists or after "Not now".
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecoveryCodePrompt(onCreate: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val repository = remember { context.appLockRepository() }
    var visible by remember {
        mutableStateOf(!repository.hasRecoveryCode() && !repository.isRecoveryPromptDismissed())
    }
    val motion = MaterialTheme.motionScheme

    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec())
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(start = 16.dp, top = 14.dp, end = 8.dp, bottom = 6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(end = 8.dp)
                ) {
                    Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.recovery_prompt_title),
                            style = MaterialTheme.typography.titleSmallEmphasized
                        )
                        Text(
                            text = stringResource(R.string.recovery_prompt_desc),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = {
                            repository.setRecoveryPromptDismissed(true)
                            visible = false
                        },
                        shapes = ButtonDefaults.shapes()
                    ) {
                        Text(stringResource(R.string.recovery_prompt_dismiss))
                    }
                    Button(onClick = onCreate, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.recovery_prompt_create))
                    }
                }
            }
        }
    }
}
