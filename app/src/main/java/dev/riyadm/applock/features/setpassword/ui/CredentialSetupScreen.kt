package dev.riyadm.applock.features.setpassword.ui

import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.riyadm.appintro.MorphingHero
import dev.riyadm.applock.AppLockApplication
import dev.riyadm.applock.R
import dev.riyadm.applock.core.navigation.Screen
import dev.riyadm.applock.core.navigation.finishPasswordSetup
import dev.riyadm.applock.core.utils.SecurityUtils
import dev.riyadm.applock.data.repository.UnlockLogRepository
import dev.riyadm.applock.features.lockscreen.ui.PatternPad
import dev.riyadm.applock.features.lockscreen.ui.PatternPadState
import dev.riyadm.applock.features.lockscreen.ui.rememberPatternMaxSize
import dev.riyadm.applock.features.recovery.domain.RecoveryGrant
import dev.riyadm.applock.features.recovery.ui.RecoveryCodeHolder
import dev.riyadm.applock.features.recovery.ui.RecoveryCodePanel
import dev.riyadm.applock.ui.components.PinDots
import dev.riyadm.applock.ui.components.PinKeypad
import dev.riyadm.applock.ui.components.SecureWindowEffect
import dev.riyadm.applock.ui.motion.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SetupStep { VERIFY, CREATE, CONFIRM }

/**
 * Remembers, in memory only and for a short time, that the current credential (or the device's)
 * was just confirmed on this screen. The plain screen state is lost whenever the lock screen is
 * put over it, which happens on the way back from the system's own credential screen on
 * Android 10 and older; without this the user would be asked to verify again, forever.
 */
internal class CredentialSetupProgress : ViewModel() {
    private var verifiedAt = NONE

    fun markVerified(now: Long = SystemClock.elapsedRealtime()) {
        verifiedAt = now
    }

    fun isVerified(now: Long = SystemClock.elapsedRealtime()): Boolean {
        val at = verifiedAt
        return at != NONE && now >= at && now - at < RecoveryGrant.VALIDITY_MS
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}

private const val MIN_LENGTH = 4
private const val MAX_PIN_LENGTH = 16
private const val MAX_PASSWORD_LENGTH = 64

/**
 * Single flow for creating or changing the app credential.
 *
 * When changing ([isFirstTimeSetup] = false) the current credential is verified first. The lock
 * type can then be switched in place, so the verified state can never be bypassed by navigating
 * to another setup route.
 *
 * With [recovery], the verify step is skipped while a correct recovery code was entered moments
 * ago ([RecoveryGrant]). First-time setup and recovery end by showing a new recovery code once.
 *
 * @param onRecoveryDone called when a [recovery] has set the new credential, before the app opens
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CredentialSetupScreen(
    navController: NavController,
    isFirstTimeSetup: Boolean,
    initialKind: LockKind,
    recovery: Boolean = false,
    onRecoveryDone: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val repository = remember { (context.applicationContext as AppLockApplication).appLockRepository }
    val haptics = rememberAppHaptics()
    val scope = rememberCoroutineScope()

    val verifyKind = remember { LockKind.fromPref(repository.getLockType()) }
    val recovering = remember { recovery && RecoveryGrant.isActive() }
    val progress: CredentialSetupProgress = viewModel()
    var step by remember {
        mutableStateOf(
            if (isFirstTimeSetup || recovering || progress.isVerified()) SetupStep.CREATE
            else SetupStep.VERIFY
        )
    }
    var kind by remember { mutableStateOf(if (isFirstTimeSetup) initialKind else verifyKind) }
    var firstEntry by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var verifying by remember { mutableStateOf(false) }
    var verifyWithKeyboard by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    // Saved: the lock screen may come up just before this screen is left. Without it, the user
    // would be asked for a new credential again after unlocking with the one that was just set.
    var finished by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val ownRoute = remember { navController.currentBackStackEntry?.destination?.route }
    val currentEntry by navController.currentBackStackEntryAsState()
    // A new recovery code waiting to be shown; kept in memory with this screen's entry.
    val recoveryHolder: RecoveryCodeHolder = viewModel()
    val pendingCode = recoveryHolder.code
    // Stays set after saving, until the recovery code is shown or the screen is left.
    val saved = recoveryHolder.storing || recoveryHolder.stored || finished
    val busy = verifying || saved
    val invisiblePattern = remember { repository.isInvisiblePatternEnabled() }

    SecureWindowEffect()

    // Only leave once this screen is on top again, so a lock screen pushed on resume
    // while the credential was being hashed is never popped without authentication.
    LaunchedEffect(finished, currentEntry?.destination?.route) {
        // Asked from the controller: the state above only hears of a new screen a moment later.
        if (!finished || navController.currentDestination?.route != ownRoute) return@LaunchedEffect
        if (recovery) onRecoveryDone()
        // After a recovery the lock screens below are left behind: the new credential was just set.
        if (isFirstTimeSetup || recovery) {
            navController.navigate(Screen.Main.route) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        } else {
            navController.finishPasswordSetup(false)
        }
    }

    val activeKind = if (step == SetupStep.VERIFY) verifyKind else kind
    val usesTextField = activeKind == LockKind.PASSWORD ||
            (step == SetupStep.VERIFY && activeKind == LockKind.PIN && verifyWithKeyboard)
    val pinReady by remember {
        derivedStateOf { if (step == SetupStep.VERIFY) input.isNotEmpty() else input.length >= MIN_LENGTH }
    }

    fun fail(message: String) {
        error = message
        haptics.reject()
        scope.launch { shake.shake() }
    }

    fun resetToCreate() {
        step = SetupStep.CREATE
        firstEntry = ""
        input = ""
        error = null
    }

    // Not while the new credential is being saved: the recovery code that may come with it would be
    // stored but never shown.
    val leave = dropUnlessResumed {
        if (!recoveryHolder.mustStay) {
            if (navController.previousBackStackEntry != null) navController.popBackStack()
            else activity?.finish()
        }
    }

    fun complete() {
        // Already on the way out: what is saved now could no longer be confirmed to the user.
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val chosen = kind
        val credential = firstEntry
        val issueRecoveryCode = isFirstTimeSetup || recovering
        // Saved by the holder, so the new code can't be stored and then lost with this screen.
        recoveryHolder.store {
            // Credential first: if the process dies in between, the old lock type
            // still matches a stored credential instead of locking the user out.
            if (chosen == LockKind.PATTERN) repository.setPattern(credential)
            else repository.setPassword(credential)
            repository.setLockType(chosen.prefValue)
            // Replacing the code also invalidates the one used for this recovery.
            val newCode = if (issueRecoveryCode) repository.createRecoveryCode() else null
            if (recovering) RecoveryGrant.clear()
            newCode
        }
    }

    // Reacts to a finished save once this screen is there to do it, which may be a new instance
    // of it after the activity was recreated.
    val stored = recoveryHolder.stored
    LaunchedEffect(stored) {
        if (!stored) return@LaunchedEffect
        haptics.confirm()
        Toast.makeText(
            context,
            context.getString(R.string.password_set_successfully_toast),
            Toast.LENGTH_SHORT
        ).show()
        if (recoveryHolder.code == null) finished = true
        recoveryHolder.takeStored()
    }

    fun onRecoveryCodeSaved() {
        recoveryHolder.code = null
        if (recovery) {
            Toast.makeText(context, R.string.recovery_reset_done_toast, Toast.LENGTH_SHORT).show()
        }
        finished = true
    }

    fun submit(value: String) {
        if (busy) return
        when (step) {
            SetupStep.VERIFY -> {
                if (value.isEmpty()) return
                val lockoutMs = repository.getRemainingLockoutMs()
                if (lockoutMs > 0) {
                    input = ""
                    fail(context.getString(R.string.lock_lockout_message, formatLockout(lockoutMs)))
                    return
                }
                verifying = true
                scope.launch {
                    val valid = withContext(Dispatchers.Default) {
                        val ok = if (verifyKind == LockKind.PATTERN) repository.validatePattern(value)
                        else repository.validatePassword(value)
                        repository.recordUnlockAttempt(context.packageName, ok, verifyKind.logMethod)
                        ok
                    }
                    verifying = false
                    input = ""
                    if (valid) {
                        progress.markVerified()
                        haptics.confirm()
                        step = SetupStep.CREATE
                        error = null
                    } else {
                        fail(
                            context.getString(
                                when (verifyKind) {
                                    LockKind.PIN -> R.string.incorrect_pin_try_again
                                    LockKind.PATTERN -> R.string.incorrect_pattern_try_again
                                    LockKind.PASSWORD -> R.string.incorrect_password_try_again
                                }
                            )
                        )
                    }
                }
            }

            SetupStep.CREATE -> {
                val tooShort = value.length < MIN_LENGTH
                val tooLong = kind == LockKind.PASSWORD && value.length > MAX_PASSWORD_LENGTH
                when {
                    tooShort -> fail(
                        context.getString(
                            when (kind) {
                                LockKind.PIN -> R.string.pin_min_length_error
                                LockKind.PATTERN -> R.string.setup_pattern_too_short
                                LockKind.PASSWORD -> R.string.password_too_short_error
                            }
                        )
                    )

                    tooLong -> fail(context.getString(R.string.password_too_long_error))
                    else -> {
                        haptics.tick()
                        firstEntry = value
                        input = ""
                        error = null
                        step = SetupStep.CONFIRM
                    }
                }
            }

            SetupStep.CONFIRM -> {
                if (value == firstEntry) {
                    complete()
                } else {
                    input = ""
                    fail(
                        context.getString(
                            when (kind) {
                                LockKind.PIN -> R.string.pins_dont_match_error
                                LockKind.PATTERN -> R.string.setup_patterns_dont_match
                                LockKind.PASSWORD -> R.string.passwords_dont_match_error
                            }
                        )
                    )
                }
            }
        }
    }

    fun launchDeviceCredentialAuth() {
        val fragmentActivity = activity as? FragmentActivity ?: return
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }
        try {
            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(context.getString(R.string.authenticate_to_reset_pin_title))
                .setSubtitle(context.getString(R.string.use_device_pin_pattern_password_subtitle))
                .setAllowedAuthenticators(authenticators)
                .build()
            BiometricPrompt(
                fragmentActivity,
                ContextCompat.getMainExecutor(context),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        // Kept outside the screen state: on Android 10 and older the lock
                        // screen is over this screen by the time it is shown again.
                        progress.markVerified()
                        haptics.confirm()
                        resetToCreate()
                    }
                }
            ).authenticate(promptInfo)
        } catch (e: Exception) {
            Log.e("CredentialSetup", "Device credential prompt failed", e)
        }
    }

    BackHandler {
        when {
            // The credential is already saved; only "I saved it" moves on from the code.
            pendingCode != null -> Toast.makeText(
                context, R.string.recovery_confirm_saved_toast, Toast.LENGTH_SHORT
            ).show()

            // Being saved: too late to start over or to leave, and done in a moment.
            recoveryHolder.storing || recoveryHolder.stored -> Unit
            step == SetupStep.CONFIRM && !finished -> resetToCreate()
            isFirstTimeSetup -> Toast.makeText(
                context, R.string.set_pin_to_continue_toast, Toast.LENGTH_SHORT
            ).show()

            else -> leave()
        }
    }

    val title = stringResource(
        when (step) {
            SetupStep.VERIFY -> when (verifyKind) {
                LockKind.PIN -> R.string.setup_verify_pin
                LockKind.PATTERN -> R.string.setup_verify_pattern
                LockKind.PASSWORD -> R.string.setup_verify_password
            }

            SetupStep.CREATE -> when (kind) {
                LockKind.PIN -> R.string.setup_create_pin
                LockKind.PATTERN -> R.string.setup_create_pattern
                LockKind.PASSWORD -> R.string.setup_create_password
            }

            SetupStep.CONFIRM -> when (kind) {
                LockKind.PIN -> R.string.setup_confirm_pin
                LockKind.PATTERN -> R.string.setup_confirm_pattern
                LockKind.PASSWORD -> R.string.setup_confirm_password
            }
        }
    )
    val hint = stringResource(
        when (step) {
            SetupStep.VERIFY -> R.string.setup_hint_verify
            SetupStep.CONFIRM -> R.string.setup_hint_confirm
            SetupStep.CREATE -> when (kind) {
                LockKind.PIN -> R.string.setup_hint_pin
                LockKind.PATTERN -> R.string.setup_hint_pattern
                LockKind.PASSWORD -> R.string.setup_hint_password
            }
        }
    )

    val header: @Composable ColumnScope.() -> Unit = {
        SetupHeader(
            step = step,
            kind = activeKind,
            title = title,
            message = error ?: hint,
            isError = error != null,
            shakeOffset = { shake.value }
        )
        AnimatedVisibility(
            visible = step == SetupStep.CREATE,
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                    expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) +
                    shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec())
        ) {
            LockTypeSwitcher(
                selected = kind,
                onSelect = {
                    if (it != kind) {
                        haptics.toggle(true)
                        kind = it
                        input = ""
                        error = null
                    }
                },
                modifier = Modifier
                    .padding(top = 20.dp)
                    .widthIn(max = 420.dp)
            )
        }
        if (activeKind == LockKind.PIN && !usesTextField) {
            PinDots(
                length = input.length,
                isError = error != null,
                placeholders = if (step == SetupStep.VERIFY) 0 else MIN_LENGTH,
                modifier = Modifier
                    .padding(top = 24.dp)
                    .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            )
        }
    }

    val actions: @Composable ColumnScope.() -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (step == SetupStep.VERIFY) {
                TextButton(onClick = { launchDeviceCredentialAuth() }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.reset_using_device_password_button))
                }
                if (verifyKind == LockKind.PIN) {
                    TextButton(
                        onClick = {
                            verifyWithKeyboard = !verifyWithKeyboard
                            input = ""
                            error = null
                        },
                        shapes = ButtonDefaults.shapes()
                    ) {
                        Icon(
                            if (verifyWithKeyboard) Icons.Rounded.Dialpad else Icons.Rounded.Keyboard,
                            contentDescription = null,
                            modifier = Modifier.padding(end = ButtonDefaults.IconSpacing)
                        )
                        Text(
                            stringResource(
                                if (verifyWithKeyboard) R.string.setup_use_keypad else R.string.setup_use_keyboard
                            )
                        )
                    }
                }
            }
            if (step == SetupStep.CONFIRM) {
                TextButton(onClick = { resetToCreate() }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.start_over_button))
                }
            }
        }
    }

    val inputArea: @Composable (Modifier) -> Unit = { modifier ->
        when {
            usesTextField -> PasswordInput(
                value = input,
                onValueChange = {
                    input = SecurityUtils.sanitizePassword(it)
                    error = null
                },
                onSubmit = { submit(input) },
                isError = error != null,
                isFinalStep = step == SetupStep.CONFIRM,
                keyboardType = if (activeKind == LockKind.PIN) KeyboardType.NumberPassword else KeyboardType.Password,
                focusKey = step to activeKind,
                enabled = !busy,
                modifier = modifier.offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            )

            activeKind == LockKind.PATTERN -> PatternInput(
                isError = error != null,
                enabled = !busy,
                // Verifying the current pattern is an unlock: it follows the invisible-pattern
                // setting. A new pattern is always drawn visibly.
                invisible = step == SetupStep.VERIFY && invisiblePattern,
                onStart = {
                    haptics.tick()
                    error = null
                },
                onDot = { haptics.tick() },
                onResult = { submit(it) },
                modifier = modifier.offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            )

            else -> PinKeypad(
                onDigit = { digit ->
                    if (!busy && input.length < MAX_PIN_LENGTH) {
                        input += digit
                        error = null
                    }
                },
                onBackspace = {
                    if (!busy && input.isNotEmpty()) {
                        input = input.dropLast(1)
                        error = null
                    }
                },
                onClear = {
                    if (!busy && input.isNotEmpty()) {
                        input = ""
                        error = null
                    }
                },
                onConfirm = { submit(input) },
                confirmReady = pinReady,
                confirmIcon = if (step == SetupStep.CREATE) Icons.AutoMirrored.Rounded.ArrowForward
                else Icons.Rounded.Check,
                confirmContentDescription = stringResource(
                    if (step == SetupStep.CREATE) R.string.setup_continue else R.string.setup_confirm
                ),
                enabled = !busy,
                busy = busy,
                modifier = modifier
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            when {
                                pendingCode != null -> R.string.recovery_settings_title
                                isFirstTimeSetup -> R.string.setup_title_new
                                recovering -> R.string.recovery_reset_title
                                else -> R.string.setup_title_change
                            }
                        ),
                        style = MaterialTheme.typography.titleLargeEmphasized
                    )
                },
                navigationIcon = {
                    if (!isFirstTimeSetup && pendingCode == null) {
                        IconButton(onClick = { leave() }, shapes = IconButtonDefaults.shapes()) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.intro_back)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        if (pendingCode != null) {
            RecoveryCodePanel(
                code = pendingCode,
                onSaved = ::onRecoveryCodeSaved,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
            return@Scaffold
        }
        // Saved before the lock screen came up over this screen. The entered steps are gone since
        // then, so it would ask for a new credential again until it is left in a moment.
        if (saved && step != SetupStep.CONFIRM) return@Scaffold
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            val landscape = maxWidth > maxHeight && maxHeight < 520.dp
            if (landscape) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        header()
                        Spacer(Modifier.height(12.dp))
                        actions()
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        inputArea(Modifier.fillMaxHeight())
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    header()
                    Spacer(Modifier.weight(1f).heightIn(min = 16.dp))
                    inputArea(
                        Modifier
                            .fillMaxWidth()
                            .widthIn(max = 420.dp)
                            .heightIn(max = 420.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    actions()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SetupHeader(
    step: SetupStep,
    kind: LockKind,
    title: String,
    message: String,
    isError: Boolean,
    shakeOffset: () -> Float
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val heroShape = when {
        isError -> MaterialShapes.SoftBurst
        step == SetupStep.VERIFY -> MaterialShapes.Cookie4Sided
        step == SetupStep.CONFIRM -> MaterialShapes.Clover8Leaf
        else -> MaterialShapes.Cookie9Sided
    }
    MorphingHero(
        shape = heroShape,
        icon = if (step == SetupStep.VERIFY) Icons.Rounded.Lock else kind.icon,
        containerColor = when {
            isError -> colors.errorContainer
            step == SetupStep.CONFIRM -> colors.tertiaryContainer
            else -> colors.primaryContainer
        },
        contentColor = when {
            isError -> colors.onErrorContainer
            step == SetupStep.CONFIRM -> colors.onTertiaryContainer
            else -> colors.onPrimaryContainer
        },
        size = 88.dp,
        modifier = Modifier.padding(top = 8.dp)
    )
    Column(
        modifier = Modifier
            .padding(top = 20.dp)
            .offset { IntOffset(shakeOffset().dp.roundToPx(), 0) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedContent(
            targetState = title,
            transitionSpec = {
                (slideInVertically(motion.defaultSpatialSpec()) { it / 2 } + fadeIn(motion.defaultEffectsSpec()))
                    .togetherWith(slideOutVertically(motion.fastSpatialSpec()) { -it / 2 } + fadeOut(motion.fastEffectsSpec()))
            },
            label = "setup title"
        ) { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.headlineMediumEmphasized,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() }
            )
        }
        val messageColor by animateColorAsState(
            if (isError) colors.error else colors.onSurfaceVariant,
            motion.defaultEffectsSpec(),
            label = "message color"
        )
        AnimatedContent(
            targetState = message,
            transitionSpec = { fadeIn(motion.defaultEffectsSpec()).togetherWith(fadeOut(motion.fastEffectsSpec())) },
            label = "setup message"
        ) { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = messageColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
    }
}

@Composable
private fun PatternInput(
    isError: Boolean,
    enabled: Boolean,
    invisible: Boolean,
    onStart: () -> Unit,
    onDot: () -> Unit,
    onResult: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val padState = remember { PatternPadState() }
    val scope = rememberCoroutineScope()
    val maxPadSize = rememberPatternMaxSize()

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val side = min(min(maxWidth, if (maxHeight.value.isFinite()) maxHeight else maxWidth), maxPadSize)
        PatternPad(
            state = padState,
            enabled = enabled,
            isError = isError,
            invisible = invisible,
            onStart = onStart,
            onDotAdded = onDot,
            onPatternComplete = { ids ->
                onResult(ids.joinToString(""))
                scope.launch {
                    delay(PATTERN_CLEAR_DELAY_MS)
                    padState.clear()
                }
            },
            modifier = Modifier
                .widthIn(max = side)
                .aspectRatio(1f)
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PasswordInput(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    isError: Boolean,
    isFinalStep: Boolean,
    keyboardType: KeyboardType,
    focusKey: Any,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    var visible by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusKey) {
        runCatching { focusRequester.requestFocus() }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            label = { Text(stringResource(R.string.password_hint)) },
            singleLine = true,
            isError = isError,
            enabled = enabled,
            shape = MaterialTheme.shapes.large,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            trailingIcon = {
                IconButton(onClick = { visible = !visible }, shapes = IconButtonDefaults.shapes()) {
                    Icon(
                        if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = stringResource(
                            if (visible) R.string.setup_hide_password else R.string.setup_show_password
                        )
                    )
                }
            }
        )
        Button(
            onClick = onSubmit,
            enabled = enabled && value.isNotEmpty(),
            shapes = ButtonDefaults.shapes(),
            contentPadding = ButtonDefaults.MediumContentPadding,
            modifier = Modifier
                .fillMaxWidth()
                .height(ButtonDefaults.MediumContainerHeight)
        ) {
            Text(
                stringResource(if (isFinalStep) R.string.setup_confirm else R.string.setup_continue),
                style = MaterialTheme.typography.titleMediumEmphasized
            )
        }
    }
}

private const val PATTERN_CLEAR_DELAY_MS = 350L

private val LockKind.logMethod: UnlockLogRepository.Method
    get() = when (this) {
        LockKind.PIN -> UnlockLogRepository.Method.PIN
        LockKind.PATTERN -> UnlockLogRepository.Method.PATTERN
        LockKind.PASSWORD -> UnlockLogRepository.Method.PASSWORD
    }

private fun formatLockout(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
