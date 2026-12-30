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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.ActivityRow
import com.shivtej.owner.util.DayBox
import com.shivtej.owner.util.DayGroups
import com.shivtej.owner.util.DaySize
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Day activity: everything that changed in the app on one day (read only), one box for each article. Nothing here is ever deleted. */
@Composable
fun DayActivityScreen(app: App, nav: Nav) {
    var filter by remember { mutableStateOf<String?>(null) }   // tapped card: only that kind of line
    var open by remember { mutableStateOf<String?>(null) }   // tapped box: everything inside it
    var mode by remember { mutableStateOf(DayMode.SINGLE) }   // single day, a custom range of dates, or all data
    var day by remember { mutableLongStateOf(startOfDay(System.currentTimeMillis())) }   // the day, in single-day mode
    var rangeFrom by remember { mutableLongStateOf(startOfDay(System.currentTimeMillis())) }   // custom range: first day
    var rangeTo by remember { mutableLongStateOf(startOfDay(System.currentTimeMillis())) }     // custom range: last day
    var picking by remember { mutableStateOf(false) }
    var pickingRange by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }   // search box: shows only the boxes whose text has every word typed
    val stockTick by app.repo.stockLog.collectAsStateWithLifecycle(emptyList())
    val changeTick by app.repo.changeLog.collectAsStateWithLifecycle(emptyList())
    val billTick by app.repo.bills.collectAsStateWithLifecycle(emptyList())
    var rows by remember { mutableStateOf<List<ActivityRow>>(emptyList()) }
    val boxes = remember(rows) { DayGroups.boxes(rows) }
    var loaded by remember { mutableStateOf(false) }
    // reloads for the chosen day, and again whenever a stock, bill or change is saved while the screen is open
    // the period shown: one day, the custom range (first day to last day), or everything (from the first ever to the far future)
    val fromMs = when (mode) { DayMode.SINGLE -> day; DayMode.RANGE -> rangeFrom; DayMode.ALL -> 0L }
    val toMs = when (mode) { DayMode.SINGLE -> nextDay(day); DayMode.RANGE -> nextDay(rangeTo); DayMode.ALL -> Long.MAX_VALUE }
    LaunchedEffect(mode, fromMs, toMs, stockTick.size, stockTick.firstOrNull()?.opId, changeTick.size, changeTick.firstOrNull()?.id, billTick.size) {
        rows = app.repo.activityBetween(fromMs, toMs)
        loaded = true
    }
    LaunchedEffect(mode, fromMs, toMs) { open = null }      // another period starts with closed boxes
    val today = startOfDay(System.currentTimeMillis())
    val dayFmt = remember { SimpleDateFormat("EEE, dd MMM yyyy", Locale.ENGLISH) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        val shortFmt = remember { SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (mode == DayMode.SINGLE) IconButton(onClick = { day = shiftDay(day, -1) }) { Icon(Icons.Filled.ChevronLeft, "Previous day") }
            else Spacer(Modifier.width(48.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val caption = when (mode) {
                    DayMode.SINGLE -> dayFmt.format(Date(day))
                    DayMode.RANGE -> if (rangeFrom == rangeTo) dayFmt.format(Date(rangeFrom))
                        else "${shortFmt.format(Date(rangeFrom))} to ${shortFmt.format(Date(rangeTo))}"
                    DayMode.ALL -> "All days"
                }
                Text(caption, fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
                if (mode == DayMode.SINGLE && day == today) Text("TODAY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = GreenOk)
            }
            if (mode == DayMode.SINGLE) IconButton(onClick = { day = shiftDay(day, 1) }, enabled = day < today) { Icon(Icons.Filled.ChevronRight, "Next day") }
            else Spacer(Modifier.width(48.dp))
            if (mode == DayMode.ALL) Spacer(Modifier.width(48.dp))
            else IconButton(onClick = { if (mode == DayMode.RANGE) pickingRange = true else picking = true }) {
                Icon(Icons.Filled.CalendarMonth, "Pick a date")
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = mode == DayMode.SINGLE, onClick = { mode = DayMode.SINGLE }, label = { Text("Single day") })
            FilterChip(selected = mode == DayMode.RANGE, onClick = { mode = DayMode.RANGE; pickingRange = true }, label = { Text("Custom range") })
            FilterChip(selected = mode == DayMode.ALL, onClick = { mode = DayMode.ALL }, label = { Text("All data") })
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            fun tap(k: String) { filter = if (filter == k) null else k }
            SummaryCard("Stock added", rows.filter { it.kind == "STOCK_ADD" }.sumOf { it.pieces }, GreenOk, Modifier.weight(1f), filter == "ADD") { tap("ADD") }
            SummaryCard("Stock removed", -rows.filter { it.kind == "STOCK_REMOVE" }.sumOf { it.pieces }, Color(0xFFE65100), Modifier.weight(1f), filter == "REMOVE") { tap("REMOVE") }
            SummaryCard("Bills", rows.count { it.kind == "BILL" }, Color(0xFF1565C0), Modifier.weight(1f), filter == "BILL") { tap("BILL") }
            SummaryCard("Deleted", rows.count { kindOf(it.kind) == "DELETE" }, RedOut, Modifier.weight(1f), filter == "DELETE") { tap("DELETE") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Search article, colour, size, bill no.", fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear search") }
            }
        )
        Spacer(Modifier.height(6.dp))

        if (filter != null) Text("Showing only: " + mapOf("ADD" to "Stock added", "REMOVE" to "Stock removed", "BILL" to "Bills (created, edited, restored)",
            "DELETE" to "Deleted")[filter] + " · tap the card again to see all", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (loaded && rows.isEmpty()) EmptyState(if (mode == DayMode.SINGLE) "Nothing changed on this day." else "Nothing changed in this period.")
        val shown = boxes.filter { (filter == null || kindOf(it.kind) == filter) && matchesSearch(it, query) }
        if (loaded && rows.isNotEmpty() && shown.isEmpty()) EmptyState("No line matches \"${query.trim()}\" on this day.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown) { b ->
                DayBoxCard(b, b.key == open, nav) { open = if (open == b.key) null else b.key }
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

    if (pickingRange) {
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = utcMidnightOf(rangeFrom),
            initialSelectedEndDateMillis = utcMidnightOf(rangeTo)
        )
        DatePickerDialog(
            onDismissRequest = { pickingRange = false },
            confirmButton = {
                TextButton(onClick = {
                    // one date picked = that single day; two = the range from the first to the last
                    state.selectedStartDateMillis?.let { s ->
                        rangeFrom = localDayOf(s)
                        rangeTo = localDayOf(state.selectedEndDateMillis ?: s)
                        mode = DayMode.RANGE
                    }
                    pickingRange = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickingRange = false }) { Text("Cancel") } }
        ) { DateRangePicker(state = state, showModeToggle = false, title = { Text("Select date range") }) }
    }
}

/** Which period the Day activity shows: one day, a custom range of dates, or all data. */
private enum class DayMode { SINGLE, RANGE, ALL }

/** True when every word typed in the search box is found somewhere in the box (any case). Empty search = all boxes. */
private fun matchesSearch(b: DayBox, query: String): Boolean {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val text = buildString {
        append(b.title).append(' ').append(b.detail).append(' ').append(activityStyle(b.kind).label).append(' ')
        b.notes.forEach { append(it).append(' ') }
        b.parts.forEach { p ->
            append(p.name).append(' ')
            p.sizes.forEach { z -> append(z.article).append(' ').append(z.colour).append(' ').append(z.size).append(' ') }
        }
        b.rows.forEach { r ->
            append(r.title).append(' ').append(r.detail).append(' ').append(r.billId).append(' ')
            append(r.article).append(' ').append(r.colour).append(' ').append(r.size).append(' ').append(r.why).append(' ')
        }
    }.lowercase()
    return words.all { text.contains(it) }
}

private fun kindOf(k: String): String = when (k) {
    "STOCK_ADD" -> "ADD"; "STOCK_REMOVE" -> "REMOVE"
    "BILL", "BILL_EDIT", "BILL_RESTORE" -> "BILL"
    "BILL_DELETE", "PRODUCT_DELETE" -> "DELETE"
    else -> "OTHER"
}

/** Everything inside a tapped box: every size with its pieces, every change with its time, and the buttons. */
@Composable
private fun DayBoxDetails(b: DayBox, nav: Nav) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val col = activityStyle(b.kind).color
    val timeFmt = remember { SimpleDateFormat("hh:mm a", Locale.ENGLISH) }
    if (b.sizes > 1) b.parts.forEach { p ->
        HorizontalDivider(Modifier.padding(top = 8.dp, bottom = 6.dp))
        Row(Modifier.padding(bottom = 4.dp)) {
            Text(p.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("${DayGroups.signed(p.pieces)} pcs", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        p.sizes.chunked(4).forEach { line ->
            Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                line.forEach { z -> SizeCell(z, col, Modifier.weight(1f)) { nav.go(Route.ItemSales(z.article, z.colour, z.size, z.pid)) } }
                repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    if (b.sizes > 1) Text("Tap a size to see its sales", fontSize = 12.sp, color = grey)
    // the same size changed more than once, or several changes of one article: each with its own time
    val times = b.rows.map { it.at }.distinct().size
    if (b.parts.isEmpty() && b.rows.size > 1) b.rows.forEach { Text("${timeFmt.format(Date(it.at))} · ${it.title}", fontSize = 12.sp, color = grey) }
    else if (times > 1 && b.rows.size <= 15) b.rows.forEach { r ->
        Text("${timeFmt.format(Date(r.at))} · ${if (b.sizes > 1) "${r.colour} ${r.size} · " else ""}${DayGroups.signed(r.pieces)} · now ${r.after ?: "-"} · ${r.why}",
            fontSize = 12.sp, color = grey)
    }
    else if (times > 1) Text("From ${timeFmt.format(Date(b.rows.minOf { it.at }))} to ${timeFmt.format(Date(b.at))}", fontSize = 12.sp, color = grey)
    b.notes.forEach { Text(it, fontSize = 12.sp, color = grey) }

    val r = b.rows[0]
    FlowRowWrap {
        if (b.billId.isNotBlank()) Button(onClick = { nav.go(Route.Receipt(b.billId, if (b.sizes == 1) "${r.article}|${r.colour}|${r.size}" else "")) }) {
            Text("Open bill (edit, print, delete there)")
        }
        if (b.sizes == 1) OutlinedButton(onClick = { nav.go(Route.ItemSales(r.article, r.colour, r.size, r.pid)) }) { Text("Sales of this size") }
        if (b.sizes > 0) OutlinedButton(onClick = { nav.go(Route.ItemHistory) }) { Text("Item history") }
        if (b.billId.isBlank() && b.sizes == 0 && b.rows.size == 1) Text("No more details for this line.", fontSize = 12.sp, color = grey)
    }
}

/** One size of a box: its pieces and the stock after the change. Tap = the sales of this size. */
@Composable
private fun SizeCell(z: DaySize, color: Color, modifier: Modifier, onClick: () -> Unit) {
    OutlinedCard(modifier.clickable { onClick() }, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(z.size, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1)
            Text(DayGroups.signed(z.pieces), fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, color = color)
            Text("now ${z.after ?: "-"}", fontSize = 10.5.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowWrap(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun SummaryCard(label: String, count: Int, color: Color, modifier: Modifier, selected: Boolean, onClick: () -> Unit) {
    Column(modifier.background(color.copy(alpha = if (selected) 0.30f else 0.12f), RoundedCornerShape(8.dp)).clickable { onClick() }
        .padding(vertical = 8.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$count", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = color)
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/** One box. Closed: the article, its colours with their sizes ("MOUSE · Size 7 to 10") and pieces. Open: everything inside it. */
@Composable
private fun DayBoxCard(b: DayBox, open: Boolean, nav: Nav, onClick: () -> Unit) {
    val st = activityStyle(b.kind)
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val timeFmt = remember { SimpleDateFormat("hh:mm a", Locale.ENGLISH) }
    OutlinedCard(Modifier.fillMaxWidth().clickable { onClick() },
        border = BorderStroke(if (open) 2.dp else 1.dp, if (open) st.color else MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
            Icon(st.icon, contentDescription = null, tint = st.color, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row {
                    Text(st.label, color = st.color, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                    Text(timeFmt.format(Date(b.at)), fontSize = 11.sp, lineHeight = 18.sp, color = grey)
                }
                Row {
                    Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
                    if (b.parts.size > 1) Text("${DayGroups.signed(b.pieces)} pcs", fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 21.sp, color = st.color)
                }
                if (b.parts.size > 1 && !open) {
                    b.parts.take(5).forEach { p ->
                        Row {
                            Text(p.text, fontSize = 12.5.sp, lineHeight = 19.sp, modifier = Modifier.weight(1f))
                            Text(DayGroups.signed(p.pieces), fontWeight = FontWeight.Bold, fontSize = 12.5.sp, lineHeight = 19.sp)
                        }
                    }
                    if (b.parts.size > 5) Text("+${b.parts.size - 5} more", fontSize = 12.sp, lineHeight = 18.sp, color = grey)
                }
                if (b.detail.isNotBlank() || b.rows.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(b.detail, fontSize = 12.sp, lineHeight = 18.sp, color = grey, modifier = Modifier.weight(1f))
                    if (b.rows.size > 1) Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Close" else "Open", tint = grey, modifier = Modifier.size(20.dp))
                }
                if (open) DayBoxDetails(b, nav)
            }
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
