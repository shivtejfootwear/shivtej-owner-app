package com.shivtej.owner.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.shivtej.owner.net.Api
import com.shivtej.owner.util.BillMath
import com.shivtej.owner.util.Ledger
import com.shivtej.owner.util.MathLine
import com.shivtej.owner.util.PaymentAmt
import com.shivtej.owner.util.PurchaseAmt
import com.shivtej.owner.util.SupplierMath

// ------------------------------------------------------------------ models
/** barcode = the size's first barcode (kept for older code); barcodes = every piece barcode of this size. */
data class SizeStock(val size: String, val qty: Int, val barcode: String, val barcodes: List<String> = emptyList(),
    val mrp: Double = 0.0, val price: Double = 0.0)
data class Variant(val colour: String, val images: List<String>, val sizes: List<SizeStock>)
/** The name shown for a product is brand + article (the separate product name is no longer used). */
fun titleOf(brand: String, article: String, fallback: String): String =
    listOf(brand.trim(), article.trim()).filter { it.isNotEmpty() }.joinToString(" ").ifBlank { fallback.trim() }

/** Starter suggestions for the Product type field (the owner can type any other type too; it is then suggested next time). */
const val NEW_DAYS = 120L   // the NEW tag goes off this many days after a product was added (same as the website and staff app)

val PRODUCT_TYPE_START = listOf("चप्पल", "सैंडल", "शूज़", "लोफर", "फ्लिप फ्लॉप", "क्रॉप्स")

data class Product(
    val id: String,
    val article: String,
    val name: String,
    val brand: String,
    val category: String,
    val description: String,
    val mrp: Double,
    val price: Double,
    val active: Boolean,
    val newItem: Boolean,
    val images: List<String>,
    val variants: List<Variant>,
    val videos: List<String> = emptyList(),    // product videos (local file or https URL), added in update 4
    val productType: String = "",              // चप्पल, सैंडल, शूज़ ... (database version 14)
    val createdAt: Long = 0L,                  // date the product was added (database version 16); 0 = not known yet
    val subCategory: String = ""               // category under the product type, e.g. V BELT (database version 20)
) {
    val totalStock: Int get() = variants.sumOf { v -> v.sizes.sumOf { it.qty } }
    val allImages: List<String> get() = images + variants.flatMap { it.images }
    /** Photo of one colour (its own first photo); if that colour has none, the article's photo. */
    fun imageFor(colour: String): String =
        variants.firstOrNull { it.colour.equals(colour, ignoreCase = true) }?.images?.firstOrNull()
            ?: images.firstOrNull() ?: allImages.firstOrNull() ?: ""
    /** The NEW tag: on for a new item (switched on by default) until 120 days after it was added. */
    val isNewNow: Boolean get() = newItem && (createdAt <= 0L || System.currentTimeMillis() - createdAt < NEW_DAYS * 86_400_000L)
}

/** scanned = the barcode that was scanned (one piece), "" when found by search. */
data class Hit(val product: Product, val colour: String, val size: SizeStock, val scanned: String = "")

/** All piece barcodes of one size. When none exist yet, the old single barcode of the size is used. */
fun codesOf(pieces: List<PieceBarcodeE>, colour: String, size: String, fallback: String): List<String> {
    val list = pieces.filter { it.colour == colour && it.size == size }.map { it.barcode }.sorted()
    return if (list.isNotEmpty()) list else listOfNotNull(fallback.takeIf { it.isNotBlank() })
}

data class CartLine(
    val productId: String,
    val article: String,
    val name: String,
    val colour: String,
    val size: String,
    val barcode: String,
    val qty: Int,
    val price: Double,                 // SELLING RATE (the owner can change it while billing)
    val maxQty: Int,
    val mrp: Double = 0.0,             // printed MRP (0 = unknown -> the rate is used)
    val image: String = ""             // first product photo name (empty = no photo)
) { val total: Double get() = price * qty }

/** The first photo of a product as saved in the database (empty when it has none). */
fun firstImage(p: ProductE?): String = p?.let { runCatching { JSONArray(it.images).optString(0) }.getOrNull() }.orEmpty()

data class BillItem(
    val productId: String, val article: String, val name: String, val colour: String,
    val size: String, val barcode: String, val qty: Int, val price: Double,
    val mrp: Double = 0.0,
    /** how many of the barcodes (the last ones) the app chose itself, because the piece was billed without a scan */
    val auto: Int = 0
)

val ORDER_STATUSES = listOf("New", "Confirmed", "Packed", "Shipped", "Delivered", "Cancelled")
/** Statuses the owner can pick, plus the two the server sets itself when a return / exchange is processed. */
val ALL_ORDER_STATUSES = ORDER_STATUSES + listOf("Returned", "Exchanged")

/** One line of a return / exchange (items coming back, or replacement items handed out). */
data class RetLine(
    val productId: String, val article: String, val name: String,
    val colour: String, val size: String, val qty: Int, val price: Double,
    /** the returned piece's barcode (when it was scanned), so the server knows that piece is back in stock */
    val barcode: String = "",
    /** the item's MRP (shown on the Exchange / Return bill); 0 = not known */
    val mrp: Double = 0.0
)

fun retLineKey(l: RetLine): String = l.productId + "|" + l.colour.lowercase() + "|" + l.size

fun parseRetLines(json: String): List<RetLine> = try {
    val a = JSONArray(json)
    (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        RetLine(
            o.str("productId").ifBlank { o.str("id") }, o.str("article"), o.str("name"), o.str("colour"), o.str("size"),
            if (o.has("qty")) o.optInt("qty", 1) else o.optInt("q", 1), o.optDouble("price", 0.0),
            o.str("barcode"), o.optDouble("mrp", 0.0)
        )
    }
} catch (e: Exception) { emptyList() }

// ------------------------------------------------------------------ json helpers
fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k, "")
fun JSONObject.jsonText(k: String, def: String): String = if (isNull(k)) def else opt(k).toString()

fun JSONArray.strings(): List<String> = (0 until length()).mapNotNull { i ->
    when (val v = opt(i)) {
        is String -> v
        is Number -> v.toString().removeSuffix(".0")
        is JSONObject -> v.str("url").ifBlank { null }
        else -> null
    }
}

fun List<String>.toJsonText(): String = JSONArray(this).toString()
fun String.toStrList(): List<String> = try { JSONArray(this).strings() } catch (e: Exception) { emptyList() }

fun parseBillItems(json: String): List<BillItem> = try {
    val a = JSONArray(json)
    (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        BillItem(o.str("productId"), o.str("article"), o.str("name"), o.str("colour"), o.str("size"),
            o.str("barcode"), o.optInt("qty", 1), o.optDouble("price", 0.0), o.optDouble("mrp", 0.0), o.optInt("auto", 0))
    }
} catch (e: Exception) { emptyList() }

/** The barcodes written in one text, e.g. "111,222" (a line with two pieces). */
fun codeList(s: String): List<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

/** Extra details saved with a POS bill. */
data class BillExtra(
    val salesPersonId: String = "",
    val salesPerson: String = "",
    val customerName: String = "",
    val customerMobile: String = "",
    val customerAddress: String = "",
    val customerGender: String = "",      // "M" / "F" / ""
    val taxPercent: Double = 0.0,
    val amountPaid: Double? = null,       // null = paid in full
    val billDate: Long? = null            // null = now; set when the owner changed the bill date
)

/** One line of a supplier purchase bill. */
data class PurchaseLine(
    val productId: String, val article: String, val name: String,
    val colour: String, val size: String, val qty: Int, val cost: Double
)

fun parsePurchaseLines(json: String): List<PurchaseLine> = try {
    val a = JSONArray(json)
    (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        PurchaseLine(o.str("productId"), o.str("article"), o.str("name"), o.str("colour"), o.str("size"),
            o.optInt("qty", 0), o.optDouble("cost", 0.0))
    }
} catch (e: Exception) { emptyList() }

fun parseTime(s: String): Long = try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) { System.currentTimeMillis() }

private fun sizeKey(s: String): Double = s.toDoubleOrNull() ?: 9999.0

/**
 * Footwear size order. Kids sizes run 10, 11, 12, 13 and then 1, 2, 3, so when a colour has small sizes (1-5)
 * and 10-13 but none of 6-9, the 10-13 sizes come first (12, 13, 1, 2). Everything else is in number order.
 */
fun <T> sortShoeSizes(list: List<T>, size: (T) -> String): List<T> {
    val nums = list.mapNotNull { size(it).trim().toDoubleOrNull() }
    val kids = nums.any { it in 1.0..5.5 } && nums.any { it in 10.0..13.5 } && nums.none { it > 5.5 && it < 10.0 } && nums.none { it > 13.5 }
    return list.sortedBy { val k = sizeKey(size(it).trim()); if (kids && k in 10.0..13.5) k - 100.0 else k }
}

// ------------------------------------------------------------------ repository
/** One line of the Day activity screen. kind is a fixed word the screen uses for icon and colour. */
data class ActivityRow(val at: Long, val kind: String, val title: String, val detail: String,
                       /** the bill this line is about ("" = none), and the item (article, colour, size) for stock lines */
                       val billId: String = "", val article: String = "", val colour: String = "", val size: String = "",
                       /** stock lines: the item's id, pieces (+ / -), stock after it, why, and the bill or return it belongs to */
                       val pid: String = "", val pieces: Int = 0, val after: Int? = null, val why: String = "",
                       val group: String = "", val billNo: String = "")

private fun activityJsonList(s: String): List<String> =
    runCatching { JSONArray(s).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())

class Repo(private val db: AppDb, val prefs: Prefs) {
    /** Called with (name, 10-digit mobile) whenever a customer number is saved or billed (Google Contacts auto save). */
    var onCustomerSeen: ((String, String) -> Unit)? = null
    private val dao = db.dao()
    /** Called after every change made on this phone: the next download writes every product again (the safe way). */
    var onChanged: () -> Unit = {}
        set(v) { field = { synchronized(productRowHash) { productRowHash.clear() }; v() } }

    /**
     * Lists kept ready in memory for every screen (one database read shared by all screens instead of one per screen).
     * Screens open with the data already there, so a screen never shows "₹0 / no bills" while it loads.
     */
    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private fun <T> Flow<T>.ready(): Flow<T> = flowOn(Dispatchers.IO).shareIn(shareScope, SharingStarted.Eagerly, 1)

    /** The products straight from the database (always the newest, for stock checks before a bill is saved). */
    suspend fun productsNow(): List<Product> = productsQuery.first()

    val products: Flow<List<Product>> by lazy { productsQuery.ready() }

    private val productsQuery: Flow<List<Product>> =
        combine(dao.observeProducts(), dao.observeVariants(), dao.observeSizes(), dao.observePieces()) { ps, vs, ss, pcs ->
            val vmap = vs.groupBy { it.productId }
            val smap = ss.groupBy { it.productId }
            val pmap = pcs.groupBy { it.productId }
            ps.map { p ->
                val sizes = smap[p.id] ?: emptyList()
                val variants = (vmap[p.id] ?: emptyList()).map { v ->
                    Variant(
                        v.colour, v.images.toStrList(),
                        sortShoeSizes(sizes.filter { it.colour == v.colour }) { it.size }
                            .map { SizeStock(it.size, it.qty, it.barcode, codesOf(pmap[p.id] ?: emptyList(), it.colour, it.size, it.barcode), it.mrp, it.price) }
                    )
                }.sortedBy { it.colour.lowercase() }
                Product(p.id, p.article, titleOf(p.brand, p.article, p.name), p.brand, p.category, p.description, p.mrp, p.price,
                    p.active, p.newItem, p.images.toStrList(), variants, p.videos.toStrList(), productType = p.productType, createdAt = p.createdAt, subCategory = p.subCategory)
            }
        }

    val bills = dao.observeBills().ready()
    val deletedBills = dao.observeDeletedBills()
    val stockLog = dao.observeLog()
    val orders = dao.observeOrders().ready()
    val customers = dao.observeCustomers().ready()
    val returns = dao.observeReturns().ready()
    // ---------------------------------------------------------- Recycle Bin (update 44)
    /** One thing in the Recycle Bin. kind = STAFF, CUSTOMER, SUPPLIER, PAYMENT or PRODUCT. */
    data class BinEntry(val kind: String, val refId: String, val label: String, val detail: String, val deletedAt: Long)
    private val _bin = MutableStateFlow(readBin(prefs.binJson))
    val bin: StateFlow<List<BinEntry>> = _bin
    private fun readBin(json: String): List<BinEntry> = runCatching {
        val a = JSONArray(json)
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            BinEntry(o.str("kind"), o.str("ref_id"), o.str("label"), o.str("detail"),
                o.optLong("at").takeIf { it > 0 } ?: parseTime(o.str("deleted_at"))) } }
    }.getOrDefault(emptyList())
    private fun saveBin(l: List<BinEntry>) {
        _bin.value = l
        prefs.binJson = JSONArray(l.map { JSONObject().put("kind", it.kind).put("ref_id", it.refId).put("label", it.label)
            .put("detail", it.detail).put("at", it.deletedAt) }).toString()
    }
    fun inBin(kind: String, ref: String): Boolean = _bin.value.any { it.kind == kind && it.refId == ref }
    private fun hidden(b: List<BinEntry>, kind: String): Set<String> = b.filter { it.kind == kind }.map { it.refId }.toSet()

    // staff, customers and suppliers in the Recycle Bin are hidden everywhere in the app (their old bills stay)
    val staff = combine(dao.observeStaff(), _bin) { l, b -> hidden(b, "STAFF").let { h -> l.filter { it.id !in h } } }.ready()
    val posCustomers = combine(dao.observePosCustomers(), _bin) { l, b -> hidden(b, "CUSTOMER").let { h -> l.filter { it.mobile !in h } } }.ready()
    val suppliers = combine(dao.observeSuppliers(), _bin) { l, b -> hidden(b, "SUPPLIER").let { h -> l.filter { it.id !in h } } }.ready()
    val purchases = dao.observePurchases().ready()
    val changeLog = dao.observeChanges()
    val sizeRequests = dao.observeSizeRequests()

    /** Saves a customer waiting for a size. Only the last 10 digits of the mobile are kept. */
    suspend fun addSizeRequest(mobile: String, name: String, article: String, size: String) {
        dao.putSizeRequest(SizeRequestE(UUID.randomUUID().toString(), mobile.filter { it.isDigit() }.takeLast(10),
            name.trim(), article.trim(), size.trim(), System.currentTimeMillis()))
    }
    suspend fun deleteSizeRequest(id: String) = dao.delSizeRequest(id)
    val supplierPayments = dao.observeSupplierPayments().ready()
    val customerPayments = dao.observeCustomerPayments().ready()
    val tasks = dao.observeTasks()
    val pendingOps = dao.observePending()
    suspend fun pendingCount(): Int = dao.observePending().first()
    val failedOps = dao.observeFailed()
    val failedOpList = dao.observeFailedOps()

    private suspend fun enqueue(type: String, ref: String, payload: JSONObject, opId: String = UUID.randomUUID().toString()) {
        val op = OpE(opId = opId, type = type, refId = ref, payload = payload.toString(), createdAt = System.currentTimeMillis())
        dao.addOp(op)
        // a product changed on this phone is written again from the next download (not skipped as "unchanged")
        synchronized(productRowHash) { productRowHash.remove(ref); productsTouchedBy(op).forEach { productRowHash.remove(it) } }
    }

    // ---------------------------------------------------------- products
    suspend fun load(id: String): Product? {
        val p = dao.product(id) ?: return null
        val sizes = dao.sizesOf(id)
        val pieces = dao.piecesOf(id)
        val vars = dao.variantsOf(id).map { v ->
            Variant(v.colour, v.images.toStrList(),
                sortShoeSizes(sizes.filter { it.colour == v.colour }) { it.size }
                    .map { SizeStock(it.size, it.qty, it.barcode, codesOf(pieces, it.colour, it.size, it.barcode), it.mrp, it.price) })
        }.sortedBy { it.colour.lowercase() }
        return Product(p.id, p.article, titleOf(p.brand, p.article, p.name), p.brand, p.category, p.description, p.mrp, p.price,
            p.active, p.newItem, p.images.toStrList(), vars, p.videos.toStrList(), productType = p.productType, createdAt = p.createdAt, subCategory = p.subCategory)
    }

    fun productJson(p: Product): JSONObject {
        val cols = JSONArray()
        for (v in p.variants) {
            val sizes = JSONArray()
            for (s in v.sizes) {
                val codes = s.barcodes.ifEmpty { listOfNotNull(s.barcode.takeIf { it.isNotBlank() }) }
                val o = JSONObject().put("size", s.size).put("qty", s.qty).put("barcode", s.barcode)
                    .put("barcodes", JSONArray(codes)).put("mrp", s.mrp).put("price", s.price)
                // boxes used again (in stock, or sold from this size): their old bills go up with the item, so the server knows which sale counts
                val again = JSONObject()
                for ((c, bills) in usedBoxesOf(p.id, v.colour, s.size, codes)) again.put(c, JSONArray(bills))
                if (again.length() > 0) o.put("old_bills", again)
                sizes.put(o)
            }
            cols.put(JSONObject().put("name", v.colour).put("images", JSONArray(v.images)).put("sizes", sizes))
        }
        return JSONObject()
            .put("id", p.id).put("article", p.article).put("name", p.name)
            .put("description", p.description).put("brand", p.brand).put("category", p.category).put("product_type", p.productType).put("sub_category", p.subCategory)
            .put("price", p.price).put("mrp", p.mrp).put("active", p.active).put("new_item", p.newItem)
            .put("images", JSONArray(p.images)).put("colours", cols)
            .put("videos", JSONArray(p.videos))
    }


    /**
     * Stock check (applied): for each size of these products, qty = pieces scanned (kept barcodes) + pieces
     * counted by hand without barcode. Barcodes that were not scanned leave the size. Returns sizes changed.
     */
    suspend fun applyStockCheck(products: List<Product>, scanned: Set<String>, manual: Map<String, Int>, onlyColour: String = ""): Int {
        var changed = 0
        for (p in products) {
            var productChanged = false
            val variants = p.variants.map { v ->
                // a colour filter: the other colours of the product are left as they are
                if (onlyColour.isNotEmpty() && v.colour.trim().uppercase() != onlyColour) v else
                v.copy(sizes = v.sizes.map { s ->
                    val key = "${p.id}|${v.colour}|${s.size}"
                    val codes = s.barcodes.ifEmpty { listOfNotNull(s.barcode.takeIf { it.isNotBlank() }) }
                    val hand = manual[key]
                    val kept = codes.filter { it in scanned }
                    // pieces without barcode: only what was counted by hand stays; the rest is not in stock
                    val noBarcode = hand ?: 0
                    val newQty = kept.size + noBarcode
                    if (newQty == s.qty && kept.size == codes.size) return@map s
                    productChanged = true; changed++
                    s.copy(qty = newQty, barcode = kept.firstOrNull() ?: "", barcodes = kept)
                })
            }
            if (productChanged) runCatching { saveProduct(p.copy(variants = variants), isNew = false) }
        }
        return changed
    }

    /**
     * Owner's one-time reset: every size gets qty 0 and its barcodes are removed.
     * Photos, articles, colours, sizes and prices stay. Returns (sizes changed, products not saved).
     */
    suspend fun resetAllStock(products: List<Product>): Pair<Int, Int> {
        var changed = 0
        var failed = 0
        for (p in products) {
            var n = 0
            val variants = p.variants.map { v ->
                v.copy(sizes = v.sizes.map { s ->
                    if (s.qty == 0 && s.barcode.isBlank() && s.barcodes.isEmpty()) s
                    else { n++; s.copy(qty = 0, barcode = "", barcodes = emptyList()) }
                })
            }
            if (n == 0) continue
            try {
                for (v in p.variants) for (s in v.sizes) if (s.barcodes.isNotEmpty())
                    logBarcodeHistory(p.id, v.colour, s.size, s.barcodes, "STOCK_RESET_BARCODES_CLEARED")
                saveProduct(p.copy(variants = variants), isNew = false); changed += n
            } catch (e: Exception) { failed++ }
        }
        return changed to failed
    }

    /**
     * stockDeltas = false: this save changes product details only (photos, names, prices, category, new colour or size).
     * Stock is then kept exactly as this phone has it and no stock change is sent to the server.
     * Only the owner's own stock actions (Edit product qty, stock check, reset) pass true.
     */
    suspend fun saveProduct(p0: Product, isNew: Boolean, moves: Map<String, String> = emptyMap(), stockDeltas: Boolean = true) {
        // moves = old colour name -> new colour name (a renamed colour keeps its stock and barcodes under the new name)
        val mv = moves.entries.associate { capName(it.key) to capName(it.value) }
        // all English names are saved in CAPITAL letters (Hindi stays as it is); the Men / Ladies category is not changed
        val p = p0.copy(article = capName(p0.article), brand = capName(p0.brand), productType = capName(p0.productType), category = capName(p0.category),
            subCategory = capName(p0.subCategory), variants = p0.variants.map { it.copy(colour = capName(it.colour)) })
            .let { it.copy(name = titleOf(it.brand, it.article, capName(p0.name))) }
        require(p.article.isNotBlank()) { "Article is required" }
        require(p.price > 0) { "Selling price must be more than 0" }
        require(p.variants.isNotEmpty()) { "Add at least one colour" }
        require(p.variants.map { it.colour.trim().lowercase() }.toSet().size == p.variants.size) { "Duplicate colour names" }
        rememberCategories(listOf(p.productType to p.subCategory))
        val seen = HashSet<String>()
        for (v in p.variants) {
            require(v.colour.isNotBlank()) { "Colour name is required" }
            require(v.sizes.map { it.size.trim() }.toSet().size == v.sizes.size) { "Duplicate size in ${v.colour}" }
            for (s in v.sizes) {
                require(s.size.isNotBlank()) { "Size is required in ${v.colour}" }
                require(s.mrp >= 0) { "MRP can not be negative (${v.colour} / ${s.size})" }
                require(s.price >= 0) { "Selling price can not be negative (${v.colour} / ${s.size})" }
                for (code in s.barcodes.ifEmpty { listOfNotNull(s.barcode.takeIf { it.isNotBlank() }) }) {
                    require(seen.add(code)) { "Barcode $code is used twice in this product" }
                    val taken = dao.pieceByBarcode(code)
                    require(taken == null || taken.productId == p.id) { "Barcode $code already belongs to another product" }
                    val others = dao.sizesByBarcode(code).filter { it.productId != p.id }
                    require(others.isEmpty()) { "Barcode $code already belongs to another product" }
                }
            }
        }
        change {
            val old = dao.sizesOf(p.id).associateBy { it.colour + "|" + it.size }
            // a colour / size that still has stock can not be removed from the product (its stock would vanish without a log)
            val kept = p.variants.flatMap { v -> v.sizes.map { v.colour + "|" + it.size } }.toSet()
            for ((key, o) in old) {
                val target = mv[o.colour]?.let { it + "|" + o.size }   // a renamed colour: the same size under the new name
                require(key in kept || o.qty == 0 || (target != null && target in kept)) {
                    "Can not remove ${o.colour} / ${o.size}: it still has ${o.qty} in stock. Save it with stock 0 first, then remove it."
                }
            }
            val now = System.currentTimeMillis()
            // stock of the old colour name leaves it here; the new colour name gets it (its own stock delta is sent below)
            for ((key, o) in old) if (key !in kept && o.qty != 0 && mv.containsKey(o.colour))
                dao.putLog(StockLogE(UUID.randomUUID().toString(), p.id, p.article, o.colour, o.size, -o.qty, 0, "COLOUR_RENAMED", now, true))
            val oldP = dao.product(p.id)
            logProductChanges(p, isNew, oldP, dao.variantsOf(p.id), old, mv, now)
            val createdAtKept = oldP?.createdAt?.takeIf { it > 0L } ?: now
            if (oldP != null && (oldP.price != p.price || oldP.mrp != p.mrp)) dao.putChange(ChangeE(UUID.randomUUID().toString(), now, "PRICE",
                "${p.article}: MRP ₹${oldP.mrp} → ₹${p.mrp}, price ₹${oldP.price} → ₹${p.price}"))
            dao.putProduct(ProductE(p.id, p.article.trim(), p.name.trim(), p.brand.trim(), p.category.trim(),
                p.description.trim(), p.mrp, p.price, p.active, p.newItem, p.images.toJsonText(), now, p.videos.toJsonText(),
                p.productType.trim(), createdAt = createdAtKept, subCategory = p.subCategory.trim()))
            dao.delVariants(p.id)
            dao.delSizes(p.id)
            dao.putVariants(p.variants.map { VariantE(p.id, it.colour, it.images.toJsonText()) })
            // every piece barcode of every size is stored, one row per piece
            val codesBySize = p.variants.flatMap { v -> v.sizes.map { s ->
                Triple(v.colour, s.size, s.barcodes.ifEmpty { listOfNotNull(s.barcode.takeIf { it.isNotBlank() }) }) } }
            val hadCodes = dao.piecesOf(p.id).map { it.barcode }.toSet()
            val nowCodes = codesBySize.flatMap { it.third }.toSet()
            dao.delPieces(p.id)
            (nowCodes - hadCodes).forEach { useBoxAgain(it, p.id) }
            dao.putPieces(codesBySize.flatMap { (colour, size, codes) -> codes.map { PieceBarcodeE(it, p.id, colour, size) } })
            (hadCodes - nowCodes).forEach { boxIsFree(it) }
            dao.putSizes(p.variants.flatMap { v ->
                v.sizes.map { SizeE(p.id, v.colour, it.size,
                    if (stockDeltas) it.qty.coerceAtLeast(0) else (old[v.colour + "|" + it.size]?.qty ?: 0),
                    it.barcodes.firstOrNull() ?: it.barcode, it.mrp.coerceAtLeast(0.0), it.price.coerceAtLeast(0.0)) }
            })
            enqueue(if (isNew) "ADD_PRODUCT" else "UPDATE_PRODUCT", p.id, productJson(p))
            for (v in p.variants) for (s in v.sizes) {
                val o = old[v.colour + "|" + s.size]
                if (o == null) {
                    if (stockDeltas && s.qty > 0) dao.putLog(StockLogE(UUID.randomUUID().toString(), p.id, p.article, v.colour,
                        s.size, s.qty, s.qty, "INITIAL", now, true))
                } else if (stockDeltas && o.qty != s.qty) {
                    val d = s.qty - o.qty
                    val opId = UUID.randomUUID().toString()
                    dao.putLog(StockLogE(opId, p.id, p.article, v.colour, s.size, d, s.qty, "EDIT", now, false))
                    enqueue("UPDATE_STOCK", p.id, stockPayload(p.id, v.colour, s.size, d, opId, "EDIT"), opId)
                }
            }
        }
        onChanged()
    }

    /** Day activity: what changed on a product (added, details, photos, colours, zero-stock sizes). Stock quantities are in the stock history. */
    private suspend fun logProductChanges(p: Product, isNew: Boolean, oldP: ProductE?, oldVariants: List<VariantE>,
                                          old: Map<String, SizeE>, mv: Map<String, String>, now: Long) {
        val who = p.article.trim().ifBlank { p.name.trim() }
        suspend fun log(kind: String, text: String) = dao.putChange(ChangeE(UUID.randomUUID().toString(), now, kind, text))
        if (isNew || oldP == null) { log("PRODUCT", "ADDED $who · ${p.brand.trim()}"); return }
        val fields = buildList {
            if (oldP.article != p.article.trim()) add("article")
            if (oldP.brand != p.brand.trim()) add("brand")
            if (oldP.category != p.category.trim()) add("category")
            if (oldP.productType != p.productType.trim()) add("type")
            if (oldP.subCategory != p.subCategory.trim()) add("sub-category")
            if (oldP.description != p.description.trim()) add("description")
            if (oldP.active != p.active) add(if (p.active) "made active" else "made inactive")
            if (oldP.newItem != p.newItem) add("new tag")
        }
        if (fields.isNotEmpty()) log("PRODUCT", "EDITED $who: ${fields.joinToString(", ")}")
        val oldImgs = activityJsonList(oldP.images)
        val a0 = p.images.count { it !in oldImgs }; val r0 = oldImgs.count { it !in p.images }
        if (a0 + r0 > 0) log("PHOTO", "$who: product photo +$a0 / -$r0")
        val oldVar = oldVariants.associateBy { it.colour }
        for (v in p.variants) {
            val was = oldVar[v.colour]?.let { activityJsonList(it.images) } ?: emptyList()
            val a = v.images.count { it !in was }; val r = was.count { it !in v.images }
            if (a + r > 0) log("PHOTO", "$who · ${v.colour}: photo +$a / -$r")
        }
        val oldColours = oldVariants.map { it.colour }.toSet()
        val newColours = p.variants.map { it.colour }.toSet()
        for ((from, to) in mv) if (from in oldColours && to in newColours) log("PRODUCT", "COLOUR RENAMED $who · $from → $to")
        for (c in newColours) if (c !in oldColours && c !in mv.values) log("PRODUCT", "COLOUR ADDED $who · $c")
        for (c in oldColours) if (c !in newColours && c !in mv.keys) log("PRODUCT", "COLOUR REMOVED $who · $c")
        val kept = p.variants.flatMap { v -> v.sizes.map { v.colour + "|" + it.size } }.toSet()
        for (v in p.variants) for (s in v.sizes) if (v.colour + "|" + s.size !in old && s.qty == 0)
            log("PRODUCT", "SIZE ADDED $who · ${v.colour} · Size ${s.size}")
        for ((key, o) in old) if (key !in kept && o.qty == 0 && !mv.containsKey(o.colour))
            log("PRODUCT", "SIZE REMOVED $who · ${o.colour} · Size ${o.size}")
    }

    /** Day activity: every change between two times, newest first. Read only. */
    /** Bill history: delete / restore / edit lines of one bill, oldest first. */
    suspend fun billHistory(billNo: String): List<ChangeE> = dao.billChanges("Bill $billNo %")

    suspend fun activityBetween(from: Long, to: Long): List<ActivityRow> {
        val out = mutableListOf<ActivityRow>()
        val logs = dao.logBetween(from, to)
        // an edit used to be written twice (once by this phone, once again from the server with another id): show it once
        val newEdit = Regex("#e[uv]\\d{6,}#\\d+$")
        val oldEdit = Regex("#e[uv]\\d+:\\d+$")
        val editedBills = logs.filter { newEdit.containsMatchIn(it.opId) }.map { it.opId.substringBefore('#') }.toSet()
        // a bill edit takes every item back and out again: an item that did not change (+1 and -1 at once) is no stock change
        val edit = Regex("^(.+)#e[uv](\\d{6,})#\\d+$")
        fun editKey(l: StockLogE) = edit.find(l.opId)?.let { "${it.groupValues[1]}|${it.groupValues[2]}|${l.productId}|${l.colour}|${l.size}" }
        val editSum = logs.mapNotNull { l -> editKey(l)?.let { it to l.delta } }.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        val billCache = HashMap<String, BillE?>()
        suspend fun billOf(id: String): BillE? = if (id.isBlank()) null else billCache.getOrPut(id) { dao.bill(id) }
        for (l in logs) {
            if (l.delta == 0) continue
            if (oldEdit.containsMatchIn(l.opId) && l.opId.substringBefore('#') in editedBills) continue
            if (editKey(l)?.let { editSum[it] } == 0) continue
            val bill = if ('#' in l.opId) billOf(l.opId.substringBefore('#')) else null
            out += ActivityRow(l.createdAt, if (l.delta > 0) "STOCK_ADD" else "STOCK_REMOVE",
                "${l.article} · ${l.colour} · Size ${l.size}",
                "${if (l.delta > 0) "+" else ""}${l.delta} · now ${l.qtyAfter ?: "-"} · ${activityReason(l.reason)}" +
                    (bill?.let { " · Bill ${it.billNo}" } ?: "") + (if (l.device.isBlank()) "" else " · ${l.device}"),
                billId = bill?.id ?: "", article = l.article, colour = l.colour, size = l.size,
                pid = l.productId, pieces = l.delta, after = l.qtyAfter, why = activityReason(l.reason), billNo = bill?.billNo ?: "",
                group = if ('#' in l.opId) l.opId.substringBefore('#') else if (l.opId.startsWith("RET:")) l.opId.split(':').take(2).joinToString(":") else "")
        }
        for (b in dao.billsBetween(from, to)) {
            val items = parseBillItems(b.itemsJson).joinToString(", ") { "${it.article} ${it.colour} ${it.size}" }
            out += ActivityRow(b.createdAt, "BILL", "Bill ${b.billNo} · ₹${"%.0f".format(b.total)}",
                listOf(items, b.method, b.customerName).filter { it.isNotBlank() }.joinToString(" · ") + if (b.deleted) " · deleted" else "",
                billId = b.id)
        }
        for (c in dao.changesBetween(from, to)) out += ActivityRow(c.at, when {
            c.kind == "BILL" && c.text.contains(" restored") -> "BILL_RESTORE"
            c.kind == "BILL" && c.text.contains(" edited") -> "BILL_EDIT"
            c.kind == "BILL" -> "BILL_DELETE"
            c.kind == "PRICE" -> "PRICE"
            c.kind == "PHOTO" -> "PHOTO"
            c.text.startsWith("DELETED") || c.text.contains("REMOVED") -> "PRODUCT_DELETE"
            else -> "PRODUCT"
        }, c.text, "", billId = if (c.kind == "BILL") dao.billByNo(c.text.removePrefix("Bill ").substringBefore(' '))?.id ?: "" else "")
        for (r in dao.returnsBetween(from, to)) out += ActivityRow(r.createdAt, "RETURN", "${r.kind} · ${r.refType}",
            "refund ₹${"%.0f".format(r.refund)} · ${r.reason}" + if (r.status == "REJECTED") " · refused" else "")
        for (p in dao.custPaysBetween(from, to)) out += ActivityRow(p.paidAt, "PAYMENT", "Customer paid ₹${"%.0f".format(p.amount)}",
            p.method + if (p.deleted) " · reversed" else "")
        for (p in dao.suppPaysBetween(from, to)) out += ActivityRow(p.paidAt, "SUPPLIER_PAY", "Paid supplier ₹${"%.0f".format(p.amount)}",
            p.method + if (p.deleted) " · reversed" else "")
        for (p in dao.purchasesBetween(from, to)) out += ActivityRow(p.billDate, "SUPPLIER_BILL", "Supplier bill ${p.billNo} · ₹${"%.0f".format(p.amount)}",
            if (p.addStock) "stock added" else "no stock change")
        for (o in dao.ordersBetween(from, to)) out += ActivityRow(o.createdAt, "ORDER", "Website order ₹${"%.0f".format(o.total)}", o.orderStatus)
        for (s in dao.staffBetween(from, to)) out += ActivityRow(s.createdAt, "STAFF", "Staff added · ${s.name}", "")
        for (t in dao.tasksBetween(from, to)) out += ActivityRow(t.createdAt, "TASK", "Task added · ${t.title}", "")
        return out.sortedByDescending { it.at }
    }

    /** Stock put in or taken out by hand since [from]. Sales, returns, bill changes, website orders and repairs are not in it. */
    suspend fun handMoves(from: Long): List<com.shivtej.owner.util.StockMove> = dao.logBetween(from, Long.MAX_VALUE).filter { l ->
        l.delta != 0 && '#' !in l.opId && !l.opId.startsWith("RET:") && !l.opId.startsWith("REV:") && !l.reason.startsWith("SQL") && "ORDER" !in l.reason.uppercase() &&
            l.reason !in setOf("COLOUR_RENAMED", "PRODUCT_DELETED", "RETURN_RECOUNT", "RETURN", "EXCHANGE_IN", "EXCHANGE_OUT", "POS_SALE", "BILL_DELETE", "BILL_EDIT_UNDO", "BILL_RESTORE")
    }.map { com.shivtej.owner.util.StockMove(it.createdAt, it.productId, it.article, it.colour, it.size, it.delta) }

    private fun activityReason(r: String): String = when (r) {
        "SCAN_IN" -> "scan in"
        "SCAN_OUT" -> "scan out"
        "RETURN_RECOUNT" -> "already put back by hand: counted once"
        "SET_EXACT" -> "count set"
        "EDIT" -> "edited"
        "INITIAL" -> "opening stock"
        "PRODUCT_DELETED" -> "product deleted"
        "COLOUR_RENAMED" -> "colour renamed"
        "POS_SALE" -> "sold"
        "RETURN" -> "returned"
        "EXCHANGE_IN" -> "exchange, came back"
        "EXCHANGE_OUT" -> "exchange, given"
        "BILL_DELETE" -> "bill deleted"
        "BILL_RESTORE" -> "bill restored"
        "BILL_EDIT_UNDO" -> "bill edited"
        "BARCODE_NEW_PIECE" -> "new barcode"
        else -> if (r.any { it in 'a'..'z' }) r else r.replace('_', ' ').lowercase()
    }

    private fun stockPayload(pid: String, colour: String, size: String, delta: Int, opId: String, reason: String) =
        JSONObject().put("productId", pid).put("colour", colour).put("size", size)
            .put("delta", delta).put("opId", opId).put("reason", "$reason @ ${deviceLabel()}")

    suspend fun deleteProduct(id: String) {
        var binLabel = ""
        var binDetail = ""
        db.withTransaction {
            // the stock of this product is written to the stock history first, so it is never lost without a trace
            val now = System.currentTimeMillis()
            val art = dao.product(id)?.article ?: ""
            dao.product(id)?.let { dao.putChange(ChangeE(UUID.randomUUID().toString(), now, "PRODUCT", "DELETED ${it.article} · ${it.brand}")) }
            for (s in dao.sizesOf(id)) if (s.qty != 0) dao.putLog(StockLogE(UUID.randomUUID().toString(), id, art,
                s.colour, s.size, -s.qty, 0, "PRODUCT_DELETED", now, true))
            val pr = dao.product(id)
            val stock = dao.sizesOf(id).sumOf { it.qty }
            binLabel = listOf(pr?.brand.orEmpty(), art.ifBlank { pr?.name.orEmpty() }).filter { it.isNotBlank() }.joinToString(" ")
            binDetail = "stock $stock"
            dao.delProduct(id); dao.delVariants(id); dao.delSizes(id); dao.delPieces(id)
            // Recycle Bin (update 44): the server saves the whole item before taking it off, so Restore brings it back
            enqueue("BIN_PUT", id, JSONObject().put("kind", "PRODUCT").put("ref", id).put("label", binLabel).put("detail", binDetail))
        }
        saveBin(listOf(BinEntry("PRODUCT", id, binLabel, binDetail, System.currentTimeMillis())) + _bin.value.filterNot { it.kind == "PRODUCT" && it.refId == id })
        onChanged()
    }

    suspend fun newBarcode(taken: Set<String> = emptySet()): String {
        repeat(60) {
            val c = prefs.barcodePrefix + (10000000..99999999).random()
            if (c !in taken && dao.sizesByBarcode(c).isEmpty() && dao.pieceByBarcode(c) == null) return c
        }
        return prefs.barcodePrefix + System.currentTimeMillis()
    }

    /** True when this code is a piece barcode (or a size barcode) of a product. Used to add a scan at once. */
    suspend fun isKnownBarcode(code: String): Boolean {
        val c = code.trim()
        return dao.pieceByBarcode(c) != null || dao.sizesByBarcode(c).isNotEmpty()
    }

    /** The other product that already has this barcode, as a label. Null when the code is free or belongs to this product. */
    suspend fun otherOwnerOf(code: String, productId: String): String? {
        val c = code.trim()
        if (c.isEmpty()) return null
        val piece = dao.pieceByBarcode(c)
        val pid = piece?.productId ?: dao.sizesByBarcode(c).firstOrNull()?.productId ?: return null
        if (pid == productId) return null
        val p = load(pid)
        val name = listOf(p?.brand.orEmpty(), p?.article.orEmpty()).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        val where = if (piece != null) " · ${piece.colour} · Size ${piece.size}" else ""
        return (name.ifEmpty { "another product" }) + where
    }

    suspend fun lookup(code: String): Hit? {
        val c = code.trim()
        val piece = dao.pieceByBarcode(c)
        val s = if (piece != null) dao.sizesOf(piece.productId).firstOrNull { it.colour == piece.colour && it.size == piece.size }
                else dao.sizesByBarcode(c).firstOrNull()
        if (s == null) return null
        val p = load(s.productId) ?: return null
        val size = p.variants.firstOrNull { it.colour == s.colour }?.sizes?.firstOrNull { it.size == s.size } ?: return null
        return Hit(p, s.colour, size, c)
    }

    /** Every item this barcode is on (a piece and / or a size's main barcode). Two or more = a mistake to fix. */
    suspend fun lookupAll(code: String): List<Hit> {
        val c = code.trim()
        if (c.isEmpty()) return emptyList()
        val keys = LinkedHashSet<Triple<String, String, String>>()
        dao.pieceByBarcode(c)?.let { keys.add(Triple(it.productId, it.colour, it.size)) }
        dao.sizesByBarcode(c).forEach { keys.add(Triple(it.productId, it.colour, it.size)) }
        return keys.mapNotNull { (pid, colour, size) ->
            val p = load(pid) ?: return@mapNotNull null
            val s = p.variants.firstOrNull { it.colour == colour }?.sizes?.firstOrNull { it.size == size } ?: return@mapNotNull null
            Hit(p, colour, s, c)
        }
    }

    suspend fun assignBarcode(pid: String, colour: String, size: String, code: String) {
        val c = code.trim()
        require(c.isNotEmpty()) { "Barcode is empty" }
        val clash = dao.sizesByBarcode(c).filter { !(it.productId == pid && it.colour == colour && it.size == size) }
        val pieceClash = dao.pieceByBarcode(c)?.let { !(it.productId == pid && it.colour == colour && it.size == size) } ?: false
        require(clash.isEmpty() && !pieceClash) { "This barcode is already assigned to another item" }
        val cur = dao.sizesOf(pid).firstOrNull { it.colour == colour && it.size == size }
        requireNotNull(cur) { "Item not found" }
        // every piece of this size already has a barcode -> this barcode is a NEW piece: stock +1.
        // pieces without a barcode in this size -> the barcode goes on one of them (stock stays).
        val alreadyHere = dao.pieceByBarcode(c)?.let { it.productId == pid && it.colour == colour && it.size == size } ?: false
        val newPiece = !alreadyHere && dao.piecesOfSize(pid, colour, size).size >= cur.qty
        change {
            useBoxAgain(c, pid)
            logBarcodeHistory(pid, colour, size, listOf(c), "BARCODE_ADDED")
            dao.putPieces(listOf(PieceBarcodeE(c, pid, colour, size)))
            dao.putSizes(listOf(cur.copy(barcode = if (cur.barcode.isBlank()) c else cur.barcode)))
            val p = load(pid)!!
            enqueue("BARCODE_ASSIGNMENT", pid, productJson(p))
        }
        if (newPiece) adjustStock(pid, colour, size, 1, "BARCODE_NEW_PIECE")
        onChanged()
    }

    /** Phone history line for a barcode change (taken out, added, or brought in from the server). Qty is not changed by this line. */
    private suspend fun logBarcodeHistory(pid: String, colour: String, size: String, codes: List<String>, reason: String, device: String = deviceLabel()) {
        val clean = codes.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        val art = dao.product(pid)?.article ?: ""
        val qty = dao.qtyOf(pid, colour, size) ?: 0
        dao.putLog(StockLogE(UUID.randomUUID().toString(), pid, art, colour, size, 0, qty,
            "$reason: ${clean.joinToString(", ")}", System.currentTimeMillis(), true, device))
    }

    /** Removes only the barcode (an old barcode of a piece that is not here). Stock does not change. */
    suspend fun removeBarcodeOnly(pid: String, colour: String, size: String, code: String) {
        val c = code.trim()
        change {
            logBarcodeHistory(pid, colour, size, listOf(c), "BARCODE_REMOVED")
            dao.delPiece(c)
            val fresh = dao.sizesOf(pid).firstOrNull { it.colour == colour && it.size == size } ?: error("Item not found")
            if (fresh.barcode == c) {
                val left = dao.piecesOfSize(pid, colour, size).firstOrNull()?.barcode ?: ""
                dao.putSizes(listOf(fresh.copy(barcode = left)))
            }
            boxIsFree(c)
            enqueue("BARCODE_ASSIGNMENT", pid, productJson(load(pid)!!))
        }
        onChanged()
    }

    /** All the barcodes of this size are pieces in the shop: stock = number of barcodes. */
    suspend fun matchStockToBarcodes(pid: String, colour: String, size: String): Int =
        setStock(pid, colour, size, dao.piecesOfSize(pid, colour, size).size)

    /**
     * Sizes with stock 0 that still have barcodes (old receipt items): only the barcodes go.
     * Article, photos, colours, sizes, prices and history stay. Returns how many barcodes were removed.
     */
    suspend fun clearZeroStockBarcodes(sizes: List<Triple<String, String, String>>): Int {
        var n = 0
        sizes.groupBy { it.first }.forEach { (pid, list) ->
            change {
                for ((_, colour, size) in list) {
                    val cur = dao.sizesOf(pid).firstOrNull { it.colour == colour && it.size == size } ?: continue
                    if (cur.qty != 0) continue   // never touch a size that has stock
                    logBarcodeHistory(pid, colour, size, dao.piecesOfSize(pid, colour, size).map { it.barcode }, "BARCODES_CLEARED_ZERO_STOCK")
                    dao.piecesOfSize(pid, colour, size).forEach { dao.delPiece(it.barcode); boxIsFree(it.barcode); n++ }
                    if (cur.barcode.isNotBlank()) dao.putSizes(listOf(cur.copy(barcode = "")))
                }
                load(pid)?.let { enqueue("BARCODE_ASSIGNMENT", pid, productJson(it)) }
            }
        }
        onChanged()
        return n
    }

    // ---------------------------------------------------------- stock
    /**
     * Size folder: one scanned piece = one more piece in that size, with its barcode saved.
     * Returns "OK" when added, "DUP" when this barcode is already in the system (anywhere). Nothing is added twice.
     */
    suspend fun scanIn(pid: String, colour: String, size: String, code: String): String {
        val c = code.trim()
        if (c.isEmpty()) return "DUP"
        val taken = dao.sizesByBarcode(c).isNotEmpty() || dao.pieceByBarcode(c) != null
        if (taken) return "DUP"
        val cur = dao.sizesOf(pid).firstOrNull { it.colour == colour && it.size == size }
            ?: throw IllegalArgumentException("Item not found")
        change {
            useBoxAgain(c, pid)
            logBarcodeHistory(pid, colour, size, listOf(c), "BARCODE_SCANNED_IN")
            dao.putPieces(listOf(PieceBarcodeE(c, pid, colour, size)))
            dao.putSizes(listOf(cur.copy(barcode = if (cur.barcode.isBlank()) c else cur.barcode)))
            val p = load(pid)!!
            enqueue("BARCODE_ASSIGNMENT", pid, productJson(p))
        }
        adjustStock(pid, colour, size, 1, "SCAN_IN")
        return "OK"
    }

    /** Size folder: adds a new colour (no sizes yet). Returns the saved colour name. */
    suspend fun addColour(pid: String, colour: String): String {
        val p = load(pid) ?: error("Item not found")
        val name = capName(colour)
        require(name.isNotEmpty()) { "Colour name is required" }
        require(p.variants.none { it.colour.trim().equals(name, ignoreCase = true) }) { "This colour is already in the item" }
        saveProduct(p.copy(variants = p.variants + Variant(name, emptyList(), emptyList())), isNew = false, stockDeltas = false)
        return name
    }

    /** Size folder: adds a new size to a colour with 0 stock. Price and MRP are copied from the item's current size. */
    suspend fun addSize(pid: String, colour: String, size: String) {
        val p = load(pid) ?: error("Item not found")
        val sz = size.trim()
        require(sz.isNotEmpty()) { "Size is required" }
        val v = p.variants.firstOrNull { it.colour == colour } ?: error("Colour not found")
        require(v.sizes.none { it.size.trim().equals(sz, ignoreCase = true) }) { "Size $sz is already in this colour" }
        val ref = p.variants.flatMap { it.sizes }.firstOrNull()
        val mrp = ref?.mrp ?: p.mrp
        val price = ref?.price ?: p.price
        val nv = v.copy(sizes = v.sizes + SizeStock(sz, 0, "", emptyList(), mrp, price))
        saveProduct(p.copy(variants = p.variants.map { if (it.colour == colour) nv else it }), isNew = false, stockDeltas = false)
    }

    /**
     * Size folder: deletes one scanned barcode. That piece leaves the stock (stock -1).
     * The barcode is then free to be scanned again.
     */
    suspend fun removeBarcode(pid: String, colour: String, size: String, code: String) {
        val c = code.trim()
        val owned = dao.piecesOf(pid).any { it.barcode == c && it.colour == colour && it.size == size }
        require(owned) { "This barcode is not in this size" }
        change {
            dao.delPiece(c)
            val fresh = dao.sizesOf(pid).firstOrNull { it.colour == colour && it.size == size } ?: error("Item not found")
            if (fresh.barcode == c) {
                val left = dao.piecesOf(pid).firstOrNull { it.colour == colour && it.size == size }?.barcode ?: ""
                dao.putSizes(listOf(fresh.copy(barcode = left)))
            }
            boxIsFree(c)
        }
        adjustStock(pid, colour, size, -1, "SCAN_OUT")
        db.withTransaction {
            enqueue("BARCODE_ASSIGNMENT", pid, productJson(load(pid)!!))
        }
        onChanged()
    }

    /** The stock of one size on this phone right now (null = no such size). */
    suspend fun stockNow(pid: String, colour: String, size: String): Int? = dao.qtyOf(pid, colour, size)

    suspend fun adjustStock(pid: String, colour: String, size: String, delta: Int, reason: String): Int {
        var after = 0
        db.withTransaction {
            val before = dao.qtyOf(pid, colour, size) ?: throw IllegalArgumentException("Item not found")
            dao.adjust(pid, colour, size, delta)
            after = dao.qtyOf(pid, colour, size) ?: before
            val real = after - before
            val art = dao.product(pid)?.article ?: ""
            val opId = UUID.randomUUID().toString()
            dao.putLog(StockLogE(opId, pid, art, colour, size, real, after, reason, System.currentTimeMillis(), false))
            if (real != 0) enqueue("UPDATE_STOCK", pid, stockPayload(pid, colour, size, real, opId, reason), opId)
        }
        onChanged()
        return after
    }

    suspend fun setStock(pid: String, colour: String, size: String, target: Int): Int {
        val cur = dao.qtyOf(pid, colour, size) ?: throw IllegalArgumentException("Item not found")
        return adjustStock(pid, colour, size, target.coerceAtLeast(0) - cur, "SET_EXACT")
    }

    // ---------------------------------------------------------- POS
    /**
     * The next bill number. It never goes back and never repeats: it is one more than the highest number of ANY bill
     * on this phone (bills from other phones and the server included) and the saved counter (Bill settings).
     */
    private suspend fun nextBillNo(): String {
        val n = takeBillSerial()
        prefs.billCounter = n
        return n.toString()
    }

    /**
     * Bill numbers are plain numbers (343). They come from a block the SERVER gives this phone: blocks of 5000 numbers
     * (343-5000, then 5001-10000, ...). No two phones get the same block, so two phones can not print the same number,
     * even when both were offline. When the block is used up and there is no internet, billing stops with a message.
     */
    private suspend fun takeBillSerial(): Int {
        if (prefs.billBlockNext > prefs.billBlockEnd) {
            if (prefs.billQueuedNext <= prefs.billQueuedEnd) {   // a block was fetched in advance: use it now
                prefs.billBlockNext = prefs.billQueuedNext
                prefs.billBlockEnd = prefs.billQueuedEnd
                prefs.billQueuedNext = 0
                prefs.billQueuedEnd = -1
            } else fetchBillBlock()
        }
        val n = prefs.billBlockNext
        if (n > prefs.billBlockEnd) throw IllegalStateException("No bill numbers left on this phone. Connect to the internet once, then bill again.")
        prefs.billBlockNext = n + 1
        return n
    }

    /** Asks the server for a new block of bill numbers. It becomes the current block if that one is used up, otherwise the queued one. Offline it does nothing. */
    suspend fun fetchBillBlock() = withContext(Dispatchers.IO) {
        runCatching {
            val r = Api.rpc("owner_bill_block", JSONObject().put("p_code", prefs.ownerCode)
                .put("p_device", prefs.billDeviceId).put("p_name", prefs.billDeviceName)) as? JSONObject ?: return@runCatching
            val start = r.getInt("start")
            val end = r.getInt("end")
            r.optString("name").takeIf { it.isNotBlank() }?.let { prefs.billDeviceName = it }
            if (prefs.billBlockNext > prefs.billBlockEnd) {
                prefs.billBlockNext = start
                prefs.billBlockEnd = end
            } else {
                prefs.billQueuedNext = start
                prefs.billQueuedEnd = end
            }
        }
    }

    /**
     * Called on every sync (while there is internet). Once an hour this phone tells the server it is online. If the server
     * gave this phone's open numbers to another phone (not seen for 45 days), the numbers left here are dropped.
     * Then the next block is fetched before the current one runs short.
     */
    suspend fun fetchBillBlockIfLow() {
        val now = System.currentTimeMillis()
        if (now - prefs.billLastSeenPing > 3_600_000L) {
            val open = withContext(Dispatchers.IO) {
                runCatching {
                    (Api.rpc("owner_bill_device_seen", JSONObject().put("p_code", prefs.ownerCode)
                        .put("p_device", prefs.billDeviceId)) as? JSONObject)?.optInt("open", -1) ?: -1
                }.getOrDefault(-1)
            }
            if (open >= 0) prefs.billLastSeenPing = now
            if (open == 0) {
                prefs.billBlockNext = 0; prefs.billBlockEnd = -1
                prefs.billQueuedNext = 0; prefs.billQueuedEnd = -1
            }
        }
        val queued = prefs.billQueuedNext <= prefs.billQueuedEnd
        if (!queued && prefs.billBlockEnd - prefs.billBlockNext < 50) fetchBillBlock()
    }

    /** Saves the phone name (Shop & Bill Settings). The server makes it unique ("OnePlus 2") and gives back the name kept. Needs internet. */
    suspend fun renameBillDevice(name: String): String = withContext(Dispatchers.IO) {
        val want = name.trim().ifBlank { prefs.billDeviceName }
        val r = Api.rpc("owner_bill_device_rename", JSONObject().put("p_code", prefs.ownerCode)
            .put("p_device", prefs.billDeviceId).put("p_name", want)) as? JSONObject
        val kept = r?.optString("name").orEmpty().ifBlank { want }
        prefs.billDeviceName = kept
        kept
    }

    suspend fun highestBillSerial(): Int =
        maxOf(prefs.billCounter, dao.allBillNos().maxOfOrNull { it.substringAfterLast('-').toIntOrNull() ?: 0 } ?: 0)

    /** The number the NEXT bill will get (shown on the billing screen; the counter itself only moves when a bill is saved). "-" when this phone has no block yet. */
    suspend fun peekBillNo(): String {
        val n = when {
            prefs.billBlockNext <= prefs.billBlockEnd -> prefs.billBlockNext
            prefs.billQueuedNext <= prefs.billQueuedEnd -> prefs.billQueuedNext
            else -> return "-"
        }
        return n.toString()
    }

    /**
     * Saves a POS bill. The stock part is exactly what it always was (one atomic change per line, log id "<billId>#<line>",
     * same id on the server). New in update 2: customer, sales person, MRP / discount / tax / payment details and
     * the shop + design snapshot are saved with the bill. Discount = MRP - selling rate (never an item column).
     */
    /** One piece sold or taken out: its barcode leaves the stock (a sold barcode can not be sold again).
     *  The scanned barcodes (comma-separated on the bill line) go first; if there are none, any barcodes of that size go. */
    /** A barcode that was sold: the bill it went out on and the item it belongs to. */
    data class SoldInfo(val code: String, val bill: String, val billId: String, val at: Long,
                        val pid: String, val colour: String, val size: String, val article: String, val price: Double)

    /**
     * The sold barcodes are read from the phone's storage ONCE and kept in memory. Before, every check read and
     * parsed the whole list again (thousands of times in one server download), which made billing and sync slow.
     */
    private val soldLock = Any()
    private var soldCache: LinkedHashMap<String, SoldInfo>? = null

    private fun sold(): LinkedHashMap<String, SoldInfo> {
        soldCache?.let { return it }
        val m = LinkedHashMap<String, SoldInfo>()
        try {
            val o = JSONObject(prefs.soldJson.ifBlank { "{}" })
            for (code in o.keys()) {
                val x = o.optJSONObject(code) ?: continue
                m[code] = SoldInfo(code, x.str("bill"), x.str("billId"), x.optLong("at"), x.str("pid"), x.str("colour"),
                    x.str("size"), x.str("article"), x.optDouble("price", 0.0))
            }
        } catch (e: Exception) { }
        soldCache = m
        return m
    }

    private fun saveSold(m: Map<String, SoldInfo>) {
        val o = JSONObject()
        for (s in m.values) o.put(s.code, JSONObject().put("bill", s.bill).put("billId", s.billId).put("at", s.at)
            .put("pid", s.pid).put("colour", s.colour).put("size", s.size).put("article", s.article).put("price", s.price))
        prefs.soldJson = o.toString()
    }

    fun soldInfo(code: String): SoldInfo? = synchronized(soldLock) { sold()[code] }

    fun soldAll(): List<SoldInfo> = synchronized(soldLock) { sold().values.toList() }

    /** Remembers a sold barcode, so a later product download (the server still lists it) does not put it back in stock. */
    private fun markSold(info: SoldInfo) = synchronized(soldLock) {
        val m = sold(); m[info.code] = info; saveSold(m)
        if (info.billId in oldBills(info.code)) setOldBills(info.code, oldBills(info.code) - info.billId)
    }

    private fun unmarkSold(code: String) = synchronized(soldLock) {
        val m = sold(); if (m.remove(code) != null) saveSold(m)
    }

    private fun soldSet(): Set<String> = synchronized(soldLock) { HashSet(sold().keys) }

    // ---------------------------------------------------------- a box used again
    /**
     * The pair was sold, but its box (with the barcode) stayed in the shop and now holds another pair. From then on the barcode
     * belongs to the new pair: the bills kept here (barcode -> ids of its old bills, the last one at the end) no longer say "sold"
     * for it. The list goes up with the item ("old_bills"), so the server, the Managers app and a newly installed phone know it too.
     */
    private var oldBillsCache: HashMap<String, List<String>>? = null

    private fun oldBillsMap(): HashMap<String, List<String>> = oldBillsCache ?: HashMap<String, List<String>>().also { m ->
        try { JSONObject(prefs.oldBillsJson.ifBlank { "{}" }).let { o -> for (c in o.keys()) m[c] = (o.optJSONArray(c) ?: JSONArray()).strings() } }
        catch (e: Exception) { }
        oldBillsCache = m
    }

    private fun oldBills(code: String): List<String> = synchronized(soldLock) { oldBillsMap()[code].orEmpty() }

    /** The boxes used again that belong to one size now: its [codes] in stock, and the ones sold from it. */
    private fun usedBoxesOf(pid: String, colour: String, size: String, codes: List<String>): Map<String, List<String>> = synchronized(soldLock) {
        oldBillsMap().filter { (c, bills) -> bills.isNotEmpty() &&
            (c in codes || sold()[c]?.let { sameItem(pid, colour, size, it.pid, it.colour, it.size) } == true) }
    }

    private fun setOldBills(code: String, bills: Collection<String>) = synchronized(soldLock) {
        val m = oldBillsMap()
        if (bills.isEmpty()) m.remove(code) else m[code] = bills.distinct()
        prefs.oldBillsJson = JSONObject().also { o -> m.forEach { (c, b) -> o.put(c, JSONArray(b)) } }.toString()
    }

    /**
     * A barcode is put on item [pid] by hand. When it is the box of a sold pair, that old sale lets go of it. The old item is saved
     * without it first: the server never accepts one barcode on two items, and it still has this one on the old item.
     */
    private suspend fun useBoxAgain(code: String, pid: String) {
        val was = soldInfo(code) ?: return
        unmarkSold(code)
        setOldBills(code, oldBills(code) + was.billId)
        if (was.pid != pid) load(was.pid)?.let { enqueue("BARCODE_ASSIGNMENT", was.pid, productJson(it)) }
    }

    /** Barcodes of pieces that came back damaged: they are not in stock and stay "sold" on their bill. */
    private fun damagedCodes(rets: List<ReturnE>): Set<String> =
        rets.filter { !it.restock }.flatMap { parseRetLines(it.itemsInJson) }.flatMap { codeList(it.barcode) }.toSet()

    /** A box that was used again is taken off its item: it is the box of its last bill again, as before (when that pair is still out). */
    private suspend fun boxIsFree(code: String) {
        val bills = oldBills(code)
        if (bills.isEmpty() || soldInfo(code) != null) return
        val rets = billReturns()
        for (b in bills.asReversed().mapNotNull { dao.bill(it) }.filter { !it.deleted }) {      // the last one first
            val mine = rets[b.id].orEmpty()
            val p = piecesOf(b, mine).lastOrNull { it.code == code && (!it.back || code in damagedCodes(mine)) } ?: continue
            markSold(SoldInfo(code, b.billNo, b.id, b.createdAt, p.pid, p.colour, p.size, p.article, p.price))
            return
        }
    }

    /** True when this barcode is not with this sale any more: its box holds another item now, or it was sold again on another bill. */
    private suspend fun boxElsewhere(code: String, pid: String, colour: String, size: String, billId: String): Boolean {
        dao.pieceByBarcode(code)?.let { return !sameItem(pid, colour, size, it.productId, it.colour, it.size) }
        return soldInfo(code)?.let { it.billId != billId } ?: false
    }

    private fun itemKey(pid: String, colour: String, size: String) = "$pid|${colour.lowercase()}|$size"

    /** The barcodes of this bill whose boxes were used again, as "item key|barcode". An edit must not take a pair for them. */
    private fun usedBoxes(b: BillE): Set<String> = parseBillItems(b.itemsJson).flatMap { l ->
        codeList(l.barcode).filter { b.id in oldBills(it) }.map { itemKey(l.productId, l.colour, l.size) + "|" + it } }.toSet()

    /**
     * How many of [wanted] pieces go out without taking a barcode. They were billed without one, or their box was used again, so they
     * are among the pieces of this size that have no barcode: no box on the shelf may be taken (and called "sold") for them.
     */
    private suspend fun withoutBox(pid: String, colour: String, size: String, wanted: Int): Int =
        if (wanted <= 0) 0 else minOf(wanted, ((dao.qtyOf(pid, colour, size) ?: 0) - dao.piecesOfSize(pid, colour, size).size).coerceAtLeast(0))

    /**
     * Runs [work] on these items. When a barcode is back in stock after it, the item is saved on the server too: its copy may have
     * lost that barcode since the sale, and then the Managers app and a new phone would not find the piece.
     */
    private suspend fun <T> withBarcodesSaved(pids: Collection<String>, work: suspend () -> T): T {
        val was = pids.toSet().associateWith { p -> dao.piecesOf(p).associate { it.barcode to oldBills(it.barcode) } }
        val r = work()
        for ((p, codes) in was) if (dao.piecesOf(p).any { it.barcode !in codes } || codes.any { (c, bills) -> oldBills(c) != bills })
            load(p)?.let { enqueue("BARCODE_ASSIGNMENT", p, productJson(it)) }
        return r
    }

    /**
     * One change, all or nothing. The sold barcodes are kept outside the database, so when a change can not be saved they are put
     * back too: a refused bill edit used to leave a sold piece neither in stock nor sold, and then it could not be scanned at all.
     */
    private suspend fun <T> change(work: suspend () -> T): T = db.withTransaction {
        val soldWas = prefs.soldJson; val oldWas = prefs.oldBillsJson
        try { work() } catch (e: Throwable) {
            synchronized(soldLock) {
                if (prefs.soldJson != soldWas) { prefs.soldJson = soldWas; soldCache = null }
                if (prefs.oldBillsJson != oldWas) { prefs.oldBillsJson = oldWas; oldBillsCache = null }
            }
            throw e
        }
    }

    /** Once: boxes that were used again before this version. They are in stock here, but an old bill still says "sold" for them. */
    suspend fun freeUsedBoxes() {
        if (prefs.usedBoxesFreed) return
        val items = HashSet<String>()
        change {
            for (s in soldAll()) {
                val p = dao.pieceByBarcode(s.code) ?: continue
                if (!countedInStock(s.code, p.productId, p.colour, p.size)) continue
                unmarkSold(s.code)
                setOldBills(s.code, oldBills(s.code) + s.billId)
                items.add(p.productId)
            }
            items.forEach { id -> load(id)?.let { enqueue("BARCODE_ASSIGNMENT", id, productJson(it)) } }
        }
        prefs.usedBoxesFreed = true
        if (items.isNotEmpty()) onChanged()
    }

    private suspend fun consumePieces(pid: String, colour: String, size: String, qty: Int, scanned: String,
                                      sale: (String) -> SoldInfo? = { null }): List<String> {
        val left = dao.piecesOfSize(pid, colour, size).sortedBy { it.barcode }.toMutableList()
        val chosen = ArrayList<String>()      // billed without a scan: the barcodes taken here (written on the bill too)
        var need = qty
        for (code in codeList(scanned)) {
            left.firstOrNull { it.barcode == code }?.let { left.remove(it); dao.delPiece(it.barcode); sale(it.barcode)?.let(::markSold); need-- }
        }
        while (need > 0 && left.isNotEmpty()) {
            val piece = left.removeAt(0)
            dao.delPiece(piece.barcode)
            sale(piece.barcode)?.let(::markSold)
            chosen.add(piece.barcode)
            need--
        }
        // the size's main barcode follows the pieces still in stock
        dao.setSizeBarcode(pid, colour, size, left.firstOrNull()?.barcode ?: "")
        return chosen
    }

    /**
     * One saved line of a bill. [chosen] = barcodes the app took itself for this line: they are written on the bill too, so
     * every sold piece is on exactly one bill and a return always finds it. [wasAuto] = barcodes that were already like that.
     */
    private fun billLineJson(l: CartLine, chosen: List<String>, wasAuto: Set<String> = emptySet()): JSONObject {
        val typed = codeList(l.barcode)
        val auto = (typed.filter { it in wasAuto } + chosen).distinct()
        val o = JSONObject().put("productId", l.productId).put("article", l.article)
            .put("name", l.name).put("colour", l.colour).put("size", l.size)
            .put("barcode", (typed.filter { it !in auto } + auto).joinToString(","))
            .put("qty", l.qty).put("price", l.price).put("mrp", BillMath.lineMrp(l.mrp, l.price))
        if (auto.isNotEmpty()) o.put("auto", auto.size)
        return o
    }

    /** A piece comes back into stock (returned, or its bill was deleted): its barcode is in stock again and no longer sold. */
    private suspend fun returnPiece(pid: String, colour: String, size: String, code: String) {
        if (code.isBlank()) return
        // its box was used again and that other item is sold now: the barcode stays with that sale
        if (soldInfo(code)?.let { !sameItem(pid, colour, size, it.pid, it.colour, it.size) } == true) return
        unmarkSold(code)
        if (dao.pieceByBarcode(code) != null) return
        val on = dao.sizesByBarcode(code)
        if (on.any { !(it.productId == pid && it.colour == colour && it.size == size) }) return      // used by another item
        // an old barcode shared by every piece of this size stays on the size only
        if (on.isNotEmpty() && on[0].qty > 1 && dao.piecesOfSize(pid, colour, size).isEmpty()) return
        dao.putPieces(listOf(PieceBarcodeE(code, pid, colour, size)))
        if (dao.sizesOf(pid).firstOrNull { it.colour == colour && it.size == size }?.barcode.isNullOrBlank()) {
            dao.setSizeBarcode(pid, colour, size, code)
        }
    }

    // ---------------------------------------------------------- a sold piece comes back (return / exchange)
    private fun sameItem(pid: String, colour: String, size: String, p2: String, c2: String, s2: String): Boolean =
        pid == p2 && colour.equals(c2, ignoreCase = true) && size == s2

    /** The returns and exchanges that count (not refused by the server), for each shop bill. */
    private suspend fun billReturns(): Map<String, List<ReturnE>> =
        dao.allReturns().filter { it.refType == "BILL" && it.status != "REJECTED" }.groupBy { it.refId }

    /** One piece that went out on a bill. line = its bill line, -1 = given out in an exchange on this bill. auto = not scanned. */
    private class BillPc(val line: Int, val pid: String, val colour: String, val size: String, val article: String,
                         val price: Double, val mrp: Double, var code: String, var auto: Boolean, var back: Boolean = false)

    /**
     * Every piece that went out on a bill, one by one: the bill's lines, then the pieces given out in exchanges, with the returned
     * ones marked (back), in the order things happened. Returns, edits and deletes all use this, so they always agree.
     */
    private fun piecesOf(b: BillE, rets: List<ReturnE>): List<BillPc> {
        val all = ArrayList<BillPc>()
        parseBillItems(b.itemsJson).forEachIndexed { i, l ->
            val codes = codeList(l.barcode)
            val own = codes.takeLast(l.qty); val auto = codes.takeLast(l.auto).toSet()
            repeat(l.qty) { n -> val c = own.getOrNull(n) ?: ""
                all.add(BillPc(i, l.productId, l.colour, l.size, l.article.ifBlank { l.name }, l.price, l.mrp, c, c.isEmpty() || c in auto)) }
        }
        for (r in rets.sortedBy { it.createdAt }) {
            for (l in parseRetLines(r.itemsInJson)) { val codes = codeList(l.barcode)
                repeat(l.qty) { n -> val c = codes.getOrNull(n) ?: ""
                    val here = all.filter { !it.back && sameItem(l.productId, l.colour, l.size, it.pid, it.colour, it.size) }
                    (here.lastOrNull { c.isNotEmpty() && it.code == c } ?: here.firstOrNull { it.code.isEmpty() }
                        ?: here.firstOrNull { it.auto } ?: here.firstOrNull())?.back = true } }
            for (l in parseRetLines(r.itemsOutJson)) { val codes = codeList(l.barcode)
                repeat(l.qty) { n -> val c = codes.getOrNull(n) ?: ""
                    all.add(BillPc(-1, l.productId, l.colour, l.size, l.article.ifBlank { l.name }, l.price, l.mrp, c, c.isEmpty())) } }
        }
        // still out: this phone remembers which barcodes left with this bill (older bills do not have them on the line)
        val free = soldAll().filter { s -> s.billId == b.id && all.none { !it.back && it.code == s.code } }.toMutableList()
        for (p in all) if (!p.back && (p.code.isEmpty() || soldInfo(p.code)?.billId != b.id))
            free.firstOrNull { sameItem(p.pid, p.colour, p.size, it.pid, it.colour, it.size) }?.let { p.code = it.code; p.auto = true; free.remove(it) }
        return all
    }

    /** One item (product, colour, size) of one bill as it is now: what the customer still has. */
    private class PieceOnBill(val left: Int, val article: String, val price: Double, val mrp: Double,
        val scanned: List<String>,  // barcodes still out that were scanned when they were sold
        val chosen: List<String>)   // barcodes still out that the app took itself (billed without a scan)

    private fun pieceOnBill(b: BillE, rets: List<ReturnE>, pid: String, colour: String, size: String, code: String): PieceOnBill {
        val mine = piecesOf(b, rets).filter { sameItem(pid, colour, size, it.pid, it.colour, it.size) }
        val out = mine.filter { !it.back }
        // the rate of this very piece (two pieces of one item can have two rates on one bill)
        val best = out.firstOrNull { code.isNotEmpty() && it.code == code } ?: out.firstOrNull { it.auto } ?: out.firstOrNull() ?: mine.firstOrNull()
        return PieceOnBill(out.size, best?.article.orEmpty(), best?.price ?: 0.0, best?.mrp ?: 0.0,
            out.filter { !it.auto }.map { it.code }, out.filter { it.auto && it.code.isNotEmpty() }.map { it.code })
    }

    /** One bill a piece can come back from. sure = its barcode is on this very bill. */
    data class SaleMatch(val sale: SoldInfo, val sure: Boolean, val billTotal: Double, val billPieces: Int)

    /**
     * The bill a piece comes back from, best first. When the barcode is on a bill, that ONE bill is the answer.
     * Only when it is on no bill (billed without a scan) the bills with the same article, colour and size are looked at:
     * first those where this item was billed without a scan, then the bill with exactly the [wanted] items, then the newest.
     * A bill whose piece was already returned is never offered.
     */
    suspend fun billsForReturn(pid: String, colour: String, size: String, code: String, wanted: List<BillItem> = emptyList(),
                               days: Int = 180): List<SaleMatch> {
        val c = code.trim()
        val rets = billReturns()
        fun match(b: BillE, p: PieceOnBill, sure: Boolean) = SaleMatch(
            SoldInfo(c, b.billNo, b.id, b.createdAt, pid, colour, size, p.article, p.price), sure, b.total,
            parseBillItems(b.itemsJson).sumOf { it.qty })
        soldInfo(c)?.let { s ->
            val b = dao.bill(s.billId)
            if (b != null && !b.deleted && sameItem(pid, colour, size, s.pid, s.colour, s.size)) {
                val p = pieceOnBill(b, rets[b.id].orEmpty(), pid, colour, size, c)
                if (p.left > 0) return listOf(match(b, p, true))
            }
        }
        val from = System.currentTimeMillis() - days * 86_400_000L
        val open = dao.allBills().filter { b -> b.createdAt >= from &&
            (pid in b.itemsJson || rets[b.id].orEmpty().any { pid in it.itemsOutJson }) }.mapNotNull { b ->
            val p = pieceOnBill(b, rets[b.id].orEmpty(), pid, colour, size, c)
            if (p.left > 0) b to p else null
        }
        val named = open.filter { (_, p) -> c.isNotEmpty() && (c in p.scanned || c in p.chosen) }
        if (named.size == 1) return listOf(match(named[0].first, named[0].second, true))
        fun key(l: List<BillItem>) = l.groupBy { it.productId + "|" + it.colour.lowercase() + "|" + it.size }.mapValues { (_, v) -> v.sumOf { it.qty } }
        val want = key(wanted)
        return open.sortedWith(
            compareByDescending<Pair<BillE, PieceOnBill>> { (_, p) -> p.left > p.scanned.size }
                .thenByDescending { (b, _) -> want.isNotEmpty() && key(parseBillItems(b.itemsJson)) == want }
                .thenByDescending { (b, _) -> b.createdAt }
        ).map { (b, p) -> match(b, p, false) }
    }

    /**
     * True when this box is really counted in the stock: its barcode is in the list of its size and that list is not longer than
     * the stock. A barcode can stay in the list while the stock is less (a stock correction): such a box is NOT in stock.
     */
    private suspend fun countedInStock(code: String, pid: String, colour: String, size: String): Boolean {
        val p = dao.pieceByBarcode(code.trim()) ?: return false
        if (!sameItem(pid, colour, size, p.productId, p.colour, p.size)) return false      // its box holds another item now
        return (dao.qtyOf(p.productId, p.colour, p.size) ?: 0) >= dao.piecesOfSize(p.productId, p.colour, p.size).size
    }

    /** What a return will do, shown before it is saved. stock = pieces now (null = the item is no longer in the app). */
    data class ReturnPlan(val stock: Int?, val counted: Boolean, val addStock: Boolean)

    suspend fun returnPlan(info: SoldInfo): ReturnPlan {
        val stock = dao.qtyOf(info.pid, info.colour, info.size)
        val counted = countedInStock(info.code, info.pid, info.colour, info.size)
        val b = dao.bill(info.billId)
        val p = b?.let { pieceOnBill(it, billReturns()[it.id].orEmpty(), info.pid, info.colour, info.size, info.code) }
        // counted already: the stock goes up only when this bill has a piece that was billed without a scan
        val unscanned = p != null && p.left > p.scanned.size && info.code !in p.scanned && info.code !in p.chosen
        return ReturnPlan(stock, counted, stock != null && (!counted || unscanned))
    }

    /** A saved return: its id, and the stock of that size before and after (null = the item is no longer in the app). */
    data class Returned(val id: String, val before: Int?, val after: Int?)

    /** How one piece goes back: its return line, the barcode that is in stock again, and whether the stock goes up. */
    private class GoesBack(val line: RetLine, val restock: Boolean, val recount: Boolean)

    private suspend fun goesBack(info: SoldInfo, addStock: Boolean): GoesBack {
        val b = dao.bill(info.billId) ?: throw IllegalArgumentException("Bill ${info.bill} is not on this phone. Tap sync and try again.")
        require(!b.deleted) { "Bill ${b.billNo} is deleted, so its pieces are already back in stock." }
        val p = pieceOnBill(b, billReturns()[b.id].orEmpty(), info.pid, info.colour, info.size, info.code)
        require(p.left > 0) { "${info.article} ${info.colour} ${info.size} of bill ${b.billNo} is already returned." }
        val box = info.code.trim()
        val counted = countedInStock(box, info.pid, info.colour, info.size)
        // barcodes of this bill that are out of stock
        val out = (p.chosen + p.scanned).filter { dao.pieceByBarcode(it) == null && !boxElsewhere(it, info.pid, info.colour, info.size, b.id) }
        val code = when {
            box.isEmpty() -> out.firstOrNull() ?: ""
            // its box holds another pair now: this pair comes back in stock without a barcode
            boxElsewhere(box, info.pid, info.colour, info.size, b.id) -> ""
            !counted || !addStock -> box
            // the box in hand is counted as in stock already: the piece written on the bill is the one that comes back
            else -> out.firstOrNull { it != box } ?: ""
        }
        return GoesBack(RetLine(info.pid, info.article, info.article, info.colour, info.size, 1, info.price, code, p.mrp),
            restock = addStock || counted, recount = counted && !addStock)
    }

    /** The barcode of a returned piece is in stock again and is on no bill any more. */
    private suspend fun putBack(g: GoesBack) {
        val code = g.line.barcode
        if (!g.restock || code.isEmpty()) return
        returnPiece(g.line.productId, g.line.colour, g.line.size, code)
    }

    /**
     * Return of one piece on its bill, all or nothing. [addStock] = the piece goes back on the shelf (stock +1); false = it does
     * not: it is damaged, or it was already put back in stock before. Throws with a clear message when it can not be done, so
     * the screen never says "done" for a return that was not saved.
     */
    suspend fun returnFromBill(info: SoldInfo, reason: String, refund: Double, addStock: Boolean = true): Returned {
        var done: Returned? = null
        change { withBarcodesSaved(listOf(info.pid)) {
            val g = goesBack(info, addStock)
            val before = dao.qtyOf(info.pid, info.colour, info.size)
            // already put back by hand: that piece is taken out and comes back through this return, so it is counted once
            if (g.recount) adjustStock(info.pid, info.colour, info.size, -1, "RETURN_RECOUNT")
            val id = processReturn("BILL", info.billId, "RETURN", "$reason: Bill ${info.bill}", g.restock, refund, listOf(g.line), emptyList())
            putBack(g)
            done = Returned(id, before, dao.qtyOf(info.pid, info.colour, info.size))
        } }
        onChanged()
        return done!!
    }

    /** Stock check: a sold barcode was found on the shelf and the owner says it is a return (no money given back). */
    suspend fun restockSold(code: String): Returned {
        val s = soldInfo(code) ?: throw IllegalArgumentException("This piece is not on a bill")
        val m = billsForReturn(s.pid, s.colour, s.size, code).firstOrNull()
            ?: throw IllegalArgumentException("Bill ${s.bill}: this piece is already returned")
        return returnFromBill(m.sale, "Return (barcode scan)", 0.0)
    }

    // The bill chosen for a piece, kept for the exchange screen (which is opened with this key).
    private val chosenSale = java.util.concurrent.ConcurrentHashMap<String, SoldInfo>()
    fun rememberSale(info: SoldInfo): String {
        val key = "bill:${info.billId}:${info.pid}:${info.colour}:${info.size}:${info.code}"
        chosenSale[key] = info
        return key
    }
    /** The sold piece behind a key of [rememberSale], or a sold barcode. */
    fun soldInfoAny(code: String): SoldInfo? = chosenSale[code] ?: soldInfo(code)

    /**
     * Exchange at the counter: the sold piece [code] comes back (stock +1, at its old bill rate) and the new scanned
     * pieces [newLines] go out (stock -1 each, at the rate typed). One saved exchange; the difference is
     * paid by the customer (refund < 0) or given back (refund > 0, at most what the customer has paid).
     * Returns the id of the exchange.
     */
    suspend fun exchangeSold(code: String, reason: String, method: String, newLines: List<CartLine>): String {
        val info = soldInfoAny(code) ?: throw IllegalArgumentException("This piece is not on a bill")
        require(newLines.isNotEmpty()) { "Scan the new piece first" }
        var id = ""
        change { withBarcodesSaved(newLines.map { it.productId } + info.pid) {
            val g = goesBack(info, returnPlan(info).addStock)
            if (g.recount) adjustStock(info.pid, info.colour, info.size, -1, "RETURN_RECOUNT")
            val back = listOf(g.line)
            val out = newLines.map { l -> RetLine(l.productId, l.article, l.name, l.colour, l.size, l.qty, l.price, l.barcode, l.mrp) }
            val diff = BillMath.round2(back.sumOf { it.qty * it.price } - out.sumOf { it.qty * it.price })
            val cap = if (diff > 0.0) maxCashRefundIn("BILL", info.billId, back.sumOf { it.qty * it.price }, out.sumOf { it.qty * it.price }) else 0.0
            val refund = if (diff > 0.0) minOf(diff, BillMath.round2(cap)) else diff
            id = processReturn("BILL", info.billId, "EXCHANGE", "$reason · $method: Bill ${info.bill}", g.restock, refund, back, out)
            putBack(g)
        } }
        chosenSale.remove(code)
        onChanged()
        return id
    }

    /**
     * Once: the ALEXA 16 / ONION / 7 box of bill B261221-0166 (₹549). When bill 0167 was repaired on 21 Dec, this box's barcode
     * stayed in the "in stock" list with stock 0 and was on no bill, so its return was never saved. The owner returns it on
     * bill 0166, so the barcode is tied to that bill; the other box of this size belongs to bill 0167 (₹450).
     * Only the link is made: no stock and no bill is changed.
     */
    suspend fun tieBoxToBill0166() {
        if (prefs.boxTied0166) return
        val a = dao.billByNo("B261221-0166") ?: return       // bills not downloaded yet: tried again at the next start
        val l = parseBillItems(a.itemsJson).firstOrNull { it.article.trim().equals("ALEXA 16", true) && it.colour.trim().equals("ONION", true) && it.size.trim() == "7" }
        val rets = billReturns()
        change {
            if (l != null && !a.deleted && pieceOnBill(a, rets[a.id].orEmpty(), l.productId, l.colour, l.size, "").left > 0) {
                val listed = dao.piecesOfSize(l.productId, l.colour, l.size).map { it.barcode }
                val loose = listed.filter { soldInfo(it) == null }
                if (listed.size > (dao.qtyOf(l.productId, l.colour, l.size) ?: 0) && loose.size == 1) {
                    val b = dao.billByNo("B261221-0167")
                    val lb = b?.let { x -> parseBillItems(x.itemsJson).firstOrNull { sameItem(l.productId, l.colour, l.size, it.productId, it.colour, it.size) } }
                    if (b != null && lb != null && !b.deleted && soldAll().none { it.billId == b.id && sameItem(l.productId, l.colour, l.size, it.pid, it.colour, it.size) })
                        soldAll().firstOrNull { it.billId == a.id && sameItem(l.productId, l.colour, l.size, it.pid, it.colour, it.size) }
                            ?.let { markSold(it.copy(bill = b.billNo, billId = b.id, at = b.createdAt, price = lb.price)) }
                    dao.delPiece(loose[0])
                    dao.setSizeBarcode(l.productId, l.colour, l.size, listed.filter { it != loose[0] }.minOrNull() ?: "")
                    markSold(SoldInfo(loose[0], a.billNo, a.id, a.createdAt, l.productId, l.colour, l.size, l.article, l.price))
                }
            }
        }
        prefs.boxTied0166 = true
    }

    /** Once per phone, and only when nothing made here is still waiting to be sent: the "sold" list of this phone is cleared
     *  and every bill is asked for again, so the sold pieces come from the same server bills on every phone. Returns false
     *  (tried again at the next sync) while a change is still waiting. */
    suspend fun resetSoldFromServer(): Boolean {
        if (prefs.soldResetV1) return true
        if (dao.openOps().isNotEmpty()) return false
        synchronized(soldLock) { soldCache = null; prefs.soldJson = "" }
        prefs.billWatermark = ""
        prefs.soldResetV1 = true
        onChanged()
        return true
    }

    /** Once per phone: every barcode on the bills already made is marked sold (and taken out of the piece list here).
     *  Bills whose items came back to stock keep their barcodes in stock. */
    suspend fun backfillSold() {
        if (prefs.soldBackfillDone) return
        val returnedBills = dao.allReturns().filter { it.kind == "RETURN" && it.restock }.map { it.refId }.toSet()
        change {
            dao.allBills().forEach { bl ->
                parseBillItems(bl.itemsJson).forEach { line ->
                    line.barcode.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { code ->
                        if (bl.id in returnedBills) {
                            returnPiece(line.productId, line.colour, line.size, code)
                        } else {
                            dao.delPiece(code)
                            markSold(SoldInfo(code, bl.billNo, bl.id, bl.createdAt, line.productId, line.colour, line.size, line.article, line.price))
                        }
                    }
                }
            }
        }
        prefs.soldBackfillDone = true
        onChanged()
    }

    /** The barcodes of one bill line that are still out with it (never a piece that is sold on another bill or already returned). */
    private fun codesOut(billId: String, line: Int, pcs: List<BillPc>): List<String> =
        pcs.filter { it.line == line && !it.back && it.code.isNotEmpty() && (soldInfo(it.code)?.billId ?: billId) == billId }.map { it.code }

    /** Refuses a line whose scanned barcode is already sold on a bill (other than [exceptBill]) and not back in stock. */
    private suspend fun refuseSoldCodes(lines: List<CartLine>, exceptBill: String = "") =
        refuseSold(lines.map { Triple("${it.article} ${it.colour}/${it.size}", it.barcode, it.productId) }, exceptBill)

    private suspend fun refuseSoldItems(lines: List<BillItem>, exceptBill: String = "") =
        refuseSold(lines.map { Triple("${it.article} ${it.colour}/${it.size}", codeList(it.barcode).dropLast(it.auto).joinToString(","), it.productId) }, exceptBill)

    private suspend fun refuseSold(lines: List<Triple<String, String, String>>, exceptBill: String) {
        for ((label, barcode, _) in lines) for (c in barcode.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val sold = soldAndGone(c) ?: continue
            if (sold.billId == exceptBill) continue
            throw IllegalArgumentException("$label: this piece (barcode $c) is already sold on bill ${sold.bill}. Remove it from the bill.")
        }
    }

    suspend fun createBill(lines: List<CartLine>, method: String, extra: BillExtra = BillExtra()): BillE {
        require(lines.isNotEmpty()) { "Bill is empty" }
        // a piece already sold on another bill is never sold again (no other piece is taken in its place)
        refuseSoldCodes(lines)
        val id = UUID.randomUUID().toString()
        val no = nextBillNo()
        val now = extra.billDate ?: System.currentTimeMillis()
        val t = BillMath.compute(lines.map { MathLine(it.mrp, it.price, it.qty) }, extra.taxPercent)
        val total = t.grandTotal
        val paid = BillMath.round2((extra.amountPaid ?: total).coerceAtLeast(0.0))
        val balance = BillMath.balance(total, paid)
        val mobile = BillMath.normMobile(extra.customerMobile)
        val cName = extra.customerName.trim()
        val cAddr = extra.customerAddress.trim()
        val items = JSONArray()
        val meta = BillMeta.snapshot(prefs)
        var bill = BillE(id, no, total, method, "[]", now, false,
            salesPersonId = extra.salesPersonId, salesPerson = extra.salesPerson.trim(),
            customerName = cName, customerMobile = if (mobile.length == 10) mobile else "", customerAddress = cAddr,
            totalMrp = t.totalMrp, totalDiscount = t.totalDiscount, subTotal = t.subTotal,
            taxPercent = t.taxPercent, taxAmount = t.taxAmount, amountPaid = paid, balance = balance, metaJson = meta,
            customerGender = if (extra.customerGender in listOf("M", "F")) extra.customerGender else "")
        change {
            // no sale beyond the stock on this phone: a negative qty here would not match the server (which keeps 0).
            // Checked per size, so two lines of the same size are added together. Nothing is changed when it fails.
            lines.groupBy { Triple(it.productId, it.colour, it.size) }.forEach { (key, same) ->
                val want = same.sumOf { it.qty }
                val have = dao.qtyOf(key.first, key.second, key.third) ?: 0
                require(have >= want) { "${same[0].article} ${key.second} ${key.third}: only $have in stock, $want needed" }
            }
            lines.forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                // pieces with no label go out first when no label was scanned for them: the labelled pieces (with their barcodes) stay
                // on the shelf. Same rule as the bill-edit restore above. Read before the stock is taken.
                val free = withoutBox(l.productId, l.colour, l.size, l.qty - codeList(l.barcode).size)
                dao.adjust(l.productId, l.colour, l.size, -l.qty)
                val chosen = consumePieces(l.productId, l.colour, l.size, l.qty - free, l.barcode) { code ->
                    SoldInfo(code, no.toString(), id, now, l.productId, l.colour, l.size, l.article, l.price)
                }
                items.put(billLineJson(l, chosen))
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                dao.putLog(StockLogE("$id#${i + 1}", l.productId, l.article, l.colour, l.size,
                    after - before, after, "POS_SALE", now, false))
            }
            bill = bill.copy(itemsJson = items.toString())
            dao.putBill(bill)
            enqueue("CREATE_POS_BILL", id, JSONObject().put("id", id).put("bill_no", no).put("total", total)
                .put("payment_method", method).put("items", items)
                .put("created_at", java.time.Instant.ofEpochMilli(now).toString())
                .put("sales_person_id", extra.salesPersonId).put("sales_person", bill.salesPerson)
                .put("customer_name", cName).put("customer_mobile", bill.customerMobile).put("customer_address", cAddr)
                .put("total_mrp", t.totalMrp).put("total_discount", t.totalDiscount).put("sub_total", t.subTotal)
                .put("tax_percent", t.taxPercent).put("tax_amount", t.taxAmount)
                .put("amount_paid", paid).put("balance", balance).put("meta", JSONObject(meta)))
            // No separate product change for the barcodes: the server takes the sold barcodes off in the same step as the qty
            // (owner_create_bill, SQL owner_update_sale_barcodes). Two separate changes could leave one without the other.
            // A customer who is already saved keeps the name and address on the phone (the bill only fills blanks).
            // Photo, opening balance and created date are copied, never rebuilt, so nothing is lost.
            // A NEW customer is not saved here: the receipt screen offers to save them (see SaveCustomerOffer).
            if (bill.customerMobile.isNotEmpty()) {
                val old = dao.posCustomer(bill.customerMobile)
                val seenName = (old?.name ?: "").ifBlank { cName }
                if (seenName.isNotBlank() && bill.customerMobile.length == 10) runCatching { onCustomerSeen?.invoke(seenName, bill.customerMobile) }
                if (old != null) {
                    val name = old.name.ifBlank { cName }
                    val addr = old.address.ifBlank { cAddr }
                    // gender set on the bill fills it on the saved customer (an already-set gender is not changed here)
                    val gen = if (old.gender.isBlank() && bill.customerGender in listOf("M", "F")) bill.customerGender else old.gender
                    if (name != old.name || addr != old.address || gen != old.gender) {
                        dao.putPosCustomer(old.copy(name = name, address = addr, gender = gen, pendingSync = true))
                        enqueue("UPSERT_CUSTOMER", bill.customerMobile, JSONObject().put("mobile", bill.customerMobile)
                            .put("name", name).put("address", addr).put("gender", gen).put("force", false)
                            .put("created_at", java.time.Instant.ofEpochMilli(old.createdAt).toString()))
                    }
                }
            }
        }
        if (extra.salesPersonId.isNotBlank()) prefs.lastSalesPersonId = extra.salesPersonId
        // a customer in the Recycle Bin who buys again comes back
        if (bill.customerMobile.length == 10 && inBin("CUSTOMER", bill.customerMobile)) binRestore("CUSTOMER", bill.customerMobile)
        onChanged()
        return bill
    }

    suspend fun bill(id: String): BillE? = dao.bill(id)

    /**
     * Deletes a saved POS bill ("डिलीट") and reverses it everywhere:
     *  - every item goes back into stock: same product, colour and size. The barcode lives on that size row and is
     *    never removed by a sale, so it comes back with the item;
     *  - the customer payments made against this bill are reversed (they stop counting in ledgers and reports);
     *  - the bill is kept as deleted (not erased) and the server gets the same change (DELETE_POS_BILL).
     * Returns how many items could not go back to stock (the product was removed from the catalogue after the sale).
     */
    suspend fun deleteBill(billId: String): Int {
        var notRestored = 0
        change {
            val b = dao.bill(billId) ?: throw IllegalArgumentException("This bill was not found")
            require(!b.deleted) { "This bill is already deleted" }
            // a returned piece is already back in stock and its money is in the return: deleting would count both twice
            require(billReturns()[billId].isNullOrEmpty()) {
                "Bill ${b.billNo} has a return or exchange on it, so it can not be deleted. The returned piece is already back in stock." }
            val now = System.currentTimeMillis()
            val pcs = piecesOf(b, emptyList())
            withBarcodesSaved(parseBillItems(b.itemsJson).map { it.productId }) {
            parseBillItems(b.itemsJson).forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size)
                if (before == null) { notRestored++; return@forEachIndexed }
                dao.adjust(l.productId, l.colour, l.size, l.qty)
                codesOut(billId, i, pcs).forEach { returnPiece(l.productId, l.colour, l.size, it) }
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                dao.putLog(StockLogE("$billId#del${i + 1}:$now", l.productId, l.article, l.colour, l.size,
                    after - before, after, "BILL_DELETE", now, false))
            } }
            dao.markBillDeleted(billId, now)
            dao.putChange(ChangeE(UUID.randomUUID().toString(), now, "BILL", "Bill ${b.billNo} deleted · total ₹${b.total}"))
            dao.markPaymentsDeletedOfBill(billId)
            enqueue("DELETE_POS_BILL", billId, JSONObject().put("id", billId).put("deleted_at", iso(now))
                .put("cycle", now.toString()))
        }
        onChanged()
        return notRestored
    }

    /**
     * Restores a deleted bill ("रिस्टोर"): its items are taken out of stock again and its customer payments count again.
     * Nothing changes unless every line is still in stock (the product must exist and have enough pieces).
     */
    suspend fun restoreBill(billId: String) {
        change {
            val b = dao.bill(billId) ?: throw IllegalArgumentException("This bill was not found")
            require(b.deleted) { "This bill is not deleted" }
            val items = parseBillItems(b.itemsJson)
            // check every size first (two lines of the same size need their total in stock)
            for ((k, ls) in items.groupBy { Triple(it.productId, it.colour, it.size) }) {
                val l = ls.first(); val want = ls.sumOf { it.qty }
                val have = dao.qtyOf(k.first, k.second, k.third)
                    ?: throw IllegalArgumentException("${l.article} ${l.colour} ${l.size}: this product or size no longer exists")
                require(have >= want) { "${l.article} ${l.colour} ${l.size}: only $have in stock, $want needed" }
            }
            // a piece of this bill that was sold again on another bill can not come back on this bill
            // (a box used again is no such piece: the pair of this bill is in the shop without its box)
            val used = usedBoxes(b)
            fun own(l: BillItem) = codeList(l.barcode).filter { itemKey(l.productId, l.colour, l.size) + "|" + it !in used }
            refuseSoldItems(items.map { l -> l.copy(barcode = own(l).joinToString(",")) }, exceptBill = billId)
            val now = System.currentTimeMillis()
            items.forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                val codes = own(l)
                val free = withoutBox(l.productId, l.colour, l.size, l.qty - codes.size)
                dao.adjust(l.productId, l.colour, l.size, -l.qty)
                consumePieces(l.productId, l.colour, l.size, l.qty - free, codes.joinToString(",")) { code ->
                    SoldInfo(code, b.billNo, billId, b.createdAt, l.productId, l.colour, l.size, l.article, l.price)
                }
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                dao.putLog(StockLogE("$billId#res${i + 1}:$now", l.productId, l.article, l.colour, l.size,
                    after - before, after, "BILL_RESTORE", now, false))
            }
            dao.markBillRestored(billId)
            dao.markPaymentsRestoredOfBill(billId)
            dao.putChange(ChangeE(UUID.randomUUID().toString(), now, "BILL", "Bill ${b.billNo} restored · total ₹${b.total}"))
            enqueue("RESTORE_POS_BILL", billId, JSONObject().put("id", billId).put("cycle", now.toString()))
        }
        onChanged()
    }

    /** Build cart lines from a manager's sent (pending) bill items, for the owner to finish. Rate starts at the MRP. */
    /** A manager's bill turned into cart lines. Pieces already sold on a bill here are left out and listed in alreadySold. */
    data class PendingLines(val lines: List<CartLine>, val alreadySold: List<SoldInfo>)

    /**
     * The sold record of a barcode that went out on a bill and is not in stock now (it can not be sold again).
     * Null when the barcode is still in stock (as a piece or as a size's barcode) or was never sold.
     */
    suspend fun soldAndGone(code: String): SoldInfo? {
        val c = code.trim()
        if (c.isEmpty()) return null
        val s = soldInfo(c) ?: return null
        if (dao.pieceByBarcode(c) != null || dao.sizesByBarcode(c).isNotEmpty()) return null
        return s
    }

    suspend fun cartLinesFromPending(items: org.json.JSONArray): PendingLines {
        val out = ArrayList<CartLine>()
        val sold = ArrayList<SoldInfo>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val pid = o.str("productId"); val colour = o.str("colour"); val size = o.str("size")
            if (pid.isBlank() || size.isBlank()) continue
            // a piece the manager scanned that was already billed (for example at the counter) is not billed again
            val codes = o.str("barcode").split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val goneHere = codes.mapNotNull { soldAndGone(it) }
            sold.addAll(goneHere)
            val keepCodes = codes.filter { c -> goneHere.none { it.code == c } }
            val qty = o.optInt("qty", 1).coerceAtLeast(1) - goneHere.size
            if (qty <= 0) continue
            val prod = dao.product(pid)
            val mrp = o.optDouble("mrp", 0.0).takeIf { it > 0.0 } ?: (prod?.mrp ?: 0.0)
            val price = (prod?.price ?: 0.0).takeIf { it > 0.0 } ?: mrp
            val maxQ = dao.qtyOf(pid, colour, size) ?: 0
            out.add(CartLine(pid, o.str("article").ifBlank { prod?.article ?: "" },
                o.str("name").ifBlank { prod?.name ?: "" }, colour, size, keepCodes.joinToString(","),
                qty, maxOf(mrp, price), maxQ, mrp, colourPhoto(pid, colour)))
        }
        return PendingLines(out, sold)
    }

    /**
     * True when every piece of a manager's bill (each with its scanned barcode) is already sold on a bill here,
     * so the bill was already made (for example at the counter). Returns that sold record, else null.
     */
    suspend fun pendingAlreadyBilled(items: org.json.JSONArray): SoldInfo? {
        var first: SoldInfo? = null
        var any = false
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val codes = o.str("barcode").split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (codes.size < o.optInt("qty", 1).coerceAtLeast(1)) return null   // a piece without its barcode: can not tell
            for (c in codes) { val s = soldAndGone(c) ?: return null; if (first == null) first = s }
            any = true
        }
        return if (any) first else null
    }

    /** The barcodes that came back since a manager sent a request (and are not sold again), each with its return's id. */
    suspend fun returnedSince(sentAt: Long): Map<String, String> =
        dao.allReturns().filter { it.refType == "BILL" && it.status != "REJECTED" && it.createdAt >= sentAt - 12 * 3_600_000L }
            .flatMap { r -> parseRetLines(r.itemsInJson).flatMap { codeList(it.barcode) }.map { it to r.id } }
            .filter { (c, _) -> soldInfo(c) == null }.toMap()

    /**
     * The return that brought back the last piece of a manager's return request, or null when a piece is still to be returned.
     * Used to close a request whose pieces were already returned, e.g. by scanning them in POS.
     */
    suspend fun pendingAlreadyReturned(items: JSONArray, sentAt: Long): String? {
        val back = returnedSince(sentAt)
        var last: String? = null
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val codes = codeList(o.str("barcode"))
            if (codes.size < o.optInt("qty", 1).coerceAtLeast(1)) return null      // a piece without its barcode: can not tell
            for (c in codes) last = back[c] ?: return null
        }
        return last
    }

    /** Mark a manager's pending bill as done on the server (after the owner made the real bill). */
    suspend fun markStaffBillDone(pendingId: String, posBillId: String) {
        enqueue("STAFF_BILL_DONE", pendingId, JSONObject().put("p_id", pendingId).put("p_pos_bill_id", posBillId))
        onChanged()
    }

    /**
     * Turns a saved bill's items into cart lines so the bill can be re-opened and edited.
     * This bill's items are still OUT of stock, so the quantity each line can go up to while editing is
     * the stock left now PLUS this line's own quantity (it comes back when the edit is saved).
     */
    /** The photo of one colour of a product (its own first photo); the article's photo if the colour has none. */
    suspend fun colourPhoto(pid: String, colour: String): String {
        val v = dao.variantsOf(pid).firstOrNull { it.colour.equals(colour, ignoreCase = true) }
        return v?.images?.toStrList()?.firstOrNull() ?: firstImage(dao.product(pid))
    }

    suspend fun cartLinesFromBill(bill: BillE): List<CartLine> = parseBillItems(bill.itemsJson).map { l ->
        val now = dao.qtyOf(l.productId, l.colour, l.size)
        val maxQ = if (now == null) l.qty else now + l.qty      // product gone -> can keep but not increase
        CartLine(l.productId, l.article, l.name, l.colour, l.size, l.barcode, l.qty, l.price, maxQ, l.mrp,
            colourPhoto(l.productId, l.colour))
    }

    /** For one line of an edited bill: [pieces] of it are already returned, [codes] are the barcodes still to be taken out, [noBox] pieces have none. */
    private class LineBack(val pieces: Int, val codes: List<String>, val noBox: Int = 0)

    /**
     * Which pieces of the edited [lines] were already returned on this bill. A returned piece must stay on the bill
     * (its return belongs to it), and it is in stock with its barcode, so the edit must not take it out again.
     */
    private suspend fun returnedLines(old: BillE, lines: List<CartLine>): List<LineBack> {
        val pieces = IntArray(lines.size); val gone = List(lines.size) { HashSet<String>() }
        for (p in piecesOf(old, billReturns()[old.id].orEmpty()).filter { it.line >= 0 && it.back }) {
            val same = lines.indices.filter { sameItem(p.pid, p.colour, p.size, lines[it].productId, lines[it].colour, lines[it].size) && pieces[it] < lines[it].qty }
            val i = if (p.code.isNotEmpty()) same.firstOrNull { p.code in codeList(lines[it].barcode) && p.code !in gone[it] }
                    else same.firstOrNull { codeList(lines[it].barcode).size < lines[it].qty }
            require(i != null) { "${p.article} ${p.colour} ${p.size} was already returned on this bill, so it must stay on the bill. Its stock is already back." }
            pieces[i]++
            if (p.code.isNotEmpty()) gone[i].add(p.code)
        }
        return lines.mapIndexed { i, l -> LineBack(pieces[i], codeList(l.barcode).filter { it !in gone[i] }) }
    }

    /**
     * Edits a saved bill in place ("Edit bill" / "Add item"): the bill KEEPS its number, date and id.
     * Its old items go back into stock, the new items leave stock, and the bill row is rewritten.
     * Everything is one transaction, so if any item can not be billed nothing changes.
     */
    suspend fun replaceBill(oldBillId: String, lines: List<CartLine>, method: String, extra: BillExtra): BillE {
        require(lines.isNotEmpty()) { "Bill is empty" }
        var out: BillE? = null
        val wasItems = dao.bill(oldBillId)?.let { b -> parseBillItems(b.itemsJson).map { it.productId } }.orEmpty()
        change { withBarcodesSaved(wasItems + lines.map { it.productId }) {
            val old = dao.bill(oldBillId) ?: throw IllegalArgumentException("This bill was not found")
            require(!old.deleted) { "This bill is deleted - restore it first" }
            val now = System.currentTimeMillis()
            // pieces of this bill that the customer already returned: they are back in stock and stay on the bill as sold + returned
            // pieces billed without a barcode, or whose box was used again since: the edit takes no other box for them
            val used = usedBoxes(old)
            val plain = piecesOf(old, billReturns()[oldBillId].orEmpty()).filter { it.line >= 0 && !it.back && it.code.isEmpty() }
                .groupingBy { itemKey(it.pid, it.colour, it.size) }.eachCount().toMutableMap()
            val back = returnedLines(old, lines).mapIndexed { i, x ->
                val k = itemKey(lines[i].productId, lines[i].colour, lines[i].size)
                val own = x.codes.filter { "$k|$it" !in used }
                val n = minOf(lines[i].qty - x.pieces - x.codes.size, plain[k] ?: 0).coerceAtLeast(0)
                plain[k] = (plain[k] ?: 0) - n
                LineBack(x.pieces, own, x.codes.size - own.size + n)
            }
            val wasAuto = parseBillItems(old.itemsJson).flatMap { codeList(it.barcode).takeLast(it.auto) }.toSet()
            // 1) return the old items to stock (same as a delete, but kept inside this edit):
            //    exactly the pieces this bill took out, never a piece sold on another bill
            val pcs = piecesOf(old, billReturns()[oldBillId].orEmpty())
            parseBillItems(old.itemsJson).forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size)
                if (before == null) return@forEachIndexed   // product removed later: nothing to return
                dao.adjust(l.productId, l.colour, l.size, l.qty)
                codesOut(oldBillId, i, pcs).forEach { returnPiece(l.productId, l.colour, l.size, it) }
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                dao.putLog(StockLogE("$oldBillId#eu$now#${i + 1}", l.productId, l.article, l.colour, l.size,
                    after - before, after, "BILL_EDIT_UNDO", now, false))
            }
            // 2) check every new line has enough stock now (old stock is already back)
            val short = lines.groupBy { Triple(it.productId, it.colour, it.size) }.mapNotNull { (k, ls) ->
                val have = dao.qtyOf(k.first, k.second, k.third) ?: 0
                val want = ls.sumOf { it.qty }
                if (want > have) "${ls.first().name} ${k.second}/${k.third}: only $have left" else null
            }
            if (short.isNotEmpty()) throw IllegalArgumentException(short.joinToString("\n"))
            // a piece sold on another bill can not be put on this bill (the whole edit is undone)
            refuseSoldCodes(lines.mapIndexed { i, l -> l.copy(barcode = back[i].codes.joinToString(",")) })
            // 3) take the new items out of stock; each piece is remembered as sold on this bill
            val items = JSONArray()
            lines.forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                val free = withoutBox(l.productId, l.colour, l.size, back[i].noBox)
                dao.adjust(l.productId, l.colour, l.size, -l.qty)
                // a returned piece is in stock with its barcode: it is not taken out again
                val chosen = consumePieces(l.productId, l.colour, l.size, l.qty - back[i].pieces - free, back[i].codes.joinToString(",")) { code ->
                    SoldInfo(code, old.billNo, oldBillId, old.createdAt, l.productId, l.colour, l.size, l.article, l.price)
                }
                items.put(billLineJson(l, chosen, wasAuto))
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                dao.putLog(StockLogE("$oldBillId#ev$now#${i + 1}", l.productId, l.article, l.colour, l.size,
                    after - before, after, "POS_SALE", now, false))
            }
            // 4) rewrite the bill row (same id, number and date)
            val t = BillMath.compute(lines.map { MathLine(it.mrp, it.price, it.qty) }, extra.taxPercent)
            val total = t.grandTotal
            val paid = BillMath.round2((extra.amountPaid ?: total).coerceAtLeast(0.0))
            val mobile = BillMath.normMobile(extra.customerMobile)
            val cName = extra.customerName.trim(); val cAddr = extra.customerAddress.trim()
            val gender = if (extra.customerGender in listOf("M", "F")) extra.customerGender else ""
            val bill = old.copy(total = total, method = method, itemsJson = items.toString(), synced = false,
                salesPersonId = extra.salesPersonId, salesPerson = extra.salesPerson.trim(),
                customerName = cName, customerMobile = if (mobile.length == 10) mobile else "", customerAddress = cAddr,
                totalMrp = t.totalMrp, totalDiscount = t.totalDiscount, subTotal = t.subTotal,
                taxPercent = t.taxPercent, taxAmount = t.taxAmount, amountPaid = paid,
                balance = BillMath.balance(total, paid), customerGender = gender)
            dao.putBill(bill)
            // bill history: what it was before this edit
            val was = parseBillItems(old.itemsJson).joinToString(" + ") { "${it.article} ${it.colour} ${it.size}" }
            val nowItems = lines.joinToString(" + ") { "${it.article} ${it.colour} ${it.size}" }
            dao.putChange(ChangeE(UUID.randomUUID().toString(), now, "BILL",
                "Bill ${old.billNo} edited · was ₹${"%.0f".format(old.total)} ($was) · now ₹${"%.0f".format(bill.total)} ($nowItems)"))
            enqueue("UPDATE_POS_BILL", oldBillId, JSONObject().put("id", oldBillId).put("bill_no", old.billNo)
                .put("total", total).put("payment_method", method).put("items", items)
                .put("created_at", iso(old.createdAt)).put("cycle", now.toString())
                .put("sales_person_id", extra.salesPersonId).put("sales_person", bill.salesPerson)
                .put("customer_name", cName).put("customer_mobile", bill.customerMobile).put("customer_address", cAddr)
                // the money part too, so the server (and every other phone) has the edited bill exactly (SQL update 41)
                .put("total_mrp", t.totalMrp).put("total_discount", t.totalDiscount).put("sub_total", t.subTotal)
                .put("tax_percent", t.taxPercent).put("tax_amount", t.taxAmount)
                .put("amount_paid", paid).put("balance", bill.balance).put("meta", runCatching { JSONObject(old.metaJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())))
            if (bill.customerMobile.isNotEmpty()) {
                val oc = dao.posCustomer(bill.customerMobile)
                if (oc != null) {
                    val gen = if (oc.gender.isBlank() && gender.isNotBlank()) gender else oc.gender
                    if (gen != oc.gender) {
                        dao.putPosCustomer(oc.copy(gender = gen, pendingSync = true))
                        enqueue("UPSERT_CUSTOMER", bill.customerMobile, JSONObject().put("mobile", bill.customerMobile)
                            .put("name", oc.name).put("address", oc.address).put("gender", gen).put("force", false)
                            .put("created_at", iso(oc.createdAt)))
                    }
                }
            }
            out = bill
        } }
        if (extra.salesPersonId.isNotBlank()) prefs.lastSalesPersonId = extra.salesPersonId
        onChanged()
        return out!!
    }

    // ---------------------------------------------------------- staff (people who make sales)
    private fun iso(ms: Long): String = java.time.Instant.ofEpochMilli(ms).toString()

    /** Adds a staff member (id = null) or edits one. Nobody is ever deleted: inactive staff keep their sales history. */
    suspend fun saveStaff(id: String?, name: String, mobile: String, active: Boolean): StaffE {
        val n = name.trim()
        require(n.isNotEmpty()) { "Staff name is required" }
        val m = BillMath.normMobile(mobile)
        require(mobile.isBlank() || m.length == 10) { "Mobile number must be 10 digits" }
        var saved: StaffE? = null
        db.withTransaction {
            val all = dao.allStaff()
            require(all.none { it.id != id && it.name.trim().equals(n, true) }) { "A staff member named $n already exists" }
            val old = if (id == null) null else dao.staffById(id)
            val s = StaffE(old?.id ?: UUID.randomUUID().toString(), n, if (mobile.isBlank()) "" else m, active,
                old?.createdAt ?: System.currentTimeMillis(), true)
            dao.putStaff(s)
            enqueue("UPSERT_STAFF", s.id, JSONObject().put("id", s.id).put("name", s.name).put("mobile", s.mobile)
                .put("active", s.active).put("created_at", iso(s.createdAt)))
            saved = s
        }
        onChanged()
        return saved!!
    }

    /** Puts one thing in the Recycle Bin (here at once, on the server with the next sync). */
    suspend fun binPut(kind: String, ref: String, label: String, detail: String) {
        db.withTransaction {
            if (kind == "PAYMENT") dao.setPaymentDeleted(ref, true)
            enqueue("BIN_PUT", ref, JSONObject().put("kind", kind).put("ref", ref).put("label", label).put("detail", detail))
        }
        saveBin(listOf(BinEntry(kind, ref, label, detail, System.currentTimeMillis())) + _bin.value.filterNot { it.kind == kind && it.refId == ref })
        onChanged()
    }

    /** Takes one thing back out of the Recycle Bin, as it was. An item comes back with the next sync. */
    suspend fun binRestore(kind: String, ref: String) {
        db.withTransaction {
            if (kind == "PAYMENT") dao.setPaymentDeleted(ref, false)
            enqueue("BIN_RESTORE", ref, JSONObject().put("kind", kind).put("ref", ref))
        }
        saveBin(_bin.value.filterNot { it.kind == kind && it.refId == ref })
        onChanged()
    }

    /** The server's Recycle Bin list. While a delete / restore is still on its way, this phone's list is kept. */
    suspend fun applyServerBin(arr: JSONArray) {
        if (dao.openOps().any { it.type == "BIN_PUT" || it.type == "BIN_RESTORE" }) return
        saveBin(readBin(arr.toString()))
    }

    suspend fun deleteStaff(s: StaffE) = binPut("STAFF", s.id, s.name, s.mobile)
    suspend fun deleteCustomer(mobile: String, name: String) = binPut("CUSTOMER", BillMath.normMobile(mobile), name.ifBlank { "Customer" }, BillMath.normMobile(mobile))
    suspend fun deleteSupplier(s: SupplierE) = binPut("SUPPLIER", s.id, s.name, s.mobile)
    suspend fun deleteCustomerPayment(id: String, customerName: String) {
        val p = dao.customerPaymentById(id) ?: return
        binPut("PAYMENT", id, "₹${BillMath.round2(p.amount).let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }} · ${customerName.ifBlank { p.mobile }}",
            "${p.method.ifBlank { "Payment" }} · ${p.mobile}")
    }

    // ---------------------------------------------------------- shop customers (one row per mobile number)
    /** Adds or edits a customer from the Customers screen. The values typed here replace the saved ones. */
    suspend fun saveCustomer(
        mobile: String, name: String, address: String, photoPath: String? = null, openingBalance: Double? = null,
        onlineContact: String? = null,  // null = keep the saved online contact (used by the bill screen); "" = remove it
        gender: String? = null          // null = keep the saved gender; "M"/"F"/"" sets it
    ): PosCustomerE {
        val m = BillMath.normMobile(mobile)
        require(m.length == 10) { "Mobile number must be 10 digits" }
        require(name.trim().isNotEmpty()) { "Customer name is required" }
        // a customer saved again comes back out of the Recycle Bin
        if (inBin("CUSTOMER", m)) binRestore("CUSTOMER", m)
        require(openingBalance == null || (openingBalance.isFinite() && kotlin.math.abs(openingBalance) < 100_000_000.0)) {
            "Opening balance is not a valid amount"
        }
        var saved: PosCustomerE? = null
        db.withTransaction {
            val old = dao.posCustomer(m)
            val photo = photoPath ?: old?.photoPath ?: ""
            val online = when {
                onlineContact == null -> old?.onlineContact.orEmpty()
                onlineContact.isBlank() -> ""
                else -> BillMath.normMobile(onlineContact)
            }
            require(online.isEmpty() || online.length == 10) { "Online contact must be 10 digits" }
            val gen = when {
                gender == null -> old?.gender.orEmpty()
                gender in listOf("M", "F") -> gender
                else -> ""
            }
            val c = PosCustomerE(m, titleCase(name), titleCase(address), old?.createdAt ?: System.currentTimeMillis(), true,
                photoPath = photo, photoUrl = if (photo.isBlank()) "" else old?.photoUrl ?: "",
                openingBalance = openingBalance?.let { BillMath.round2(it) } ?: old?.openingBalance ?: 0.0,
                onlineContact = online, gender = gen)
            dao.putPosCustomer(c)
            enqueue("UPSERT_CUSTOMER", m, JSONObject().put("mobile", m).put("name", c.name).put("address", c.address)
                .put("online_contact", online).put("gender", gen)
                .put("force", true).put("created_at", iso(c.createdAt)))
            // a removal must also reach the server when only the server copy still has a photo
            val removing = photoPath != null && photoPath.isBlank() && !old?.photoUrl.isNullOrBlank()
            if (photoPath != null && (photoPath != old?.photoPath || removing)) {
                enqueue("SET_CUSTOMER_PHOTO", m, JSONObject().put("mobile", m).put("photo_local", photoPath))
            }
            saved = c
        }
        onChanged()
        runCatching { onCustomerSeen?.invoke(saved!!.name, m) }
        return saved!!
    }

    /** Brands already saved on products, A to Z, used as suggestions in the Brand field of Add Product. */
    suspend fun knownBrands(): List<String> =
        dao.allProducts().map { it.brand.trim() }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }

    /** Article numbers already saved on products (for the suggestions while typing). */
    suspend fun knownArticles(): List<String> =
        dao.allProducts().map { it.article.trim() }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }

    /** Product types for the suggestions: the starter list first, then every type already saved on products (A to Z). */
    suspend fun knownProductTypes(): List<String> {
        val saved = dao.allProducts().map { it.productType.trim() }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
        return (PRODUCT_TYPE_START + saved).distinctBy { it.lowercase() }
    }

    /** True when this mobile number is not a saved shop customer yet (the receipt then offers to save it). */
    suspend fun isNewShopCustomer(mobile: String): Boolean {
        val m = BillMath.normMobile(mobile)
        return m.length == 10 && dao.posCustomer(m) == null
    }

    // ---------------------------------------------------------- customer udhaar and payments (update 4)
    /**
     * Money received from a shop customer. [billId] empty = on account. It reduces the customer's total due.
     * Refused (nothing saved) when the customer owes nothing, or the amount is more than what is due / left on the bill.
     */
    suspend fun recordCustomerPayment(mobile: String, billId: String, amount: Double, method: String, note: String): CustomerPaymentE {
        val m = BillMath.normMobile(mobile)
        require(m.length == 10) { "Customer mobile number is needed" }
        val amt = BillMath.round2(amount)
        require(amt > 0.0) { "Payment amount must be more than 0" }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val pay = CustomerPaymentE(id, m, billId, amt, method, note.trim(), now, true)
        db.withTransaction {
            val bills = dao.allBills()
            val payments = dao.allCustomerPayments()
            val orders = ledgerOrders(dao.allOrders())
            val returns = ledgerReturns(dao.allReturns())
            val sum = Ledger.summaryOf(m, bills, payments, orders, returns, openingsNow())
            require(sum.outstanding > 0.0) { "This customer has no balance due" }
            require(amt <= sum.outstanding + 0.005) { "Amount is more than the balance due (${sum.outstanding})" }
            if (billId.isNotBlank()) {
                val b = bills.firstOrNull { it.id == billId } ?: throw IllegalArgumentException("This bill was not found")
                require(BillMath.normMobile(b.customerMobile) == m) { "This bill belongs to another customer" }
                val left = Ledger.billRemaining(b, payments, returns)
                require(amt <= left + 0.005) { "Amount is more than what is left on this bill ($left)" }
            }
            dao.putCustomerPayment(pay)
            enqueue("ADD_CUSTOMER_PAYMENT", id, JSONObject().put("id", id).put("mobile", m).put("bill_id", billId)
                .put("amount", amt).put("method", method).put("note", pay.note).put("paid_at", iso(now)))
        }
        onChanged()
        return pay
    }

    suspend fun customerPaymentSynced(id: String) = dao.customerPaymentSynced(id)
    suspend fun customerPaymentRejected(id: String) = dao.customerPaymentRejectedCount(id) > 0

    /** The server refused this payment: it stays on this phone as REJECTED and is not counted anywhere. */
    suspend fun markRejectedCustomerPayment(opId: Long, id: String, why: String) {
        db.withTransaction {
            dao.markOp(opId, "REJECTED", why)
            dao.markCustomerPaymentRejected(id, why)
        }
    }

    suspend fun applyServerCustomerPayments(arr: JSONArray) = db.withTransaction {
        val protectedIds = (dao.pendingCustomerPaymentIds() + dao.rejectedCustomerPaymentIds()).toSet()
        // payments of a bill whose delete / restore is still on its way to the server keep this phone's state
        val billsInFlight = dao.billOpsInFlight().toSet()
        val binInFlight = dao.openOps().filter { it.type == "BIN_PUT" || it.type == "BIN_RESTORE" }.map { it.refId }.toSet()
        val list = ArrayList<CustomerPaymentE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.str("id")
            if (id.isBlank() || id in protectedIds || id in binInFlight || o.str("bill_id") in billsInFlight) continue
            list.add(CustomerPaymentE(id, BillMath.normMobile(o.str("mobile")), o.str("bill_id"), o.optDouble("amount", 0.0),
                o.str("method"), o.str("note"), parseTime(o.str("paid_at")), false,
                deleted = o.optBoolean("deleted", false)))
        }
        dao.putCustomerPayments(list)
    }

    // ---------------------------------------------------------- tasks and reminders (update 4, kept on this phone)
    /** Creates or edits a task. dueAt = 0 means no due date. The caller schedules or cancels the Android reminder. */
    suspend fun saveTask(id: String?, title: String, details: String, dueAt: Long): TaskE {
        val t = title.trim()
        require(t.isNotEmpty()) { "Write what needs to be done" }
        val old = if (id == null) null else dao.task(id)
        val task = TaskE(
            old?.id ?: UUID.randomUUID().toString(), t, details.trim(), dueAt,
            old?.done ?: false, old?.doneAt ?: 0L, old?.createdAt ?: System.currentTimeMillis(),
            old?.notifyId ?: (java.util.Random().nextInt(Int.MAX_VALUE - 1) + 1)
        )
        dao.putTask(task)
        onChanged()
        return task
    }

    suspend fun setTaskDone(id: String, done: Boolean): TaskE? {
        val t = dao.task(id) ?: return null
        val nt = t.copy(done = done, doneAt = if (done) System.currentTimeMillis() else 0L)
        dao.putTask(nt)
        onChanged()
        return nt
    }

    suspend fun taskById(id: String): TaskE? = dao.task(id)

    suspend fun allTasks(): List<TaskE> = dao.allTasks()

    suspend fun deleteTask(id: String) {
        dao.deleteTask(id)
        onChanged()
    }

    // ---------------------------------------------------------- suppliers, purchase bills, payments
    suspend fun saveSupplier(id: String?, name: String, mobile: String, address: String, notes: String, active: Boolean, photoPath: String? = null, brands: List<SupplierBrand>? = null): SupplierE {
        val n = capName(name)   // company names in CAPITAL letters
        require(n.isNotEmpty()) { "Supplier name is required" }
        val m = BillMath.normMobile(mobile)
        require(mobile.isBlank() || m.length == 10) { "Mobile number must be 10 digits" }
        var saved: SupplierE? = null
        db.withTransaction {
            val all = dao.allSuppliers()
            require(all.none { it.id != id && it.name.trim().equals(n, true) }) { "A supplier named $n already exists" }
            val old = if (id == null) null else dao.supplier(id)
            val s = SupplierE(old?.id ?: UUID.randomUUID().toString(), n, if (mobile.isBlank()) "" else m,
                capName(address), notes.trim(), active, old?.createdAt ?: System.currentTimeMillis(), true,
                photoPath = photoPath ?: old?.photoPath ?: "", photoUrl = if (photoPath == "") "" else old?.photoUrl ?: "",
                brandsJson = if (brands == null) old?.brandsJson ?: "[]" else supplierBrandsJson(brands))
            dao.putSupplier(s)
            enqueue("UPSERT_SUPPLIER", s.id, JSONObject().put("id", s.id).put("name", s.name).put("mobile", s.mobile)
                .put("address", s.address).put("notes", s.notes).put("active", s.active).put("created_at", iso(s.createdAt))
                .put("brands", supplierBrandsArray(parseSupplierBrands(s.brandsJson))))
            val removing = photoPath != null && photoPath.isBlank() && !old?.photoUrl.isNullOrBlank()
            if (photoPath != null && (photoPath != old?.photoPath || removing)) {   // after the supplier itself is saved on the server
                enqueue("SET_SUPPLIER_PHOTO", s.id, JSONObject().put("id", s.id).put("photo_local", photoPath))
            }
            saved = s
        }
        onChanged()
        return saved!!
    }

    /**
     * Saves a purchase bill from a supplier. When [addStock] is on, every item is added to the stock right away
     * (log id "PUR:<id>:<line>", the same id the server uses, so it can never be counted twice).
     * A bill with no items is just a money entry (amount only) and changes no stock.
     * [paidNow] > 0 also saves a payment against this bill.
     */
    suspend fun createPurchase(
        supplierId: String, billNo: String, billDate: Long, lines: List<PurchaseLine>, amountIfNoItems: Double,
        addStock: Boolean, note: String, paidNow: Double, method: String, billFile: String = ""
    ): PurchaseE {
        require(supplierId.isNotBlank()) { "Choose a supplier" }
        val clean = lines.filter { it.qty > 0 }
        val amount = BillMath.round2(if (clean.isNotEmpty()) clean.sumOf { it.cost * it.qty } else amountIfNoItems)
        require(amount > 0.0) { "Purchase amount must be more than 0" }
        require(paidNow >= 0.0) { "Paid amount can not be negative" }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val stock = addStock && clean.isNotEmpty()
        val arr = JSONArray()
        for (l in clean) arr.put(JSONObject().put("productId", l.productId).put("article", l.article).put("name", l.name)
            .put("colour", l.colour).put("size", l.size).put("qty", l.qty).put("cost", l.cost))
        val p = PurchaseE(id, supplierId, billNo.trim(), billDate, amount, arr.toString(), stock, note.trim(), true,
            billFile = billFile)
        db.withTransaction {
            if (stock) for (l in clean) {
                require(dao.qtyOf(l.productId, l.colour, l.size) != null) { "${l.name} (${l.colour} / ${l.size}) is not in the stock list" }
            }
            dao.putPurchase(p)
            if (stock) clean.forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                dao.adjust(l.productId, l.colour, l.size, l.qty)
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                dao.putLog(StockLogE("PUR:$id:${i + 1}", l.productId, l.article, l.colour, l.size,
                    after - before, after, "PURCHASE", now, false))
            }
            enqueue("CREATE_PURCHASE", id, JSONObject().put("id", id).put("supplier_id", supplierId)
                .put("bill_no", p.billNo).put("bill_date", iso(billDate)).put("amount", amount)
                .put("note", p.note).put("add_stock", stock).put("items", arr)
                .put("bill_file", billFile))   // local file; SyncManager uploads it and sends bill_file_url instead
            if (paidNow > 0.0) {
                val pid = UUID.randomUUID().toString()
                dao.putSupplierPayment(SupplierPaymentE(pid, supplierId, id, BillMath.round2(paidNow), method, "", now, true))
                enqueue("ADD_SUPPLIER_PAYMENT", pid, JSONObject().put("id", pid).put("supplier_id", supplierId).put("bill_id", id)
                    .put("amount", BillMath.round2(paidNow)).put("method", method).put("note", "").put("paid_at", iso(now)))
            }
        }
        onChanged()
        return p
    }

    /**
     * Money paid to a supplier. It is ON ACCOUNT: the app spreads it over the OLDEST bills still owed (SupplierMath.allocate).
     * Refused, with nothing saved, when the supplier owes nothing or the amount is more than what is owed.
     */
    suspend fun addSupplierPayment(supplierId: String, amount: Double, method: String, chequeNo: String, note: String, paidAt: Long): SupplierPaymentE {
        val amt = BillMath.round2(amount)
        require(amt > 0.0) { "Payment amount must be more than 0" }
        val id = UUID.randomUUID().toString()
        val pay = SupplierPaymentE(id, supplierId, "", amt, method, note.trim(), paidAt, true, chequeNo = chequeNo.trim())
        db.withTransaction {
            val bills = dao.allPurchases().filter { it.supplierId == supplierId && it.status != "REJECTED" }
                .map { PurchaseAmt(it.id, it.supplierId, it.amount, it.billDate) }
            val pays = dao.allSupplierPayments().filter { it.supplierId == supplierId && it.status != "REJECTED" }
                .map { PaymentAmt(it.supplierId, it.billId, it.amount, it.id, it.paidAt) }
            val owed = SupplierMath.totals(supplierId, bills, pays).outstanding
            require(owed > 0.0) { "This supplier has no balance due" }
            require(amt <= owed + 0.005) { "Amount is more than the balance due (${BillMath.round2(owed)})" }
            dao.putSupplierPayment(pay)
            enqueue("ADD_SUPPLIER_PAYMENT", id, JSONObject().put("id", id).put("supplier_id", supplierId).put("bill_id", "")
                .put("amount", amt).put("method", method).put("note", pay.note).put("cheque_no", pay.chequeNo)
                .put("paid_at", iso(paidAt)))
        }
        onChanged()
        return pay
    }

    /**
     * Adds, changes or deletes a supplier payment, and records a Return / Claim with the goods sent back.
     *  - [existing] null = a new payment; otherwise that payment is changed (the same id is used on the server).
     *  - [delete] true = the payment is removed from every total and history (kept on the server with deleted = true).
     *  - [lines] = goods sent back. Stock goes DOWN by the quantity; when a return is changed or deleted the difference
     *    comes back. Every stock change has its own id ("SRET:<payment>:<time>:<n>"), so it can never be counted twice.
     * The money is on account, like every supplier payment: it is spread over the oldest bills still owed.
     */
    suspend fun saveSupplierPayment(
        existing: SupplierPaymentE?, supplierId: String, amount: Double, method: String, chequeNo: String,
        note: String, paidAt: Long, lines: List<PurchaseLine>, delete: Boolean = false
    ): SupplierPaymentE {
        require(existing == null || existing.status != "REJECTED") { "A payment refused by the server can not be changed" }
        require(!delete || existing != null) { "Nothing to delete" }
        val id = existing?.id ?: UUID.randomUUID().toString()
        val amt = BillMath.round2(if (delete) existing!!.amount else amount)
        require(delete || amt > 0.0) { "Payment amount must be more than 0" }
        val clean: List<PurchaseLine> = if (delete) emptyList() else lines.filter { it.qty > 0 }
        val now = System.currentTimeMillis()
        val oldLines: List<PurchaseLine> = if (existing == null || existing.deleted) emptyList() else parsePurchaseLines(existing.itemsJson)

        // the net change per product / colour / size: positive = stock comes back, negative = stock goes out
        fun key(l: PurchaseLine) = l.productId + "|" + l.colour + "|" + l.size
        val net = LinkedHashMap<String, Int>()
        val names = HashMap<String, PurchaseLine>()
        for (l in oldLines) { net[key(l)] = (net[key(l)] ?: 0) + l.qty; names.putIfAbsent(key(l), l) }
        for (l in clean) { net[key(l)] = (net[key(l)] ?: 0) - l.qty; names.putIfAbsent(key(l), l) }

        val arr = JSONArray()
        for (l in clean) arr.put(JSONObject().put("productId", l.productId).put("article", l.article).put("name", l.name)
            .put("colour", l.colour).put("size", l.size).put("qty", l.qty).put("cost", 0.0))

        var saved: SupplierPaymentE? = null
        db.withTransaction {
            if (!delete) {
                val bills = dao.allPurchases().filter { it.supplierId == supplierId && it.status != "REJECTED" }
                    .map { PurchaseAmt(it.id, it.supplierId, it.amount, it.billDate) }
                val pays = dao.allSupplierPayments().filter { it.supplierId == supplierId && it.status != "REJECTED" && it.id != id }
                    .map { PaymentAmt(it.supplierId, it.billId, it.amount, it.id, it.paidAt) }
                val owedWithout = SupplierMath.totals(supplierId, bills, pays).outstanding
                require(owedWithout > 0.0) { "This supplier has no balance due" }
                require(amt <= owedWithout + 0.005) { "Amount is more than the balance due (${BillMath.round2(owedWithout)})" }
            }

            // check every stock change first, so nothing is half saved
            val changes = ArrayList<Triple<PurchaseLine, Int, String>>()
            for ((k, d) in net) {
                if (d == 0) continue
                val l = names.getValue(k)
                val have = dao.qtyOf(l.productId, l.colour, l.size)
                if (have == null) {
                    // the item is no longer in the stock list: nothing can be taken out, and nothing can be put back
                    require(d > 0) { "${l.name} (${l.colour} / ${l.size}) is not in the stock list" }
                    continue
                }
                require(have + d >= 0) { "Only $have pcs of ${l.article.ifBlank { l.name }} (${l.colour} / ${l.size}) in stock" }
                changes.add(Triple(l, d, "SRET:$id:$now:${changes.size + 1}"))
            }

            val stockJson = JSONArray()
            for ((l, d, opKey) in changes) {
                val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                dao.adjust(l.productId, l.colour, l.size, d)
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                dao.putLog(StockLogE(opKey, l.productId, l.article, l.colour, l.size, after - before, after, "SUPPLIER_RETURN", now, false))
                stockJson.put(JSONObject().put("product_id", l.productId).put("colour", l.colour).put("size", l.size)
                    .put("delta", d).put("op_key", opKey).put("reason", "SUPPLIER_RETURN"))
            }

            // a payment that was tied to one purchase bill keeps that tie; a new one is on account
            val pay = SupplierPaymentE(id, supplierId, existing?.billId.orEmpty(), amt, method, note.trim(), paidAt, true,
                chequeNo = if (delete) existing!!.chequeNo else chequeNo.trim(), deleted = delete,
                itemsJson = if (delete) "[]" else arr.toString())
            dao.putSupplierPayment(pay)
            enqueue("SAVE_SUPPLIER_PAYMENT", id, JSONObject().put("id", id).put("supplier_id", supplierId)
                .put("amount", amt).put("method", pay.method).put("note", pay.note).put("cheque_no", pay.chequeNo)
                .put("paid_at", iso(paidAt)).put("deleted", delete).put("items", JSONArray(pay.itemsJson))
                .put("stock", stockJson))
            saved = pay
        }
        onChanged()
        return saved!!
    }

    /**
     * Changes or deletes a purchase bill that is already saved (the same id is used on the server).
     *  - The amount comes from the items, or the typed amount for a money-only bill. The bill number stays the same.
     *  - A bill that added items to stock: stock goes up or down by the difference only. Each change has its own id
     *    ("PURE:<bill>:<time>:<n>"), so it is never counted twice.
     *  - Refused, with nothing saved: a bill with payments against it can not be deleted; the amount can not go below
     *    what is already paid on it; the supplier can not become overpaid; stock can not go below zero.
     */
    suspend fun changePurchase(
        existing: PurchaseE, billNo: String, billDate: Long, lines: List<PurchaseLine>,
        amountIfNoItems: Double, note: String, delete: Boolean = false
    ): PurchaseE {
        require(existing.status != "REJECTED") { "A bill refused by the server can not be changed" }
        require(!existing.deleted) { "This bill is already deleted" }
        val id = existing.id
        val clean: List<PurchaseLine> = if (delete) emptyList() else lines.filter { it.qty > 0 }
        val newAmount = if (delete) existing.amount
            else BillMath.round2(if (clean.isNotEmpty()) clean.sumOf { it.cost * it.qty } else amountIfNoItems)
        require(delete || newAmount > 0.0) { "Purchase amount must be more than 0" }
        val now = System.currentTimeMillis()
        val reason = if (delete) "PURCHASE_DELETE" else "PURCHASE_EDIT"
        val oldLines = parsePurchaseLines(existing.itemsJson)

        // the net change per product / colour / size: positive = stock comes back, negative = stock goes out
        fun key(l: PurchaseLine) = l.productId + "|" + l.colour + "|" + l.size
        val net = LinkedHashMap<String, Int>()
        val names = HashMap<String, PurchaseLine>()
        if (existing.addStock) {
            for (l in oldLines) { net[key(l)] = (net[key(l)] ?: 0) + l.qty; names.putIfAbsent(key(l), l) }
            for (l in clean) { net[key(l)] = (net[key(l)] ?: 0) - l.qty; names.putIfAbsent(key(l), l) }
        }

        val arr = JSONArray()
        for (l in clean) arr.put(JSONObject().put("productId", l.productId).put("article", l.article).put("name", l.name)
            .put("colour", l.colour).put("size", l.size).put("qty", l.qty).put("cost", l.cost))

        var saved: PurchaseE? = null
        db.withTransaction {
            val all = dao.allPurchases().filter { it.supplierId == existing.supplierId && it.status != "REJECTED" }
            val pays = dao.allSupplierPayments().filter { it.supplierId == existing.supplierId && it.status != "REJECTED" }
                .map { PaymentAmt(it.supplierId, it.billId, it.amount, it.id, it.paidAt) }
            val oldBills = all.map { PurchaseAmt(it.id, it.supplierId, it.amount, it.billDate) }
            val newBills = all.filter { !delete || it.id != id }
                .map { PurchaseAmt(it.id, it.supplierId, if (it.id == id) newAmount else it.amount, it.billDate) }
            val paidHere = SupplierMath.allocate(oldBills, pays).billPaid[id] ?: 0.0
            if (delete) {
                require(paidHere <= 0.005) { "This bill has payments against it. Delete those payments first." }
            } else {
                require(newAmount + 0.005 >= paidHere) { "Already paid on this bill: ${BillMath.round2(paidHere)}. The amount can not go below it." }
            }
            val owedAfter = SupplierMath.totals(existing.supplierId, newBills, pays).outstanding
            require(owedAfter >= -0.005) { "This change would overpay the supplier (balance would be ${BillMath.round2(owedAfter)})" }

            // check every stock change first, so nothing is half saved
            val changes = ArrayList<Triple<PurchaseLine, Int, String>>()
            for ((k, d) in net) {
                if (d == 0) continue
                val l = names.getValue(k)
                val have = dao.qtyOf(l.productId, l.colour, l.size)
                if (have == null) {
                    // the item is no longer in the stock list: nothing can be taken out, and nothing can be put back
                    require(d > 0) { "${l.name} (${l.colour} / ${l.size}) is not in the stock list" }
                    continue
                }
                require(have + d >= 0) { "Only $have pcs of ${l.article.ifBlank { l.name }} (${l.colour} / ${l.size}) in stock" }
                changes.add(Triple(l, d, "PURE:$id:$now:${changes.size + 1}"))
            }

            val stockJson = JSONArray()
            for ((l, d, opKey) in changes) {
                val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                dao.adjust(l.productId, l.colour, l.size, d)
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                dao.putLog(StockLogE(opKey, l.productId, l.article, l.colour, l.size, after - before, after, reason, now, false))
                stockJson.put(JSONObject().put("product_id", l.productId).put("colour", l.colour).put("size", l.size)
                    .put("delta", d).put("op_key", opKey).put("reason", reason))
            }

            val updated = existing.copy(billNo = billNo.trim(), billDate = billDate, amount = newAmount,
                itemsJson = if (delete) "[]" else arr.toString(), note = note.trim(), pendingSync = true, deleted = delete)
            dao.putPurchase(updated)
            enqueue("SAVE_PURCHASE", id, JSONObject().put("id", id).put("supplier_id", existing.supplierId)
                .put("bill_no", updated.billNo).put("bill_date", iso(billDate)).put("amount", newAmount)
                .put("note", updated.note).put("add_stock", existing.addStock).put("deleted", delete)
                .put("items", JSONArray(updated.itemsJson)).put("stock", stockJson))
            saved = updated
        }
        onChanged()
        return saved!!
    }

    // ---------------------------------------------------------- size groups (update 21)
    /** The saved size groups ("+ Custom" and "+ Extra size"). Until the owner changes them, the built-in groups are listed. */
    fun sizePresets(): List<SizePreset> =
        if (prefs.sizePresetsJson.isBlank()) SizePresets.defaults() else SizePresets.parse(prefs.sizePresetsJson)

    /** Saves the size groups on this phone and queues them for the server (SAVE_SIZE_PRESETS). Every save sends the whole list. */
    suspend fun saveSizePresets(list: List<SizePreset>) {
        val json = SizePresets.toJson(list)
        prefs.sizePresetsJson = json
        prefs.sizePresetsEditedAt = System.currentTimeMillis()
        enqueue("SAVE_SIZE_PRESETS", "size_presets", JSONObject(json))
        onChanged()
    }

    // ---------------------------------------------------------- custom materials (update 51)
    /** The materials added with "+ Add custom", oldest first, as kept on this phone. */
    fun customMaterials(): List<CustomMaterial> =
        CustomMaterials.parse(prefs.customMaterialsJson).sortedBy { it.updatedMs }

    /**
     * Adds a material on this phone and queues it for the server (ADD_MATERIAL), so every phone gets it.
     * A name already in the list (any letter case) is not added twice: the one already there is returned.
     */
    suspend fun addCustomMaterial(name: String): CustomMaterial {
        val clean = name.trim()
        customMaterials().firstOrNull { CustomMaterials.sameName(it.name, clean) }?.let { return it }
        val m = CustomMaterial(UUID.randomUUID().toString(), clean, System.currentTimeMillis())
        prefs.customMaterialsJson = CustomMaterials.toJson(customMaterials() + m)
        enqueue("ADD_MATERIAL", "material", JSONObject().put("id", m.id).put("name", m.name))
        onChanged()
        return m
    }

    /** Material rows read from the server (only the ones changed since the last pull). A name already on this phone is kept once. */
    fun applyServerMaterials(rows: JSONArray) {
        val list = customMaterials().toMutableList()
        var changed = false
        for (i in 0 until rows.length()) {
            val o = rows.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.isEmpty() || name.isEmpty()) continue
            val at = runCatching { java.time.OffsetDateTime.parse(o.optString("updated_at")).toInstant().toEpochMilli() }
                .getOrDefault(0L)
            val known = list.indexOfFirst { it.id == id }
            when {
                known < 0 && list.none { CustomMaterials.sameName(it.name, name) } -> { list.add(CustomMaterial(id, name, at)); changed = true }
                known >= 0 && list[known].name != name -> { list[known] = list[known].copy(name = name); changed = true }
            }
        }
        if (changed) prefs.customMaterialsJson = CustomMaterials.toJson(list)
    }

    // ---------------------------------------------------------- categories under product types (update 24)
    fun categoryTree(): List<CatType> =
        if (prefs.categoryTreeJson.isBlank()) CategoryTree.defaults() else CategoryTree.parse(prefs.categoryTreeJson)

    /** A product type / category typed on a product is added to the list (CATEGORY box and suggestions). */
    suspend fun rememberCategories(pairs: List<Pair<String, String>>) {
        val list = categoryTree().toMutableList()
        var changed = false
        for ((t0, c0) in pairs) {
            val t = capName(t0)
            val c = capName(c0)
            if (t.isEmpty()) continue
            val i = list.indexOfFirst { it.name.equals(t, ignoreCase = true) }
            if (i < 0) {
                list.add(CatType(t, if (c.isEmpty()) emptyList() else listOf(c)))
                changed = true
            } else if (c.isNotEmpty() && list[i].cats.none { it.equals(c, ignoreCase = true) }) {
                list[i] = list[i].copy(cats = list[i].cats + c)
                changed = true
            }
        }
        if (changed) saveCategoryTree(list)
    }

    /**
     * Every sync: each product type and category saved on a product is kept in the list and sent to the server.
     * So a category that was lost from the list comes back from the products (nothing is ever removed here).
     */
    suspend fun restoreCategoriesFromProducts() {
        rememberCategories(dao.allProducts().map { it.productType to it.subCategory })
    }

    /** Once: the types and categories of products saved before this update are added to the list. */
    suspend fun mergeCategoriesOnce() {
        if (prefs.categoryMergedV1) return
        rememberCategories(dao.allProducts().map { it.productType to it.subCategory })
        prefs.categoryMergedV1 = true
    }

    /** True while a category change made on this phone has not reached the server yet. */
    suspend fun categoryTreeWaiting(): Boolean = dao.openOps().any { it.type == "SAVE_CATEGORY_TREE" }

    /** Saves the product types with their categories on this phone and queues them for the server (SAVE_CATEGORY_TREE). */
    suspend fun saveCategoryTree(list: List<CatType>) {
        val json = CategoryTree.toJson(list)
        prefs.categoryTreeJson = json
        prefs.categoryTreeEditedAt = System.currentTimeMillis()
        enqueue("SAVE_CATEGORY_TREE", "category_tree", JSONObject(json))
        onChanged()
    }

    /** Shop and bill details to the server (SAVE_SHOP). Every save sends the whole set, so the last one always wins. */
    suspend fun queueShopSettings(payload: JSONObject) {
        enqueue("SAVE_SHOP", "shop", payload)
        onChanged()
    }

    /** A supplier payment changed on the phone stays "pending" until no change for it is still waiting to be sent. */
    suspend fun paymentSyncedIfIdle(id: String) { if (dao.pendingPaymentOps(id) == 0) dao.paymentSynced(id) }

    // ---------------------------------------------------------- orders
    suspend fun updateOrder(id: String, status: String, tracking: String, courier: String, shipping: Double) {
        val o = dao.order(id) ?: return
        db.withTransaction {
            dao.putOrder(o.copy(orderStatus = status, trackingNo = tracking, courier = courier,
                shipping = shipping, pendingSync = true))
            enqueue("UPDATE_ORDER", id, JSONObject().put("id", id).put("status", status)
                .put("tracking", tracking).put("courier", courier).put("shipping", shipping))
        }
        onChanged()
    }

    // ---------------------------------------------------------- returns / exchanges
    private fun retJson(l: RetLine) = JSONObject().put("productId", l.productId).put("article", l.article)
        .put("name", l.name).put("colour", l.colour).put("size", l.size).put("qty", l.qty).put("price", l.price)
        .put("barcode", l.barcode).put("mrp", l.mrp)

    /**
     * Saves a return or exchange on this phone at once (works offline) and queues it for the server.
     * Stock moves with fixed log ids ("RET:<id>:in:<n>" / "RET:<id>:out:<n>") that are identical on the server,
     * so a retry or a later download can never count the same movement twice.
     */
    /** The most cash that can be given back for a return on this sale (used by the return screen and checked on save). */
    suspend fun maxCashRefund(refType: String, refId: String, backValue: Double, outValue: Double): Double =
        maxCashRefundIn(refType, refId, backValue, outValue)

    private suspend fun maxCashRefundIn(refType: String, refId: String, backValue: Double, outValue: Double): Double =
        Ledger.maxCashRefund(refType, refId, backValue, outValue, dao.allBills(), ledgerOrders(dao.allOrders()),
            dao.allCustomerPayments(), ledgerReturns(dao.allReturns()), openingsNow())

    /** The opening balances of all shop customers (only the non-zero ones), keyed by mobile. */
    private suspend fun openingsNow(): Map<String, Double> =
        dao.allPosCustomers().filter { it.openingBalance != 0.0 }.associate { BillMath.normMobile(it.mobile) to it.openingBalance }

    suspend fun processReturn(
        refType: String, refId: String, kind: String, reason: String, restock: Boolean, refund: Double,
        inLines: List<RetLine>, outLines: List<RetLine>
    ): String {
        require(inLines.isNotEmpty()) { "Choose at least one item to return" }
        require(kind != "EXCHANGE" || outLines.isNotEmpty()) { "Choose the replacement item" }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val inArr = JSONArray(); inLines.forEach { inArr.put(retJson(it)) }
        val outArr = JSONArray(); outLines.forEach { outArr.put(retJson(it)) }
        change {
            // Cash goes back only for money the customer really has extra with the shop; the rest reduces the udhaar.
            require(kind == "EXCHANGE" || refund >= 0.0) { "A refund cannot be negative" }
            val cap = maxCashRefundIn(refType, refId, inLines.sumOf { it.qty * it.price }, outLines.sumOf { it.qty * it.price })
            require(refund <= cap + 0.005) {
                "Cash refund can be at most ${BillMath.round2(cap)}. The rest of the value is adjusted in the customer's udhaar."
            }
            for ((k, ls) in outLines.groupBy { Triple(it.productId, it.colour, it.size) }) {
                val have = dao.qtyOf(k.first, k.second, k.third) ?: 0
                val want = ls.sumOf { it.qty }
                require(have >= want) { "Only $have left of ${ls.first().name} (${k.second} / ${k.third})" }
            }
            // a new piece given out must not be a piece already sold on a bill
            for (l in outLines) for (c in l.barcode.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                soldAndGone(c)?.let { sold -> throw IllegalArgumentException("${l.article} ${l.colour}/${l.size}: this piece (barcode $c) is already sold on bill ${sold.bill}") }
            }
            val oldBillNo = if (refType == "BILL") dao.bill(refId)?.billNo.orEmpty() else ""
            if (restock) inLines.forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size)
                if (before != null) {
                    dao.adjust(l.productId, l.colour, l.size, l.qty)
                    val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
                    dao.putLog(StockLogE("RET:$id:in:${i + 1}", l.productId, l.article, l.colour, l.size,
                        after - before, after, if (kind == "EXCHANGE") "EXCHANGE_IN" else "RETURN", now, false))
                    // the returned pieces are back in stock WITH their barcodes, and no longer sold on their bill (same as the server)
                    codeList(l.barcode).forEach { c -> returnPiece(l.productId, l.colour, l.size, c) }
                }
            }
            outLines.forEachIndexed { i, l ->
                val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                dao.adjust(l.productId, l.colour, l.size, -l.qty)
                // the scanned piece given out leaves the stock with its own barcode and is remembered as sold (exchange on the old bill)
                consumePieces(l.productId, l.colour, l.size, l.qty, l.barcode) { code ->
                    if (refType == "BILL") SoldInfo(code, oldBillNo, refId, now, l.productId, l.colour, l.size, l.article, l.price) else null
                }
                val after = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
                dao.putLog(StockLogE("RET:$id:out:${i + 1}", l.productId, l.article, l.colour, l.size,
                    after - before, after, "EXCHANGE_OUT", now, false))
            }
            dao.putReturn(ReturnE(id, kind, refType, refId, reason, refund, restock, inArr.toString(), outArr.toString(), now, true))
            enqueue("RETURN_EXCHANGE", id, JSONObject().put("id", id).put("kind", kind).put("ref_type", refType)
                .put("ref_id", refId).put("reason", reason).put("refund", refund).put("restock", restock)
                .put("items_in", inArr).put("items_out", outArr)
                .put("created_at", java.time.Instant.ofEpochMilli(now).toString()))
        }
        onChanged()
        return id
    }

    suspend fun returnSynced(id: String) = dao.returnSynced(id)

    /** Every return and exchange on this phone, newest first (for the Returns screen). */
    suspend fun returnsAll(): List<ReturnE> = dao.allReturns().sortedByDescending { it.createdAt }

    /**
     * The server refused this return: it stays on this phone with status REJECTED and its reason (history kept).
     * Its stock movements are taken back through logged reversals.
     */
    suspend fun markRejectedReturn(opId: Long, id: String, why: String) {
        change {
            dao.markOp(opId, "REJECTED", why)
            reverseStockLogs("RET:$id:", "RETURN_REJECTED")
            val r = dao.allReturns().firstOrNull { it.id == id && it.refType == "BILL" && it.status != "REJECTED" }
            val b = r?.let { dao.bill(it.refId) }
            if (r != null && b != null) {
                // a new piece given out is in stock again
                parseRetLines(r.itemsOutJson).forEach { l -> codeList(l.barcode).forEach { c ->
                    if (soldInfo(c)?.billId == b.id) { unmarkSold(c); returnPiece(l.productId, l.colour, l.size, c) } } }
                // the piece that did not come back is sold on its bill again
                if (r.restock) parseRetLines(r.itemsInJson).forEach { l -> codeList(l.barcode).forEach { c ->
                    if (soldInfo(c) == null && dao.pieceByBarcode(c)?.let { sameItem(l.productId, l.colour, l.size, it.productId, it.colour, it.size) } == true) {
                        dao.delPiece(c)
                        markSold(SoldInfo(c, b.billNo, b.id, b.createdAt, l.productId, l.colour, l.size, l.article, l.price))
                        dao.setSizeBarcode(l.productId, l.colour, l.size, dao.piecesOfSize(l.productId, l.colour, l.size).minOfOrNull { it.barcode } ?: "")
                    } } }
            }
            dao.markReturnRejected(id, why)
        }
    }

    /**
     * Takes back the stock movements that were logged under [prefix] (exactly what they moved, clamped at 0 like the
     * stock itself). Each reversal is written to the stock history with its own id. The original movements are kept
     * (they will never be sent, so they are marked as not waiting).
     */
    private suspend fun reverseStockLogs(prefix: String, reason: String) {
        if (dao.logsStartingWith("REV:$prefix").isNotEmpty()) return    // already taken back: never twice
        val now = System.currentTimeMillis()
        for (l in dao.logsStartingWith(prefix)) {
            val before = dao.qtyOf(l.productId, l.colour, l.size) ?: 0
            if (dao.qtyOf(l.productId, l.colour, l.size) != null) dao.adjust(l.productId, l.colour, l.size, -l.delta)
            val after = dao.qtyOf(l.productId, l.colour, l.size) ?: before
            val real = after - before
            if (real != 0) dao.putLog(StockLogE("REV:${l.opId}", l.productId, l.article, l.colour, l.size,
                real, after, reason, now, true))
        }
        dao.markLogsSynced(prefix)
    }

    // ---------------------------------------------------------- sync helpers
    suspend fun pendingOps() = dao.pendingOps()
    suspend fun openOps() = dao.openOps()
    suspend fun markOp(id: Long, status: String, err: String?) = dao.markOp(id, status, err)

    /** The server no longer has this website order (it was deleted there): its waiting change is dropped and the order leaves this phone. */
    suspend fun dropMissingOrder(opId: Long, orderId: String) {
        dao.markOp(opId, "DONE", "Order no longer on the server")
        dao.deleteOrder(orderId)
        onChanged()
    }
    /** "Retry failed": an old copy that a newer save replaced is never sent again. */
    suspend fun retryFailed() { dao.dropReplacedOps(); dao.retryFailed(); onChanged() }
    suspend fun dropReplacedOps() = dao.dropReplacedOps()
    suspend fun billSynced(id: String) = dao.billSynced(id)
    suspend fun billSyncedIfIdle(id: String) { if (dao.pendingCountFor(id, "UPDATE_POS_BILL") == 0) dao.billSynced(id) }
    suspend fun orderSyncedIfIdle(id: String) { if (dao.pendingCountFor(id, "UPDATE_ORDER") == 0) dao.orderSynced(id) }
    suspend fun paymentRejected(id: String) = dao.paymentRejectedCount(id) > 0
    suspend fun staffSyncedIfIdle(id: String) { if (dao.pendingCountFor(id, "UPSERT_STAFF") == 0) dao.staffSynced(id) }
    suspend fun posCustomerSyncedIfIdle(mobile: String) { if (dao.pendingCountFor(mobile, "UPSERT_CUSTOMER") == 0) dao.posCustomerSynced(mobile) }
    /** Changes only the brands (and margins) of a supplier; the rest of the supplier stays as it is. */
    suspend fun setSupplierBrands(id: String, brands: List<SupplierBrand>) {
        db.withTransaction {
            val old = dao.supplier(id) ?: return@withTransaction
            val s = old.copy(brandsJson = supplierBrandsJson(brands), pendingSync = true)
            dao.putSupplier(s)
            enqueue("UPSERT_SUPPLIER", s.id, JSONObject().put("id", s.id).put("name", s.name).put("mobile", s.mobile)
                .put("address", s.address).put("notes", s.notes).put("active", s.active).put("created_at", iso(s.createdAt))
                .put("brands", supplierBrandsArray(brands)))
        }
        onChanged()
    }

    suspend fun supplierSyncedIfIdle(id: String) { if (dao.pendingCountFor(id, "UPSERT_SUPPLIER") == 0) dao.supplierSynced(id) }
    suspend fun purchaseSynced(id: String) = dao.purchaseSynced(id)
    /** A purchase bill changed on the phone stays "pending" until no change for it is still waiting to be sent. */
    suspend fun purchaseSyncedIfIdle(id: String) {
        if (dao.pendingCountFor(id, "CREATE_PURCHASE") == 0 && dao.pendingCountFor(id, "SAVE_PURCHASE") == 0) dao.purchaseSynced(id)
    }
    suspend fun paymentSynced(id: String) = dao.paymentSynced(id)

    /**
     * The server refused this purchase bill: it, its payments and their queued operations stay on this phone with
     * status REJECTED (history kept). Its stock is taken back through logged reversals.
     */
    suspend fun markRejectedPurchase(opId: Long, id: String, why: String) {
        db.withTransaction {
            dao.markOp(opId, "REJECTED", why)
            if (dao.purchaseById(id) == null) return@withTransaction
            reverseStockLogs("PUR:$id:", "PURCHASE_REJECTED")
            reverseStockLogs("PURE:$id:", "PURCHASE_REJECTED")
            dao.markPurchaseRejected(id, why)
            dao.markPaymentsRejectedOfBill(id, why)
            for (pay in dao.paymentsOfBill(id)) dao.failPaymentOp(pay.id)
            dao.failPurchaseEditOps(id)
        }
    }

    /** A supplier payment the server refused: kept on this phone as REJECTED (not counted in any total). */
    suspend fun markRejectedPayment(opId: Long, id: String, why: String) {
        db.withTransaction {
            dao.markOp(opId, "REJECTED", why)
            dao.markPaymentRejected(id, why)
        }
    }

    /** One photo or video moved to another storage: the old link becomes the new one on this product (photos, colours, videos). */
    suspend fun replaceMediaRef(pid: String, old: String, new: String) {
        db.withTransaction {
            dao.product(pid)?.let { p ->
                dao.putProduct(p.copy(
                    images = p.images.toStrList().map { if (it == old) new else it }.toJsonText(),
                    videos = p.videos.toStrList().map { if (it == old) new else it }.toJsonText()))
            }
            for (v in dao.variantsOf(pid)) {
                if (v.images.contains(old)) dao.putVariants(listOf(v.copy(images = v.images.toStrList().map { if (it == old) new else it }.toJsonText())))
            }
        }
        synchronized(productRowHash) { productRowHash.remove(pid) }
    }

    suspend fun replaceImageRefs(pid: String, map: Map<String, String>) {
        if (map.isEmpty()) return
        db.withTransaction {
            dao.product(pid)?.let { p ->
                dao.putProduct(p.copy(images = p.images.toStrList().map { map[it] ?: it }.toJsonText()))
            }
            for (v in dao.variantsOf(pid)) {
                dao.putVariants(listOf(v.copy(images = v.images.toStrList().map { map[it] ?: it }.toJsonText())))
            }
        }
    }

    private fun parseProduct(o: JSONObject): Triple<ProductE, List<VariantE>, List<SizeE>> {
        val id = o.str("id")
        val pe = ProductE(
            id, o.str("article"), o.str("name"), o.str("brand"), o.str("category"), o.str("description"),
            o.optDouble("mrp", 0.0), o.optDouble("price", 0.0),
            if (o.isNull("active")) true else o.optBoolean("active", true),
            if (o.isNull("new_item")) false else o.optBoolean("new_item", false),
            (o.optJSONArray("images") ?: JSONArray()).strings().toJsonText(),
            parseTime(o.str("updated_at")),
            (o.optJSONArray("videos") ?: JSONArray()).strings().toJsonText(),
            if (o.has("product_type")) o.str("product_type").trim() else "",   // not sent yet by the server: kept locally
            if (o.has("created_at") && !o.isNull("created_at")) parseTime(o.str("created_at")) else 0L,
            subCategory = if (o.has("sub_category")) o.str("sub_category").trim() else ""   // older server: kept locally
        )
        val topSizes = (o.optJSONArray("sizes") ?: JSONArray()).strings()
        val vs = ArrayList<VariantE>()
        val ss = ArrayList<SizeE>()
        val cols = o.optJSONArray("colours") ?: JSONArray()
        for (i in 0 until cols.length()) {
            val c = cols.opt(i)
            if (c is JSONObject) {
                val name = c.str("name").ifBlank { c.str("colour") }
                if (name.isBlank()) continue
                vs.add(VariantE(id, name, (c.optJSONArray("images") ?: JSONArray()).strings().toJsonText()))
                val sa = c.optJSONArray("sizes") ?: JSONArray()
                for (j in 0 until sa.length()) {
                    val s = sa.opt(j)
                    if (s is JSONObject) {
                        val sz = s.str("size")
                        if (sz.isNotBlank()) ss.add(SizeE(id, name, sz, s.optInt("qty", 0).coerceAtLeast(0), s.str("barcode"),
                            s.optDouble("mrp", 0.0).let { if (it.isNaN()) 0.0 else it.coerceAtLeast(0.0) },
                            s.optDouble("price", 0.0).let { if (it.isNaN()) 0.0 else it.coerceAtLeast(0.0) }))
                    } else if (s != null && s != JSONObject.NULL) {
                        ss.add(SizeE(id, name, s.toString().removeSuffix(".0"), 0, ""))
                    }
                }
            } else if (c is String && c.isNotBlank()) {
                vs.add(VariantE(id, c, "[]"))
                topSizes.forEach { ss.add(SizeE(id, c, it, 0, "")) }
            }
        }
        return Triple(pe, vs.distinctBy { it.colour }, ss.distinctBy { it.colour + "|" + it.size })
    }

    /** Every piece barcode the server sends for this product ("barcodes" list of each size). */
    private fun parsePieces(o: JSONObject): List<PieceBarcodeE> {
        val id = o.str("id")
        val out = ArrayList<PieceBarcodeE>()
        val cols = o.optJSONArray("colours") ?: return out
        for (i in 0 until cols.length()) {
            val c = cols.opt(i) as? JSONObject ?: continue
            val name = c.str("name").ifBlank { c.str("colour") }
            if (name.isBlank()) continue
            val sa = c.optJSONArray("sizes") ?: continue
            for (j in 0 until sa.length()) {
                val s = sa.opt(j) as? JSONObject ?: continue
                val sz = s.str("size")
                if (sz.isBlank()) continue
                val codes = s.optJSONArray("barcodes") ?: continue
                for (k in 0 until codes.length()) {
                    val code = codes.optString(k, "").trim()
                    if (code.isNotEmpty() && code != "null") out.add(PieceBarcodeE(code, id, name, sz))
                }
            }
        }
        return out
    }

    /** The boxes used again on one server product: barcode -> ids of its old bills (see [oldBills]). */
    private fun parseOldBills(o: JSONObject): Map<String, List<String>> {
        val out = HashMap<String, List<String>>()
        val cols = o.optJSONArray("colours") ?: return out
        for (i in 0 until cols.length()) {
            val sa = (cols.opt(i) as? JSONObject)?.optJSONArray("sizes") ?: continue
            for (j in 0 until sa.length()) {
                val m = (sa.opt(j) as? JSONObject)?.optJSONObject("old_bills") ?: continue
                for (c in m.keys()) m.optJSONArray(c)?.strings()?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }?.let { out[c.trim()] = it }
            }
        }
        return out
    }

    /** Products whose stock a still-waiting bill / return has already changed on this phone. */
    private fun productsTouchedBy(op: OpE): List<String> {
        return try {
            val p = JSONObject(op.payload)
            val out = ArrayList<String>()
            for (key in listOf("items", "items_in", "items_out")) {
                val a = p.optJSONArray(key) ?: continue
                for (i in 0 until a.length()) {
                    val id = a.optJSONObject(i)?.str("productId") ?: ""
                    if (id.isNotBlank()) out.add(id)
                }
            }
            out
        } catch (e: Exception) { emptyList() }
    }

    /**
     * Downloads products and overwrites the local copy of the products the server sends back. A product that is
     * missing from the response is NEVER deleted here: an empty, partial (for example a row limit) or failed download
     * must not remove stock. Products are removed on this phone only when the server says they are gone (a delete record or the full product list), never by an upsert.
     * An invalid row makes the whole transaction fail, so nothing is half-written.
     */
    /** Returns how many products were left out because this phone still has an unsent change for them. */
    suspend fun applyServerProducts(arr: JSONArray): Int {
        var skipped = 0
        change {
            // read the open queue INSIDE the transaction so a change made while we were downloading is never overwritten
            val protectedIds = dao.openOps().flatMap { listOf(it.refId) + productsTouchedBy(it) }.toSet()
            val soldHere = HashSet(soldSet())   // read once for the whole download
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.str("id")
                if (id.isBlank()) continue
                if (id in protectedIds) { skipped++; continue }
                // every product the server sends (and no open change holds) is written, even if its row looks the same
                // as the last download: a skip here kept old quantities on this phone after the server had changed
                val (pe, vs, ss) = parseProduct(o)
                // boxes used again (saved by this phone or another one): their old bills do not say "sold" any more
                for ((c, bills) in parseOldBills(o)) {
                    if (!oldBills(c).containsAll(bills)) setOldBills(c, oldBills(c) + bills)
                    if (soldInfo(c)?.billId in bills) { unmarkSold(c); soldHere.remove(c) }
                }
                // a barcode whose box holds another item on this phone stays there (an old copy of this item may still list it)
                val away = (ss.map { it.barcode } + parsePieces(o).map { it.barcode }).filter { c -> c.isNotBlank() && oldBills(c).isNotEmpty() &&
                    dao.pieceByBarcode(c)?.let { it.productId != id } == true }
                // upserts only: a size or colour missing from the server is kept here, never deleted (its stock is not lost)
                // a server copy without product_type keeps the type already saved on this phone
                val keep = dao.product(id)
                val withType = if (o.has("product_type")) pe else pe.copy(productType = keep?.productType ?: "")
                dao.putProduct(if (o.has("sub_category")) withType else withType.copy(subCategory = keep?.subCategory ?: ""))
                // every change the server brings in (qty, or a barcode this phone does not have yet) is written to this phone's history too
                val nowMs = System.currentTimeMillis()
                val oldSizes = dao.sizesOf(id).associateBy { it.colour + "|" + it.size }
                for (z in ss) {
                    val was = oldSizes[z.colour + "|" + z.size] ?: continue
                    if (was.qty != z.qty) dao.putLog(StockLogE(UUID.randomUUID().toString(), id, keep?.article ?: "", z.colour, z.size,
                        z.qty - was.qty, z.qty, "FROM_SERVER", nowMs, true, device = "from server"))
                }
                for (pc in parsePieces(o).filter { it.barcode !in soldHere && it.barcode !in away })
                    if (dao.pieceByBarcode(pc.barcode) == null) logBarcodeHistory(id, pc.colour, pc.size, listOf(pc.barcode), "BARCODE_FROM_SERVER", device = "from server")
                dao.putVariants(vs); dao.putSizes(ss.map { if (it.barcode.isNotBlank() && (it.barcode in soldHere || it.barcode in away)) it.copy(barcode = "") else it })
                // upsert only: pieces this phone already has stay; the server's list adds the rest
                val pieces = parsePieces(o).filter { it.barcode !in soldHere && it.barcode !in away }   // sold here: not back in stock
                if (pieces.isNotEmpty()) dao.putPieces(pieces)
                for (z in ss) if (z.barcode in soldHere || z.barcode in away)
                    dao.piecesOfSize(id, z.colour, z.size).minOfOrNull { it.barcode }?.let { dao.setSizeBarcode(id, z.colour, z.size, it) }
            }
        }
        return skipped
    }

    /**
     * A complete product list (every product, no filter): the same writes as applyServerProducts, and then this phone also
     * drops each product the server no longer has. Incremental pulls only hear about deletes that were recorded, so a product
     * removed on the server earlier stayed on an old phone for ever. A product with an unsent change here is never dropped.
     */
    suspend fun applyServerProductsComplete(arr: JSONArray): Int {
        val skipped = applyServerProducts(arr)
        val serverIds = HashSet<String>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let { serverIds.add(it) }
        var dropped = 0
        var trimmed = 0
        change {
            val protectedIds = dao.openOps().flatMap { listOf(it.refId) + productsTouchedBy(it) }.toSet()
            for (id in dao.allProductIds()) {
                if (id in serverIds || id in protectedIds) continue
                removeProductHere(id)
                dropped++
            }
            // colours and sizes the server no longer has, for the products it does have (a product with an unsent change is left alone)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank() || id in protectedIds) continue
                val (_, vs, ss) = parseProduct(o)
                if (vs.isEmpty()) continue   // no colour sent for it: keep what this phone has rather than clear it
                val sizeKeys = ss.map { it.colour + "|" + it.size }.toSet()
                for (s in dao.sizesOf(id)) if (s.colour + "|" + s.size !in sizeKeys) {
                    dao.delSizeRow(id, s.colour, s.size); dao.delPiecesRow(id, s.colour, s.size); trimmed++
                }
                val colours = vs.map { it.colour }.toSet()
                for (v in dao.variantsOf(id)) if (v.colour !in colours) { dao.delVariantRow(id, v.colour); trimmed++ }
            }
        }
        if (dropped > 0 || trimmed > 0) onChanged()
        return skipped
    }

    /** Server product rows already written in this app run (by id). */
    private val productRowHash = HashMap<String, Int>()

    suspend fun applyServerOrders(arr: JSONArray) = db.withTransaction {
        val protectedIds = dao.pendingOrderIds().toSet()
        val list = ArrayList<OrderE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.str("id")
            if (id.isBlank() || id in protectedIds) continue
            val st = ALL_ORDER_STATUSES.firstOrNull { it.equals(o.str("order_status"), true) } ?: "New"
            list.add(OrderE(id, o.jsonText("customer", "{}"), o.jsonText("items", "[]"),
                o.optDouble("subtotal", 0.0), o.optDouble("shipping", 0.0), o.optDouble("total", 0.0),
                o.str("payment_status"), st, parseTime(o.str("created_at")), o.str("tracking_no"), o.str("courier"), false,
                o.str("shipment_status"), o.jsonText("shipment_scans", "[]")))
        }
        dao.putOrders(list)
    }

    suspend fun applyServerCustomers(arr: JSONArray) {
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.str("mobile").isNotBlank() }
            .map { CustomerE(it.str("mobile"), it.str("name"), it.str("email")) }
        dao.putCustomers(list)
    }

    /**
     * Every download: a sold mark goes when its bill was deleted, or when its piece came back in a restocked return of that bill.
     * The server's bills and returns decide. A return made on this phone used to keep its mark, so the piece showed as sold
     * and the next download took its barcode away again (the item came back in "No barcode" after each assign).
     */
    private suspend fun clearReturnedSoldMarks() {
        val backOn = HashMap<String, String>()      // barcode -> the bill whose restocked return brought it back
        for (r in dao.allReturns()) if (r.status != "REJECTED" && r.restock && r.refType == "BILL")
            parseRetLines(r.itemsInJson).forEach { l -> codeList(l.barcode).forEach { backOn[it] = r.refId } }
        val deleted = dao.allBillsWithDeleted().filter { it.deleted }.map { it.id }.toHashSet()
        for (s in soldAll()) {
            if (s.billId !in deleted && backOn[s.code] != s.billId) continue
            unmarkSold(s.code)
            returnPiece(s.pid, s.colour, s.size, s.code)
        }
    }

    /** Saves the returns of the server. Returns the ones this phone did not know. */
    private suspend fun saveServerReturns(arr: JSONArray): List<ReturnE> {
        val list = ArrayList<ReturnE>()
        val kept = dao.rejectedReturnIds().toSet()      // refused on this phone: keep the local REJECTED record
        val known = dao.allReturns().map { it.id }.toSet()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.str("id")
            if (id.isBlank() || id in kept) continue
            list.add(ReturnE(id, o.str("kind"), o.str("ref_type"), o.str("ref_id"), o.str("reason"),
                o.optDouble("refund", 0.0), if (o.isNull("restock")) true else o.optBoolean("restock", true),
                o.jsonText("items_in", "[]"), o.jsonText("items_out", "[]"), parseTime(o.str("created_at")), false))
        }
        dao.putReturns(list)
        return list.filter { it.id !in known }
    }

    /** A barcode that is not in stock here any more. The main barcode of its size follows the pieces that are left. */
    private suspend fun leaveStock(code: String) {
        dao.delPiece(code)
        for (z in dao.sizesByBarcode(code))
            dao.setSizeBarcode(z.productId, z.colour, z.size, dao.piecesOfSize(z.productId, z.colour, z.size).minOfOrNull { it.barcode } ?: "")
    }

    /** Removes one product from this phone the way a local delete does: its stock goes to the stock history first. Nothing is sent back. */
    private suspend fun removeProductHere(id: String) {
        val pr = dao.product(id) ?: return
        val now = System.currentTimeMillis()
        for (s in dao.sizesOf(id)) if (s.qty != 0) dao.putLog(StockLogE(UUID.randomUUID().toString(), id, pr.article,
            s.colour, s.size, -s.qty, 0, "PRODUCT_DELETED", now, true))
        dao.putChange(ChangeE(UUID.randomUUID().toString(), now, "PRODUCT", "DELETED ${pr.article} · ${pr.brand} (from the server)"))
        dao.delProduct(id); dao.delVariants(id); dao.delSizes(id); dao.delPieces(id)
    }

    /** Products the server took off (Recycle Bin, here or on another phone). Returns how many were left for later because this phone has an unsent change for them. */
    suspend fun applyServerProductDeletes(ids: List<String>): Int {
        var held = 0
        change {
            val protectedIds = dao.openOps().flatMap { listOf(it.refId) + productsTouchedBy(it) }.toSet()
            for (id in ids) {
                if (id.isBlank()) continue
                if (id in protectedIds) { held++; continue }
                removeProductHere(id)
            }
        }
        if (ids.isNotEmpty()) onChanged()
        return held
    }

    /** The full product list from the server: a product this phone still has that the server does not list is removed here too.
     *  An empty list, or one much smaller than this phone's copy, is refused (a broken answer must never empty the shop). */
    suspend fun applyServerProductIds(serverIds: Set<String>): Int {
        if (serverIds.isEmpty()) return 0
        var held = 0
        change {
            val local = dao.allProductIds()
            if (serverIds.size * 2 < local.size) return@change
            val protectedIds = dao.openOps().flatMap { listOf(it.refId) + productsTouchedBy(it) }.toSet()
            for (id in local) {
                if (id in serverIds) continue
                if (id in protectedIds) { held++; continue }
                removeProductHere(id)
            }
        }
        onChanged()
        return held
    }

    /**
     * Bills and returns are taken over together, because only both show which pieces are still out. (Before, the bills came first,
     * so a newly installed phone could take a sold piece for one in stock, or the other way round.)
     */
    /** Returns how many bills were left for later because this phone has an unsent change for them. */
    suspend fun applyServerBills(arr: JSONArray, returns: JSONArray): Int {
        var held = 0
        change {
            // A bill made on this phone keeps its customer / sales person / design even when the server row has no such
            // details (for example the update SQL was not installed when it was uploaded): server values win only when present.
            val local = dao.allBillsWithDeleted().associateBy { it.id }
            // a delete or restore that has not reached the server yet decides the state on this phone for now
            val inFlight = dao.billOpsInFlight().toSet()
            val list = ArrayList<BillE>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.str("id")
                if (id.isBlank()) continue
                val l = local[id]
                fun txt(k: String, cur: String?): String = if (o.str(k).isNotBlank()) o.str(k) else cur ?: ""
                fun num(k: String, cur: Double?, def: Double): Double = if (!o.isNull(k) && o.has(k)) o.optDouble(k, def) else cur ?: def
                val meta = if (!o.isNull("meta") && o.has("meta")) o.opt("meta").toString() else l?.metaJson ?: ""
                val deleted = if (id in inFlight && l != null) l.deleted else o.optBoolean("deleted", false)
                if (id in inFlight && l != null) held++
                list.add(BillE(
                    id, o.str("bill_no"), o.optDouble("total", 0.0), o.str("payment_method"),
                    o.jsonText("items", "[]"), parseTime(o.str("created_at")), true,
                    salesPersonId = txt("sales_person_id", l?.salesPersonId), salesPerson = txt("sales_person", l?.salesPerson),
                    customerName = txt("customer_name", l?.customerName), customerMobile = txt("customer_mobile", l?.customerMobile),
                    customerAddress = txt("customer_address", l?.customerAddress),
                    totalMrp = num("total_mrp", l?.totalMrp, 0.0), totalDiscount = num("total_discount", l?.totalDiscount, 0.0),
                    subTotal = num("sub_total", l?.subTotal, 0.0), taxPercent = num("tax_percent", l?.taxPercent, 0.0),
                    taxAmount = num("tax_amount", l?.taxAmount, 0.0), amountPaid = num("amount_paid", l?.amountPaid, -1.0),
                    balance = num("balance", l?.balance, 0.0), metaJson = meta,
                    deleted = deleted,
                    deletedAt = if (!deleted) 0L else (l?.deletedAt?.takeIf { it > 0L } ?: parseTime(o.str("deleted_at")))
                ))
            }
            // only bills that really changed are written (rewriting every bill on each sync made every screen reload)
            dao.putBills(list.filter { it != local[it.id] })
            val newReturns = saveServerReturns(returns)
            // a return made on ANOTHER phone: its pieces are in stock here too
            for (r in newReturns.filter { it.refType == "BILL" && it.restock }.sortedBy { it.createdAt })
                parseRetLines(r.itemsInJson).forEach { l -> codeList(l.barcode).forEach { c ->
                    if (soldInfo(c)?.billId == r.refId) returnPiece(l.productId, l.colour, l.size, c) } }
            clearReturnedSoldMarks()
            // a bill made or changed on ANOTHER phone: its pieces are sold here too, so this phone can never sell them again
            val busyBills = dao.openOps().map { it.refId }.toSet()   // changes of this phone still going up: not touched
            val rets = billReturns()
            val withNewReturn = newReturns.map { it.refId }.toSet()
            // newest first: a piece sold, returned and sold again belongs to its last bill
            for (b in list.sortedByDescending { it.createdAt }) {
                val lb = local[b.id]
                // a bill deleted on ANOTHER phone: its pieces are back in stock there, so they are not "sold" here either
                if (b.deleted && lb?.deleted == false) soldAll().filter { it.billId == b.id }.forEach { sold ->
                    returnPiece(sold.pid, sold.colour, sold.size, sold.code)
                    unmarkSold(sold.code)
                }
                if (b.deleted || b.id in busyBills) continue
                if (lb != null && !lb.deleted && lb.itemsJson == b.itemsJson && b.id !in withNewReturn) continue
                val mine = rets[b.id].orEmpty()
                val damaged = damagedCodes(mine)
                for (p in piecesOf(b, mine)) {
                    val c = p.code
                    if (c.isEmpty() || (p.back && c !in damaged) || b.id in oldBills(c)) continue
                    val now = soldInfo(c)
                    if (now?.billId == b.id) continue
                    // on two bills at once: its box was used again, so only the later sale counts
                    if (now != null && now.at >= b.createdAt) { setOldBills(c, listOf(b.id) + oldBills(c)); continue }
                    if (now != null) setOldBills(c, oldBills(c) + now.billId)
                    leaveStock(c)
                    markSold(SoldInfo(c, b.billNo, b.id, b.createdAt, p.pid, p.colour, p.size, p.article, p.price))
                }
            }
        }
        return held
    }

    suspend fun applyServerStaff(arr: JSONArray) = db.withTransaction {
        val protectedIds = dao.pendingStaffIds().toSet()
        val list = ArrayList<StaffE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.str("id")
            if (id.isBlank() || id in protectedIds) continue
            list.add(StaffE(id, o.str("name"), o.str("mobile"), if (o.isNull("active")) true else o.optBoolean("active", true),
                parseTime(o.str("created_at")), false))
        }
        dao.putStaffList(list)
    }

    suspend fun applyServerPosCustomers(arr: JSONArray) = db.withTransaction {
        val protectedIds = dao.pendingPosCustomerIds().toSet()
        val list = ArrayList<PosCustomerE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val m = o.str("mobile")
            if (m.isBlank() || m in protectedIds) continue
            val old = dao.posCustomer(m)
            // the server sends a value only once update 9 is installed and the number was saved there; null = keep the phone's value
            val online = if (o.has("online_contact") && !o.isNull("online_contact")) o.str("online_contact") else old?.onlineContact.orEmpty()
            // gender arrives only once update 16 is installed and a value was saved; null/blank = keep the phone's value
            val gender = if (o.has("gender") && !o.isNull("gender") && o.str("gender").isNotBlank()) o.str("gender") else old?.gender.orEmpty()
            list.add(PosCustomerE(m, o.str("name"), o.str("address"), parseTime(o.str("created_at")), false,
                photoPath = old?.photoPath ?: "", photoUrl = o.str("photo_url").ifBlank { old?.photoUrl ?: "" },
                openingBalance = old?.openingBalance ?: 0.0, onlineContact = online, gender = gender))
        }
        dao.putPosCustomers(list)
    }

    suspend fun applyServerSuppliers(arr: JSONArray) = db.withTransaction {
        val protectedIds = dao.pendingSupplierIds().toSet()
        val list = ArrayList<SupplierE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.str("id")
            if (id.isBlank() || id in protectedIds) continue
            val old = dao.supplier(id)
            list.add(SupplierE(id, o.str("name"), o.str("mobile"), o.str("address"), o.str("notes"),
                if (o.isNull("active")) true else o.optBoolean("active", true), parseTime(o.str("created_at")), false,
                photoPath = old?.photoPath ?: "", photoUrl = o.str("photo_url").ifBlank { old?.photoUrl ?: "" },
                brandsJson = o.optJSONArray("brands")?.toString() ?: "[]"))
        }
        dao.putSuppliers(list)
    }

    suspend fun applyServerPurchases(arr: JSONArray) = db.withTransaction {
        val protectedIds = (dao.pendingPurchaseIds() + dao.rejectedPurchaseIds()).toSet()
        val list = ArrayList<PurchaseE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.str("id")
            if (id.isBlank() || id in protectedIds) continue
            // the phone's own copy of the bill photo / PDF is kept; the server only adds the URL
            val localFile = dao.purchaseById(id)?.billFile ?: ""
            list.add(PurchaseE(id, o.str("supplier_id"), o.str("bill_no"), parseTime(o.str("bill_date")),
                o.optDouble("amount", 0.0), o.jsonText("items", "[]"),
                if (o.isNull("add_stock")) false else o.optBoolean("add_stock", false), o.str("note"), false,
                billFile = localFile, billFileUrl = o.str("bill_file_url"), deleted = o.optBoolean("deleted", false)))
        }
        dao.putPurchases(list)
    }

    suspend fun applyServerSupplierPayments(arr: JSONArray) = db.withTransaction {
        val protectedIds = (dao.pendingPaymentIds() + dao.rejectedPaymentIds()).toSet()
        val list = ArrayList<SupplierPaymentE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.str("id")
            if (id.isBlank() || id in protectedIds) continue
            list.add(SupplierPaymentE(id, o.str("supplier_id"), o.str("bill_id"), o.optDouble("amount", 0.0),
                o.str("method"), o.str("note"), parseTime(o.str("paid_at")), false, chequeNo = o.str("cheque_no"),
                deleted = o.optBoolean("deleted", false), itemsJson = o.jsonText("items", "[]")))
        }
        dao.putSupplierPayments(list)
    }

    /** Returns the highest server log id seen. */
    suspend fun applyServerLog(arr: JSONArray): Long {
        var max = 0L
        val list = ArrayList<StockLogE>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            max = maxOf(max, o.optLong("id", 0))
            list.add(StockLogE(o.str("op_id"), o.str("product_id"), o.str("article"), o.str("colour"), o.str("size"),
                o.optInt("delta", 0), if (o.isNull("qty_after")) null else o.optInt("qty_after"),
                o.str("reason"), parseTime(o.str("created_at")), true))
        }
        dao.putLogs(list)
        return max
    }

}
