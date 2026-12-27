package dev.riyadm.applock.core.navigation

sealed class Screen(val route: String) {
    object AppIntro : Screen("app_intro")
    object SetPassword : Screen("set_password")
    object SetPasswordPattern : Screen("set_password_pattern")
    object SetPasswordAlphanumeric : Screen("set_password_alphanumeric")
    object ChangePassword : Screen("change_password")
    object Main : Screen("main")
    object PasswordOverlay : Screen("password_overlay")
    object Settings : Screen("settings")
    /** One settings category page; [category] is a SettingsCategory id. */
    object SettingsCategory : Screen("settings_category/{category}") {
        const val ARG = "category"
        fun route(category: String) = "settings_category/$category"
    }
    object TriggerExclusions : Screen("trigger_exclusions")
    object AntiUninstall: Screen("anti_uninstall")
    object UnlockHistory : Screen("unlock_history")
    object Profiles : Screen("profiles")
    /** Opens on the Wi-Fi tab; [route] with a tab id opens another one. */
    object TrustedNetworks : Screen("trusted_networks") {
        const val ARG_TAB = "tab"
        val pattern = "trusted_networks?$ARG_TAB={$ARG_TAB}"
        fun route(tab: String) = "trusted_networks?$ARG_TAB=$tab"
    }
    /** Setting up, or replacing, the face for "Face, then fingerprint". */
    object FaceSetup : Screen("face_setup")
    object IntruderPhotos : Screen("intruder_photos")
    object HideNotificationsApps : Screen("hide_notifications_apps")
    /** Entering a recovery code; reached from the in-app lock screen, before authentication. */
    object RecoverCredential : Screen("recover_credential")
    /** Choosing a new credential after a correct recovery code. */
    object ResetCredential : Screen("reset_credential")
    /** Creating a new recovery code (asks for the current credential first). */
    object RecoveryCode : Screen("recovery_code")
}
