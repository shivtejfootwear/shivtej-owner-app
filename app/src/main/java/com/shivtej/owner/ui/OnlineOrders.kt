@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val DbPurple = Color(0xFF4A3FC7)
private val DbPurpleSoft = Color(0xFFE8E6FF)
private val DbBg = Color(0xFFF5F6FA)
private val DbGrey = Color(0xFF6B7280)
private val DbInk = Color(0xFF1C1F26)
private val DbRed = Color(0xFFC62828)
private val DbBlue = Color(0xFF1565C0)

private const val DAY = 86_400_000L

private fun dayStart(ms: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ms
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayEnd(ms: Long): Long = dayStart(ms) + DAY - 1

private fun pillColors(status: String): Pair<Color, Color> = when (status) {
    "Cancelled", "Returned" -> Color(0xFFFDECEA) to Color(0xFFB42318)
    "Delivered" -> Color(0xFFE6F4EC) to Color(0xFF2F7D55)
    "Shipped" -> Color(0xFFFFF1D6) to Color(0xFF8A5200)
    "Packed" -> DbPurpleSoft to DbPurple
    else -> Color(0xFFE8F0FE) to DbBlue
}

/**
 * Online Orders with the sales dashboard on top (approved preview, option 2):
 * period chips, stats, day-by-day bars, status counts (All first), a test-orders switch, and the order list below.
 * The period changes the stats and bars. The list shows orders of all dates, filtered by status and search.
 */
@Composable
fun OnlineOrdersScreen(app: App, nav: Nav) {
    val ctx = LocalContext.current
    val orders by app.repo.orders.collectAsStateWithLifecycle(emptyList())
    val now = System.currentTimeMillis()
    var period by remember { mutableStateOf("7") }            // "7", "15", "30", "90", "180" or "custom"
    var customFrom by remember { mutableStateOf(now - 6 * DAY) }
    var customTo by remember { mutableStateOf(now) }
    var pickFrom by remember { mutableStateOf(false) }
    var pickTo by remember { mutableStateOf(false) }
    var statusFilter by remember { mutableStateOf("All") }
    var query by remember { mutableStateOf("") }
    var includeTest by remember { mutableStateOf(true) }
    val testIds = app.prefs.testOrderIds()
    val dayFmt = remember { SimpleDateFormat("dd MMM", Locale.getDefault()) }
    val dayYear = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }

    // ---- the period
    val days = when (period) { "7" -> 7; "15" -> 15; "30" -> 30; "90" -> 90; "180" -> 180; else -> 0 }
    val fromMs = if (period == "custom") dayStart(customFrom) else dayStart(now) - (days - 1) * DAY
    val toMs = if (period == "custom") dayEnd(customTo) else now
    val spanDays = ((dayStart(toMs) - dayStart(fromMs)) / DAY + 1).toInt().coerceAtLeast(1)

    fun visible(o: OrderE) = includeTest || !testIds.contains(o.id)
    val periodOrders = orders.filter { it.createdAt in fromMs..toMs && visible(it) }
    val active = periodOrders.filter { it.orderStatus != "Cancelled" }
    val sales = active.sumOf { it.total }
    val cancelledCount = periodOrders.count { it.orderStatus == "Cancelled" }
    val average = if (active.isEmpty()) 0.0 else sales / active.size

    // ---- bars: one per day up to 15 days, then bigger steps so there are never more than about 30 bars
    var bucket = when { spanDays <= 15 -> 1; spanDays <= 31 -> 3; else -> 7 }
    if ((spanDays + bucket - 1) / bucket > 30) bucket = (spanDays + 29) / 30
    val bars = (0 until (spanDays + bucket - 1) / bucket).map { i ->
        val bStart = dayStart(fromMs) + i * bucket * DAY
        val bEnd = minOf(toMs, bStart + bucket * DAY - 1)
        val value = active.filter { it.createdAt in bStart..bEnd }.sumOf { it.total }
        Triple(bStart, value, dayFmt.format(bStart))
    }
    val maxBar = bars.maxOfOrNull { it.second } ?: 0.0

    // ---- status counts in the period
    fun countOf(s: String) = if (s == "All") periodOrders.size else periodOrders.count { it.orderStatus == s }
    val statusChips = listOf("All") + ORDER_STATUSES

    // ---- list below the dashboard
    // the list follows the chosen period too: 7 days shows only the orders of the last 7 days
    val shown = periodOrders.filter { o ->
        (statusFilter == "All" || o.orderStatus == statusFilter) &&
            (query.isBlank() || o.id.contains(query, true) || custField(o.customerJson, "name").contains(query, true) ||
                custField(o.customerJson, "mobile", "phone").contains(query, true))
    }.sortedByDescending { it.createdAt }

    val periodLabel = if (period == "custom") "${dayYear.format(customFrom)} – ${dayYear.format(customTo)}"
        else "${dayYear.format(fromMs)} – ${dayYear.format(now)}"

    // ---- custom period: two date pickers, from and to
    if (pickFrom) {
        val st = rememberDatePickerState(initialSelectedDateMillis = customFrom)
        DatePickerDialog(
            onDismissRequest = { pickFrom = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { customFrom = it }
                    pickFrom = false
                    pickTo = true
                }) { Text("Next") }
            }
        ) { DatePicker(state = st) }
    }
    if (pickTo) {
        val st = rememberDatePickerState(initialSelectedDateMillis = customTo)
        DatePickerDialog(
            onDismissRequest = { pickTo = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { customTo = it }
                    pickTo = false
                    if (customTo < customFrom) customFrom = customTo
                    period = "custom"
                }) { Text("Done") }
            }
        ) { DatePicker(state = st) }
    }

    Column(Modifier.fillMaxSize().background(DbBg).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        // ---- period chips
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("7 days", period == "7") { period = "7" }
            Chip("15 days", period == "15") { period = "15" }
            Chip("1 month", period == "30") { period = "30" }
            Chip("3 months", period == "90") { period = "90" }
            Chip("6 months", period == "180") { period = "180" }
            Chip("Custom", period == "custom") { pickFrom = true }
        }
        Text(periodLabel, fontSize = 11.sp, color = DbGrey, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))

        // ---- stats
        DbCard("Sales in this period") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DbStat("${periodOrders.size}", "Orders", Modifier.weight(1f))
                DbStat(money(app, sales), "Sales (not cancelled)", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DbStat("$cancelledCount", "Cancelled", Modifier.weight(1f))
                DbStat(money(app, average), "Average order", Modifier.weight(1f))
            }
        }

        // ---- day by day bars
        DbCard("Day by day") {
            Row(Modifier.fillMaxWidth().height(80.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                bars.forEach { (_, value, label) ->
                    val h = if (maxBar <= 0.0 || value <= 0.0) 2.dp else (60.0 * value / maxBar).dp.coerceAtLeast(3.dp)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().height(h).background(DbPurple, RoundedCornerShape(3.dp)))
                        Text(label, fontSize = 8.sp, color = DbGrey, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }

        // ---- status counts (All first)
        DbCard("Status in this period") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                statusChips.forEach { s ->
                    Chip("$s ${countOf(s)}", statusFilter == s) { statusFilter = s }
                }
            }
        }

        // ---- test orders switch
        DbCard("Test orders") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Include test orders", modifier = Modifier.weight(1f), fontSize = 13.sp)
                Switch(checked = includeTest, onCheckedChange = { includeTest = it })
            }
        }

        // ---- the order list
        SearchField(query, { query = it }, "Search order ID, customer, mobile", Modifier.padding(bottom = 6.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("ORDERS", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = DbInk, modifier = Modifier.weight(1f))
            Text("${shown.size} in this period", fontSize = 11.sp, color = DbGrey)
        }
        if (shown.isEmpty()) EmptyState(
            if (orders.isEmpty()) "No website orders yet. They appear here after the website saves orders to the database."
            else "No orders in this period."
        )
        shown.forEach { o ->
            val cancelled = o.orderStatus == "Cancelled"
            val name = custField(o.customerJson, "name").ifBlank { "Customer" }
            val mobile = custField(o.customerJson, "mobile", "phone")
            val isTest = testIds.contains(o.id)
            val (pillBg, pillFg) = pillColors(o.orderStatus)
            androidx.compose.material3.Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { nav.go(Route.OrderDetail(o.id)) },
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = if (cancelled) Color(0xFFFFFAFA) else Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(if (cancelled) DbRed else DbBlue))
                    Column(Modifier.weight(1f).padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("#${o.id}", fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                            Text(money(app, o.total), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                color = if (cancelled) DbRed else DbInk,
                                textDecoration = if (cancelled) TextDecoration.LineThrough else null)
                        }
                        Text(
                            name + if (mobile.isNotBlank()) " · $mobile" else "",
                            fontSize = 11.sp, color = DbGrey, maxLines = 1
                        )
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(timeFmt.format(java.util.Date(o.createdAt)), fontSize = 10.sp, color = DbGrey, modifier = Modifier.weight(1f))
                            if (isTest) Text("TEST", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A5200),
                                modifier = Modifier.padding(end = 6.dp).background(Color(0xFFFFF1D6), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                            Text(o.orderStatus.uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = pillFg,
                                modifier = Modifier.background(pillBg, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DbCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(title.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = DbGrey)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun DbStat(value: String, label: String, modifier: Modifier) {
    Column(modifier.background(Color(0xFFF7F8FB), RoundedCornerShape(10.dp)).padding(8.dp)) {
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = DbInk, maxLines = 1)
        Text(label, fontSize = 10.sp, color = DbGrey, maxLines = 1)
    }
}
