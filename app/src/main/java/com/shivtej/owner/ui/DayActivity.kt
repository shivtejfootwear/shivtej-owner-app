@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.background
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
fun DayActivityScreen(app: App) {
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
            SummaryCard("Stock added", rows.count { it.kind == "STOCK_ADD" }, GreenOk, Modifier.weight(1f))
            SummaryCard("Stock removed", rows.count { it.kind == "STOCK_REMOVE" }, Color(0xFFE65100), Modifier.weight(1f))
            SummaryCard("Bills", rows.count { it.kind == "BILL" }, Color(0xFF1565C0), Modifier.weight(1f))
            SummaryCard("Deleted", rows.count { it.kind == "BILL_DELETE" || it.kind == "PRODUCT_DELETE" }, RedOut, Modifier.weight(1f))
        }

        if (loaded && rows.isEmpty()) EmptyState("Nothing changed on this day.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rows) { r -> ActivityItem(r) }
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
private fun SummaryCard(label: String, count: Int, color: Color, modifier: Modifier) {
    Column(modifier.background(color.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
        .padding(vertical = 8.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$count", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = color)
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun ActivityItem(r: ActivityRow) {
    val st = activityStyle(r.kind)
    val timeFmt = remember { SimpleDateFormat("hh:mm a", Locale.ENGLISH) }
    OutlinedCard(Modifier.fillMaxWidth()) {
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
