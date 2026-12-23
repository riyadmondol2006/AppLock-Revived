package dev.riyadm.applock.features.applist.domain

import dev.riyadm.applock.core.systemlock.HostedApps
import dev.riyadm.applock.services.AppLockConstants

/** Why an app in the list can't be locked. */
enum class LockBlockReason {
    /** App Lock itself. */
    SELF,

    /** Status bar, navigation, notifications: locking it would lock the phone's own UI. */
    SYSTEM_UI,

    /** A home screen app: "close" on the lock screen goes home, so it could never be left. */
    LAUNCHER,

    /** Shows the permission prompts App Lock and other apps depend on. */
    PERMISSION_CONTROLLER,

    /** A keyboard that is switched on: it is part of every app, including App Lock's own lock screen. */
    KEYBOARD,

    /** The Google app: it draws the search bar and Discover, and hosts Gemini (locked separately). */
    GOOGLE_APP,

    /** Other core services App Lock never locks (Android System, Play services, WebView, …). */
    CORE_SYSTEM,
}

object LockEligibility {

    val PERMISSION_CONTROLLER_PACKAGES = setOf(
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
    )

    const val SYSTEM_UI_PACKAGE = "com.android.systemui"

    /** Returns why [packageName] can't be locked, or null if it can. */
    fun blockReason(
        packageName: String,
        selfPackage: String,
        launcherPackages: Set<String>,
        keyboardPackages: Set<String>,
    ): LockBlockReason? = when {
        packageName == selfPackage -> LockBlockReason.SELF
        packageName == SYSTEM_UI_PACKAGE -> LockBlockReason.SYSTEM_UI
        packageName in PERMISSION_CONTROLLER_PACKAGES -> LockBlockReason.PERMISSION_CONTROLLER
        packageName in launcherPackages -> LockBlockReason.LAUNCHER
        packageName in keyboardPackages -> LockBlockReason.KEYBOARD
        packageName == HostedApps.GOOGLE_APP_PACKAGE -> LockBlockReason.GOOGLE_APP
        packageName in AppLockConstants.EXCLUDED_APPS -> LockBlockReason.CORE_SYSTEM
        else -> null
    }

    /** Reasons for every package of [packages] that can't be locked. */
    fun blockReasons(
        packages: Iterable<String>,
        selfPackage: String,
        launcherPackages: Set<String>,
        keyboardPackages: Set<String>,
    ): Map<String, LockBlockReason> = buildMap {
        for (pkg in packages) {
            blockReason(pkg, selfPackage, launcherPackages, keyboardPackages)?.let { put(pkg, it) }
        }
    }
}
