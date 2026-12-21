@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.ActivityRow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Day activity: everything that changed in the app on one day (read only). Nothing here is ever deleted. */
@Composable
fun DayActivityScreen(app: App, nav: Nav) {
    var filter by remember { mutableStateOf<String?>(null) }   // tapped card: only that kind of line
    var open by remember { mutableStateOf<ActivityRow?>(null) }   // tapped line: its details and buttons
    var day by remember { mutableLongStateOf(startOfDay(System.currentTimeMillis())) }
    var picking by remember { mutableStateOf(false) }
    val stockTick by app.repo.stockLog.collectAsStateWithLifecycle(emptyList())
    val changeTick by app.repo.changeLog.collectAsStateWithLifecycle(emptyList())
    val billTick by app.repo.bills.collectAsStateWithLifecycle(emptyList())
    var rows by remember { mutableStateOf<List<ActivityRow>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // reloads for the chosen day, and again whenever a stock, bill or change is saved while the screen is open
    LaunchedEffect(day, stockTick.size, stockTick.firstOrNull()?.opId, changeTick.size, changeTick.firstOrNull()?.id, billTick.size) {
        rows = app.repo.activityBetween(day, nextDay(day))
        loaded = true
    }
    val today = startOfDay(System.currentTimeMillis())
    val dayFmt = remember { SimpleDateFormat("EEE, dd MMM yyyy", Locale.ENGLISH) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { day = shiftDay(day, -1) }) { Icon(Icons.Filled.ChevronLeft, "Previous day") }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(dayFmt.format(Date(day)), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                if (day == today) Text("TODAY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = GreenOk)
            }
            IconButton(onClick = { day = shiftDay(day, 1) }, enabled = day < today) { Icon(Icons.Filled.ChevronRight, "Next day") }
            IconButton(onClick = { picking = true }) { Icon(Icons.Filled.CalendarMonth, "Pick a date") }
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            fun tap(k: String) { filter = if (filter == k) null else k }
            SummaryCard("Stock added", rows.count { kindOf(it.kind) == "ADD" }, GreenOk, Modifier.weight(1f), filter == "ADD") { tap("ADD") }
            SummaryCard("Stock removed", rows.count { kindOf(it.kind) == "REMOVE" }, Color(0xFFE65100), Modifier.weight(1f), filter == "REMOVE") { tap("REMOVE") }
            SummaryCard("Bills", rows.count { it.kind == "BILL" }, Color(0xFF1565C0), Modifier.weight(1f), filter == "BILL") { tap("BILL") }
            SummaryCard("Deleted", rows.count { kindOf(it.kind) == "DELETE" }, RedOut, Modifier.weight(1f), filter == "DELETE") { tap("DELETE") }
        }
        if (filter != null) Text("Showing only: " + mapOf("ADD" to "Stock added", "REMOVE" to "Stock removed", "BILL" to "Bills (created, edited, restored)",
            "DELETE" to "Deleted")[filter] + " · tap the card again to see all", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (loaded && rows.isEmpty()) EmptyState("Nothing changed on this day.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rows.filter { filter == null || kindOf(it.kind) == filter }) { r ->
                ActivityItem(r, r == open) { open = if (open == r) null else r }
                if (r == open) ActivityActions(r, nav)
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = utcMidnightOf(day))
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { day = localDayOf(it) }
                    picking = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } }
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun kindOf(k: String): String = when (k) {
    "STOCK_ADD" -> "ADD"; "STOCK_REMOVE" -> "REMOVE"
    "BILL", "BILL_EDIT", "BILL_RESTORE" -> "BILL"
    "BILL_DELETE", "PRODUCT_DELETE" -> "DELETE"
    else -> "OTHER"
}

/** The buttons under a tapped line: open its bill, its size's sales, or its item history. */
@Composable
private fun ActivityActions(r: ActivityRow, nav: Nav) {
    FlowRowWrap {
        if (r.billId.isNotBlank()) Button(onClick = { nav.go(Route.Receipt(r.billId, if (r.article.isNotBlank()) "${r.article}|${r.colour}|${r.size}" else "")) }) {
            Text("Open bill (edit, print, delete there)")
        }
        if (r.article.isNotBlank()) OutlinedButton(onClick = { nav.go(Route.ItemSales(r.article, r.colour, r.size)) }) { Text("Sales of this size") }
        if (r.article.isNotBlank()) OutlinedButton(onClick = { nav.go(Route.ItemHistory) }) { Text("Item history") }
        if (r.billId.isBlank() && r.article.isBlank()) Text("No more details for this line.", fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowWrap(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun SummaryCard(label: String, count: Int, color: Color, modifier: Modifier, selected: Boolean, onClick: () -> Unit) {
    Column(modifier.background(color.copy(alpha = if (selected) 0.30f else 0.12f), RoundedCornerShape(8.dp)).clickable { onClick() }
        .padding(vertical = 8.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$count", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = color)
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun ActivityItem(r: ActivityRow, selected: Boolean, onClick: () -> Unit) {
    val st = activityStyle(r.kind)
    val timeFmt = remember { SimpleDateFormat("hh:mm a", Locale.ENGLISH) }
    OutlinedCard(Modifier.fillMaxWidth().clickable { onClick() },
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) st.color else MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
            Icon(st.icon, contentDescription = null, tint = st.color, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(st.label, color = st.color, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                if (r.detail.isNotBlank()) Text(r.detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(6.dp))
            Text(timeFmt.format(Date(r.at)), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private class ActStyle(val icon: ImageVector, val color: Color, val label: String)

private fun activityStyle(kind: String): ActStyle = when (kind) {
    "STOCK_ADD" -> ActStyle(Icons.Filled.AddCircle, GreenOk, "STOCK ADDED")
    "STOCK_REMOVE" -> ActStyle(Icons.Filled.RemoveCircle, Color(0xFFE65100), "STOCK REMOVED")
    "BILL" -> ActStyle(Icons.Filled.Receipt, Color(0xFF1565C0), "BILL CREATED")
    "BILL_DELETE" -> ActStyle(Icons.Filled.Delete, RedOut, "BILL DELETED")
    "BILL_RESTORE" -> ActStyle(Icons.Filled.Restore, GreenOk, "BILL RESTORED")
    "BILL_EDIT" -> ActStyle(Icons.Filled.Edit, Color(0xFF6A1B9A), "BILL EDITED")
    "PRODUCT_DELETE" -> ActStyle(Icons.Filled.Delete, RedOut, "PRODUCT CHANGE: REMOVED")
    "PRICE" -> ActStyle(Icons.Filled.LocalOffer, Color(0xFF607D8B), "PRICE CHANGED")
    "PHOTO" -> ActStyle(Icons.Filled.PhotoCamera, Color(0xFF00838F), "PHOTO")
    "RETURN" -> ActStyle(Icons.Filled.Undo, Color(0xFF00838F), "RETURN / EXCHANGE")
    "PAYMENT" -> ActStyle(Icons.Filled.Payments, GreenOk, "PAYMENT RECEIVED")
    "SUPPLIER_PAY" -> ActStyle(Icons.Filled.Payments, Color(0xFF5D4037), "PAID SUPPLIER")
    "SUPPLIER_BILL" -> ActStyle(Icons.Filled.Storefront, Color(0xFF5D4037), "SUPPLIER BILL")
    "ORDER" -> ActStyle(Icons.Filled.LocalShipping, Color(0xFF283593), "WEBSITE ORDER")
    "STAFF" -> ActStyle(Icons.Filled.Person, Color(0xFF6A1B9A), "STAFF")
    "TASK" -> ActStyle(Icons.Filled.Checklist, Color(0xFF546E7A), "TASK")
    else -> ActStyle(Icons.Filled.Inventory2, Color(0xFF111111), "PRODUCT CHANGE")
}

/** Local midnight of the day that contains [ms]. */
private fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun shiftDay(ms: Long, days: Int): Long = Calendar.getInstance().apply {
    timeInMillis = ms; add(Calendar.DAY_OF_MONTH, days)
}.timeInMillis.let { startOfDay(it) }

private fun nextDay(ms: Long): Long = shiftDay(ms, 1)

/** The date picker works in UTC midnight: convert our local day to that and back. */
private fun utcMidnightOf(localMs: Long): Long {
    val l = Calendar.getInstance().apply { timeInMillis = localMs }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(l.get(Calendar.YEAR), l.get(Calendar.MONTH), l.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
    }.timeInMillis
}

private fun localDayOf(utcMs: Long): Long {
    val u = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMs }
    return Calendar.getInstance().apply {
        set(u.get(Calendar.YEAR), u.get(Calendar.MONTH), u.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
