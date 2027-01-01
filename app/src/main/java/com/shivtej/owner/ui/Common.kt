@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.shivtej.owner.App
import com.shivtej.owner.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ------------------------------------------------------------------ navigation
sealed interface Route {
    object Dashboard : Route
    data class Products(val filter: String = "all") : Route
    data class ProductEdit(val id: String?) : Route
    data class Stock(val tab: Int = 0, val filter: String = "all") : Route
    object Pos : Route
    /** [focus] = "article|colour|size" of the item the bill was opened for (shown at the top of the receipt). */
    data class Receipt(val billId: String, val focus: String = "") : Route
    data class Orders(val mode: String = "all") : Route
    data class OrderDetail(val id: String) : Route
    object Customers : Route
    object CustomersOnline : Route
    object ChangeLog : Route
    object SupplierOrders : Route
    object SizeRequests : Route
    object Reports : Route
    object RecycleBin : Route       // everything deleted, with Restore
    object BulkPrice : Route        // change the price of many items at once
    object ExportData : Route       // Excel (CSV) export
    object MoveMedia : Route        // move product photos between Backblaze B2 and Supabase
    object TodayBills : Route       // today's POS bills, each bill on its own with its own total
    object AllBills : Route         // every bill by its number; a deleted bill keeps its number and shows dimmed
    object Website : Route          // the shop website opened inside the app, same login
    object WebsiteMrp : Route       // Website MRP switch: brands whose website MRP = selling price
    object Discount : Route         // Discount shortcut: company discount % and the Website MRP switch
    object WebsiteBrands : Route    // Website brands: the brands shown on the website brand list, in order
    object Assistant : Route
    object StaffTalk : Route
    object Settings : Route
    object DayActivity : Route
    object CrashLog : Route
    object ChatbotMenu : Route      // Chatbot: menu with Instagram, WhatsApp and Bot activity
    object BotInstagram : Route     // Chatbot > Instagram settings
    object BotWhatsApp : Route      // Chatbot > WhatsApp settings
    object BotActivity : Route      // Chatbot > Bot activity log (read only)
    // ---- update 2
    object Staff : Route
    object CustomerNew : Route
    data class StaffDetail(val id: String) : Route
    data class CustomerDetail(val mobile: String) : Route
    object Suppliers : Route
    data class TransportList(val supplierId: String = "") : Route          // goods that came by transport
    data class TransportEdit(val id: String, val supplierId: String, val purchaseId: String) : Route
    data class SupplierDetail(val id: String) : Route
    data class SupplierAbout(val id: String) : Route
    data class PurchaseForm(val supplierId: String, val billId: String? = null) : Route
    object Printer : Route
    object ShopSettings : Route
    object BillDesign : Route
    // ---- update 4
    object ThemeSettings : Route
    object Tasks : Route
    // ---- customer dues (opened from the dashboard): the customers who owe money, highest due first
    object Dues : Route
    // ---- admin portal (website text, shipping charge; orders open the Orders screen)
    object AdminPortal : Route
    // ---- customer numbers (share contacts or CSV)
    object CustomerNumbers : Route
    // ---- deleted bills (history of every deleted bill; they can be restored, never erased)
    object DeletedBills : Route
    // ---- item history: who bought an article (article -> colour -> size -> customers)
    object ItemHistory : Route
    // ---- sales trend detail (Day / Week / Month / Year), opened from the dashboard card
    object SalesTrend : Route
    object DayClose : Route      // end of day cash, pigmy, staff money, expenses
    data class ItemSales(val article: String, val colour: String, val size: String, val productId: String = "") : Route
    // ---- catalog (website products with MRP only, to show customers)
    object Catalog : Route
    // ---- staff bills (pending bills the managers sent from the Shivtej Managers app)
    object StaffBills : Route
    // ---- stock check (scan all stock pieces; unscanned = sold / missing)
    object StockCheck : Route
    // ---- shop returns (POS bills only, never online orders)
    object Returns : Route
    // ---- counter exchange (a sold piece scanned in POS) and the bill of a return / exchange
    data class Exchange(val code: String) : Route
    data class ReturnReceipt(val id: String) : Route
    // ---- pieces in stock that still have no barcode (scan a label to give it one)
    object NoBarcode : Route
    object SizeFolder : Route
    object BarcodeCheck : Route   // sizes with more barcodes than stock
    object CheckItems : Route     // items with no article, category, type or brand, or a selling price above the MRP
}

class Nav(private val stack: MutableList<Route>) {
    val current: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1
    fun go(r: Route) { stack.add(r) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    /** Top-left home icon: straight to the Dashboard from any level. */
    fun home() { stack.clear(); stack.add(Route.Dashboard) }
    fun top(r: Route) { stack.clear(); stack.add(Route.Dashboard); if (r != Route.Dashboard) stack.add(r) }
    fun replace(r: Route) { if (stack.size > 1) stack.removeAt(stack.lastIndex); stack.add(r) }
}

/**
 * Back one level inside a screen. A screen with its own levels (Size folder, No photo) sets [handler]:
 * it returns true when it went one level up, false when it is at its first level (then Back leaves the screen).
 */
object BackSteps {
    val handler = mutableStateOf<(() -> Boolean)?>(null)
    fun up(): Boolean = handler.value?.invoke() == true
}

// ------------------------------------------------------------------ small helpers
fun imgModel(s: String): Any = if (s.startsWith("/")) File(s) else s

fun toast(ctx: android.content.Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

fun money(app: App, v: Double): String = com.shivtej.owner.util.Receipt.money(app.prefs, v)

/** Same as [money] but with thousands separators (1,23,456) - used on the dashboard and reports of update 2. */
fun moneyG(app: App, v: Double): String = com.shivtej.owner.util.Fmt.moneyG(app.prefs.currency.ifBlank { "₹" }, v)

val BrandRed = Color(0xFFE30613)
val BrandInk = Color(0xFF111111)
val SoftRed = Color(0xFFFDECEC)
val SoftGrey = Color(0xFFF6F6F7)

val GreenOk = Color(0xFF2E7D32)
val AmberLow = Color(0xFFEF6C00)
val RedOut = Color(0xFFC62828)

/** True for a stored video name (these are not downloaded to the phone). */
fun isVideoName(name: String): Boolean = Regex("\\.(mp4|mov|webm)$", RegexOption.IGNORE_CASE).containsMatchIn(name)

/** Private product photos are saved in B2 as names like "products/<id>/<uuid>.jpg". Their signed URLs are cached. */
private val signedPhotoCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

/** Signed URL for one private product photo name. The URL lasts 1 hour, so it is cached for 50 minutes. */
suspend fun privatePhotoUrl(name: String): String? = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    signedPhotoCache[name]?.let { (url, until) -> if (now < until) return@withContext url }
    val pid = name.split("/").getOrNull(1) ?: return@withContext null
    try {
        val url = Api.productPhotoUrl(pid, name)
        signedPhotoCache[name] = url to (now + 50 * 60_000L)
        url
    } catch (e: Exception) {
        null
    }
}

@Composable
fun Thumb(src: String?, size: Dp = 56.dp, crop: Boolean = true) {
    val ctx = LocalContext.current
    val isPrivate = PhotoCache.isProductPhoto(src)
    val remoteUrl by produceState<Any?>(null, src) {
        // the photo saved on the phone shows at once; the server is used only if it is not saved yet
        // a photo is downloaded once to the phone and shown from there (no second download through a signed link)
        value = if (src != null && isPrivate) (PhotoCache.localOrFetch(ctx, src) ?: (if (isVideoName(src)) privatePhotoUrl(src) else if (src.startsWith("http")) src else null)) else null
    }
    val model: Any? = when {
        src == null -> null
        isPrivate -> remoteUrl
        else -> imgModel(src)
    }
    if (model == null) {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Filled.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    } else {
        AsyncImage(
            model = model, contentDescription = null, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
            modifier = Modifier.size(size).clip(RoundedCornerShape(8.dp))
        )
    }
}

@Composable
fun StockBadge(qty: Int, low: Int) {
    val (t, c) = when {
        qty <= 0 -> "Out of stock" to RedOut
        qty <= low -> "Low: $qty" to AmberLow
        else -> "In stock: $qty" to GreenOk
    }
    Text(t, color = c, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        placeholder = { Text(hint) },
        modifier = modifier.fillMaxWidth()
    )
}

/** Slim one-line search box (40 dp high) for lists, so more rows fit on the screen. */
@Composable
fun SlimSearch(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val border = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    androidx.compose.foundation.text.BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier.fillMaxWidth().height(40.dp)
            .border(1.dp, border, androidx.compose.foundation.shape.RoundedCornerShape(20.dp)),
        decorationBox = { inner ->
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(start = 8.dp)) {
                    if (value.isEmpty()) Text(hint, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    inner()
                }
                if (value.isNotEmpty()) Icon(Icons.Filled.Close, "Clear", Modifier.size(18.dp).clickable { onChange("") },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

/** Small chip for filters (28 dp high). */
@Composable
fun SmallChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label, fontSize = 12.sp) }, modifier = Modifier.height(30.dp))
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
fun SectionTitle(t: String) {
    Text(t, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
fun EmptyState(msg: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(msg, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Returns a function that runs an action once the CAMERA permission is granted. */
@Composable
fun rememberWithCamera(): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pending?.invoke() else toast(ctx, "Camera permission is needed")
        pending = null
    }
    return { action ->
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) action()
        else { pending = action; launcher.launch(Manifest.permission.CAMERA) }
    }
}

/** Card payment is off for now (the shop does not take cards). Set true to show it again in billing. */
const val CARD_PAYMENT_ENABLED = false

/** Payment buttons for a bill: Cash and Online (saved as "UPI", as before). */
fun payMethods(): List<String> = listOf("Cash", "UPI") + (if (CARD_PAYMENT_ENABLED) listOf("Card") else emptyList())

/** What a payment method is called on screen: UPI is shown as Online. */
fun payLabel(m: String): String = if (m.equals("UPI", true)) "Online" else m

/** Rate a scanned or picked piece starts at: that size's own MRP when it has one, else the product's (as before). */
fun lineRate(p: com.shivtej.owner.data.Product, s: com.shivtej.owner.data.SizeStock): Double =
    if (s.mrp > 0) s.mrp else maxOf(p.mrp, p.price)

/** MRP printed for a piece: that size's own MRP when it has one, else the product MRP. */
fun lineMrpOf(p: com.shivtej.owner.data.Product, s: com.shivtej.owner.data.SizeStock): Double =
    if (s.mrp > 0) s.mrp else p.mrp
