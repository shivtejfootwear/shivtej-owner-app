package com.shivtej.owner.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.shivtej.owner.App
import com.shivtej.owner.MainActivity

/**
 * Receives push messages from the server: a new staff bill, or a new paid online order.
 * The notification appears only when one of these events happens, like WhatsApp. Nothing stays in the status bar.
 */
class FcmService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        val app = applicationContext as App
        if (app.prefs.ownerCode.isBlank()) return
        Thread { runCatching { PushSetup.saveToken(app.prefs.ownerCode, token) } }.start()
    }

    override fun onMessageReceived(msg: RemoteMessage) {
        val title = msg.data["title"] ?: return
        val body = msg.data["body"] ?: ""
        if (!Reminders.canNotify(this)) return
        ensureChannel()
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val note = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify((System.currentTimeMillis() % 100000).toInt(), note) }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Staff bills and online orders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Shows a notification when a staff bill or a paid online order arrives"
            }
        )
    }

    companion object {
        const val CHANNEL_ID = "owner_events"
    }
}
