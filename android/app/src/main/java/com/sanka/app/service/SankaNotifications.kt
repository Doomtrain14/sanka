package com.sanka.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.sanka.app.MainActivity
import com.sanka.app.R

object SankaNotifications {
    const val CHANNEL_TRACKING = "sanka_tracking"
    const val CHANNEL_BUBBLES = "sanka_bubbles"
    const val CHANNEL_MESSAGES = "sanka_messages"
    const val CHANNEL_ACTIVITY = "sanka_activity"
    const val TRACKING_NOTIFICATION_ID = 1001
    private const val TRACKING_PAUSED_NOTIFICATION_ID = 1002

    const val EXTRA_OPEN_CHAT = "sanka_open_chat"
    const val EXTRA_OPEN_INBOX = "sanka_open_inbox"

    private const val GROUP_MESSAGES = "sanka.messages"

    /** Recent lines per conversation so a MessagingStyle notification shows the latest few messages. */
    private val chatHistory = HashMap<String, ArrayDeque<NotificationCompat.MessagingStyle.Message>>()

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
            "Place Alerts (Bubbles)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Arrival and departure alerts for your saved places (Bubbles)."
        }

        val messages = NotificationChannel(
            CHANNEL_MESSAGES,
            "Messages",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Chat messages from members of your groups."
        }

        val activity = NotificationChannel(
            CHANNEL_ACTIVITY,
            "Invites & Group Activity",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Group invitations, members joining, and membership changes."
        }

        nm.createNotificationChannels(listOf(tracking, bubbles, messages, activity))
    }

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun openAppIntent(context: Context, requestCode: Int, configure: Intent.() -> Unit = {}): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            configure()
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun buildTrackingNotification(context: Context, subtitle: String): Notification {
        return NotificationCompat.Builder(context, CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_stat_sanka)
            .setContentTitle("Sanka is active")
            .setContentText(subtitle)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent(context, 0))
            .build()
    }

    /** Android wouldn't let Sanka restart sharing in the background; one tap on this brings it back. */
    fun showTrackingPaused(context: Context) {
        if (!canPost(context)) return
        val notif = NotificationCompat.Builder(context, CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_stat_sanka)
            .setContentTitle("Location sharing paused")
            .setContentText("Tap to resume sharing your live location with your groups.")
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context, 2))
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(TRACKING_PAUSED_NOTIFICATION_ID, notif) }
    }

    fun cancelTrackingPaused(context: Context) {
        NotificationManagerCompat.from(context).cancel(TRACKING_PAUSED_NOTIFICATION_ID)
    }

    fun showBubbleAlert(context: Context, title: String, message: String, id: Int) {
        if (!canPost(context)) return
        val notif = NotificationCompat.Builder(context, CHANNEL_BUBBLES)
            .setSmallIcon(R.drawable.ic_stat_sanka)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppIntent(context, id))
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, notif) }
    }

    private fun chatNotificationId(threadId: String) = 0x5A000000 or (threadId.hashCode() and 0x00FFFFFF)

    /** Posts (or updates) the conversation notification with the latest messages from [senderName]. */
    fun showChatMessage(
        context: Context,
        threadId: String,
        senderId: String,
        senderName: String,
        body: String,
        sentAtMillis: Long,
        senderAvatar: Bitmap?,
        groupName: String? = null
    ) {
        if (!canPost(context)) return
        val senderIcon = senderAvatar?.let { IconCompat.createWithBitmap(circleCrop(it)) }
        val sender = Person.Builder().setKey(senderId).setName(senderName).setIcon(senderIcon).build()
        val me = Person.Builder().setName("You").build()
        val lines = synchronized(chatHistory) {
            val q = chatHistory.getOrPut(threadId) { ArrayDeque() }
            q.addLast(NotificationCompat.MessagingStyle.Message(body, sentAtMillis, sender))
            while (q.size > 6) q.removeFirst()
            q.toList()
        }
        val style = NotificationCompat.MessagingStyle(me)
        if (groupName != null) style.setGroupConversation(true).setConversationTitle(groupName)
        lines.forEach { style.addMessage(it) }

        val notif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_sanka)
            .setStyle(style)
            .setContentTitle(groupName ?: senderName)
            .setContentText(body)
            .setLargeIcon(senderAvatar?.let { circleCrop(it) })
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(GROUP_MESSAGES)
            .setAutoCancel(true)
            .setNumber(lines.size)
            .setContentIntent(openAppIntent(context, chatNotificationId(threadId)) { putExtra(EXTRA_OPEN_CHAT, threadId) })
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(chatNotificationId(threadId), notif) }
    }

    fun cancelChat(context: Context, threadId: String) {
        synchronized(chatHistory) { chatHistory.remove(threadId) }
        runCatching { NotificationManagerCompat.from(context).cancel(chatNotificationId(threadId)) }
    }

    private fun activityNotificationId(notificationId: String) = 0x3B000000 or (notificationId.hashCode() and 0x00FFFFFF)

    /** Invites, joins and removals from the notification inbox. */
    fun showActivity(context: Context, notificationId: String, title: String, body: String, actorAvatar: Bitmap?) {
        if (!canPost(context)) return
        val id = activityNotificationId(notificationId)
        val notif = NotificationCompat.Builder(context, CHANNEL_ACTIVITY)
            .setSmallIcon(R.drawable.ic_stat_sanka)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setLargeIcon(actorAvatar?.let { circleCrop(it) })
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context, id) { putExtra(EXTRA_OPEN_INBOX, true) })
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, notif) }
    }

    fun cancelActivity(context: Context, notificationId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(activityNotificationId(notificationId)) }
    }

    /** Removes chat and inbox alerts (e.g. on sign-out) but leaves the tracking indicator. */
    fun cancelInboxAlerts(context: Context) {
        synchronized(chatHistory) { chatHistory.clear() }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.activeNotifications
                .filter { it.notification.channelId == CHANNEL_MESSAGES || it.notification.channelId == CHANNEL_ACTIVITY }
                .forEach { nm.cancel(it.id) }
        }
    }

    private fun circleCrop(src: Bitmap): Bitmap {
        val size = minOf(src.width, src.height)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                val dx = (src.width - size) / 2f
                val dy = (src.height - size) / 2f
                setLocalMatrix(android.graphics.Matrix().apply { setTranslate(-dx, -dy) })
            }
        }
        Canvas(out).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return out
    }
}
