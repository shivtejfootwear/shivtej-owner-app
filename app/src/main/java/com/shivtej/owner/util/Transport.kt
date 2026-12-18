package com.shivtej.owner.util

import android.content.Context
import com.shivtej.owner.App
import com.shivtej.owner.net.Api
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Goods of a purchase bill that came by transport (entered on the day the goods and the LR come). */
data class TransportEntry(
    val id: String = UUID.randomUUID().toString(),
    val supplierId: String = "",
    val purchaseId: String = "",
    val transport: String = "",
    val lr: String = "",
    val bookedOn: String = "",      // yyyy-MM-dd or ""
    val receivedOn: String = "",    // yyyy-MM-dd (the day entered); freight goes into that day's Day close
    val parcels: Int = 0,
    val freight: Double = 0.0,
    val note: String = "",
    val lrPhoto: String = "",       // on this phone
    val lrPhotoUrl: String = "",    // on the server
    val deleted: Boolean = false,
    val savedAt: Long = 0L
) {
    fun data(): JSONObject = JSONObject().put("transport", transport).put("lr", lr).put("booked_on", bookedOn)
        .put("parcels", parcels).put("freight", freight).put("note", note).put("lr_photo_url", lrPhotoUrl).put("saved_at", savedAt)

    fun toJson(): JSONObject = data().put("id", id).put("supplier_id", supplierId).put("purchase_id", purchaseId)
        .put("received_on", receivedOn).put("lr_photo", lrPhoto).put("deleted", deleted)

    companion object {
        fun fromJson(o: JSONObject) = TransportEntry(
            o.optString("id"), o.optString("supplier_id"), o.optString("purchase_id"), o.optString("transport"),
            o.optString("lr"), o.optString("booked_on"), o.optString("received_on"), o.optInt("parcels", 0),
            o.optDouble("freight", 0.0), o.optString("note"), o.optString("lr_photo"), o.optString("lr_photo_url"),
            o.optBoolean("deleted", false), o.optLong("saved_at", 0L)
        )
    }
}

/**
 * Transport register: kept on this phone at once and sent to the server (owner_update_40_brands_transport.sql).
 * A new phone brings the entries back from the server.
 */
object Transport {
    private const val PREFS = "transport"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(ctx: Context): List<TransportEntry> =
        sp(ctx).all.entries.filter { it.key.startsWith("t_") }.mapNotNull { e ->
            runCatching { TransportEntry.fromJson(JSONObject(e.value as String)) }.getOrNull()
        }.filter { !it.deleted }.sortedWith(compareByDescending<TransportEntry> { it.receivedOn }.thenByDescending { it.savedAt })

    fun get(ctx: Context, id: String): TransportEntry? =
        sp(ctx).getString("t_$id", null)?.let { runCatching { TransportEntry.fromJson(JSONObject(it)) }.getOrNull() }

    fun forBill(ctx: Context, purchaseId: String): TransportEntry? = all(ctx).firstOrNull { it.purchaseId == purchaseId }

    /** Freight of the transports entered for this day (goes into that day's Day close by itself). */
    fun freightOn(ctx: Context, day: String): List<TransportEntry> = all(ctx).filter { it.receivedOn == day && it.freight > 0 }

    /** Transport names already used (suggestions). */
    fun names(ctx: Context): List<String> = all(ctx).map { it.transport.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

    /** Saves on the phone, then tries the server. Returns true when the server also has it. */
    fun save(app: App, e: TransportEntry): Boolean {
        sp(app).edit().putString("t_${e.id}", e.toJson().toString()).putBoolean("pending_${e.id}", true).apply()
        return push(app, e.id)
    }

    private fun push(app: App, id: String): Boolean {
        var e = get(app, id) ?: return true
        val code = app.prefs.ownerCode
        if (code.isBlank()) return false
        return runCatching {
            // LR photo goes up once, then only its address is kept on the server
            if (e.lrPhoto.isNotBlank() && e.lrPhotoUrl.isBlank()) {
                val f = File(e.lrPhoto)
                if (f.exists()) {
                    val url = Api.uploadFile("supplier-bills", "transport/${e.id}/${UUID.randomUUID()}.jpg", f.readBytes(), "image/jpeg")
                    e = e.copy(lrPhotoUrl = url)
                    sp(app).edit().putString("t_${e.id}", e.toJson().toString()).apply()
                }
            }
            Api.rpc("owner_save_transport", JSONObject().put("p_code", code).put("p_id", e.id).put("p_supplier", e.supplierId)
                .put("p_purchase", e.purchaseId).put("p_received", e.receivedOn).put("p_data", e.data()).put("p_deleted", e.deleted))
            sp(app).edit().remove("pending_$id").apply()
        }.isSuccess
    }

    /** Background: sends entries not yet on the server, and brings back entries this phone does not have. */
    fun sync(app: App) {
        sp(app).all.keys.filter { it.startsWith("pending_") }.forEach { push(app, it.removePrefix("pending_")) }
        val code = app.prefs.ownerCode
        if (code.isBlank()) return
        val a = runCatching { Api.rpc("owner_list_transport", JSONObject().put("p_code", code)) as? JSONArray }.getOrNull() ?: return
        val ed = sp(app).edit()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val id = o.optString("id"); if (id.isBlank()) continue
            val d = o.optJSONObject("data") ?: JSONObject()
            val server = TransportEntry(id, o.optString("supplier_id"), o.optString("purchase_id"), d.optString("transport"),
                d.optString("lr"), d.optString("booked_on"), o.optString("received_on"), d.optInt("parcels", 0),
                d.optDouble("freight", 0.0), d.optString("note"), "", d.optString("lr_photo_url"),
                o.optBoolean("deleted", false), d.optLong("saved_at", 0L))
            val mine = get(app, id)
            if (mine == null || server.savedAt > mine.savedAt) ed.putString("t_$id", server.copy(lrPhoto = mine?.lrPhoto ?: "").toJson().toString())
        }
        ed.apply()
    }
}
