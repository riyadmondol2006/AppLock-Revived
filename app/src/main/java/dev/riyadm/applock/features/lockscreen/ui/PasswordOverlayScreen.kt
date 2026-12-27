package dev.riyadm.applock.features.lockscreen.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.riyadm.applock.R
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.AppLockPolicy
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.UnlockLogRepository
import dev.riyadm.applock.features.face.ui.FaceCheckScreen
import dev.riyadm.applock.features.lockscreen.domain.PolicyUnlockGate
import dev.riyadm.applock.features.lockscreen.domain.resolveOn
import dev.riyadm.applock.services.AppLockManager
import dev.riyadm.applock.services.LockConfig
import dev.riyadm.applock.ui.components.PinDots
import dev.riyadm.applock.ui.components.PinKeypad
import dev.riyadm.applock.ui.components.keypadDigits
import dev.riyadm.applock.ui.theme.AppLockTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lock screen activity used by the Shizuku, root and Usage Stats backends.
 * It can only be left by authenticating or by going to the home screen.
 */
class PasswordOverlayActivity : FragmentActivity() {
    private lateinit var appLockRepository: AppLockRepository
    private lateinit var biometricPrompt: BiometricPrompt

    private var lockedPackage by mutableStateOf("")
    private var appName by mutableStateOf("")
    private var session by mutableIntStateOf(0)
    private var biometricUsable by mutableStateOf(false)
    private var gate by mutableStateOf<PolicyUnlockGate?>(null)

    /** The policy as set, before [gate] adjusted it to the biometrics at hand. */
    private var configuredPolicy: AppLockPolicy? = null

    private var autoPromptPending = false
    private var isBiometricShowing = false
    private var isUnlocking = false
    private var lockUiShown = false

    /** The face check that comes before the fingerprint prompt is up; counts as the prompt. */
    private var checkingFace by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appLockRepository = applicationContext.appLockRepository()

        if (!readIntent(intent)) {
            Log.e(TAG, "No locked_package provided. Finishing.")
            finish()
            return
        }

        val createdAt = SystemClock.uptimeMillis()
        disableOpenTransition()
        enableEdgeToEdge()
        setupWindow()
        // Opaque shield in the lock screen colour; the theme gives the starting window the same.
        window.setBackgroundDrawable(LockShield.surfaceColor(this).toDrawable())

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })

        biometricPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            authenticationCallback
        )
        biometricUsable = isBiometricUsable()
        autoPromptPending = savedInstanceState == null && shouldAutoPrompt()

        // First frame: just the shield, so the window covers the app as early as possible.
        // The Compose lock screen is composed in the frame after that.
        LockShield.afterFirstFrame(window.decorView, ACTIVITY_ATTACH_FALLBACK_MS) { committed ->
            Log.d(
                TAG, "Shield frame ${if (committed) "committed" else "timed out"} after " +
                        "${SystemClock.uptimeMillis() - createdAt} ms"
            )
            if (!isFinishing && !isDestroyed) showLockUi(createdAt)
        }

        lifecycleScope.launch {
            appLockRepository.profiles.state.collect { onProfileChanged() }
        }
        lifecycleScope.launch {
            // Joining or leaving a trusted network can switch the fingerprint on or off.
            TrustedNetworkMonitor.biometricAllowed.collect { startOverIfPolicyChanged() }
        }
    }

    /** A schedule or a network can switch the profile while this lock screen is up. */
    private fun onProfileChanged() {
        if (isUnlocking || isFinishing) return
        if (LockConfig.get(this).isLocked(lockedPackage)) startOverIfPolicyChanged() else unlockAndFinish()
    }

    /**
     * Starts a new session when the app is to be unlocked in another way now. Returns whether it
     * did.
     *
     * A fingerprint prompt that is up ends first: its answer follows the old rules, so
     * [authenticationCallback] asks here before it counts.
     */
    private fun startOverIfPolicyChanged(): Boolean {
        if (isBiometricShowing || isUnlocking) return false
        val policy = appLockRepository.policyFor(lockedPackage)
        if (policy == configuredPolicy) return false
        if (policy.resolveOn(this) == gate?.policy) return false
        if (!readIntent(intent)) return false
        autoPromptPending = shouldAutoPrompt()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) runPendingAutoPrompt()
        return true
    }

    private fun showLockUi(createdAt: Long) {
        if (lockUiShown) return
        lockUiShown = true
        window.decorView.doOnPreDraw {
            Log.d(TAG, "Lock UI first frame after ${SystemClock.uptimeMillis() - createdAt} ms")
        }
        setContent {
            AppLockTheme {
                if (checkingFace) {
                    FaceCheckScreen(
                        appName = appName,
                        fallbackAlways = gate?.policy?.biometricFirst != true,
                        onAttempt = AppLockManager::reportBiometricAuthStarted,
                        onPassed = ::onFacePassed,
                        onFallback = ::onFaceCheckLeft
                    )
                    return@AppLockTheme
                }
                key(session) {
                    LockScreen(
                        spec = LockScreenSpec(
                            packageName = lockedPackage,
                            title = appName,
                            showBiometric = biometricUsable,
                            onBiometric = ::triggerBiometricPrompt,
                            onClose = ::goHome,
                            sessionKey = session,
                            gate = gate,
                            onSuccess = ::onCredentialVerified
                        )
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (readIntent(intent)) autoPromptPending = shouldAutoPrompt()
    }

    private fun readIntent(intent: Intent?): Boolean {
        val pkg = intent?.getStringExtra(EXTRA_LOCKED_PACKAGE) ?: return false
        // Asked again for the same app, the name is known already.
        if (pkg != lockedPackage) appName = ""
        lockedPackage = pkg
        isUnlocking = false
        endFaceCheck()
        // A new session starts with no factor passed; the policy is resolved once per session.
        val policy = appLockRepository.policyFor(pkg)
        configuredPolicy = policy
        gate = PolicyUnlockGate(policy.resolveOn(this))
        biometricUsable = isBiometricUsable()
        session++
        lifecycleScope.launch {
            val label = withContext(Dispatchers.IO) { loadAppLabel(pkg) }
            if (lockedPackage == pkg) appName = label
        }
        return true
    }

    /** An open animation would scale or fade the lock screen in over the locked app. */
    private fun disableOpenTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun setupWindow() {
        // No FLAG_KEEP_SCREEN_ON: a lock screen left alone should time out like any other screen.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) window.setHideOverlayWindows(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        setMaxBrightness(appLockRepository.shouldUseMaxBrightness())
    }

    /** The "maximum brightness" option only applies while the lock screen is in front. */
    private fun setMaxBrightness(enabled: Boolean) {
        val target = if (enabled) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
        else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window.attributes.screenBrightness == target) return
        window.attributes = window.attributes.apply { screenBrightness = target }
    }

    private fun isBiometricUsable(): Boolean = gate?.policy?.allowBiometric == true

    private fun shouldAutoPrompt(): Boolean = gate?.shouldAutoPromptBiometric == true

    private val authenticationCallback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            // Cancel, "Use PIN", lockout, dismissal: stay on the credential screen.
            isBiometricShowing = false
            AppLockManager.reportBiometricAuthFinished()
            Log.d(TAG, "Biometric error $errorCode: $errString")
            if (!startOverIfPolicyChanged()) gate?.onBiometricError(errorCode)
        }

        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            isBiometricShowing = false
            if (startOverIfPolicyChanged()) {
                AppLockManager.reportBiometricAuthFinished()
                return
            }
            val pkg = lockedPackage
            if (gate?.onBiometricSucceeded(appLockRepository, pkg) != true) {
                // Two-step: the credential is still required.
                AppLockManager.reportBiometricAuthFinished()
                return
            }
            AppLockManager.temporarilyUnlockAppWithBiometrics(pkg)
            unlockAndFinish()
        }
    }

    private fun triggerBiometricPrompt() {
        if (isBiometricShowing || isUnlocking || isFinishing || !biometricUsable) return
        if (gate?.isBiometricBlocked(appLockRepository.getRemainingLockoutMs()) == true) return
        isBiometricShowing = true
        AppLockManager.reportBiometricAuthStarted()
        if (gate?.needsFace == true) checkingFace = true else showBiometricPrompt()
    }

    private fun onFacePassed() {
        if (!checkingFace || isUnlocking || isFinishing) return
        endFaceCheck()
        if (startOverIfPolicyChanged()) return
        gate?.onFacePassed()
        triggerBiometricPrompt()
    }

    private fun onFaceCheckLeft(failed: Boolean) {
        if (!checkingFace) return
        endFaceCheck()
        if (startOverIfPolicyChanged()) return
        gate?.onBiometricError(
            if (failed) PolicyUnlockGate.ERROR_FACE_CHECK else BiometricPrompt.ERROR_NEGATIVE_BUTTON
        )
    }

    private fun endFaceCheck() {
        if (!checkingFace) return
        checkingFace = false
        isBiometricShowing = false
        AppLockManager.reportBiometricAuthFinished()
    }

    private fun showBiometricPrompt() {
        try {
            biometricPrompt.authenticate(
                buildBiometricPromptInfo(this, appName, credentialFallback = gate?.policy?.biometricFirst != true)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unable to show biometric prompt", e)
            isBiometricShowing = false
            AppLockManager.reportBiometricAuthFinished()
        }
    }

    /** Called by the lock screen only once the app's policy is satisfied. */
    private fun onCredentialVerified() {
        if (isUnlocking || gate?.isSatisfied == false) return
        AppLockManager.unlockApp(lockedPackage)
        unlockAndFinish()
    }

    private fun unlockAndFinish() {
        isUnlocking = true
        setMaxBrightness(false)
        finish()
    }

    /** Leaving without authenticating always goes home; finishing here would reveal the app. */
    private fun goHome() {
        if (isUnlocking) return
        setMaxBrightness(false)
        try {
            startActivity(homeIntent())
        } catch (e: Exception) {
            Log.e(TAG, "Unable to launch home", e)
        }
    }

    override fun onResume() {
        super.onResume()
        AppLockManager.isLockScreenShown.set(true)
        if (!isUnlocking) setMaxBrightness(appLockRepository.shouldUseMaxBrightness())
        biometricUsable = isBiometricUsable()
        runPendingAutoPrompt()
    }

    private fun runPendingAutoPrompt() {
        if (!autoPromptPending) return
        autoPromptPending = false
        window.decorView.post { triggerBiometricPrompt() }
    }

    override fun onPause() {
        super.onPause()
        if (!isChangingConfigurations && !isBiometricShowing) {
            setMaxBrightness(false)
            AppLockManager.isLockScreenShown.set(false)
        }
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        AppLockManager.isLockScreenShown.set(false)
        if (isBiometricShowing) {
            isBiometricShowing = false
            AppLockManager.reportBiometricAuthFinished()
        }
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isChangingConfigurations) return
        AppLockManager.isLockScreenShown.set(false)
        if (isBiometricShowing) AppLockManager.reportBiometricAuthFinished()
    }

    companion object {
        private const val TAG = "PasswordOverlayActivity"
        const val EXTRA_LOCKED_PACKAGE = "locked_package"

        // The activity window is only added after onResume, so allow more time than the overlay.
        private const val ACTIVITY_ATTACH_FALLBACK_MS = 250L
    }
}

@Composable
fun PinPasswordOverlayScreen(spec: LockScreenSpec, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val repository = remember { context.appLockRepository() }
    val controller = rememberUnlockController(spec.packageName, UnlockLogRepository.Method.PIN)
    val haptics = controller.haptics
    val scope = rememberCoroutineScope()

    val digits = remember(spec.sessionKey) { keypadDigits(repository.isScrambleKeypadEnabled()) }
    val autoUnlock = remember(spec.sessionKey) { repository.isAutoUnlockEnabled() }
    // Only the dots read the PIN during composition; the host and keypad don't recompose per digit.
    val pinState = remember(spec.sessionKey) { mutableStateOf("") }
    var pin by pinState
    val ready by remember(pinState) { derivedStateOf { pinState.value.length >= MIN_PIN_LENGTH } }
    var showError by remember { mutableStateOf(false) }
    var rejecting by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(controller.failureCount) {
        if (controller.failureCount == 0) return@LaunchedEffect
        showError = true
        rejecting = true
        try {
            shake.shake()
        } finally {
            // Typing during the shake already started a fresh PIN.
            if (rejecting) {
                rejecting = false
                pin = ""
            }
        }
    }
    if (autoUnlock) {
        LaunchedEffect(controller, pinState) {
            snapshotFlow { pinState.value }.collectLatest { value ->
                if (value.length >= MIN_PIN_LENGTH) {
                    delay(AUTO_UNLOCK_DEBOUNCE_MS)
                    controller.trySilently(value)
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    fun updatePin(value: String) {
        rejecting = false
        pin = value
        showError = false
        controller.onInputChanged(value)
    }

    val credentialVisible = spec.credentialVisible

    // The keypad gives haptics on touch down; hardware keys need none.
    val onDigit: (Int) -> Unit = { digit ->
        if (controller.canInput && credentialVisible) {
            val base = if (rejecting) "" else pin
            if (base.length < MAX_PIN_LENGTH) updatePin(base + digit)
        }
    }
    val onBackspace: () -> Unit = {
        if (controller.canInput && pin.isNotEmpty()) updatePin(if (rejecting) "" else pin.dropLast(1))
    }
    val onClear: () -> Unit = {
        if (controller.canInput && pin.isNotEmpty()) updatePin("")
    }
    val onSubmit: () -> Unit = submit@{
        if (!controller.canInput || rejecting || !credentialVisible) return@submit
        if (pin.length < MIN_PIN_LENGTH) {
            haptics.reject()
            scope.launch { shake.shake() }
        } else {
            controller.submit(pin)
        }
    }

    val hint = policyHint(spec, stringResource(R.string.lock_enter_pin), R.string.policy_lock_step_pin)
    val wrong = stringResource(R.string.lock_wrong_pin)

    LockScreenScaffold(
        spec = spec,
        controller = controller,
        modifier = modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val char = event.utf16CodePoint.toChar()
                when {
                    char in '0'..'9' -> onDigit(char - '0')
                    event.key == Key.Backspace -> onBackspace()
                    event.key == Key.Enter || event.key == Key.NumPadEnter -> onSubmit()
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
        status = { compact ->
            if (controller.isLockedOut) {
                LockoutIndicator(controller, compact, Modifier.padding(top = 8.dp))
            } else {
                LockStatusText(text = if (showError) wrong else hint, isError = showError)
                if (credentialVisible) {
                    Spacer(Modifier.height(if (compact) 8.dp else 20.dp))
                    PinDots(
                        length = pin.length,
                        isError = showError,
                        dotSize = if (compact) 14.dp else 16.dp,
                        modifier = Modifier
                            .shakeOffset(shake)
                            .padding(horizontal = 32.dp)
                    )
                }
            }
            if (spec.biometricVisible && credentialVisible) {
                Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
                BiometricButton(onClick = spec.onBiometric, compact = compact)
            }
        },
        input = input@{
            if (!credentialVisible) {
                BiometricFirstPanel(spec, controller)
                return@input
            }
            PinKeypad(
                digits = digits,
                enabled = controller.canInput,
                confirmReady = ready,
                busy = controller.isVerifying,
                onDigit = onDigit,
                onBackspace = onBackspace,
                onClear = onClear,
                onConfirm = onSubmit,
                modifier = Modifier.fillMaxSize()
            )
        }
    )
}

private const val AUTO_UNLOCK_DEBOUNCE_MS = 60L
