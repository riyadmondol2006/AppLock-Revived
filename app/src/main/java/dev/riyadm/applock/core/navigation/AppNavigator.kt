package dev.riyadm.applock.core.navigation

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.riyadm.applock.AppLockApplication
import dev.riyadm.applock.R
import dev.riyadm.applock.core.schedule.ScheduleProfileSwitcher
import dev.riyadm.applock.core.trusted.TrustedNetworkMonitor
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.LockProfilesState
import dev.riyadm.applock.features.antiuninstall.ui.AntiUninstallScreen
import dev.riyadm.applock.features.appintro.ui.AppIntroScreen
import dev.riyadm.applock.features.applist.ui.MainScreen
import dev.riyadm.applock.features.face.ui.FaceCheckScreen
import dev.riyadm.applock.features.face.ui.FaceSetupScreen
import dev.riyadm.applock.features.history.ui.UnlockHistoryScreen
import dev.riyadm.applock.features.lockscreen.domain.PolicyUnlockGate
import dev.riyadm.applock.features.lockscreen.domain.resolvedLockPolicy
import dev.riyadm.applock.features.profiles.ui.ProfilesScreen
import dev.riyadm.applock.features.intruder.ui.IntruderPhotosScreen
import dev.riyadm.applock.features.lockscreen.ui.LockScreen
import dev.riyadm.applock.features.lockscreen.ui.LockScreenSpec
import dev.riyadm.applock.features.lockscreen.ui.buildBiometricPromptInfo
import dev.riyadm.applock.features.recovery.ui.RecoveryCodeScreen
import dev.riyadm.applock.features.recovery.ui.RecoveryEntryScreen
import dev.riyadm.applock.features.setpassword.ui.CredentialSetupScreen
import dev.riyadm.applock.features.setpassword.ui.LockKind
import dev.riyadm.applock.features.setpassword.ui.AlphanumericSetPasswordScreen
import dev.riyadm.applock.features.setpassword.ui.PatternSetPasswordScreen
import dev.riyadm.applock.features.setpassword.ui.SetPasswordScreen
import dev.riyadm.applock.features.settings.ui.SettingsCategory
import dev.riyadm.applock.features.settings.ui.SettingsCategoryScreen
import dev.riyadm.applock.features.settings.ui.SettingsScreen
import dev.riyadm.applock.features.settings.ui.HideNotificationsAppsScreen
import dev.riyadm.applock.features.settings.ui.TrustedNetworksScreen
import dev.riyadm.applock.features.triggerexclusions.ui.TriggerExclusionsScreen
import dev.riyadm.applock.ui.components.SecureWindowEffect
import dev.riyadm.applock.ui.motion.ExpressiveMotion
import kotlinx.coroutines.delay

/** @param inAppLock opened here once the user has authenticated or set a new credential */
@Composable
fun AppNavHost(navController: NavHostController, startDestination: String, inAppLock: InAppLock) {
    val application = LocalContext.current.applicationContext as AppLockApplication

    // The lock doesn't slide in: the page it protects would stay in view beside it meanwhile.
    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = { if (isLockComingUp) EnterTransition.None else ExpressiveMotion.enter(this) },
        exitTransition = { if (isLockComingUp) ExitTransition.None else ExpressiveMotion.exit(this) },
        popEnterTransition = { if (isLockComingUp) EnterTransition.None else ExpressiveMotion.popEnter(this) },
        popExitTransition = { if (isLockComingUp) ExitTransition.None else ExpressiveMotion.popExit(this) },
    ) {
        composable(Screen.AppIntro.route) {
            AppIntroScreen(navController)
        }

        composable(Screen.SetPassword.route) {
            SetPasswordScreen(navController, isFirstTimeSetup = true)
        }

        composable(Screen.ChangePassword.route) {
            // One call for every lock type: the type can change while the screen is open, and with
            // a call for each the screen would start over then.
            CredentialSetupScreen(
                navController = navController,
                isFirstTimeSetup = false,
                initialKind = LockKind.fromPref(application.appLockRepository.getLockType())
            )
        }

        composable(Screen.SetPasswordPattern.route) {
            PatternSetPasswordScreen(navController, isFirstTimeSetup = true)
        }

        composable(Screen.SetPasswordAlphanumeric.route) {
            AlphanumericSetPasswordScreen(navController, isFirstTimeSetup = true)
        }

        composable(Screen.Main.route) {
            MainScreen(navController)
        }

        composable(Screen.PasswordOverlay.route) {
            InAppLockScreen(navController, inAppLock)
        }

        composable(Screen.Settings.route) {
            SettingsScreen(navController)
        }

        composable(
            Screen.SettingsCategory.route,
            arguments = listOf(navArgument(Screen.SettingsCategory.ARG) { type = NavType.StringType })
        ) { entry ->
            val category = SettingsCategory.fromId(entry.arguments?.getString(Screen.SettingsCategory.ARG))
            if (category != null) SettingsCategoryScreen(navController, category)
        }

        composable(Screen.TriggerExclusions.route) {
            TriggerExclusionsScreen(navController)
        }

        composable(Screen.AntiUninstall.route) {
            AntiUninstallScreen(navController)
        }

        composable(Screen.UnlockHistory.route) {
            UnlockHistoryScreen(navController)
        }

        composable(Screen.Profiles.route) {
            ProfilesScreen(navController)
        }

        composable(
            Screen.TrustedNetworks.pattern,
            arguments = listOf(
                navArgument(Screen.TrustedNetworks.ARG_TAB) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            TrustedNetworksScreen(navController, entry.arguments?.getString(Screen.TrustedNetworks.ARG_TAB))
        }

        composable(Screen.FaceSetup.route) {
            FaceSetupScreen(navController)
        }

        composable(Screen.IntruderPhotos.route) {
            IntruderPhotosScreen(navController)
        }

        composable(Screen.HideNotificationsApps.route) {
            HideNotificationsAppsScreen(navController)
        }

        composable(Screen.RecoverCredential.route) {
            RecoveryEntryScreen(
                navController = navController,
                onRecovered = {
                    // The code may still be checked when the user has already gone back.
                    if (navController.currentDestination?.route == Screen.RecoverCredential.route) {
                        inAppLock.allowReset()
                        // Back from the reset screen returns to the lock screen, never past it.
                        navController.navigate(Screen.ResetCredential.route) {
                            popUpTo(Screen.RecoverCredential.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(Screen.ResetCredential.route) {
            CredentialSetupScreen(
                navController = navController,
                isFirstTimeSetup = false,
                initialKind = LockKind.fromPref(application.appLockRepository.getLockType()),
                recovery = true,
                onRecoveryDone = inAppLock::unlock
            )
        }

        composable(Screen.RecoveryCode.route) {
            RecoveryCodeScreen(navController)
        }
    }
}

private val AnimatedContentTransitionScope<NavBackStackEntry>.isLockComingUp: Boolean
    get() = targetState.destination.route == Screen.PasswordOverlay.route

fun NavController.finishPasswordSetup(isFirstTimeSetup: Boolean) {
    if (isFirstTimeSetup) {
        navigate(Screen.Main.route) {
            popUpTo(Screen.AppIntro.route) {
                inclusive = true
            }
            launchSingleTop = true
        }
    } else {
        navigate(Screen.Main.route) {
            popUpTo(Screen.Main.route) {
                inclusive = false
            }
            launchSingleTop = true
        }
    }
}

@Composable
private fun InAppLockScreen(navController: NavHostController, inAppLock: InAppLock) {
    val activity = LocalActivity.current as FragmentActivity
    val repository = remember { activity.appLockRepository() }

    // Back on the lock screen leaves the app; it must never pop to the protected screens.
    BackHandler { activity.finish() }

    SecureWindowEffect()

    // A schedule or a network can switch the profile while the lock is up, or the fingerprint on
    // and off, and with it how App Lock is unlocked. The lock starts over then: with a new gate,
    // and nothing entered so far.
    val profiles by repository.profiles.state.collectAsStateWithLifecycle()
    val biometricAllowed by TrustedNetworkMonitor.biometricAllowed.collectAsStateWithLifecycle()
    val unlockMethod = unlockMethod(profiles, biometricAllowed)
    val firstUnlockMethod = remember { unlockMethod }
    key(unlockMethod) {
        InAppLockContent(
            activity = activity,
            repository = repository,
            navController = navController,
            inAppLock = inAppLock,
            unlockMethod = unlockMethod,
            replacesOther = unlockMethod != firstUnlockMethod
        )
    }
}

/** What decides how App Lock itself is unlocked. */
private fun unlockMethod(profiles: LockProfilesState, biometricAllowed: Boolean): String =
    "${profiles.active.id}/${profiles.active.securityLevel.name}/$biometricAllowed"

/**
 * The lock screen for one [unlockMethod].
 *
 * @param replacesOther the profile was switched while the lock was already up
 */
@Composable
private fun InAppLockContent(
    activity: FragmentActivity,
    repository: AppLockRepository,
    navController: NavHostController,
    inAppLock: InAppLock,
    unlockMethod: String,
    replacesOther: Boolean
) {
    val gate = remember { PolicyUnlockGate(activity.resolvedLockPolicy(activity.packageName)) }
    val biometricUsable = gate.policy.allowBiometric
    var autoPrompted by rememberSaveable { mutableStateOf(false) }
    // Asked for every result, straight from the repository: a prompt outlives this screen, and
    // the screen itself only hears of a switch with the next frame.
    val isCurrent = remember {
        {
            unlockMethod(repository.profiles.state.value, TrustedNetworkMonitor.biometricAllowed.value) == unlockMethod
        }
    }
    val onSuccess = remember(navController) {
        { if (isCurrent()) handleAuthenticationSuccess(navController, inAppLock) }
    }
    val shownPrompt = remember { mutableStateOf<BiometricPrompt?>(null) }
    var checkingFace by remember { mutableStateOf(false) }
    val onBiometric: () -> Unit = remember(activity, gate) {
        {
            if (gate.needsFace) {
                if (!gate.isBiometricBlocked(repository.getRemainingLockoutMs())) checkingFace = true
            } else {
                shownPrompt.value = showInAppBiometricPrompt(activity, repository, gate, isCurrent, onSuccess)
            }
        }
    }
    // Only App Lock's own lock screen offers recovery; other apps' lock screens never do.
    val hasRecoveryCode = remember { repository.hasRecoveryCode() }
    val onForgotCredential = remember(navController) {
        {
            if (navController.currentDestination?.route == Screen.PasswordOverlay.route) {
                navController.navigate(Screen.RecoverCredential.route) { launchSingleTop = true }
            }
        }
    }

    DisposableEffect(Unit) {
        // Only after a switch: a prompt stays up over a rotation.
        onDispose { if (!isCurrent()) shownPrompt.value?.cancelAuthentication() }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        if (autoPrompted || !gate.shouldAutoPromptBiometric) return@LaunchedEffect
        // The system takes a moment to end the prompt of the old method, and would end a new one
        // that is started before that along with it.
        if (replacesOther) delay(PROMPT_SWITCH_DELAY_MS)
        // Not while the app is in the background or the lock is still coming up.
        lifecycleOwner.withResumed {
            autoPrompted = true
            onBiometric()
        }
    }

    if (checkingFace) {
        FaceCheckScreen(
            appName = stringResource(R.string.app_name),
            fallbackAlways = !gate.policy.biometricFirst,
            onPassed = {
                checkingFace = false
                gate.onFacePassed()
                onBiometric()
            },
            onFallback = { failed ->
                checkingFace = false
                gate.onBiometricError(
                    if (failed) PolicyUnlockGate.ERROR_FACE_CHECK else BiometricPrompt.ERROR_NEGATIVE_BUTTON
                )
            }
        )
        return
    }

    LockScreen(
        spec = LockScreenSpec(
            packageName = activity.packageName,
            title = stringResource(R.string.app_name),
            showBiometric = biometricUsable,
            onBiometric = onBiometric,
            gate = gate,
            onForgotCredential = onForgotCredential.takeIf { hasRecoveryCode },
            onSuccess = onSuccess
        )
    )
}

/**
 * Shows the fingerprint prompt for [gate]. Its result only counts while [isCurrent] holds.
 * Returns the prompt, to cancel it, or null if none was shown.
 */
private fun showInAppBiometricPrompt(
    activity: FragmentActivity,
    repository: AppLockRepository,
    gate: PolicyUnlockGate,
    isCurrent: () -> Boolean,
    onSuccess: () -> Unit
): BiometricPrompt? {
    if (gate.isBiometricBlocked(repository.getRemainingLockoutMs())) return null
    return try {
        val biometricPrompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    Log.w(TAG, "Biometric authentication error: $errString ($errorCode)")
                    gate.onBiometricError(errorCode)
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    LogUtils.d(TAG, "Biometric authentication succeeded")
                    if (!isCurrent()) return
                    if (gate.onBiometricSucceeded(repository, activity.packageName)) onSuccess()
                }
            }
        )
        biometricPrompt.authenticate(
            buildBiometricPromptInfo(
                activity,
                activity.getString(R.string.app_name),
                credentialFallback = !gate.policy.biometricFirst
            )
        )
        biometricPrompt
    } catch (e: Exception) {
        Log.e(TAG, "Error during biometric authentication", e)
        null
    }
}

private fun handleAuthenticationSuccess(navController: NavHostController, inAppLock: InAppLock) {
    // Biometric and credential success can race; only leave the lock screen once.
    if (navController.currentDestination?.route != Screen.PasswordOverlay.route) return
    // Before leaving, or the lock would be put back over the next screen.
    inAppLock.unlock()
    // Whoever gets here may change the schedules, so a clock set by hand is theirs to trust.
    ScheduleProfileSwitcher.trustClock(navController.context)
    if (navController.previousBackStackEntry != null) {
        navController.popBackStack()
    } else {
        navigateToMain(navController)
    }
}

private fun navigateToMain(navController: NavHostController) {
    navController.navigate(Screen.Main.route) {
        popUpTo(Screen.PasswordOverlay.route) { inclusive = true }
    }
}

private const val TAG = "AppNavHost"

/** Pause between cancelling a fingerprint prompt and showing the next one. */
private const val PROMPT_SWITCH_DELAY_MS = 600L
