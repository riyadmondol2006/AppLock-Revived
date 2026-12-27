package dev.riyadm.applock.features.face

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit

/**
 * "Face, then fingerprint": before the fingerprint counts, the front camera has to see the owner,
 * awake (see [FaceCheck]). Off by default. The setting isn't part of the backup, because the face
 * isn't either.
 */
class FaceUnlock(context: Context) {
    private val context = context.applicationContext
    private val prefs: SharedPreferences = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val store = FaceTemplateStore(this.context)

    var isEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit(commit = true) { putBoolean(KEY_ENABLED, value) }

    val isEnrolled: Boolean get() = store.exists()

    val hasCameraPermission: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Whether the check can run now. While it is on but can't, the fingerprint isn't offered
     * either, so taking the camera permission away doesn't get anybody past it.
     */
    val isReady: Boolean get() = isEnrolled && hasCameraPermission && isSupported(context)

    /** Forgets the face, which also turns the check off. */
    fun forget() {
        isEnabled = false
        store.delete()
    }

    companion object {
        private const val PREFS_NAME = "app_lock_settings"
        const val KEY_ENABLED = "face_check_enabled"

        fun isSupported(context: Context): Boolean =
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) &&
                // The networks aren't included for 32-bit Intel processors, which no phone has.
                Build.SUPPORTED_ABIS.firstOrNull() != "x86"
    }
}
