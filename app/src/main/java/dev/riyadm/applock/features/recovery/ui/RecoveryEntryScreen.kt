package dev.riyadm.applock.features.recovery.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import dev.riyadm.appintro.MorphingHero
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.UnlockLogRepository
import dev.riyadm.applock.features.lockscreen.ui.formatLockoutTime
import dev.riyadm.applock.features.recovery.domain.RecoveryCode
import dev.riyadm.applock.features.recovery.domain.RecoveryGrant
import dev.riyadm.applock.features.setpassword.ui.shake
import dev.riyadm.applock.ui.components.SecureWindowEffect
import dev.riyadm.applock.ui.motion.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Longest input accepted: a code with separators and some stray spaces. */
private const val MAX_INPUT_LENGTH = 40

/**
 * Reached from "Forgot PIN?" on App Lock's own lock screen. A correct recovery code leads to
 * [onRecovered], where a new credential is chosen. Wrong codes count as failed unlock attempts,
 * so they share the lock screen's lockout.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecoveryEntryScreen(navController: NavController, onRecovered: () -> Unit) {
    // Ignore taps once the screen is leaving: a double tap must never pop the lock screen below it.
    val onBack = dropUnlessResumed { navController.popBackStack() }
    val context = LocalContext.current
    val repository = remember { context.appLockRepository() }
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    val hasCode = remember { repository.hasRecoveryCode() }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lockoutMs by remember { mutableLongStateOf(repository.getRemainingLockoutMs()) }
    val lockedOut = lockoutMs > 0
    val shake = remember { Animatable(0f) }
    val focusRequester = remember { FocusRequester() }

    SecureWindowEffect()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { lockoutMs = repository.getRemainingLockoutMs() }
    LaunchedEffect(lockedOut) {
        while (lockoutMs > 0) {
            // Wake only when the displayed second changes.
            delay((lockoutMs - 1) % 1000 + 1)
            lockoutMs = repository.getRemainingLockoutMs()
        }
    }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    fun fail(message: String) {
        error = message
        haptics.reject()
        scope.launch { shake.shake() }
    }

    fun submit() {
        if (busy || lockedOut || !hasCode) return
        // A lockout may have started on the lock screen since this screen last looked.
        repository.getRemainingLockoutMs().takeIf { it > 0 }?.let {
            lockoutMs = it
            return
        }
        val normalized = RecoveryCode.normalize(input)
        // Input that can't be a code is never checked, so a typo doesn't cost an attempt.
        if (!RecoveryCode.isWellFormed(normalized)) {
            fail(context.getString(R.string.recovery_enter_malformed))
            return
        }
        busy = true
        scope.launch {
            val valid = withContext(Dispatchers.Default) {
                repository.verifyRecoveryCode(normalized).also {
                    repository.recordUnlockAttempt(
                        context.packageName, it, UnlockLogRepository.Method.RECOVERY_CODE
                    )
                }
            }
            busy = false
            if (valid) {
                haptics.confirm()
                input = ""
                error = null
                RecoveryGrant.grant()
                onRecovered()
            } else {
                lockoutMs = repository.getRemainingLockoutMs()
                fail(context.getString(R.string.recovery_enter_wrong))
            }
        }
    }

    val status = when {
        !hasCode -> stringResource(R.string.recovery_enter_none)
        lockedOut -> stringResource(R.string.lock_lockout_message, formatLockoutTime(((lockoutMs + 999) / 1000).toInt()))
        else -> error
    }
    val enabled = hasCode && !lockedOut && !busy

    Scaffold(
        containerColor = colors.surface,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.recovery_enter_screen_title),
                        style = MaterialTheme.typography.titleLargeEmphasized
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.intro_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MorphingHero(
                shape = if (status != null && !busy) MaterialShapes.SoftBurst else MaterialShapes.Cookie4Sided,
                icon = Icons.Rounded.Key,
                containerColor = if (status != null) colors.errorContainer else colors.primaryContainer,
                contentColor = if (status != null) colors.onErrorContainer else colors.onPrimaryContainer,
                size = 88.dp
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.recovery_enter_title),
                style = MaterialTheme.typography.headlineMediumEmphasized,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.recovery_enter_desc),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it.filterNot(Char::isISOControl).take(MAX_INPUT_LENGTH)
                    error = null
                },
                label = { Text(stringResource(R.string.recovery_enter_field_label)) },
                leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null) },
                singleLine = true,
                enabled = enabled,
                isError = status != null,
                shape = MaterialTheme.shapes.large,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 18.sp, letterSpacing = 1.sp),
                supportingText = status?.let {
                    { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                    // Keeps keyboards from learning or suggesting the code.
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
                    .focusRequester(focusRequester)
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { submit() },
                enabled = enabled && input.isNotBlank() || busy,
                shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.MediumContentPadding,
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .height(ButtonDefaults.MediumContainerHeight)
            ) {
                if (busy) {
                    LoadingIndicator(color = colors.onPrimary, modifier = Modifier.size(32.dp))
                } else {
                    Text(
                        stringResource(R.string.recovery_enter_button),
                        style = MaterialTheme.typography.titleMediumEmphasized
                    )
                }
            }
        }
    }
}
