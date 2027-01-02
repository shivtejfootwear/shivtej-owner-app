package com.shivtej.owner.sync

import android.content.Context
import com.shivtej.owner.BuildConfig
import com.shivtej.owner.data.OpE
import com.shivtej.owner.data.Prefs
import com.shivtej.owner.data.Repo
import com.shivtej.owner.data.ShopSync
import com.shivtej.owner.net.Api
import com.shivtej.owner.net.ApiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

data class SyncState(
    val running: Boolean = false,
    val lastSync: Long = 0,
    val lastError: String? = null,
    val authError: Boolean = false,
    /** Not an error: staff / customers / suppliers stay on this phone until "owner_update_2_migration.sql" is run. */
    val notice: String? = null
)

/**
 * Offline-first sync:
 *  1. push every queued operation in order (idempotent on the server through op ids / bill ids)
 *  2. pull products, orders, customers, bills and stock log
 * Stock is always sent as a DELTA, never as an absolute overwrite, so website/POS/owner changes never clobber each other.
 */
class SyncManager(
    private val repo: Repo,
    private val prefs: Prefs,
    scope: CoroutineScope,
    private val ctx: Context
) {
    val state = MutableStateFlow(SyncState(lastSync = prefs.lastSync))
    private val mutex = Mutex()
    private val kicks = Channel<Unit>(Channel.CONFLATED)

    /** Set while a sync run finds that the update-2 SQL is not installed on the server yet. */
    private var update2Missing = false
    /** Set while a sync run finds that the update-4 SQL (customer payments, photos, product videos) is not installed yet. */
    private var update4Missing = false
    /** Set while a sync run finds that the update-6 SQL (bill deletion) is not installed yet. */
    private var update6Missing = false
    /** Set while a sync run finds that the update-8 SQL (supplier payment changes, shop details) is not installed yet. */
    private var update8Missing = false
    /** Set while a sync run finds that the update-10 SQL (purchase bill change and delete) is not installed yet. */
    private var update10Missing = false
    /** Set while a sync run finds that the update-21 SQL (custom and extra size groups) is not installed yet. */
    private var update21Missing = false
    /** Set while a sync run finds that the update-24 SQL (categories under product types, capital letters) is not installed yet. */
    private var update24Missing = false
    /** Set while a sync run finds that the update-51 SQL (custom materials) is not installed yet. */
    private var update51Missing = false
    /** Set when a product pull left some products for later (an unsent change here): the marks are not saved, so the next check asks again. */
    private var productsHeld = false

    private val UPDATE2_OPS = setOf("UPSERT_STAFF", "UPSERT_CUSTOMER", "UPSERT_SUPPLIER", "CREATE_PURCHASE", "ADD_SUPPLIER_PAYMENT")
    private val UPDATE4_OPS = setOf("ADD_CUSTOMER_PAYMENT", "SET_CUSTOMER_PHOTO", "SET_SUPPLIER_PHOTO")
    private val UPDATE6_OPS = setOf("DELETE_POS_BILL", "RESTORE_POS_BILL")
    private val UPDATE8_OPS = setOf("SAVE_SUPPLIER_PAYMENT", "SAVE_SHOP")
    private val UPDATE10_OPS = setOf("SAVE_PURCHASE")
    private val UPDATE21_OPS = setOf("SAVE_SIZE_PRESETS")
    private val UPDATE24_OPS = setOf("SAVE_CATEGORY_TREE")
    private val UPDATE51_OPS = setOf("ADD_MATERIAL")

    /** Settings, size groups, categories and the bin are read at most this often (and at the 9:00 / 18:00 checks). */
    private val SLOW_EVERY_MS = 10 * 60_000L

    init {
        scope.launch {
            for (k in kicks) {
                syncNow()
                delay(400)
            }
        }
    }

    fun kick() {
        kicks.trySend(Unit)
        if (prefs.ownerCode.isNotBlank()) SyncWorker.enqueueNow(ctx)
    }

    /**
     * Runs when the app opens (force = true) and every minute while it is open: one small call asks the server which lists changed.
     * Only what changed is pulled. The whole product list is read at the 9:00 and 18:00 checks (even when nothing changed),
     * and once after an update.
     */
    suspend fun checkMarks(force: Boolean = false) {
        if (prefs.ownerCode.isBlank() || state.value.running || mutex.isLocked) return
        // the call blocks, so it runs on the IO thread; a failed check just waits for the next minute
        val marks = withContext(Dispatchers.IO) {
            runCatching { Api.rpc("owner_sync_marks", a(prefs.ownerCode)) }.getOrNull()
        } ?: return
        val now = marks.toString()
        val fullDue = !prefs.productsReconciledV1 || fullCheckDue(prefs.lastFullProductPull)
        if (!force && !fullDue && now == prefs.lastMarks) return
        // when a product was left for later, the marks are not saved: the next minute asks again until it is written
        if (syncNow() && !productsHeld) prefs.lastMarks = now
    }

    /** A quick refresh before a bill: skipped when a sync is running now or finished in the last [maxAgeMs]. */
    suspend fun syncIfStale(maxAgeMs: Long) {
        if (state.value.running || mutex.isLocked) return
        if (System.currentTimeMillis() - prefs.lastSync < maxAgeMs) return
        syncNow()
    }

    suspend fun syncNow(): Boolean = mutex.withLock {
        if (prefs.ownerCode.isBlank()) return@withLock false
        state.update { it.copy(running = true, lastError = null) }
        update2Missing = false
        update4Missing = false
        update6Missing = false
        update8Missing = false
        update10Missing = false
        update21Missing = false
        update24Missing = false
        update51Missing = false
        productsHeld = false
        try {
            withContext(Dispatchers.IO) {
                // settings, size groups and categories: read at most every 10 minutes and at the 9:00 / 18:00 checks.
                // A new phone reads them first (nothing saved yet), so blank details never overwrite the saved ones.
                val slow = System.currentTimeMillis() - prefs.lastSlowPull >= SLOW_EVERY_MS || fullCheckDue(prefs.lastSlowPull)
                if (slow) {
                    pullShopSettings()
                    pullSizePresets()
                    pullCategoryTree()
                    prefs.lastSlowPull = System.currentTimeMillis()
                }
                queueShopBackupIfDue()
                // a fresh block of bill numbers before this phone runs short (only works with internet)
                repo.fetchBillBlockIfLow()
                push()
                pull(slow)
                // after the products are downloaded: categories saved on products go back into the list (and up to the server)
                repo.restoreCategoriesFromProducts()
            }
            val now = System.currentTimeMillis()
            prefs.lastSync = now
            val note = when {
                update2Missing -> "Staff, customers, suppliers and purchases are saved on this phone. Run owner_update_2_migration.sql in Supabase to share them with the server."
                update4Missing -> "Customer payments, photos and product videos are saved on this phone. Run owner_update_4_media_ledger_tasks.sql in Supabase to share them with the server."
                update6Missing -> "Bill deletions are saved on this phone. Run owner_update_6_bill_delete.sql and owner_update_6b_bill_restore.sql in Supabase to share them with the server."
                update8Missing -> "Supplier payment changes, returns and shop details are saved on this phone. Run owner_update_8_shop_and_supplier_edit.sql in Supabase to share them with the server."
                update10Missing -> "Purchase bill changes and deletions are saved on this phone. Run owner_update_10_purchase_edit.sql in Supabase to share them with the server."
                update21Missing -> "Custom and extra size groups are saved on this phone. Run owner_update_21_size_presets.sql in Supabase to share them with the server."
                update24Missing -> "Categories and capital letters are saved on this phone. Run owner_update_24_categories.sql in Supabase to share them with the server."
                update51Missing -> "Custom materials are saved on this phone. Run owner_update_51_custom_materials.sql in Supabase to share them with the server."
                else -> null
            }
            state.update { it.copy(running = false, lastSync = now, authError = false, lastError = null, notice = note) }
            true
        } catch (e: CancellationException) {
            state.update { it.copy(running = false) }
            throw e
        } catch (e: ApiError) {
            val msg = when {
                e.isAuth -> "Owner code was rejected by the server"
                e.code == "PGRST202" -> "Supabase setup SQL is not installed yet"
                else -> e.message
            }
            state.update { it.copy(running = false, authError = e.isAuth, lastError = msg) }
            false
        } catch (e: IOException) {
            state.update { it.copy(running = false, lastError = "No connection - changes are saved and will sync automatically") }
            false
        } catch (e: Exception) {
            state.update { it.copy(running = false, lastError = e.message ?: e.toString()) }
            false
        }
    }

    private fun a(code: String) = JSONObject().put("p_code", code)

    /**
     * Reads a whole server list in pages of 500. The server gives at most 1000 rows per call and cuts the rest without an error,
     * so one call is never the whole list. [since] keeps only the rows changed after that time; [keyField] is the key the next page starts after.
     */
    private suspend fun pagedList(fn: String, code: String, keyField: String, since: String? = null): JSONArray {
        val all = JSONArray()
        var after = ""
        var pages = 0
        while (pages++ < 200) {
            val args = a(code).put("p_after", after).put("p_limit", 500)
            if (since != null) args.put("p_since", since)
            val page = Api.rpc(fn, args) as? JSONArray ?: break
            for (i in 0 until page.length()) all.put(page.get(i))
            if (page.length() < 500) break
            val next = page.getJSONObject(page.length() - 1).optString(keyField)
            if (next.isBlank() || next == after) break
            after = next
        }
        return all
    }

    /** A full list read in pages. Until its paged SQL is installed, the old single call is used (it only adds and updates, never removes). */
    private suspend fun readFullList(paged: String, old: String, keyField: String): JSONArray? =
        try {
            pagedList(paged, prefs.ownerCode, keyField)
        } catch (e: ApiError) {
            if (e.code == "PGRST202") Api.rpc(old, a(prefs.ownerCode)) as? JSONArray else throw e
        }

    // ------------------------------------------------------------------ push
    private suspend fun push() {
        val code = prefs.ownerCode
        repo.dropReplacedOps()
        for (op in repo.pendingOps()) {
            // the purchase this payment belongs to was refused (kept as REJECTED on this phone): never send it
            if (op.type == "ADD_SUPPLIER_PAYMENT" && repo.paymentRejected(op.refId)) continue
            try {
                execute(op, code)
                repo.markOp(op.id, "DONE", null)
                when (op.type) {
                    "CREATE_POS_BILL" -> repo.billSynced(op.refId)
                    "UPDATE_POS_BILL" -> repo.billSyncedIfIdle(op.refId)
                    "UPDATE_ORDER" -> repo.orderSyncedIfIdle(op.refId)
                    "RETURN_EXCHANGE" -> repo.returnSynced(op.refId)
                    "UPSERT_STAFF" -> repo.staffSyncedIfIdle(op.refId)
                    "UPSERT_CUSTOMER" -> repo.posCustomerSyncedIfIdle(op.refId)
                    "UPSERT_SUPPLIER" -> repo.supplierSyncedIfIdle(op.refId)
                    "CREATE_PURCHASE" -> repo.purchaseSyncedIfIdle(op.refId)
                    "SAVE_PURCHASE" -> repo.purchaseSyncedIfIdle(op.refId)
                    "ADD_SUPPLIER_PAYMENT" -> repo.paymentSynced(op.refId)
                    "ADD_CUSTOMER_PAYMENT" -> repo.customerPaymentSynced(op.refId)
                    "SAVE_SUPPLIER_PAYMENT" -> repo.paymentSyncedIfIdle(op.refId)
                }
            } catch (e: ApiError) {
                if (e.code == "PGRST202" && op.type in UPDATE2_OPS) {
                    // the update-2 SQL is not installed yet: keep the change waiting (nothing is lost) and carry on with the rest
                    update2Missing = true
                    continue
                }
                if (e.code == "PGRST202" && op.type in UPDATE4_OPS) {
                    // the update-4 SQL is not installed yet: same as above
                    update4Missing = true
                    continue
                }
                if (e.code == "PGRST202" && op.type in UPDATE6_OPS) {
                    // the update-6 SQL (bill deletion) is not installed yet: same as above
                    update6Missing = true
                    continue
                }
                if (e.code == "PGRST202" && op.type in UPDATE8_OPS) {
                    // the update-8 SQL (supplier payment changes, shop details) is not installed yet: same as above
                    update8Missing = true
                    continue
                }
                if (e.code == "PGRST202" && op.type in UPDATE21_OPS) {
                    // the update-21 SQL (custom and extra size groups) is not installed yet: same as above
                    update21Missing = true
                    continue
                }
                if (e.code == "PGRST202" && op.type in UPDATE24_OPS) {
                    // the update-24 SQL (categories) is not installed yet: same as above
                    update24Missing = true
                    continue
                }
                if (e.code == "PGRST202" && op.type in UPDATE51_OPS) {
                    // the update-51 SQL (custom materials) is not installed yet: same as above
                    update51Missing = true
                    continue
                }
                if (e.code == "PGRST202" && op.type in UPDATE10_OPS) {
                    // the update-10 SQL (purchase bill change and delete) is not installed yet: same as above
                    update10Missing = true
                    continue
                }
                if (e.isAuth || e.status >= 500 || e.code == "PGRST202") throw e
                // a clear refusal (400 / 409 / 422) keeps the record on this phone as REJECTED with the reason; timeouts and
                // rate limits stay FAILED and are retried
                val refused = e.status == 400 || e.status == 409 || e.status == 422
                val why = e.message ?: "Refused by the server"
                when {
                    // a website order deleted on the server (old test orders): nothing to update, so it is dropped here too
                    op.type == "UPDATE_ORDER" && why.contains("ORDER_NOT_FOUND") -> repo.dropMissingOrder(op.id, op.refId)
                    refused && op.type == "RETURN_EXCHANGE" -> repo.markRejectedReturn(op.id, op.refId, why)
                    refused && op.type == "CREATE_PURCHASE" -> repo.markRejectedPurchase(op.id, op.refId, why)
                    refused && op.type == "ADD_SUPPLIER_PAYMENT" -> repo.markRejectedPayment(op.id, op.refId, why)
                    refused && op.type == "ADD_CUSTOMER_PAYMENT" -> repo.markRejectedCustomerPayment(op.id, op.refId, why)
                    else -> repo.markOp(op.id, "FAILED", e.message)
                }
            }
        }
        repo.dropReplacedOps()      // a newer save went through: the refused old copy no longer shows as "Failed"
        // sent operations are kept (no automatic deletion of sync history)
    }

    private suspend fun execute(op: OpE, code: String) {
        when (op.type) {
            "ADD_PRODUCT", "UPDATE_PRODUCT", "BARCODE_ASSIGNMENT" -> {
                val p = JSONObject(op.payload)
                uploadImagesIn(p, op.refId, code)
                Api.rpc("owner_upsert_product", a(code).put("p", p))
                syncVideos(code, op.refId, p)
            }
            "DELETE_PRODUCT" -> Api.rpc("owner_delete_product", a(code).put("p_id", op.refId))
            "BIN_PUT" -> JSONObject(op.payload).let { o -> Api.rpc("owner_bin_put", a(code).put("p_kind", o.optString("kind"))
                .put("p_ref", o.optString("ref")).put("p_label", o.optString("label")).put("p_detail", o.optString("detail"))) }
            "BIN_RESTORE" -> JSONObject(op.payload).let { o -> Api.rpc("owner_bin_restore", a(code).put("p_kind", o.optString("kind"))
                .put("p_ref", o.optString("ref"))) }
            "UPDATE_STOCK" -> {
                val p = JSONObject(op.payload)
                Api.rpc("owner_apply_stock", a(code)
                    .put("p_product", p.getString("productId")).put("p_colour", p.getString("colour"))
                    .put("p_size", p.getString("size")).put("p_delta", p.getInt("delta"))
                    .put("p_op", p.getString("opId")).put("p_reason", p.optString("reason", "MANUAL")))
            }
            "CREATE_POS_BILL" -> Api.rpc("owner_create_bill", a(code).put("p", JSONObject(op.payload)))
            "UPDATE_POS_BILL" -> Api.rpc("owner_update_bill", a(code).put("p", JSONObject(op.payload)))
            "STAFF_BILL_DONE" -> {
                val p = JSONObject(op.payload)
                Api.rpc("owner_staff_bill_done", a(code).put("p_id", p.getString("p_id")).put("p_pos_bill_id", p.optString("p_pos_bill_id")))
            }
            "ADD_CUSTOMER_PAYMENT" -> Api.rpc("owner_add_customer_payment", a(code).put("p", JSONObject(op.payload)))
            "DELETE_POS_BILL" -> Api.rpc("owner_delete_bill", a(code).put("p", JSONObject(op.payload)))
            "RESTORE_POS_BILL" -> Api.rpc("owner_restore_bill", a(code).put("p", JSONObject(op.payload)))
            "SET_CUSTOMER_PHOTO" -> {
                val p = JSONObject(op.payload)
                val url = photoUrlFor(p.optString("photo_local", ""), "customers/${p.getString("mobile")}") ?: return
                Api.rpc("owner_set_customer_photo", a(code).put("p_mobile", p.getString("mobile")).put("p_url", url))
            }
            "SET_SUPPLIER_PHOTO" -> {
                val p = JSONObject(op.payload)
                val url = photoUrlFor(p.optString("photo_local", ""), "suppliers/${p.getString("id")}") ?: return
                Api.rpc("owner_set_supplier_photo", a(code).put("p_id", p.getString("id")).put("p_url", url))
            }
            "RETURN_EXCHANGE" -> Api.rpc("owner_process_return", a(code).put("p", JSONObject(op.payload)))
            "UPSERT_STAFF" -> Api.rpc("owner_upsert_staff", a(code).put("p", JSONObject(op.payload)))
            "UPSERT_CUSTOMER" -> Api.rpc("owner_upsert_customer", a(code).put("p", JSONObject(op.payload)))
            "UPSERT_SUPPLIER" -> Api.rpc("owner_upsert_supplier", a(code).put("p", JSONObject(op.payload)))
            "CREATE_PURCHASE" -> {
                val p = JSONObject(op.payload)
                val local = p.optString("bill_file", "")
                p.remove("bill_file")
                if (local.isNotBlank()) {
                    val f = File(local)
                    // a missing local copy is skipped; a network failure throws IOException and the operation is retried
                    if (f.exists()) {
                        val isPdf = f.extension.equals("pdf", ignoreCase = true)
                        val ext = if (isPdf) "pdf" else "jpg"
                        val mime = if (isPdf) "application/pdf" else "image/jpeg"
                        val url = try {
                            Api.uploadFile("supplier-bills", "${op.refId}/${UUID.randomUUID()}.$ext", f.readBytes(), mime)
                        } catch (e: ApiError) {
                            // an upload problem (for example the bucket is not created yet) must NOT reject the bill: it is retried
                            throw IOException("The bill photo could not be uploaded (${e.message}). It will be retried.")
                        }
                        p.put("bill_file_url", url)
                    }
                }
                Api.rpc("owner_create_purchase", a(code).put("p", p))
            }
            "ADD_SUPPLIER_PAYMENT" -> Api.rpc("owner_add_supplier_payment", a(code).put("p", JSONObject(op.payload)))
            "SAVE_SUPPLIER_PAYMENT" -> Api.rpc("owner_save_supplier_payment", a(code).put("p", JSONObject(op.payload)))
            "SAVE_SHOP" -> Api.rpc("owner_save_shop_settings", a(code).put("p", JSONObject(op.payload)))
            "SAVE_SIZE_PRESETS" -> Api.rpc("owner_save_size_presets", a(code).put("p", JSONObject(op.payload)))
            "SAVE_CATEGORY_TREE" -> Api.rpc("owner_save_category_tree", a(code).put("p", JSONObject(op.payload)))
            "ADD_MATERIAL" -> Api.rpc("owner_add_material", a(code).put("p", JSONObject(op.payload)))
            "SAVE_PURCHASE" -> Api.rpc("owner_save_purchase", a(code).put("p", JSONObject(op.payload)))
            "UPDATE_ORDER" -> {
                val p = JSONObject(op.payload)
                Api.rpc("owner_update_order", a(code)
                    .put("p_id", p.getString("id")).put("p_status", p.getString("status"))
                    .put("p_tracking", p.optString("tracking", "")).put("p_courier", p.optString("courier", ""))
                    .put("p_shipping", p.optDouble("shipping", 0.0)))
            }
            else -> throw ApiError(400, null, "Unknown operation ${op.type}")
        }
    }

    /**
     * Uploads a profile photo and returns its URL. An empty local path means "remove the photo" (returns "").
     * Returns null when there is nothing to send (the local file is gone).
     */
    private fun photoUrlFor(local: String, folder: String): String? {
        if (local.isBlank()) return ""
        val f = File(local)
        if (!f.exists()) return null
        return Api.uploadFile("profile-photos", "$folder/${UUID.randomUUID()}.jpg", f.readBytes(), "image/jpeg")
    }

    /** Uploads the product videos that are still on this phone, then saves the full list on the server. */
    private suspend fun syncVideos(code: String, pid: String, p: JSONObject) {
        val arr = p.optJSONArray("videos") ?: return
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            when {
                s.startsWith("/") -> {
                    val f = File(s)
                    if (!f.exists()) continue
                    val url = prefs.uploadedUrl(s) ?: uploadVideo(code, pid, f).also { prefs.setUploaded(s, it) }
                    out.put(url)
                }
                s.isNotBlank() -> out.put(s)
            }
        }
        try {
            Api.rpc("owner_set_product_videos", a(code).put("p_id", pid).put("p_videos", out))
        } catch (e: ApiError) {
            if (e.code == "PGRST202") update4Missing = true else throw e
        }
    }

    private fun videoMime(f: File): String = when (f.extension.lowercase()) {
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        else -> "video/mp4"
    }

    private suspend fun uploadImagesIn(p: JSONObject, pid: String, code: String) {
        val mapping = HashMap<String, String>()
        fun fix(arr: JSONArray?): JSONArray {
            val out = JSONArray()
            if (arr == null) return out
            for (i in 0 until arr.length()) {
                val s = arr.optString(i)
                if (s.startsWith("/")) {
                    val url = upload(s, pid, code)
                    if (url != null) { mapping[s] = url; out.put(url) }
                } else if (s.isNotBlank()) out.put(s)
            }
            return out
        }
        p.put("images", fix(p.optJSONArray("images")))
        val cols = p.optJSONArray("colours")
        if (cols != null) for (i in 0 until cols.length()) {
            val c = cols.getJSONObject(i)
            c.put("images", fix(c.optJSONArray("images")))
        }
        repo.replaceImageRefs(pid, mapping)
    }

    /** Sends one product photo to the private B2 bucket. Returns its object name, saved in products.images. */
    private fun upload(path: String, pid: String, code: String): String? {
        prefs.uploadedUrl(path)?.let { return it }
        val f = File(path)
        if (!f.exists()) return null
        val bytes = f.readBytes()
        // "Supabase + B2 backup" (storage card): the photo goes to B2 first (backup), then the SAME file name
        // to Supabase, and the Supabase link is saved (website and apps show it from there, fast).
        // The B2 backup name is the part after ".../product-images/", so it is never lost.
        // Supabase at 900 MB, or not reachable: B2 only. B2 not reachable: Supabase only. A photo is never lost.
        val b2Name = if (MediaStorage.b2Available(prefs)) {
            try {
                Api.uploadProductPhoto(code, pid, bytes, "image/jpeg").also { UploadNotices.set("Backblaze B2", "Photo") }
            } catch (e: Exception) { null }
        } else null
        val result = if (MediaStorage.photosToSupabase(prefs) || b2Name == null) {
            val sPath = b2Name ?: "products/$pid/${UUID.randomUUID()}.jpg"
            val url = try {
                Api.uploadImage(sPath, bytes, "image/jpeg").also { UploadNotices.set("Supabase Storage", "Photo") }
            } catch (e: Exception) { if (b2Name == null) throw e else null }
            if (url != null && prefs.supaFilesBytes >= 0) prefs.supaFilesBytes = prefs.supaFilesBytes + bytes.size
            url ?: b2Name!!
        } else b2Name!!
        prefs.setUploaded(path, result)
        return result
    }

    /** One product video: B2 first (while there is room), otherwise the Supabase video bucket. Returns the saved name or URL. */
    private fun uploadVideo(code: String, pid: String, f: File): String {
        val mime = videoMime(f)
        if (MediaStorage.b2Available(prefs)) {
            try {
                val name = Api.uploadProductPhoto(code, pid, f.readBytes(), mime, kind = "video")
                UploadNotices.set("Backblaze B2", "Video")
                return name
            } catch (e: Exception) { }
        }
        val url = Api.uploadFile("product-videos", "$pid/${UUID.randomUUID()}.mp4", f.readBytes(), mime)
        UploadNotices.set("Supabase Storage", "Video")
        return url
    }

    /**
     * Once a day (the first sync of the day) and after every app update, the shop and bill details are sent to the server.
     * Sync runs about every 15 minutes, so "once a day" means the first sync after the day starts.
     */
    private suspend fun queueShopBackupIfDue() {
        if (prefs.ownerCode.isBlank()) return
        val today = java.time.LocalDate.now().toString()
        if (prefs.shopBackupDay == today && prefs.shopBackupVersion == BuildConfig.VERSION_CODE) return
        repo.queueShopSettings(ShopSync.payload(prefs))
        prefs.shopBackupDay = today
        prefs.shopBackupVersion = BuildConfig.VERSION_CODE
    }

    /** Restores the custom and extra size groups from the server, but only when the server copy is newer than this phone's. */
    private suspend fun pullSizePresets() {
        try {
            val r = Api.rpc("owner_get_size_presets", a(prefs.ownerCode)) as? JSONObject ?: return
            if (!r.optBoolean("exists", false)) return
            val data = r.optJSONObject("data") ?: return
            val at = r.optLong("updated_at_ms", 0L)
            if (at > prefs.sizePresetsEditedAt) {
                prefs.sizePresetsJson = data.toString()
                prefs.sizePresetsEditedAt = at
            }
        } catch (e: ApiError) {
            if (e.code == "PGRST202") update21Missing = true else throw e
        }
    }

    /** Restores the categories under product types from the server, but only when the server copy is newer than this phone's. */
    private suspend fun pullCategoryTree() {
        try {
            val r = Api.rpc("owner_get_category_tree", a(prefs.ownerCode)) as? JSONObject ?: return
            if (!r.optBoolean("exists", false)) return
            val data = r.optJSONObject("data") ?: return
            val at = r.optLong("updated_at_ms", 0L)
            // the server's list is the truth. Only a category change still waiting to be sent from this phone is kept
            // (it goes up first). The old time check let a phone keep an old list (e.g. without CHAPPLE) forever.
            if (!repo.categoryTreeWaiting() && data.toString() != prefs.categoryTreeJson) {
                prefs.categoryTreeJson = data.toString()
                prefs.categoryTreeEditedAt = at
            }
        } catch (e: ApiError) {
            if (e.code == "PGRST202") update24Missing = true else throw e
        }
    }

    /** Restores the shop and bill details from the server, but only when the server copy is newer than this phone's. */
    private suspend fun pullShopSettings() {
        try {
            val r = Api.rpc("owner_get_shop_settings", a(prefs.ownerCode)) as? JSONObject ?: return
            if (!r.optBoolean("exists", false)) return
            val data = r.optJSONObject("data") ?: return
            val at = r.optLong("updated_at_ms", 0L)
            if (at > prefs.shopEditedAt) ShopSync.apply(prefs, data, at)
        } catch (e: ApiError) {
            if (e.code == "PGRST202") update8Missing = true else throw e
        }
    }

    // Products: the full list at 9:00 and 18:00 (and the first time); between them only what changed since the last pull.
    private suspend fun pullProducts(code: String) {
        // the whole product list at the 9:00 and 18:00 stock checks (and on the first run); between them only the changed products come
        // once after this version: a full read, so a phone that kept products the server no longer has is cleaned now
        val full = prefs.productWatermark.isBlank() || !prefs.productsPagedV1 || !prefs.productsReconciledV1 || fullCheckDue(prefs.lastFullProductPull)
        val arr = try {
            pagedList("owner_list_products_page", code, "id", if (full) null else prefs.productWatermark)
        } catch (e: ApiError) {
            // the paged SQL is not installed yet: nothing changes on this phone, the next pull tries again
            if (e.code == "PGRST202") return else throw e
        }
        // a full list is the whole catalogue (read in complete pages), so products it does not have are dropped here;
        // between the checks only the delete events remove products (pullProductDeletes)
        val skipped = if (full) repo.applyServerProductsComplete(arr) else repo.applyServerProducts(arr)
        if (skipped > 0) productsHeld = true
        if (full) { prefs.lastFullProductPull = System.currentTimeMillis(); prefs.productsPagedV1 = true; prefs.productsReconciledV1 = true }
        // a product left out because this phone has an unsent change keeps the watermark where it was,
        // so that change is asked for again next time; otherwise the next pull starts 10 minutes before the newest change seen
        if (skipped == 0) newestUpdatedAt(arr)?.let { prefs.productWatermark = java.time.Instant.ofEpochMilli(it - 600_000L).toString() }
    }

    /** Bills changed since the last pull (the server sends the time of each change), read in pages. Waits if the paged SQL is not installed yet. */
    private suspend fun pullBills(code: String, full: Boolean) {
        // bills of EVERY phone come here; the whole list comes at the 9:00 / 18:00 checks so no bill can be missed
        val since = if (full) null else prefs.billWatermark.ifBlank { "1970-01-01T00:00:00Z" }
        val bills = try {
            pagedList("owner_list_bills_page", code, "id", since)
        } catch (e: ApiError) {
            if (e.code == "PGRST202") return else throw e
        }
        // returns still come as a list: only the bills and returns together show which pieces are still out
        val returns = readFullList("owner_list_returns_page", "owner_list_returns", "id")
        val held = repo.applyServerBills(bills, returns ?: JSONArray())
        // a bill with an unsent change here keeps the watermark where it was, so that bill is asked for again later
        if (held == 0) newestAt(bills, "updated_at")?.let { prefs.billWatermark = java.time.Instant.ofEpochMilli(it - 600_000L).toString() }
    }

    /** Products the server took off (Recycle Bin, here or on another phone) since the last pull. */
    private suspend fun pullProductDeletes(code: String) {
        val since = prefs.productDeleteWatermark.ifBlank { "1970-01-01T00:00:00Z" }
        val arr = (try {
            Api.rpc("owner_list_product_deletes_since", a(code).put("p_since", since)) as? JSONArray
        } catch (e: ApiError) {
            if (e.code == "PGRST202") null else throw e   // the new SQL is not installed yet: nothing to take off
        }) ?: return
        val ids = (0 until arr.length()).map { arr.optJSONObject(it)?.optString("product_id").orEmpty() }
        val held = repo.applyServerProductDeletes(ids)
        if (held == 0) newestAt(arr, "removed_at")?.let { prefs.productDeleteWatermark = java.time.Instant.ofEpochMilli(it - 600_000L).toString() }
    }

    /** The product ids in a server list. */
    private fun idsOf(arr: JSONArray): Set<String> =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotBlank() } }.toSet()

    /** The newest time in [field] across a server list, or null. */
    private fun newestAt(arr: JSONArray, field: String): Long? {
        var best: Long? = null
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i)?.optString(field).orEmpty()
            if (s.isBlank()) continue
            val t = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }
                .recoverCatching { java.time.LocalDateTime.parse(s).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
                .getOrNull() ?: continue
            if (best == null || t > best) best = t
        }
        return best
    }

    /** True when a 9:00 or 18:00 check has come since [lastFull]. */
    private fun fullCheckDue(lastFull: Long): Boolean {
        val now = System.currentTimeMillis()
        fun at(hour: Int, daysAgo: Int): Long = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            add(java.util.Calendar.DAY_OF_MONTH, -daysAgo)
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val latest = listOf(at(9, 0), at(18, 0), at(9, 1), at(18, 1)).filter { it <= now }.maxOrNull() ?: 0L
        return lastFull < latest
    }

    /** The newest updated_at in a product list (server time), or null when none can be read. */
    private fun newestUpdatedAt(arr: JSONArray): Long? {
        var best: Long? = null
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i)?.optString("updated_at").orEmpty()
            if (s.isBlank()) continue
            val t = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }
                .recoverCatching { java.time.LocalDateTime.parse(s).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }
                .getOrNull() ?: continue
            if (best == null || t > best) best = t
        }
        return best
    }

    // ------------------------------------------------------------------ pull
    private suspend fun pull(slow: Boolean) {
        val code = prefs.ownerCode
        // the lists come as "changed since the last pull"; the whole list comes at the 9:00 and 18:00 checks and the first time
        val full = fullCheckDue(prefs.lastFullListPull)
        pullProductDeletes(code)   // first: removed products go before the product list is applied
        pullProducts(code)
        pullSince("owner_list_orders_page", "orders", "id", full) { repo.applyServerOrders(it) }
        pullSince("owner_list_customers_page", "customers", "mobile", full) { repo.applyServerCustomers(it) }
        repo.resetSoldFromServer()   // once: the sold list is rebuilt from the server bills (waits while a change is still to be sent)
        pullBills(code, full)
        (Api.rpc("owner_stock_log", a(code).put("p_after", prefs.lastLogId)) as? JSONArray)?.let {
            val max = repo.applyServerLog(it)
            if (max > prefs.lastLogId) prefs.lastLogId = max
        }
        // update 2 / 4 lists: when the extra SQL is not installed yet they are simply skipped (a normal state, not an error)
        pullSince("owner_list_staff_page", "staff", "id", full, { update2Missing = true }) { repo.applyServerStaff(it) }
        pullSince("owner_list_pos_customers_page", "pos_customers", "mobile", full, { update2Missing = true }) { repo.applyServerPosCustomers(it) }
        pullSince("owner_list_suppliers_page", "suppliers", "id", full, { update2Missing = true }) { repo.applyServerSuppliers(it) }
        pullSince("owner_list_purchases_page", "purchases", "id", full, { update2Missing = true }) { repo.applyServerPurchases(it) }
        pullSince("owner_list_supplier_payments_page", "supplier_payments", "id", full, { update2Missing = true }) { repo.applyServerSupplierPayments(it) }
        pullSince("owner_list_customer_payments_page", "customer_payments", "id", full, { update4Missing = true }) { repo.applyServerCustomerPayments(it) }
        // custom materials (update 51): only the ones added since the last pull, from every phone
        pullSince("owner_list_materials_page", "materials", "id", full, { update51Missing = true }) { repo.applyServerMaterials(it) }
        if (slow) {
            // Recycle Bin (update 44): skipped until that SQL is installed. The bin has no change time, so it is read on the slow pass.
            try { (Api.rpc("owner_bin_list", a(code)) as? JSONArray)?.let { repo.applyServerBin(it) } }
            catch (e: ApiError) { if (e.code != "PGRST202") throw e }
        }
        if (full) prefs.lastFullListPull = System.currentTimeMillis()
    }

    /**
     * One owner list, read as "changed since" this phone's last pull (the whole list when [full] or the first time).
     * The watermark moves only after the rows are saved and keeps a 10-minute overlap, the same as products.
     * A deleted row is taken off by the full read at the 9:00 / 18:00 checks.
     */
    private suspend fun pullSince(fn: String, name: String, keyField: String, full: Boolean,
                                  onMissing: () -> Unit = {}, apply: suspend (JSONArray) -> Unit) {
        val wm = prefs.listWatermark(name)
        val since = if (full || wm.isBlank()) null else wm
        val arr = try {
            pagedList(fn, prefs.ownerCode, keyField, since)
        } catch (e: ApiError) {
            if (e.code == "PGRST202") { onMissing(); return } else throw e
        }
        apply(arr)
        newestUpdatedAt(arr)?.let { prefs.setListWatermark(name, java.time.Instant.ofEpochMilli(it - 600_000L).toString()) }
    }

    /** Validates the owner code against the server. */
    suspend fun verifyCode(code: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            Api.rpc("owner_ping", a(code))
            Result.success(Unit)
        } catch (e: ApiError) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
