package com.shivtej.owner.util

import android.app.NotificationManager
import android.content.Context
import com.shivtej.owner.App
import com.shivtej.owner.data.parseTime
import com.shivtej.owner.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * The bills and customer returns sent by managers that are still waiting: one place for the list, the red number on
 * the dashboard and closing. A request that is finished leaves the list and the number at once; the server is told now,
 * or as soon as the internet is back (it can not come back in the meantime).
 */
object StaffRequests {
    /** How many requests are waiting (the red number on Staff Bills). */
    val waiting = MutableStateFlow(0)

    class Loaded(val list: JSONArray, val closedNow: Int)

    /**
     * Reads the waiting requests. Requests whose work is already done in this app are closed by themselves: a bill whose
     * pieces are all sold on a bill, and a return whose pieces all came back (for example scanned in POS).
     */
    suspend fun load(app: App): Loaded = withContext(Dispatchers.IO) {
        val a = Api.rpc("owner_staff_bills_list", JSONObject().put("p_code", app.prefs.ownerCode)) as? JSONArray ?: JSONArray()
        val all = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("id").isNotBlank() }
        val ids = all.map { it.optString("id") }.toSet()
        // closed here, but the server still lists it: its closing is on the way
        app.prefs.closedStaffRequests = app.prefs.closedStaffRequests.filter { it in ids }.toSet()
        val out = JSONArray()
        var closedNow = 0
        for (o in all) {
            val id = o.optString("id")
            if (id in app.prefs.closedStaffRequests) continue
            val items = o.optJSONArray("items") ?: JSONArray()
            val ref = runCatching {
                if (o.optString("kind", "bill") == "return") app.repo.pendingAlreadyReturned(items, parseTime(o.optString("at")))
                else app.repo.pendingAlreadyBilled(items)?.billId
            }.getOrNull()
            if (ref != null) { finish(app, id, ref); closedNow++ } else out.put(o)
        }
        waiting.value = out.length()
        if (out.length() == 0) clearAlerts(app)
        Loaded(out, closedNow)
    }

    /** One request is finished ([ref] = the bill or the return that was made for it). */
    suspend fun close(app: App, id: String, ref: String) {
        if (id.isBlank() || id in app.prefs.closedStaffRequests) return
        finish(app, id, ref)
        waiting.update { maxOf(0, it - 1) }
        if (waiting.value == 0) clearAlerts(app)
    }

    private suspend fun finish(app: App, id: String, ref: String) {
        app.prefs.closedStaffRequests = app.prefs.closedStaffRequests + id
        app.prefs.setReturnedPieces(id, emptySet())
        app.repo.markStaffBillDone(id, ref)
    }

    // ------------------------------------------------ an exchange started from a manager's return
    private class Piece(val request: String, val index: Int, val total: Int)
    private val exchanges = ConcurrentHashMap<String, Piece>()

    /** The exchange screen opened with [key] is for piece [index] of this request (of [total] pieces). */
    fun exchangeFor(key: String, request: String, index: Int, total: Int) { exchanges[key] = Piece(request, index, total) }

    /** That exchange is saved: its piece is done, and with the last piece the request closes. */
    suspend fun exchangeDone(app: App, key: String, returnId: String) {
        val p = exchanges.remove(key) ?: return
        pieceDone(app, p.request, p.index, p.total, returnId)
    }

    /** Piece [index] of a return request came back. Returns true when it was the last one and the request is closed. */
    suspend fun pieceDone(app: App, request: String, index: Int, total: Int, returnId: String): Boolean {
        val done = app.prefs.returnedPieces(request) + index
        if ((0 until total).all { it in done }) { close(app, request, returnId); return true }
        app.prefs.setReturnedPieces(request, done)
        return false
    }

    /** Nothing is waiting any more: the "Staff bill received" notifications in the phone's status bar go away too. */
    private fun clearAlerts(ctx: Context) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.activeNotifications.filter { n -> n.notification.channelId == FcmService.CHANNEL_ID &&
                n.notification.extras?.getCharSequence("android.title")?.toString() == "Staff bill received"
            }.forEach { nm.cancel(it.tag, it.id) }
        }
    }
}
