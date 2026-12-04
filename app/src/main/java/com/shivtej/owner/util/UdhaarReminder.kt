package com.shivtej.owner.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.shivtej.owner.App
import com.shivtej.owner.MainActivity
import com.shivtej.owner.data.ledgerOrders
import com.shivtej.owner.data.ledgerReturns
import com.shivtej.owner.data.openingsOf
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Udhaar (credit) reminders. A customer gets a reminder 30 days after the oldest unpaid bill, and again every 30 days
 * until the balance is paid. The owner taps WhatsApp on the dashboard: the message is ready, the owner presses Send.
 * Nothing is sent by the app by itself (WhatsApp does not allow that without its paid business service).
 */
object UdhaarReminder {
    private const val PREFS = "udhaar_reminders"
    private const val DAYS = 30
    private const val DAY_MS = 86_400_000L
    private const val CHANNEL = "udhaar_reminders"
    private const val NOTE_ID = 9300
    /** The shop's PhonePe number, written in every reminder. */
    const val PHONEPE = "8898900888"

    /** One customer whose reminder is due now. */
    data class Row(val mobile: String, val name: String, val billed: Double, val outstanding: Double, val oldestDueAt: Long, val days: Int)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Customers owing money whose reminder day has come. A stop or a reminder is kept for that unpaid bill only. */
    fun dueNow(ctx: Context, sums: Collection<Ledger.Summary>, names: Map<String, String>, now: Long = System.currentTimeMillis()): List<Row> {
        val p = sp(ctx)
        return sums.filter { it.outstanding > 0.005 && it.oldestDueAt > 0L }.mapNotNull { s ->
            val cycle = s.oldestDueAt.toString()
            if (p.getString("stop_${s.mobile}", null) == cycle) return@mapNotNull null
            val sent = p.getString("sent_${s.mobile}", null)   // "oldestDueAt|sentAt"
            val base = sent?.split("|")?.takeIf { it.size == 2 && it[0] == cycle }?.get(1)?.toLongOrNull() ?: s.oldestDueAt
            if (now - base < DAYS * DAY_MS) return@mapNotNull null
            Row(s.mobile, names[s.mobile].orEmpty().ifBlank { "Customer" }, s.billed, s.outstanding, s.oldestDueAt,
                ((now - s.oldestDueAt) / DAY_MS).toInt())
        }.sortedByDescending { it.outstanding }
    }

    /** Owner pressed Stop: no more reminders for this unpaid bill. */
    fun stop(ctx: Context, r: Row) {
        sp(ctx).edit().putString("stop_${r.mobile}", r.oldestDueAt.toString()).apply()
    }

    private fun markSent(ctx: Context, r: Row) {
        sp(ctx).edit().putString("sent_${r.mobile}", "${r.oldestDueAt}|${System.currentTimeMillis()}").apply()
    }

    private fun amount(v: Double): String = if (v % 1.0 == 0.0) "%.0f".format(v) else "%.2f".format(v)

    /** The Marathi reminder text. */
    fun message(r: Row, now: Long = System.currentTimeMillis()): String {
        val f = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)
        val buy = if (r.oldestDueAt <= Ledger.OPENING_AT) "तुमची आधीची खरेदी" else "तुमची खरेदी ${f.format(r.oldestDueAt)} रोजी"
        return listOf(
            "नमस्कार ${r.name},",
            "शिवतेज फुटवेअर कडून आठवण.",
            "$buy ₹${amount(r.billed)} ची होती।",
            "बाकी रक्कम: ₹${amount(r.outstanding)}",
            "आजची तारीख ${f.format(now)}, म्हणजे ${r.days} दिवस झाले आहेत।",
            "आम्हाला या पेमेंटची गरज आहे, कृपया लवकरात लवकर पेमेंट करावे।",
            "पेमेंट केल्यानंतर त्याचा स्क्रीनशॉट आम्हाला पाठवणे आवश्यक आहे।",
            "PhonePe: $PHONEPE वर पेमेंट करू शकता।",
            "धन्यवाद,",
            "शिवतेज फुटवेअर"
        ).joinToString("\n")
    }

    /** Opens WhatsApp to the customer with the message ready. Returns true when WhatsApp (or the browser) opened. */
    fun openWhatsApp(ctx: Context, r: Row): Boolean {
        val url = "https://wa.me/91${r.mobile}?text=" + URLEncoder.encode(message(r), "UTF-8").replace("+", "%20")
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { ctx.startActivity(i) }.isSuccess
        if (ok) markSent(ctx, r)
        return ok
    }

    /**
     * Run by the background watcher. From 9 am, once a day: if any customer's reminder is due, the owner gets a
     * phone notification. Tapping it opens the dashboard list.
     */
    suspend fun dailyCheck(app: App) {
        val cal = Calendar.getInstance()
        if (cal.get(Calendar.HOUR_OF_DAY) < 9) return
        val today = "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
        val p = sp(app)
        if (p.getString("notified_day", null) == today) return
        val dao = app.db.dao()
        val pos = dao.allPosCustomers()
        val sums = Ledger.summaries(dao.allBills(), dao.allCustomerPayments(), ledgerOrders(dao.allOrders()),
            ledgerReturns(dao.allReturns()), openingsOf(pos)).values
        val names = pos.associate { BillMath.normMobile(it.mobile) to it.name }
        val rows = dueNow(app, sums, names)
        if (rows.isEmpty()) return
        p.edit().putString("notified_day", today).apply()
        notify(app, rows)
    }

    private fun notify(ctx: Context, rows: List<Row>) {
        if (!Reminders.canNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Udhaar reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Monthly reminder for customers who owe money"
            })
        }
        val open = PendingIntent.getActivity(ctx, NOTE_ID,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Udhaar reminder: ${rows.size} customer${if (rows.size > 1) "s" else ""}")
            .setContentText(rows.joinToString(", ") { "${it.name} ₹${amount(it.outstanding)}" }.take(120))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(NOTE_ID, n) }
    }
}
