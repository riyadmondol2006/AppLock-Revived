package dev.riyadm.applock.core.pause

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.riyadm.applock.MainActivity
import dev.riyadm.applock.R
import java.util.Date

/**
 * The ongoing "Protection paused until 10:35" notification, with a live countdown and a
 * "Resume now" action. It removes itself when the pause ends, even if App Lock isn't running.
 */
internal object PauseNotifier {
    private const val CHANNEL_ID = "protection_pause"
    private const val NOTIFICATION_ID = 0x9A05E
    private const val REQUEST_RESUME = 1
    private const val REQUEST_OPEN = 2

    fun show(context: Context, remainingMs: Long) {
        if (remainingMs <= 0L) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.pause_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.pause_channel_desc)
                setShowBadge(false)
            }
        )

        val endsAt = System.currentTimeMillis() + remainingMs
        val time = DateFormat.getTimeFormat(context).format(Date(endsAt))

        val resume = PendingIntent.getBroadcast(
            context,
            REQUEST_RESUME,
            Intent(context, PauseReceiver::class.java).setAction(PauseReceiver.ACTION_RESUME),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.pause_notification_title, time))
            .setContentText(context.getString(R.string.pause_notification_text))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(endsAt)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(remainingMs)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.pause_notification_resume), resume)
            .build()

        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }
}
