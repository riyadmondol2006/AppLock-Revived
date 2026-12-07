package dev.riyadm.applock.core.systemlock

/**
 * Apps whose screens run inside another app's package ("hosted" apps), kept free of Android
 * framework state so the matching rules can be unit-tested.
 *
 * Gemini is the case that matters: the "Gemini" app (`com.google.android.apps.bard`) is only a
 * thin launcher, and every Gemini screen is an activity of the Google app
 * (`com.google.android.googlequicksearchbox`), as is the Gemini overlay that the power button /
 * assist gesture opens over other apps. On Pixels without the bard APK Gemini exists only inside
 * the Google app. The Google app itself is never locked (it also draws the home screen search bar
 * and the Discover feed), so locking Gemini has to be matched by the activity class:
 *
 *  - when [GEMINI_PACKAGE] is locked, Google app windows whose class is a Gemini screen count as
 *    that package being open;
 *  - when the bard APK isn't installed, the app list offers [GEMINI_IN_GOOGLE_APP_KEY], a pseudo
 *    package that stands for "Gemini in the Google app" and works the same way.
 */
object HostedApps {

    const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
    const val GEMINI_PACKAGE = "com.google.android.apps.bard"

    /** Pseudo package for Gemini when it only exists inside the Google app. */
    const val GEMINI_IN_GOOGLE_APP_KEY = "applock.hosted.gemini"

    /** Packages whose windows can stand for a hosted app. */
    val HOST_PACKAGES: Set<String> = setOf(GOOGLE_APP_PACKAGE)

    /**
     * Class name prefixes of the Gemini screens in the Google app: the full-screen Gemini UI
     * ("robin" is its internal name) and anything the bard package itself contributes.
     */
    private val GEMINI_CLASS_PREFIXES = listOf(
        "com.google.android.apps.search.assistant.surfaces.voice.robin.",
        "com.google.android.apps.bard.",
    )

    /**
     * Simple-name markers for Gemini entry points elsewhere in the Google app, e.g.
     * `…surfaces.voice.deeplinks.handlers.gateway.impl.GeminiGatewayActivity`. Only checked for
     * Google classes so a view class that happens to contain the word can't match.
     */
    private val GEMINI_SIMPLE_NAME_MARKERS = listOf("Gemini", "Robin", "Bard")

    /** Word the Gemini overlay shows ("Ask Gemini"); used when its window class isn't telling. */
    const val GEMINI_TEXT_MARKER = "Gemini"

    fun isHostPackage(packageName: String?): Boolean = packageName != null && packageName in HOST_PACKAGES

    /** True for the pseudo packages that stand for a hosted app with no installed package of its own. */
    fun isHostedKey(packageName: String?): Boolean = packageName == GEMINI_IN_GOOGLE_APP_KEY

    /** Whether [className] (an activity or window class of the Google app) is a Gemini screen. */
    fun isGeminiClass(className: String?): Boolean {
        if (className.isNullOrBlank()) return false
        if (GEMINI_CLASS_PREFIXES.any { className.startsWith(it) }) return true
        if (!className.startsWith("com.google.")) return false
        val simpleName = className.substringAfterLast('.').substringAfterLast('$')
        return GEMINI_SIMPLE_NAME_MARKERS.any { simpleName.contains(it) }
    }

    /** The locked entry that stands for Gemini: the bard package if locked, else the pseudo package. */
    fun geminiTarget(isLocked: (String) -> Boolean): String? = when {
        isLocked(GEMINI_PACKAGE) -> GEMINI_PACKAGE
        isLocked(GEMINI_IN_GOOGLE_APP_KEY) -> GEMINI_IN_GOOGLE_APP_KEY
        else -> null
    }

    /**
     * The locked package that a window of [hostPackage] showing [className] stands for, or null
     * when it is an ordinary host screen (search, Discover, settings) or Gemini isn't locked.
     */
    fun lockTargetFor(hostPackage: String?, className: String?, isLocked: (String) -> Boolean): String? {
        if (hostPackage != GOOGLE_APP_PACKAGE) return null
        if (!isGeminiClass(className)) return null
        return geminiTarget(isLocked)
    }

    /** Whether any of [texts] (event text, content descriptions, a window title) names Gemini. */
    fun mentionsGemini(texts: Iterable<CharSequence?>): Boolean =
        texts.any { it?.contains(GEMINI_TEXT_MARKER, ignoreCase = true) == true }

    /** Whether a hosted entry should be offered in the app list. */
    fun shouldOfferGeminiInGoogleApp(
        googleAppEnabled: Boolean,
        geminiPackageInstalled: Boolean,
        googleAppHasGemini: Boolean,
        alreadyLocked: Boolean,
    ): Boolean = alreadyLocked || (googleAppEnabled && !geminiPackageInstalled && googleAppHasGemini)
}
