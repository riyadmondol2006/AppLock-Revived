package dev.riyadm.applock.core.navigation

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.riyadm.applock.AppLockApplication
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.PreferencesRepository
import dev.riyadm.applock.features.antiuninstall.ui.AntiUninstallScreen
import dev.riyadm.applock.features.appintro.ui.AppIntroScreen
import dev.riyadm.applock.features.applist.ui.MainScreen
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

@Composable
fun AppNavHost(navController: NavHostController, startDestination: String) {
    val application = LocalContext.current.applicationContext as AppLockApplication

    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = ExpressiveMotion.enter,
        exitTransition = ExpressiveMotion.exit,
        popEnterTransition = ExpressiveMotion.popEnter,
        popExitTransition = ExpressiveMotion.popExit,
    ) {
        composable(Screen.AppIntro.route) {
            AppIntroScreen(navController)
        }

        composable(Screen.SetPassword.route) {
            SetPasswordScreen(navController, isFirstTimeSetup = true)
        }

        composable(Screen.ChangePassword.route) {
            when (application.appLockRepository.getLockType()) {
                PreferencesRepository.LOCK_TYPE_PATTERN -> {
                    PatternSetPasswordScreen(navController, false)
                }
                PreferencesRepository.LOCK_TYPE_PASSWORD -> {
                    AlphanumericSetPasswordScreen(navController, false)
                }
                else -> {
                    SetPasswordScreen(navController, isFirstTimeSetup = false)
                }
            }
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
            InAppLockScreen(navController)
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
                    // Back from the reset screen returns to the lock screen, never past it.
                    navController.navigate(Screen.ResetCredential.route) {
                        popUpTo(Screen.RecoverCredential.route) { inclusive = true }
                    }
                }
            )
        }

        composable(Screen.ResetCredential.route) {
            CredentialSetupScreen(
                navController = navController,
                isFirstTimeSetup = false,
                initialKind = LockKind.fromPref(application.appLockRepository.getLockType()),
                recovery = true
            )
        }

        composable(Screen.RecoveryCode.route) {
            RecoveryCodeScreen(navController)
        }
    }
}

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
private fun InAppLockScreen(navController: NavHostController) {
    val activity = LocalActivity.current as FragmentActivity
    val repository = remember { activity.appLockRepository() }
    val gate = remember { PolicyUnlockGate(activity.resolvedLockPolicy(activity.packageName)) }
    val biometricUsable = gate.policy.allowBiometric
    var autoPrompted by rememberSaveable { mutableStateOf(false) }
    val onSuccess = remember(navController) { { handleAuthenticationSuccess(navController) } }
    val onBiometric = remember(activity, gate) {
        { showInAppBiometricPrompt(activity, repository, gate, onSuccess) }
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

    // Back on the lock screen leaves the app; it must never pop to the protected screens.
    BackHandler { activity.finish() }

    SecureWindowEffect()

    LaunchedEffect(Unit) {
        if (!autoPrompted && gate.shouldAutoPromptBiometric) {
            autoPrompted = true
            onBiometric()
        }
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

private fun showInAppBiometricPrompt(
    activity: FragmentActivity,
    repository: AppLockRepository,
    gate: PolicyUnlockGate,
    onSuccess: () -> Unit
) {
    if (gate.isBiometricBlocked(repository.getRemainingLockoutMs())) return
    try {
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
    } catch (e: Exception) {
        Log.e(TAG, "Error during biometric authentication", e)
    }
}

private fun handleAuthenticationSuccess(navController: NavHostController) {
    // Biometric and credential success can race; only leave the lock screen once.
    if (navController.currentDestination?.route != Screen.PasswordOverlay.route) return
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
