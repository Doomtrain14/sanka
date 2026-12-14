package com.sanka.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.sanka.app.MainActivity
import com.sanka.app.R

object SankaNotifications {
    const val CHANNEL_TRACKING = "sanka_tracking"
    const val CHANNEL_BUBBLES = "sanka_bubbles"
    const val TRACKING_NOTIFICATION_ID = 1001

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val tracking = NotificationChannel(
            CHANNEL_TRACKING,
            "Location Sharing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Persistent quiet indicator while Sanka shares your live location with your private groups."
            setShowBadge(false)
        }

        val bubbles = NotificationChannel(
            CHANNEL_BUBBLES,
            "Bubble Space Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Arrival and departure alerts for your Bubble Map Spaces."
        }

        nm.createNotificationChannel(tracking)
        nm.createNotificationChannel(bubbles)
    }

    fun buildTrackingNotification(context: Context, subtitle: String): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_stat_sanka)
            .setContentTitle("Sanka is active")
            .setContentText(subtitle)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()
    }

    fun showBubbleAlert(context: Context, title: String, message: String, id: Int) {
        val openIntent = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_BUBBLES)
            .setSmallIcon(R.drawable.ic_stat_sanka)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent)
            .build()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(id, notif)
    }
}
