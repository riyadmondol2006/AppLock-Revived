package dev.riyadm.applock.services

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.riyadm.applock.core.pause.ProtectionPause
import dev.riyadm.applock.core.systemlock.SystemComponents
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.data.repository.LockedAppsRepository
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The settings every lock decision reads, kept in memory for the hot paths (accessibility
 * events, polling ticks), which used to copy the locked-apps set and re-parse settings each time.
 *
 * The locked-apps set is read straight from SharedPreferences without a copy. SharedPreferences
 * stores a new set on every edit and never mutates a stored one, so the read is always current
 * and allocation-free; callers must not modify it. Protection, backend and anti-uninstall are
 * cached and refreshed by a change listener, which also tells the polling backends to resume or
 * pause. All writes happen in this process, so the listener sees every change.
 *
 * "Locked" also covers the system components the user opted into (photo / file pickers, the
 * quick settings panel and uninstall dialogs, see [SystemComponents]); they are global, not part
 * of any lock profile.
 *
 * A timed pause ([ProtectionPause]) counts as protection off. Its end is checked against the
 * clock on every read, so it is on time even when the callback posted for it runs late (the
 * main looper doesn't run in deep sleep); the callback then tells the listeners.
 */
internal class LockConfig(
    context: Context,
    private val repository: AppLockRepository,
    private val onPauseExpired: () -> Unit = { ProtectionPause.onExpired(context.applicationContext) },
) : SharedPreferences.OnSharedPreferenceChangeListener {

    private val lockedAppsPrefs: SharedPreferences =
        context.getSharedPreferences(LockedAppsRepository.PREFS_NAME, Context.MODE_PRIVATE)
    private val settingsPrefs: SharedPreferences =
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var protectSetting: Boolean = true

    /** elapsedRealtime at which the running pause ends; 0 when there is none. */
    @Volatile
    private var pausedUntilElapsed: Long = 0L

    /** Protection is switched on and no timed pause is running. */
    val protectEnabled: Boolean
        get() = protectSetting && !isPaused()

    @Volatile
    var backend: BackendImplementation = BackendImplementation.ACCESSIBILITY
        private set

    @Volatile
    var antiUninstallEnabled: Boolean = false
        private set

    @Volatile
    var lockSystemPickers: Boolean = false
        private set

    @Volatile
    var lockQuickSettings: Boolean = false
        private set

    @Volatile
    var lockUninstall: Boolean = false
        private set

    /** Cover the previews of locked apps on the Recents screen (needs the accessibility service). */
    @Volatile
    var hideInRecents: Boolean = true
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pauseExpiry = Runnable { onPauseExpired() }

    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    // This object is the listener itself. SharedPreferences only keeps weak references, and a
    // separate listener in a field that is never read is removed by R8 in release builds: the
    // next garbage collection then ended all updates.
    init {
        reload()
        lockedAppsPrefs.registerOnSharedPreferenceChangeListener(this)
        settingsPrefs.registerOnSharedPreferenceChangeListener(this)
    }

    override fun onSharedPreferenceChanged(preferences: SharedPreferences?, key: String?) {
        reload()
        listeners.forEach { it() }
    }

    /** The active profile's locked apps. Read-only; never modify the returned set. */
    fun lockedApps(): Set<String> =
        lockedAppsPrefs.getStringSet(LockedAppsRepository.KEY_LOCKED_APPS, null) ?: emptySet()

    fun isLocked(packageName: String): Boolean =
        packageName in lockedApps() || isSystemComponentLocked(packageName)

    /** True when [packageName] is a system component the user chose to lock (see [SystemComponents]). */
    fun isSystemComponentLocked(packageName: String): Boolean = SystemComponents.isGuarded(
        packageName,
        lockPickers = lockSystemPickers,
        lockQuickSettings = lockQuickSettings,
        accessibilityBackend = backend == BackendImplementation.ACCESSIBILITY,
        lockUninstall = lockUninstall
    )

    /** True while a timed pause runs (see [ProtectionPause]). */
    fun isPaused(): Boolean {
        val until = pausedUntilElapsed
        return until != 0L && SystemClock.elapsedRealtime() < until
    }

    /**
     * Whether polling backends have anything to watch for. The quick settings and uninstall
     * guards are not counted: only the accessibility backend can see them, and it doesn't poll.
     */
    fun hasLockedApps(): Boolean = lockSystemPickers || lockedApps().isNotEmpty()

    /** [listener] runs on the main thread after any lock setting changed. */
    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun reload() {
        protectSetting = repository.isProtectEnabled()
        backend = repository.getBackendImplementation()
        antiUninstallEnabled = repository.isAntiUninstallEnabled()
        lockSystemPickers = repository.isLockSystemPickersEnabled()
        lockQuickSettings = repository.isLockQuickSettingsEnabled()
        lockUninstall = repository.isLockUninstallEnabled()
        hideInRecents = repository.isHideInRecentsEnabled()
        reloadPause()
    }

    private fun reloadPause() {
        val remaining = repository.getProtectionPauseRemainingMs()
        pausedUntilElapsed = if (remaining > 0L) SystemClock.elapsedRealtime() + remaining else 0L
        mainHandler.removeCallbacks(pauseExpiry)
        if (remaining > 0L) mainHandler.postDelayed(pauseExpiry, remaining)
    }

    companion object {
        /** The file [dev.riyadm.applock.data.repository.PreferencesRepository] keeps settings in. */
        internal const val SETTINGS_PREFS_NAME = "app_lock_settings"

        @Volatile
        private var instance: LockConfig? = null

        fun get(context: Context): LockConfig = instance ?: synchronized(this) {
            instance ?: LockConfig(
                context.applicationContext,
                context.applicationContext.appLockRepository()
            ).also { instance = it }
        }
    }
}
