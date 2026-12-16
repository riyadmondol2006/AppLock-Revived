package dev.riyadm.applock.services.keepalive

import android.app.IActivityManager
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.IBinder

/**
 * An empty content provider. It only exists to be held open: while a process outside the app
 * framework (the root helper, or Shizuku) has a handle on it, Android ranks this process like the
 * app in the foreground, higher than a foreground service would. Android's own `content` command
 * works the same way.
 *
 * Only privileged callers can reach it, and there is nothing to get.
 */
class KeepAliveProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    companion object {
        private const val TAG = "app lock"

        private fun authority(packageName: String) = "$packageName.keepalive"

        /**
         * Takes hold of [packageName]'s provider with the identity of [activityManager]'s caller,
         * until [release] or until [token] dies. Needs Android 10. Throws when not allowed.
         */
        internal fun hold(activityManager: IActivityManager, packageName: String, userId: Int, token: IBinder): Boolean =
            activityManager.getContentProviderExternal(authority(packageName), userId, token, TAG) != null

        internal fun release(activityManager: IActivityManager, packageName: String, userId: Int, token: IBinder) =
            activityManager.removeContentProviderExternalAsUser(authority(packageName), token, userId)
    }
}
