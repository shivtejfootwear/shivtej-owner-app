package com.shivtej.owner.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.shivtej.owner.App
import com.shivtej.owner.MainActivity
import com.shivtej.owner.net.Api
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** One line of money given out: a staff payment or an expense. */
data class MoneyLine(val name: String, val amount: Double)

/** The owner's day close for one day. Kept on the phone and saved on the server. */
data class DayCloseEntry(
    val day: String,                 // yyyy-MM-dd
    val opening: Double = 0.0,       // cash in drawer at the start of the day
    val pigmy: Double = 0.0,
    val staff: List<MoneyLine> = emptyList(),
    val expenses: List<MoneyLine> = emptyList(),
    val counted: Double = -1.0,      // cash counted at the end (-1 = not counted yet)
    val online: Double = 0.0,        // online money received that day (PhonePe), typed by the owner
    val freight: Double = 0.0,       // transport freight of that day (from Transport, by itself)
    val savedAt: Long = 0L,
    val refunds: Double = 0.0        // cash given back for returns of that day (from the returns, by itself)
) {
    val givenOut: Double get() = pigmy + staff.sumOf { it.amount } + expenses.sumOf { it.amount } + freight + refunds

    fun toJson(): JSONObject = JSONObject().put("opening", opening).put("pigmy", pigmy)
        .put("staff", JSONArray().apply { staff.forEach { put(JSONObject().put("name", it.name).put("amount", it.amount)) } })
        .put("expenses", JSONArray().apply { expenses.forEach { put(JSONObject().put("name", it.name).put("amount", it.amount)) } })
        .put("counted", counted).put("online", online).put("freight", freight).put("refunds", refunds).put("saved_at", savedAt)

    companion object {
        private fun lines(a: JSONArray?): List<MoneyLine> = if (a == null) emptyList() else
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { MoneyLine(it.optString("name"), it.optDouble("amount", 0.0)) }

        fun fromJson(day: String, o: JSONObject) = DayCloseEntry(
            day, o.optDouble("opening", 0.0), o.optDouble("pigmy", 0.0),
            lines(o.optJSONArray("staff")), lines(o.optJSONArray("expenses")),
            o.optDouble("counted", -1.0), o.optDouble("online", 0.0), o.optDouble("freight", 0.0), o.optLong("saved_at", 0L),
            o.optDouble("refunds", 0.0)
        )
    }
}

/**
 * Day close: saved on this phone at once, then on the server (owner_update_38_day_close.sql).
 * A reminder comes at 9:30 pm if today's day close is not saved yet.
 */
object DayClose {
    private const val PREFS = "day_close"
    private const val CHANNEL = "day_close"
    private const val NOTE_ID = 9400
    const val OPEN_EXTRA = "open_day_close"
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun dayKey(millis: Long): String = synchronized(dayFmt) { dayFmt.format(java.util.Date(millis)) }

    fun get(ctx: Context, day: String): DayCloseEntry? =
        sp(ctx).getString("d_$day", null)?.let { runCatching { DayCloseEntry.fromJson(day, JSONObject(it)) }.getOrNull() }

    /** The last saved day before this one (its counted cash is this day's opening cash). */
    fun before(ctx: Context, day: String): DayCloseEntry? =
        sp(ctx).all.keys.filter { it.startsWith("d_") }.map { it.removePrefix("d_") }.filter { it < day }.maxOrNull()?.let { get(ctx, it) }

    fun isDone(ctx: Context, day: String): Boolean = (get(ctx, day)?.savedAt ?: 0L) > 0L

    /** Saves on the phone, then tries the server. Returns true when the server also has it. */
    fun save(app: App, e: DayCloseEntry): Boolean {
        sp(app).edit().putString("d_${e.day}", e.toJson().toString()).putBoolean("pending_${e.day}", true).apply()
        return push(app, e.day)
    }

    private fun push(app: App, day: String): Boolean {
        val e = get(app, day) ?: return true
        val code = app.prefs.ownerCode
        if (code.isBlank()) return false
        return runCatching {
            Api.rpc("owner_save_day_close", JSONObject().put("p_code", code).put("p_day", day).put("p_data", e.toJson()))
            sp(app).edit().remove("pending_$day").apply()
        }.isSuccess
    }

    /** Background: sends days not yet on the server, and brings back days this phone does not have (new phone). */
    fun sync(app: App) {
        sp(app).all.keys.filter { it.startsWith("pending_") }.forEach { push(app, it.removePrefix("pending_")) }
        val code = app.prefs.ownerCode
        if (code.isBlank()) return
        val a = runCatching { Api.rpc("owner_list_day_close", JSONObject().put("p_code", code)) as? JSONArray }.getOrNull() ?: return
        val ed = sp(app).edit()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val day = o.optString("day"); val data = o.optJSONObject("data") ?: continue
            if (day.isBlank()) continue
            val mine = get(app, day)
            if (mine == null || data.optLong("saved_at", 0L) > mine.savedAt) ed.putString("d_$day", data.toString())
        }
        ed.apply()
    }

    /** 9:30 pm or later, today not closed: the popup in the app should show (once a day unless Later is pressed). */
    fun popupDue(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val mins = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val today = dayKey(now)
        return mins >= 21 * 60 + 30 && !isDone(ctx, today) && sp(ctx).getString("later_day", null) != today
    }

    fun later(ctx: Context) { sp(ctx).edit().putString("later_day", dayKey(System.currentTimeMillis())).apply() }

    /** Run by the background watcher: at 9:30 pm, one phone notification if today is not closed. */
    fun dailyCheck(app: App) {
        runCatching { sync(app) }
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance().apply { timeInMillis = now }
        if (c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) < 21 * 60 + 30) return
        val today = dayKey(now)
        if (isDone(app, today) || sp(app).getString("notified_day", null) == today) return
        sp(app).edit().putString("notified_day", today).apply()
        if (!Reminders.canNotify(app)) return
        val nm = app.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Day close", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "9:30 pm reminder to enter the day's cash"
            })
        }
        val open = PendingIntent.getActivity(app, NOTE_ID,
            Intent(app, MainActivity::class.java).putExtra(OPEN_EXTRA, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Day close")
            .setContentText("Enter today's cash, pigmy, staff money and expenses.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(NOTE_ID, n) }
    }
}
