package com.shivtej.owner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One searchable place in the app: a screen, setting or feature. Add new features here so the search finds them. */
class SearchEntry(val label: String, val where: String, val route: Route, val keys: String = "")

/** Places that are not on the dashboard shortcuts. Keywords are in Hindi and English. */
private val SEARCH_EXTRAS: List<SearchEntry> = listOf(
    SearchEntry("Returns", "POS / Dashboard", Route.Returns, "return वापसी रिटर्न refund रिफंड exchange एक्सचेंज"),
    SearchEntry("Shop & Bill Settings", "Settings", Route.ShopSettings, "दुकान पता address bill settings नोट्स notes पॉलिसी gst tax"),
    SearchEntry("Bill Design", "Settings", Route.BillDesign, "bill design बिल डिज़ाइन लोगो logo"),
    SearchEntry("Theme & Wallpaper", "Settings", Route.ThemeSettings, "theme थीम रंग wallpaper"),
    SearchEntry("Settings", "App", Route.Settings, "settings सेटिंग pin पिन sync सिंक backup बैकअप"),
    SearchEntry("Customer dues", "Customers", Route.Dues, "उधार due बकाया udhaar"),
    SearchEntry("Customer numbers", "Customers", Route.CustomerNumbers, "नंबर numbers contacts csv"),
    SearchEntry("Deleted bills", "Sales", Route.DeletedBills, "हटाए बिल deleted bills restore"),
    SearchEntry("Change log", "Stock / Reports", Route.ChangeLog, "change log बदलाव price bill edit"),
    SearchEntry("Supplier order list", "Stock", Route.SupplierOrders, "supplier order सप्लायर order list"),
    SearchEntry("Size requests", "Stock", Route.SizeRequests, "साइज़ आया size requests waiting"),
    SearchEntry("Suppliers & Purchases", "Stock", Route.Suppliers, "supplier purchase खरीद"),
    SearchEntry("Admin Portal", "Website", Route.AdminPortal, "website वेबसाइट admin"),
    SearchEntry("Catalog", "Website", Route.Catalog, "catalog कैटलॉग MRP"),
    SearchEntry("Products", "Stock", Route.Products(), "products प्रोडक्ट माल"),
    SearchEntry("Stock / Inventory", "Stock", Route.Stock(), "stock स्टॉक"),
    SearchEntry("Stock check", "Stock", Route.StockCheck, "स्टॉक चेक stock check scan"),
    SearchEntry("No barcode pieces", "Stock", Route.NoBarcode, "बिना बारकोड no barcode"),
    SearchEntry("Size folder", "Stock", Route.SizeFolder, "size folder साइज़ फोल्डर barcode scan"),
    SearchEntry("Reports", "Sales", Route.Reports, "रिपोर्ट report refunds revenue"),
    SearchEntry("Tasks & Reminders", "App", Route.Tasks, "task reminder याद"),
    SearchEntry("Staff & Sales", "Staff", Route.Staff, "staff स्टाफ"),
    SearchEntry("Staff Bills", "Staff", Route.StaffBills, "staff bills स्टाफ बिल"),
    SearchEntry("Bluetooth Printer", "App", Route.Printer, "printer प्रिंटर bluetooth"),
    SearchEntry("AI Assistant", "App", Route.Assistant, "ai assistant सहायक sale कितना बिका"),
    SearchEntry("Recycle Bin", "Settings", Route.RecycleBin, "recycle bin restore रिस्टोर deleted हटाया वापस undo delete कचरा trash"),
    SearchEntry("Bulk price change", "Stock", Route.BulkPrice, "bulk price mrp बदलो कीमत दाम rate increase discount selling price"),
    SearchEntry("Excel export", "Reports", Route.ExportData, "excel export csv download एक्सेल डाउनलोड bills stock customers purchases"),
    SearchEntry("Storage & move photos", "Side menu", Route.MoveMedia, "storage photos फोटो supabase backblaze b2 move transfer backup"),
    SearchEntry("Today's bills", "Sales", Route.TodayBills, "today bills आज के बिल sale"),
    SearchEntry("Day activity", "Reports", Route.DayActivity, "day activity दिन stock added removed"),
    SearchEntry("Day close", "Sales", Route.DayClose, "day close cash expense खर्च हिसाब"),
    SearchEntry("Sales trend", "Reports", Route.SalesTrend, "sales trend graph top selling"),
    SearchEntry("Website MRP", "Website", Route.WebsiteMrp, "website mrp price"),
    SearchEntry("Company discount", "Website", Route.Discount, "discount डिस्काउंट company brand offer"),
    SearchEntry("Website brands", "Website", Route.WebsiteBrands, "brands कंपनी website"),
    SearchEntry("Staff Talk", "Staff", Route.StaffTalk, "staff talk voice बात"),
    SearchEntry("Chatbot", "Website", Route.ChatbotMenu, "chatbot bot instagram whatsapp auto reply"),
    SearchEntry("Instagram bot", "Chatbot", Route.BotInstagram, "instagram insta bot"),
    SearchEntry("WhatsApp bot", "Chatbot", Route.BotWhatsApp, "whatsapp bot"),
    SearchEntry("Bot activity", "Chatbot", Route.BotActivity, "bot activity messages"),
    SearchEntry("Add customer", "Customers", Route.CustomerNew, "new customer नया ग्राहक add"),
    SearchEntry("Online customers", "Customers", Route.CustomersOnline, "online customers website ग्राहक"),
    SearchEntry("Offline customers", "Customers", Route.Customers, "customers ग्राहक delete customer statement पीडीएफ pdf हिसाब ledger payment delete"),
    SearchEntry("Google Contacts", "Customers", Route.CustomerNumbers, "google contacts gmail email save contact auto"),
    SearchEntry("Delete staff", "Staff", Route.Staff, "delete staff हटाओ remove staff"),
    SearchEntry("Delete supplier", "Stock", Route.Suppliers, "delete supplier हटाओ"),
    SearchEntry("Bill number & UPI", "Settings", Route.ShopSettings, "bill number prefix upi qr payment नंबर"),
    SearchEntry("Barcode check", "Stock", Route.BarcodeCheck, "barcode check duplicate बारकोड"),
    SearchEntry("Crash log", "Settings", Route.CrashLog, "crash error log problem")
)

/** Everything the owner can search: the dashboard shortcuts plus the extra places. */
private val SEARCH_INDEX: List<SearchEntry> by lazy {
    QUICK_CATALOG.map { SearchEntry(it.label, "Dashboard", it.route, it.label) } + SEARCH_EXTRAS
}

/** Search bar on the home screen. Typing shows matching screens and settings, and customers / staff by name or number. */
@Composable
fun HomeSearchBar(app: com.shivtej.owner.App, onOpen: (Route) -> Unit) {
    var q by remember { mutableStateOf("") }
    val posC by app.repo.posCustomers.collectAsStateWithLifecycle(emptyList())
    val staff by app.repo.staff.collectAsStateWithLifecycle(emptyList())
    val hits = remember(q, posC, staff) {
        val t = q.trim().lowercase()
        if (t.isEmpty()) emptyList()
        else {
            // every typed word must be found (so "delete staff" or "bill upi" find the right place)
            val words = t.split(' ').filter { it.isNotBlank() }
            val digits = t.filter { it.isDigit() }
            // customers and staff first when the name or the number matches (3 letters or 4 digits at least)
            val people = if (t.length < 3 && digits.length < 4) emptyList() else
                posC.filter { c -> words.all { w -> c.name.lowercase().contains(w) } || (digits.length >= 4 && c.mobile.contains(digits)) }
                    .take(6).map { c -> SearchEntry(c.name.ifBlank { "Customer" }, "Customer · " + c.mobile, Route.CustomerDetail(c.mobile)) } +
                staff.filter { s -> words.all { w -> s.name.lowercase().contains(w) } || (digits.length >= 4 && s.mobile.contains(digits)) }
                    .take(3).map { s -> SearchEntry(s.name, "Staff" + (if (s.mobile.isNotBlank()) " · " + s.mobile else ""), Route.Staff) }
            people + SEARCH_INDEX.filter { e -> val hay = (e.label + " " + e.where + " " + e.keys).lowercase(); words.all { hay.contains(it) } }.take(12)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = q, onValueChange = { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search settings, features, reports…") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Filled.Close, "Clear") } }
        )
        if (q.isNotBlank() && hits.isEmpty()) {
            Text("Nothing found. Try another word.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (hits.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column {
                    hits.forEach { e ->
                        Column(Modifier.fillMaxWidth().clickable { q = ""; onOpen(e.route) }
                            .padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(e.label, fontWeight = FontWeight.SemiBold)
                            Text(e.where, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
