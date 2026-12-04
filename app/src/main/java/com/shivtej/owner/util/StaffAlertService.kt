package com.shivtej.owner.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.shivtej.owner.App
import com.shivtej.owner.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Makes staff bill alerts arrive at once: while the owner is signed in, this small service checks for new
 * manager bills every minute and shows the phone notification straight away. Android requires a small
 * "Staff bill alerts are on" icon in the status bar while a background service runs.
 */
class StaffAlertService : Service() {
    private var scope: CoroutineScope? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as App
        if (app.prefs.ownerCode.isBlank()) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Staff bill alerts", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Keeps staff bill alerts working in the background"
                setShowBadge(false)
            })
        }
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val note: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Shivtej Owner")
            .setContentText("Staff bill alerts are on")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTE_ID, note, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTE_ID, note)
        }
        if (scope == null) {
            val s = CoroutineScope(Dispatchers.IO + SupervisorJob())
            scope = s
            s.launch {
                while (isActive) {
                    val code = app.prefs.ownerCode
                    if (code.isBlank()) break
                    runCatching { StaffBillAlert.check(applicationContext, code) }
                    runCatching { UdhaarReminder.dailyCheck(app) }
                    delay(60_000)
                }
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "staff_bill_watch"
        private const val NOTE_ID = 9200

        /** Starts the watcher when the owner is signed in. Safe to call again and again. */
        fun start(ctx: Context) {
            val app = ctx.applicationContext as? App ?: return
            if (app.prefs.ownerCode.isBlank()) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, StaffAlertService::class.java)) }
        }
    }
}
