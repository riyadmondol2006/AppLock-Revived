package dev.riyadm.applock

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.riyadm.applock.core.navigation.AppNavHost
import dev.riyadm.applock.core.navigation.NavigationManager
import dev.riyadm.applock.core.navigation.Screen
import dev.riyadm.applock.core.systemlock.HostedPickerTracker
import dev.riyadm.applock.core.systemlock.SystemComponents
import dev.riyadm.applock.core.update.UpdateChecker
import dev.riyadm.applock.core.update.UpdateInfo
import dev.riyadm.applock.core.update.UpdateNotifier
import dev.riyadm.applock.features.settings.ui.SettingsCategory
import dev.riyadm.applock.ui.components.UpdateDialog
import dev.riyadm.applock.ui.theme.AppLockTheme

class MainActivity : FragmentActivity() {

    private lateinit var navigationManager: NavigationManager
    /** A screen to open once the user is past the in-app lock screen (notification, tile). */
    private val requestedRoute = mutableStateOf<String?>(null)
    private val forceUpdateCheck = mutableStateOf(false)
    private val resumeCount = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            readRequestedRouteExtras(intent)
            readCheckUpdateExtra(intent)
        }

        navigationManager = NavigationManager(this)

        setContent {
            AppLockTheme {
                val navController = rememberNavController()
                val startDestination = navigationManager.determineStartDestination()

                AppNavHost(
                    navController = navController,
                    startDestination = startDestination
                )

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    handleOnResume(navController)
                    resumeCount.intValue++
                }

                UpdateCheckHost(navController)
                RequestedRouteHost(navController)
            }
        }
    }

    /**
     * Every file / photo pick AppLock starts (backup import and export) goes through here. The
     * system picker that opens is hosted by AppLock, so "lock system components" must let it
     * through instead of asking for the PIN in the middle of the user's own backup.
     */
    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (SystemComponents.isPickerAction(intent.action)) {
            HostedPickerTracker.markLaunched(System.currentTimeMillis())
        }
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readRequestedRouteExtras(intent)
        readCheckUpdateExtra(intent)
    }

    private fun readCheckUpdateExtra(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_CHECK_UPDATE, false) == true) {
            intent.removeExtra(EXTRA_CHECK_UPDATE)
            forceUpdateCheck.value = true
        }
    }

    private fun readRequestedRouteExtras(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_PROFILES, false) == true) {
            intent.removeExtra(EXTRA_OPEN_PROFILES)
            requestedRoute.value = Screen.Profiles.route
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_BACKEND_SETTINGS, false) == true) {
            intent.removeExtra(EXTRA_OPEN_BACKEND_SETTINGS)
            requestedRoute.value = Screen.SettingsCategory.route(SettingsCategory.System.id)
        }
    }

    /**
     * Opens the screen requested by the Quick Settings tile (profile switcher) or the protection
     * watchdog notification (backend settings) once the user is past the in-app lock screen.
     * Every resume puts the lock screen on top, so this never skips it.
     */
    @Composable
    private fun RequestedRouteHost(navController: NavHostController) {
        val backStackEntry by navController.currentBackStackEntryAsState()
        val route = backStackEntry?.destination?.route
        val requested by requestedRoute
        LaunchedEffect(requested, route) {
            // Re-read the destination right before navigating: the lock screen may have been
            // pushed since this effect was scheduled, and nothing may ever be put on top of it.
            val current = navController.currentDestination?.route
            val target = requested
            if (target == null || current == null) return@LaunchedEffect
            if (current in PRE_AUTH_ROUTES || current in INITIAL_SETUP_ROUTES) return@LaunchedEffect
            requestedRoute.value = null
            // A settings category's route is a pattern; compare the concrete path.
            val currentPath = backStackEntry?.arguments?.getString(Screen.SettingsCategory.ARG)
                ?.let(Screen.SettingsCategory::route) ?: current
            if (currentPath != target) {
                navController.navigate(target) { launchSingleTop = true }
            }
        }
    }

    /**
     * Checks for a new release every time the app comes back to the front (the checker itself
     * limits this to once an hour), and right away when opened from the update notification.
     * The dialog only ever appears on the home or settings screen, never over the lock screen.
     */
    @Composable
    private fun UpdateCheckHost(navController: NavHostController) {
        val context = LocalContext.current
        val backStackEntry by navController.currentBackStackEntryAsState()
        val canShowUpdate = backStackEntry?.destination?.route in UPDATE_DIALOG_ROUTES
        val resumes by resumeCount
        val forced by forceUpdateCheck

        var pendingUpdate by rememberSaveable(stateSaver = UpdateInfo.Saver) {
            mutableStateOf<UpdateInfo?>(null)
        }

        LaunchedEffect(canShowUpdate, resumes, forced) {
            if (!canShowUpdate || pendingUpdate != null) return@LaunchedEffect
            val force = forced
            forceUpdateCheck.value = false
            val info = UpdateChecker.check(context, force = force)
            if (info != null) {
                UpdateNotifier.cancel(context)
                pendingUpdate = info
            }
        }

        val update = pendingUpdate
        if (update != null && canShowUpdate) {
            UpdateDialog(
                updateInfo = update,
                onDismiss = { pendingUpdate = null }
            )
        }
    }

    private fun handleOnResume(navController: NavHostController) {
        val currentRoute = navController.currentDestination?.route
        if (currentRoute == null) {
            // Nothing left on the back stack (e.g. a screen popped once too often): show the lock
            // screen instead of an empty window that only a force-stop would clear.
            if (isCredentialSet()) {
                runCatching {
                    navController.navigate(Screen.PasswordOverlay.route) { launchSingleTop = true }
                }
            }
            return
        }

        // The recovery code screen asks for a secret itself and shows nothing protected; keeping
        // it on resume lets the code be fetched from a password manager in another app.
        if (currentRoute in PRE_AUTH_ROUTES) return

        val isInitialSetup = navigationManager.shouldSkipPasswordCheck(currentRoute) ||
                currentRoute in INITIAL_SETUP_ROUTES
        if (isInitialSetup && !isCredentialSet()) return

        navController.navigate(Screen.PasswordOverlay.route) {
            launchSingleTop = true
        }
    }

    private fun isCredentialSet(): Boolean {
        val repository = (applicationContext as AppLockApplication).appLockRepository
        return repository.getPassword() != null || repository.getPattern() != null
    }

    companion object {
        const val EXTRA_OPEN_PROFILES = "dev.riyadm.applock.extra.OPEN_PROFILES"
        const val EXTRA_CHECK_UPDATE = "dev.riyadm.applock.extra.CHECK_UPDATE"
        const val EXTRA_OPEN_BACKEND_SETTINGS = "dev.riyadm.applock.extra.OPEN_BACKEND_SETTINGS"

        private val INITIAL_SETUP_ROUTES = setOf(
            Screen.AppIntro.route,
            Screen.SetPassword.route,
            Screen.SetPasswordPattern.route,
            Screen.SetPasswordAlphanumeric.route
        )

        /** Screens shown before authentication; nothing may ever be put on top of them. */
        private val PRE_AUTH_ROUTES = setOf(
            Screen.PasswordOverlay.route,
            Screen.RecoverCredential.route
        )

        private val UPDATE_DIALOG_ROUTES = setOf(
            Screen.Main.route,
            Screen.Settings.route
        )
    }
}
