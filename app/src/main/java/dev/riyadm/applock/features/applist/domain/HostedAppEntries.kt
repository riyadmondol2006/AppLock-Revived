package dev.riyadm.applock.features.applist.domain

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import android.view.inputmethod.InputMethodManager
import dev.riyadm.applock.R
import dev.riyadm.applock.core.systemlock.HostedApps
import dev.riyadm.applock.core.systemlock.SystemComponents

/**
 * App-list entries that aren't installed packages, and the packages that can't be locked.
 * Everything here does package manager I/O: call it off the main thread.
 */
object HostedAppEntries {
    private const val TAG = "HostedAppEntries"

    /** Google app version (lastUpdateTime) the cached Gemini check was made for. */
    @Volatile
    private var checkedGoogleAppVersion = Long.MIN_VALUE

    @Volatile
    private var googleAppHasGemini = false

    /**
     * Adds "Gemini (in the Google app)" to [apps] (sorted by label) when the Gemini app isn't
     * installed but the Google app provides Gemini, or when that entry is already locked.
     */
    fun withHostedEntries(context: Context, apps: List<InstalledApp>, locked: Set<String>): List<InstalledApp> {
        val googleApp = apps.firstOrNull { it.packageName == HostedApps.GOOGLE_APP_PACKAGE } ?: return apps
        if (apps.any { it.packageName == HostedApps.GEMINI_IN_GOOGLE_APP_KEY }) return apps
        val geminiInstalled = apps.any { it.packageName == HostedApps.GEMINI_PACKAGE }
        val alreadyLocked = HostedApps.GEMINI_IN_GOOGLE_APP_KEY in locked
        val offer = HostedApps.shouldOfferGeminiInGoogleApp(
            googleAppEnabled = googleApp.isEnabled,
            geminiPackageInstalled = geminiInstalled,
            googleAppHasGemini = !geminiInstalled && googleApp.isEnabled && hasGemini(context),
            alreadyLocked = alreadyLocked
        )
        if (!offer) return apps

        val entry = InstalledApp(
            packageName = HostedApps.GEMINI_IN_GOOGLE_APP_KEY,
            label = context.getString(R.string.hosted_gemini_list_label),
            isSystem = false,
            hasLauncher = true,
            isEnabled = googleApp.isEnabled,
            firstInstallTime = googleApp.firstInstallTime,
            applicationInfo = googleApp.applicationInfo
        )
        val index = apps.indexOfFirst { String.CASE_INSENSITIVE_ORDER.compare(it.label, entry.label) > 0 }
        return apps.toMutableList().apply { add(if (index < 0) size else index, entry) }
    }

    /** Whether the installed Google app has Gemini activities. Cached per Google app version. */
    private fun hasGemini(context: Context): Boolean {
        val pm = context.packageManager
        val version = runCatching {
            pm.getPackageInfo(HostedApps.GOOGLE_APP_PACKAGE, 0).lastUpdateTime
        }.getOrElse { return false }
        if (version == checkedGoogleAppVersion) return googleAppHasGemini

        @Suppress("DEPRECATION")
        val result = try {
            pm.getPackageInfo(
                HostedApps.GOOGLE_APP_PACKAGE,
                PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS
            ).activities.orEmpty().any { HostedApps.isGeminiClass(it.name) }
        } catch (e: Exception) {
            // The Google app has thousands of activities; if the list can't be read, assume the
            // current Google app, which ships Gemini everywhere it is available.
            Log.w(TAG, "Couldn't read the Google app's activities", e)
            true
        }
        googleAppHasGemini = result
        checkedGoogleAppVersion = version
        return result
    }

    /** Packages from [apps] that can't be locked, with the reason. */
    fun lockBlocks(context: Context, apps: List<InstalledApp>): Map<String, LockBlockReason> =
        lockBlocksFor(context, apps.map { it.packageName })

    internal fun lockBlocksFor(context: Context, packages: List<String>): Map<String, LockBlockReason> =
        LockEligibility.blockReasons(
            packages = packages,
            selfPackage = context.packageName,
            launcherPackages = launcherPackages(context),
            keyboardPackages = keyboardPackages(context)
        )

    private fun launcherPackages(context: Context): Set<String> = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .mapNotNullTo(HashSet()) { it.activityInfo?.packageName }
            // Settings registers a fallback home screen used only while the phone boots.
            .apply { removeAll(setOf("android", context.packageName, SystemComponents.SETTINGS_PACKAGE)) }
    }.getOrDefault(emptySet())

    /** Keyboards that are switched on. Many other apps ship one that nobody uses. */
    private fun keyboardPackages(context: Context): Set<String> = runCatching {
        context.getSystemService(InputMethodManager::class.java)
            ?.enabledInputMethodList
            ?.mapTo(HashSet()) { it.packageName }
            .orEmpty()
    }.getOrDefault(emptySet())
}
