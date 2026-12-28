package com.shivtej.owner.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.data.Prefs

/** One shortcut the owner can show on the dashboard. [id] is what is saved on the phone, so an id must never be renamed. */
class QuickActionDef(val id: String, val label: String, val icon: ImageVector, val color: Color, val route: Route)

/** Every shortcut that can be shown. */
val QUICK_CATALOG: List<QuickActionDef> = listOf(
    QuickActionDef("bill", "New Bill", Icons.Filled.Receipt, BrandRed, Route.Pos),
    QuickActionDef("add_customer", "Add Customer", Icons.Filled.PersonAdd, Color(0xFF1565C0), Route.CustomerNew),
    QuickActionDef("add_product", "Add Product", Icons.Filled.AddCircle, Color(0xFF2E7D32), Route.ProductEdit(null)),
    QuickActionDef("staff", "Staff", Icons.Filled.Group, Color(0xFF6A1B9A), Route.Staff),
    QuickActionDef("customers", "Customers", Icons.Filled.People, Color(0xFFEF6C00), Route.Customers),
    QuickActionDef("dues", "Customer Dues", Icons.Filled.Warning, RedOut, Route.Dues),
    QuickActionDef("reports", "Reports", Icons.Filled.BarChart, Color(0xFF00838F), Route.Reports),
    QuickActionDef("printer", "Printer", Icons.Filled.Print, BrandInk, Route.Printer),
    QuickActionDef("orders", "Online Orders", Icons.Filled.ShoppingCart, Color(0xFF283593), Route.Orders("all")),
    QuickActionDef("stock", "Stock / Inventory", Icons.Filled.Warehouse, Color(0xFF2E7D32), Route.Stock()),
    QuickActionDef("suppliers", "Suppliers", Icons.Filled.Storefront, Color(0xFF5D4037), Route.Suppliers),
    QuickActionDef("tasks", "Tasks & Reminders", Icons.Filled.Checklist, Color(0xFF00695C), Route.Tasks),
    QuickActionDef("assistant", "AI Assistant", Icons.Filled.SmartToy, Color(0xFF455A64), Route.Assistant),
    QuickActionDef("theme", "Theme", Icons.Filled.Settings, Color(0xFF6D4C41), Route.ThemeSettings),
    QuickActionDef("admin_portal", "Admin Portal", Icons.Filled.AdminPanelSettings, Color(0xFF880E4F), Route.AdminPortal),
    QuickActionDef("deleted_bills", "Deleted bills", Icons.Filled.DeleteForever, Color(0xFFB71C1C), Route.DeletedBills),
    QuickActionDef("recycle_bin", "Recycle Bin", Icons.Filled.RestoreFromTrash, Color(0xFFB71C1C), Route.RecycleBin),
    QuickActionDef("excel_export", "Excel", Icons.Filled.FileDownload, Color(0xFF2E7D32), Route.ExportData),
    QuickActionDef("bulk_price", "Bulk price", Icons.Filled.PriceChange, Color(0xFFEF6C00), Route.BulkPrice),
    QuickActionDef("catalog", "Catalog", Icons.Filled.AutoStories, Color(0xFF1565C0), Route.Catalog),
    QuickActionDef("staff_bills", "Staff Bills", Icons.Filled.Inbox, Color(0xFF283593), Route.StaffBills),
    QuickActionDef("stock_check", "Stock check", Icons.Filled.QrCodeScanner, Color(0xFF2E7D32), Route.StockCheck),
    QuickActionDef("no_barcode", "No barcode pieces", Icons.Filled.LabelOff, Color(0xFFEF6C00), Route.NoBarcode),
    QuickActionDef("size_folder", "Size folder", Icons.Filled.Folder, Color(0xFF1565C0), Route.SizeFolder),
    QuickActionDef("check_items", "Check items", Icons.Filled.FactCheck, Color(0xFFEF6C00), Route.CheckItems),
    QuickActionDef("returns", "Returns", Icons.Filled.Undo, Color(0xFFC62828), Route.Returns),
    QuickActionDef("item_history", "Item History", ItemHistoryIcon, Color(0xFF3949AB), Route.ItemHistory),
    // ---- screens from the side menu and the rest of the app (any of them can be added)
    QuickActionDef("pos", "POS Billing", Icons.Filled.PointOfSale, BrandRed, Route.Pos),
    QuickActionDef("shipping", "Shipping", Icons.Filled.LocalShipping, Color(0xFFC62828), Route.Orders("shipping")),
    QuickActionDef("products", "Products", Icons.Filled.Inventory2, Color(0xFFEF6C00), Route.Products()),
    QuickActionDef("add_item", "Add Item", Icons.Filled.AddCircle, Color(0xFF2E7D32), Route.ProductEdit(null)),
    QuickActionDef("supplier_orders", "Supplier order list", Icons.Filled.Storefront, Color(0xFF5D4037), Route.SupplierOrders),
    QuickActionDef("online_customers", "Online customers", Icons.Filled.Language, Color(0xFF00838F), Route.CustomersOnline),
    QuickActionDef("customer_numbers", "Customer numbers", Icons.Filled.ContactPhone, Color(0xFF1565C0), Route.CustomerNumbers),
    QuickActionDef("change_log", "Change log", Icons.Filled.History, Color(0xFF455A64), Route.ChangeLog),
    QuickActionDef("size_requests", "Size requests", Icons.Filled.Straighten, Color(0xFF6A1B9A), Route.SizeRequests),
    QuickActionDef("shop_settings", "Shop & Bill Settings", Icons.Filled.Store, Color(0xFF6D4C41), Route.ShopSettings),
    QuickActionDef("bill_design", "Bill Design", Icons.Filled.Brush, Color(0xFF6D4C41), Route.BillDesign),
    QuickActionDef("settings", "Settings", Icons.Filled.Settings, Color(0xFF455A64), Route.Settings),
    QuickActionDef("staff_talk", "Staff Talk", Icons.Filled.Mic, Color(0xFF4A3FC7), Route.StaffTalk),
    QuickActionDef("dashboard", "Dashboard", Icons.Filled.Dashboard, Color(0xFFC62828), Route.Dashboard),
    QuickActionDef("sales_trend", "Sales trend", Icons.Filled.TrendingUp, Color(0xFF00838F), Route.SalesTrend),
    QuickActionDef("website", "Website", Icons.Filled.Language, Color(0xFF1565C0), Route.Website),
    QuickActionDef("discount", "Discount", Icons.Filled.LocalOffer, Color(0xFFEF6C00), Route.Discount)
)

/** The shortcuts for a saved list of ids, in that order. Unknown and repeated ids are ignored. */
fun quickActionsFrom(csv: String): List<QuickActionDef> =
    csv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        .mapNotNull { id -> QUICK_CATALOG.firstOrNull { it.id == id } }

private fun List<String>.swapAt(i: Int, j: Int): List<String> {
    if (i !in indices || j !in indices) return this
    val m = toMutableList()
    val t = m[i]; m[i] = m[j]; m[j] = t
    return m
}

/**
 * Edit the dashboard Quick actions: choose which shortcuts show, their order, and restore the default.
 * Nothing is saved until Done. [onSave] gets the new comma separated list of ids.
 */
/**
 * Edit the dashboard Quick actions: choose which shortcuts show, their order, add any screen, remove, and restore the default.
 * Nothing is saved until Done. [onSave] gets the new comma separated list of ids.
 * "Add shortcut" switches this same dialog to the list of every screen (no second window, so it always opens).
 */
@Composable
fun QuickActionsEditor(initialCsv: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var ids by remember { mutableStateOf(quickActionsFrom(initialCsv).map { it.id }) }
    var adding by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (adding) "Add shortcut" else "Edit Quick actions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (adding) {
                    Text("Every screen in the app. Tap Add to put it on the dashboard.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val left = QUICK_CATALOG.filter { it.id !in ids }
                    if (left.isEmpty()) Text("All screens are already on the dashboard.", fontSize = 13.sp)
                    left.forEach { a ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(a.icon, null, tint = readableTone(a.color), modifier = Modifier.size(20.dp))
                            Text(a.label, modifier = Modifier.weight(1f).padding(start = 8.dp))
                            TextButton(onClick = { ids = ids + a.id }) { Text("Add") }
                        }
                    }
                    TextButton(onClick = { adding = false }, modifier = Modifier.fillMaxWidth()) { Text("Back to shortcuts") }
                } else {
                    Text("On your dashboard, top to bottom. Use the arrows to change the order.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (ids.isEmpty()) Text("No shortcuts yet. Tap Add shortcut below.", fontSize = 13.sp)
                    ids.forEachIndexed { i, id ->
                        val a = QUICK_CATALOG.firstOrNull { it.id == id } ?: return@forEachIndexed
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(a.icon, null, tint = readableTone(a.color), modifier = Modifier.size(20.dp))
                            Text(a.label, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 8.dp))
                            IconButton(onClick = { ids = ids.swapAt(i, i - 1) }, enabled = i > 0) {
                                Icon(Icons.Filled.KeyboardArrowUp, "Move up")
                            }
                            IconButton(onClick = { ids = ids.swapAt(i, i + 1) }, enabled = i < ids.lastIndex) {
                                Icon(Icons.Filled.KeyboardArrowDown, "Move down")
                            }
                            IconButton(onClick = { ids = ids.filter { it != id } }) { Icon(Icons.Filled.Close, "Remove") }
                        }
                    }
                    OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Add shortcut")
                    }
                    TextButton(onClick = { ids = quickActionsFrom(Prefs.DEFAULT_QUICK_ACTIONS).map { it.id } }) {
                        Text("Restore default arrangement")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(ids.joinToString(",")) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
