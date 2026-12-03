package com.shivtej.owner.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Order screen in the layout of the approved preview: white rounded cards on a light grey page, purple accents.
private val PvPurple = Color(0xFF4A3FC7)
private val PvPurpleSoft = Color(0xFFE8E6FF)
private val PvBg = Color(0xFFF5F6FA)
private val PvGrey = Color(0xFF6B7280)
private val PvInk = Color(0xFF1C1F26)
private val PvRed = Color(0xFFC62828)

/** The order's journey. Each step is set by the server (booking, courier pickup, delivery), never by hand. */
private val JOURNEY = listOf("New", "Confirmed", "Packed", "Shipped", "Delivered")

private data class Scan(val date: String, val status: String, val activity: String, val location: String)

private fun parseScans(json: String): List<Scan> = try {
    val a = JSONArray(json)
    (0 until a.length()).map { i ->
        val x = a.getJSONObject(i)
        Scan(x.optString("date"), x.optString("status"), x.optString("activity"), x.optString("location"))
    }
} catch (e: Exception) { emptyList() }

@Composable
private fun PvCard(title: String, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = PvGrey, modifier = Modifier.weight(1f))
                if (trailing != null) trailing()
            }
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
fun OrderDetailScreen(app: App, nav: Nav, id: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val orders by app.repo.orders.collectAsStateWithLifecycle(emptyList())
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val o = orders.firstOrNull { it.id == id }
    if (o == null) { EmptyState("Order not found."); return }

    var askCancel by remember(o.id) { mutableStateOf(false) }
    var refreshing by remember(o.id) { mutableStateOf(false) }
    var refreshNote by remember(o.id) { mutableStateOf("") }
    var testOn by remember(o.id) { mutableStateOf(app.prefs.testOrderIds().contains(o.id)) }
    val items = remember(o.itemsJson, products) { parseOrderItems(o.itemsJson, products) }
    val scans = remember(o.shipmentScans) { parseScans(o.shipmentScans) }
    val fmt = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }

    val name = custField(o.customerJson, "name").ifBlank { "Customer" }
    val mobile = custField(o.customerJson, "mobile", "phone")
    val address = custField(o.customerJson, "address", "addr")
    val city = custField(o.customerJson, "city")
    val state = custField(o.customerJson, "state")
    val pin = custField(o.customerJson, "pincode", "pin")
    val choice = try { JSONObject(o.customerJson).optJSONObject("courier_choice") } catch (e: Exception) { null }
    val cancelled = o.orderStatus == "Cancelled"
    val canCancel = !cancelled && o.orderStatus != "Delivered" && o.orderStatus != "Returned" && o.orderStatus != "Exchanged"
    // the current city is the place of the newest scan that has one
    val currentCity = scans.firstOrNull { it.location.isNotBlank() }?.location.orEmpty()

    val scheme = MaterialTheme.colorScheme.copy(
        primary = PvPurple, onPrimary = Color.White, secondary = PvPurple,
        secondaryContainer = PvPurpleSoft, onSecondaryContainer = PvPurple,
        outline = Color(0xFFCFD4E0)
    )

    if (askCancel) {
        AlertDialog(
            onDismissRequest = { askCancel = false },
            title = { Text("Cancel this order?") },
            text = { Text("The items go back to stock. The refund is done by hand in the Razorpay dashboard.") },
            confirmButton = {
                TextButton(onClick = {
                    askCancel = false
                    scope.launch {
                        app.repo.updateOrder(o.id, "Cancelled", o.trackingNo, o.courier, o.shipping)
                        toast(ctx, "Order cancelled")
                    }
                }) { Text("Yes, cancel", color = PvRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { askCancel = false }) { Text("No") } }
        )
    }

    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        Column(Modifier.fillMaxSize().background(PvBg).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Order ${o.id}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = PvInk,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(fmt.format(Date(o.createdAt)), fontSize = 12.sp, color = PvGrey)
                }
                Text(o.orderStatus.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = if (cancelled) PvRed else PvPurple,
                    modifier = Modifier.background(if (cancelled) Color(0xFFFDECEA) else PvPurpleSoft, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp))
            }
            Spacer(Modifier.height(12.dp))

            PvCard("Customer") {
                Text(name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (mobile.isNotBlank()) Text(mobile, fontSize = 13.sp, color = PvGrey)
                if (address.isNotBlank()) Text(address, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Text("City: ${city.ifBlank { "-" }} · State: ${state.ifBlank { "-" }} · PIN: ${pin.ifBlank { "-" }}", fontSize = 13.sp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mobile.isNotBlank()) {
                        OutlinedButton(onClick = {
                            ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$mobile")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("Call") }
                        OutlinedButton(onClick = {
                            val digits = mobile.filter { it.isDigit() }.takeLast(10)
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/91$digits")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("WhatsApp") }
                    }
                    if (address.isNotBlank()) {
                        OutlinedButton(onClick = {
                            val q = Uri.encode("$address $city $state $pin")
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("Map") }
                    }
                }
            }

            PvCard("Items") {
                if (items.isEmpty()) Text("No item details.", color = PvGrey)
                items.forEach { it ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(it.name, fontWeight = FontWeight.SemiBold)
                            Text("${it.article} · ${it.colour} / Size ${it.size} · Qty ${it.qty}", fontSize = 12.sp, color = PvGrey)
                        }
                        Text(money(app, it.price * it.qty))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row { Text("Subtotal", Modifier.weight(1f)); Text(money(app, o.subtotal)) }
                Row { Text("Shipping", Modifier.weight(1f)); Text(money(app, o.shipping)) }
                Row { Text("Total", Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(money(app, o.total), fontWeight = FontWeight.Bold) }
                Text("Payment: ${o.paymentStatus.ifBlank { "-" }}", fontSize = 13.sp, color = PvGrey)
            }

            PvCard("Status", trailing = if (canCancel) ({
                OutlinedButton(
                    onClick = { askCancel = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) { Text("Cancel order", fontSize = 11.sp, color = PvRed) }
            }) else null) {
                if (cancelled) {
                    Text("This order is cancelled. Its items are back in stock.", color = PvRed, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                } else {
                    // one status bar: it moves by itself from the courier's data
                    val idx = JOURNEY.indexOf(o.orderStatus)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        JOURNEY.forEachIndexed { i, step ->
                            val done = idx >= i
                            val now = idx == i
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.size(if (now) 26.dp else 22.dp).background(if (done) PvPurple else Color(0xFFE3E6EE), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(if (done) "✓" else "", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(step, fontSize = 10.sp, textAlign = TextAlign.Center,
                                    fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                                    color = if (done) PvInk else PvGrey, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                    Text("Moves by itself: Packed when the courier is booked, Shipped at the courier's pickup, Delivered when delivered.",
                        fontSize = 11.sp, color = PvGrey, modifier = Modifier.padding(top = 8.dp))
                }
            }

            PvCard("Shipping") {
                if (o.trackingNo.isNotBlank()) {
                    Row { Text("Courier", Modifier.weight(1f), color = PvGrey); Text(o.courier.ifBlank { "-" }, fontWeight = FontWeight.SemiBold) }
                    Row { Text("Tracking no.", Modifier.weight(1f), color = PvGrey); Text(o.trackingNo, fontWeight = FontWeight.SemiBold) }
                    Row { Text("Courier status", Modifier.weight(1f), color = PvGrey); Text(o.shipmentStatus.ifBlank { "Waiting for pickup" }, fontWeight = FontWeight.SemiBold) }
                    Column(Modifier.fillMaxWidth()) {
                        Text("Current city", color = PvGrey)
                        Text(currentCity.ifBlank { "-" }, fontWeight = FontWeight.SemiBold)
                    }
                    if (scans.isNotEmpty()) {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text("Tracking steps", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = PvGrey)
                        scans.take(8).forEach { sc ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(sc.status.ifBlank { sc.activity }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                val sub = listOf(sc.location, sc.date.take(16)).filter { it.isNotBlank() }.joinToString(" · ")
                                if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, color = PvGrey)
                            }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                refreshing = true
                                refreshNote = ""
                                try {
                                    val r = withContext(Dispatchers.IO) { refreshTracking(ctx, o.id) }
                                    app.sync.syncNow()
                                    refreshNote = "Updated: " + r.optString("status").ifBlank { "no new scan yet" }
                                } catch (e: Exception) {
                                    refreshNote = "Could not refresh tracking. Check internet and try again."
                                }
                                refreshing = false
                            }
                        },
                        enabled = !refreshing,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) { Text(if (refreshing) "Refreshing..." else "Refresh tracking") }
                    if (refreshNote.isNotBlank()) Text(refreshNote, fontSize = 12.sp, color = PvGrey, modifier = Modifier.padding(top = 4.dp))
                }
                ShipmentSection(app, o.id, o.orderStatus, o.trackingNo, o.courier,
                    choice?.optString("name").orEmpty(), choice?.optDouble("rate", 0.0) ?: 0.0) { awb, courierName, _ ->
                    // booked: the order is Packed now. Shipped comes later from the courier's pickup scan.
                    scope.launch {
                        app.repo.updateOrder(o.id, "Packed", awb.ifBlank { o.trackingNo }, courierName.ifBlank { o.courier }, o.shipping)
                    }
                }
            }

            PvCard("Test order") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mark as test order (hidden when \"Include test orders\" is off on Online Orders)", fontSize = 12.sp,
                        color = PvGrey, modifier = Modifier.weight(1f))
                    Switch(checked = testOn, onCheckedChange = {
                        testOn = it
                        app.prefs.setTestOrder(o.id, it)
                    })
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
