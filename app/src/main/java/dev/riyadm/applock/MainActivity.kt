package dev.riyadm.applock

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dev.riyadm.applock.core.navigation.AppNavHost
import dev.riyadm.applock.core.navigation.InAppLock
import dev.riyadm.applock.core.navigation.NavigationManager
import dev.riyadm.applock.core.navigation.Screen
import dev.riyadm.applock.core.systemlock.HostedPickerTracker
import dev.riyadm.applock.core.systemlock.SystemComponents
import dev.riyadm.applock.core.update.UpdateChecker
import dev.riyadm.applock.core.update.UpdateInfo
import dev.riyadm.applock.core.update.UpdateNotifier
import dev.riyadm.applock.features.settings.ui.SettingsCategory
import dev.riyadm.applock.services.lockClock
import dev.riyadm.applock.ui.components.UpdateDialog
import dev.riyadm.applock.ui.theme.AppLockTheme

class MainActivity : FragmentActivity() {

    private lateinit var navigationManager: NavigationManager
    /** A screen to open once the user is past the in-app lock screen (notification, tile). */
    private val requestedRoute = mutableStateOf<String?>(null)
    private val forceUpdateCheck = mutableStateOf(false)
    private val resumeCount = mutableIntStateOf(0)

    /** The last pause was the start of a configuration change (rotation, fold, dark mode). */
    private var pausedForConfigChange = false

    /** This instance replaces one that was on screen when the configuration changed. */
    private var resumingAfterConfigChange = false

    private lateinit var inAppLock: InAppLock

    /** The controller of the screens on display; null until they are composed. */
    private var navController: NavHostController? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** The touch under way began on, or reached, a screen the lock is about to cover. */
    private var swallowingTouch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        resumingAfterConfigChange = isFreshConfigChange(
            savedAt = savedInstanceState?.getLong(STATE_CONFIG_CHANGE_AT, 0L) ?: 0L,
            now = SystemClock.elapsedRealtime()
        )
        inAppLock = if (savedInstanceState != null && resumingAfterConfigChange) {
            InAppLock(
                isLocked = savedInstanceState.getBoolean(STATE_LOCKED, true),
                isResetAllowed = savedInstanceState.getBoolean(STATE_RESET_ALLOWED, false)
            )
        } else {
            InAppLock(isLocked = isCredentialSet())
        }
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
                    startDestination = startDestination,
                    inAppLock = inAppLock
                )

                DisposableEffect(navController) {
                    val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
                        onDestinationChanged(navController, destination.route)
                    }
                    this@MainActivity.navController = navController
                    navController.addOnDestinationChangedListener(listener)
                    onDispose {
                        navController.removeOnDestinationChangedListener(listener)
                        this@MainActivity.navController = null
                    }
                }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    handleOnResume(navController)
                    resumeCount.intValue++
                }

                UpdateCheckHost(navController)
                RequestedRouteHost(navController)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        pausedForConfigChange = false
        updateRecentsScreenshot()
    }

    override fun onPause() {
        // Only a change that starts while the app is in front counts: an activity that is
        // recreated in the background was left by the user and must lock again.
        pausedForConfigChange = isChangingConfigurations
        // The credential may have been created since the last resume (first setup).
        updateRecentsScreenshot()
        super.onPause()
    }

    override fun onStop() {
        // Recreated but gone again before it was shown: the next resume is a real return.
        resumingAfterConfigChange = false
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (pausedForConfigChange && isChangingConfigurations) {
            outState.putLong(STATE_CONFIG_CHANGE_AT, SystemClock.elapsedRealtime())
            outState.putBoolean(STATE_LOCKED, inAppLock.isLocked)
            outState.putBoolean(STATE_RESET_ALLOWED, inAppLock.isResetAllowed)
        }
    }

    /**
     * Drops touches while the lock is closed but not settled on screen yet. Until then they would
     * reach the screen it is about to cover, and flip a switch there or open a page.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val isNewTouch = event.actionMasked == MotionEvent.ACTION_DOWN
        if (isNewTouch) swallowingTouch = false
        if (!swallowingTouch && isLockComingUp()) {
            swallowingTouch = true
            // The screen below has seen the start of this touch: take it back, or lifting the
            // finger would still count as a click there.
            if (!isNewTouch) {
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
        }
        return swallowingTouch || super.dispatchTouchEvent(event)
    }

    /** Whether something other than the lock can still be seen or touched although it is closed. */
    private fun isLockComingUp(): Boolean {
        if (!inAppLock.isLocked) return false
        val entry = navController?.currentBackStackEntry ?: return false
        val route = entry.destination.route
        if (inAppLock.mustCover(route)) return true
        // A screen is only resumed once its transition is over and nothing else is shown. It isn't
        // either while the whole activity is paused, beside another app in split screen; the lock
        // has long been up then.
        return route == Screen.PasswordOverlay.route &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                !entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    }

    /**
     * Keeps the app list, unlock history and settings out of the Recents preview once a credential
     * protects them. Screenshots taken by the user still work, unlike with FLAG_SECURE.
     */
    private fun updateRecentsScreenshot() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!isCredentialSet())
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
            HostedPickerTracker.markLaunched(lockClock())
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
            if (inAppLock.isLocked || current in INITIAL_SETUP_ROUTES) return@LaunchedEffect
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

    private fun onDestinationChanged(navController: NavHostController, route: String?) {
        // Also after Back from the recovery screens, or from a page that was unlocked before.
        if (route == Screen.PasswordOverlay.route) inAppLock.lock()
        if (!inAppLock.mustCover(route)) return
        // Not from inside this callback: the controller is still telling its observers about this
        // screen and would leave them with it as the current one. In front of the queue, so that
        // nothing else gets a turn first.
        mainHandler.postAtFrontOfQueue { coverWithLock(navController) }
    }

    /** A page got past the closed lock (Back, or a tap while the lock came up): cover it again. */
    private fun coverWithLock(navController: NavHostController) {
        if (isDestroyed || !inAppLock.mustCover(navController.currentDestination?.route)) return
        // Going back to a lock further down also drops the page that was opened on top of it.
        if (!navController.popBackStack(Screen.PasswordOverlay.route, inclusive = false)) {
            navController.navigate(Screen.PasswordOverlay.route) { launchSingleTop = true }
        }
    }

    private fun handleOnResume(navController: NavHostController) {
        val currentRoute = navController.currentDestination?.route

        // The user never left: the screen was only rebuilt for a rotation, a fold, a resize or a
        // theme change. Asking for the PIN again there would lock on every rotation.
        if (resumingAfterConfigChange) {
            resumingAfterConfigChange = false
            if (currentRoute != null && !inAppLock.mustCover(currentRoute)) return
        }

        if (currentRoute == null) {
            // Nothing left on the back stack (e.g. a screen popped once too often): show the lock
            // screen instead of an empty window that only a force-stop would clear.
            if (isCredentialSet()) {
                inAppLock.lock()
                runCatching {
                    navController.navigate(Screen.PasswordOverlay.route) { launchSingleTop = true }
                }
            }
            return
        }

        // The recovery code screen asks for a secret itself and shows nothing protected; keeping
        // it on resume lets the code be fetched from a password manager in another app.
        if (currentRoute in InAppLock.PRE_AUTH_ROUTES) {
            inAppLock.lock()
            return
        }

        val isInitialSetup = navigationManager.shouldSkipPasswordCheck(currentRoute) ||
                currentRoute in INITIAL_SETUP_ROUTES
        if (isInitialSetup && !isCredentialSet()) return

        inAppLock.lock()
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

        private const val STATE_CONFIG_CHANGE_AT = "config_change_at"
        private const val STATE_LOCKED = "in_app_locked"
        private const val STATE_RESET_ALLOWED = "in_app_reset_allowed"

        /** Longest a recreation for a configuration change may take and still skip the lock. */
        private const val CONFIG_CHANGE_WINDOW_MS = 10_000L

        /**
         * Whether an instance created at [now] directly follows a configuration change saved at
         * [savedAt] (both `elapsedRealtime`, 0 for none). Saved state that is restored later, or
         * after a reboot, never counts.
         */
        internal fun isFreshConfigChange(savedAt: Long, now: Long): Boolean =
            savedAt > 0L && now >= savedAt && now - savedAt <= CONFIG_CHANGE_WINDOW_MS

        private val INITIAL_SETUP_ROUTES = setOf(
            Screen.AppIntro.route,
            Screen.SetPassword.route,
            Screen.SetPasswordPattern.route,
            Screen.SetPasswordAlphanumeric.route
        )

        private val UPDATE_DIALOG_ROUTES = setOf(
            Screen.Main.route,
            Screen.Settings.route
        )
    }
}
