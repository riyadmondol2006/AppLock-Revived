package dev.riyadm.applock.features.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import dev.riyadm.applock.R

/**
 * The redacted stand-in App Lock Revived shows for a locked app's notification: "Notification
 * hidden - <app>". Tapping it opens the app, which brings up the normal lock screen.
 *
 * It is posted on one of two channels: an alerting one (sound, vibration and heads-up) used when the
 * original would have alerted, so it also replaces the original's pop-up, and a silent one otherwise.
 * The user can change the alerting channel's sound in the system settings.
 */
internal object HiddenNotificationPlaceholder {
    private const val TAG = "HiddenNotification"

    /** The original channel; kept as the silent one so existing user settings carry over. */
    private const val SILENT_CHANNEL_ID = "hidden_notifications"
    const val ALERTING_CHANNEL_ID = "hidden_notifications_alerting"
    private const val NOTIFICATION_ID = 0x4e1

    @Volatile
    private var channelsReady = false

    /**
     * Posts or updates the placeholder of [packageName]. With [alert] it sounds, vibrates and pops
     * up (as the alerting channel allows); otherwise it appears or updates silently.
     * Returns false if it could not be shown.
     */
    fun post(context: Context, packageName: String, whenMs: Long, alert: Boolean): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        return try {
            ensureChannels(context)
            val label = labelOf(context, packageName)
            val channel = if (alert) ALERTING_CHANNEL_ID else SILENT_CHANNEL_ID

            // What the lock screen shows: no app name either.
            val publicVersion = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.hide_notifications_placeholder_title_public))
                .build()

            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.hide_notifications_placeholder_title, label))
                .setContentText(context.getString(R.string.hide_notifications_placeholder_text))
                .setWhen(whenMs)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setGroup(GROUP_KEY)
                // Updates of an existing placeholder alert again only when the original would have.
                .setOnlyAlertOnce(!alert)
                .setAutoCancel(true)
            iconOf(context, packageName)?.let(builder::setLargeIcon)
            launchIntentOf(context, packageName)?.let(builder::setContentIntent)

            manager.notify(HideNotificationsPolicy.placeholderTag(packageName), NOTIFICATION_ID, builder.build())
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not post the placeholder for $packageName", e)
            false
        }
    }

    /** Packages that currently have a placeholder on screen. */
    fun shownPackages(context: Context): List<String> = try {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications
            .filter { it.id == NOTIFICATION_ID }
            .mapNotNull { HideNotificationsPolicy.packageOfPlaceholderTag(it.tag) }
    } catch (e: Exception) {
        Log.w(TAG, "Could not list the placeholders", e)
        emptyList()
    }

    fun cancel(context: Context, packageNames: Collection<String>) {
        val manager = NotificationManagerCompat.from(context)
        packageNames.forEach { manager.cancel(HideNotificationsPolicy.placeholderTag(it), NOTIFICATION_ID) }
    }

    fun cancelAll(context: Context) = cancel(context, shownPackages(context))

    /** Opens the system settings of the alerting channel (sound, vibration, pop-up). */
    fun alertingChannelSettingsIntent(context: Context): Intent {
        ensureChannels(context)
        return Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, ALERTING_CHANNEL_ID)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Creates the channels, or refreshes their names and descriptions (the only things an app may
     * change once a channel exists; the user owns its sound and importance).
     */
    fun ensureChannels(context: Context) {
        if (channelsReady) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val silent = NotificationChannel(
            SILENT_CHANNEL_ID,
            context.getString(R.string.hide_notifications_v2_channel_silent_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.hide_notifications_v2_channel_silent_description)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val alerting = NotificationChannel(
            ALERTING_CHANNEL_ID,
            context.getString(R.string.hide_notifications_v2_channel_alerting_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.hide_notifications_v2_channel_alerting_description)
            setSound(
                Settings.System.DEFAULT_NOTIFICATION_URI,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannels(listOf(silent, alerting))
        channelsReady = true
    }

    private fun labelOf(context: Context, packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) {
        packageName
    }

    private fun iconOf(context: Context, packageName: String) = try {
        context.packageManager.getApplicationIcon(packageName).toBitmap(ICON_SIZE_PX, ICON_SIZE_PX)
    } catch (_: Exception) {
        null
    }

    private fun launchIntentOf(context: Context, packageName: String): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            packageName.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private const val GROUP_KEY = "hidden_notifications"
    private const val ICON_SIZE_PX = 128
}
