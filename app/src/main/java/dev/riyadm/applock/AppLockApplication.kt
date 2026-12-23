package dev.riyadm.applock

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import dev.riyadm.applock.core.schedule.ScheduleProfileSwitcher
import dev.riyadm.applock.core.update.UpdateCheckJobService
import dev.riyadm.applock.core.utils.LogUtils
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.features.intruder.data.IntruderPhotoStore
import dev.riyadm.applock.services.watchdog.ProtectionWatchdog
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.sui.Sui
import kotlin.concurrent.thread

class AppLockApplication : Application() {

    lateinit var appLockRepository: AppLockRepository
        private set

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        initializeHiddenApiBypass()
    }

    override fun onCreate() {
        super.onCreate()
        initializeComponents()
        dev.riyadm.applock.features.hardening.Hardening.onAppCreate(this)
        UpdateCheckJobService.sync(this, appLockRepository.isUpdateCheckEnabled())
        ProtectionWatchdog.start(this)
        // A force stop clears alarms without telling the app: catch up and re-arm on every start.
        ScheduleProfileSwitcher.syncSoon(this)
        ScheduleProfileSwitcher.watchAutomaticTime(this)
        appLockRepository.forgetOldLockoutSoon()

        LogUtils.initialize(this)
        LogUtils.setLoggingEnabled(appLockRepository.isLoggingEnabled())
        // Purge logs older than 3 days on every app start (run in background to avoid ANR)
        thread(start = true, name = "LogPurge") {
            LogUtils.purgeOldLogs()
            IntruderPhotoStore.applyRetention(this)
        }
    }

    private fun initializeHiddenApiBypass() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("L")
                Log.d(TAG, "Hidden API bypass initialized successfully")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize hidden API bypass", e)
            }
        }
    }

    private fun initializeComponents() {
        try {
            appLockRepository = AppLockRepository(this)
            initializeSui()
            Log.d(TAG, "Application components initialized successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize application components", e)
        }
    }

    private fun initializeSui() {
        try {
            Sui.init(packageName)
            Log.d(TAG, "Sui initialized successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Sui", e)
        }
    }

    companion object {
        private const val TAG = "AppLockApplication"
    }
}
