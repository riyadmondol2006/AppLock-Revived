package dev.riyadm.applock.services.watchdog

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.riyadm.applock.MainActivity
import dev.riyadm.applock.R
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.features.applist.ui.labelRes

/**
 * "Protection is off" (high importance) and "Running on a fallback" (low importance). Both use
 * the same id, so one replaces the other, and tapping either opens the backend settings.
 */
internal object WatchdogNotifier {
    private const val TAG = "WatchdogNotifier"
    private const val CHANNEL_OFF = "protection_off"
    private const val CHANNEL_FALLBACK = "protection_fallback"
    private const val NOTIFICATION_ID = 0x0FF1

    fun show(
        context: Context,
        alert: FallbackPolicy.Alert,
        selected: BackendImplementation,
        fallback: BackendImplementation?,
    ) {
        if (alert == FallbackPolicy.Alert.NONE) {
            cancel(context)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        ensureChannels(context, manager)

        val selectedLabel = context.getString(selected.labelRes())
        val builder = if (alert == FallbackPolicy.Alert.OFF || fallback == null) {
            NotificationCompat.Builder(context, CHANNEL_OFF)
                .setContentTitle(context.getString(R.string.watchdog_off_title))
                .setContentText(context.getString(R.string.watchdog_off_text, selectedLabel))
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(context.getString(R.string.watchdog_off_text, selectedLabel))
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
        } else {
            val text = context.getString(
                R.string.watchdog_fallback_text,
                selectedLabel,
                context.getString(fallback.labelRes())
            )
            NotificationCompat.Builder(context, CHANNEL_FALLBACK)
                .setContentTitle(context.getString(R.string.watchdog_fallback_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
        }

        val notification = builder
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openBackendSettings(context))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .build()

        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission revoked", e)
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    private fun openBackendSettings(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        NOTIFICATION_ID,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_BACKEND_SETTINGS, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun ensureChannels(context: Context, manager: NotificationManagerCompat) {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_OFF,
                context.getString(R.string.watchdog_channel_off),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = context.getString(R.string.watchdog_channel_off_desc) }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_FALLBACK,
                context.getString(R.string.watchdog_channel_fallback),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.watchdog_channel_fallback_desc)
                setShowBadge(false)
            }
        )
    }
}
