package com.shivtej.owner.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.*
import kotlinx.coroutines.launch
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

@Composable
private fun PvCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = PvGrey)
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

    var status by remember(o.id) { mutableStateOf(o.orderStatus) }
    var courier by remember(o.id) { mutableStateOf(o.courier) }
    var tracking by remember(o.id) { mutableStateOf(o.trackingNo) }
    var shipping by remember(o.id) { mutableStateOf(if (o.shipping == 0.0) "" else o.shipping.toString()) }
    val items = remember(o.itemsJson, products) { parseOrderItems(o.itemsJson, products) }
    val fmt = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }

    val name = custField(o.customerJson, "name").ifBlank { "Customer" }
    val mobile = custField(o.customerJson, "mobile", "phone")
    val address = custField(o.customerJson, "address", "addr")
    val city = custField(o.customerJson, "city")
    val state = custField(o.customerJson, "state")
    val pin = custField(o.customerJson, "pincode", "pin")
    val choice = try { JSONObject(o.customerJson).optJSONObject("courier_choice") } catch (e: Exception) { null }

    val scheme = MaterialTheme.colorScheme.copy(
        primary = PvPurple, onPrimary = Color.White, secondary = PvPurple,
        secondaryContainer = PvPurpleSoft, onSecondaryContainer = PvPurple,
        outline = Color(0xFFCFD4E0)
    )
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        Column(Modifier.fillMaxSize().background(PvBg).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Order ${o.id}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = PvInk,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(fmt.format(Date(o.createdAt)), fontSize = 12.sp, color = PvGrey)
                }
                Text(o.orderStatus.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = PvPurple,
                    modifier = Modifier.background(PvPurpleSoft, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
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

            PvCard("Status") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ORDER_STATUSES.forEach { s ->
                        FilterChip(selected = status == s, onClick = { status = s }, label = { Text(s) })
                    }
                }
                Text("Confirming an order removes its items from stock once. Cancelling a confirmed order puts them back.",
                    fontSize = 11.sp, color = PvGrey, modifier = Modifier.padding(top = 6.dp))
            }

            PvCard("Shipping") {
                OutlinedTextField(courier, { courier = it }, label = { Text("Courier") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(tracking, { tracking = it }, label = { Text("Tracking number") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                OutlinedTextField(shipping, { shipping = it }, label = { Text("Shipping charge") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Text("Ship with Shiprocket", fontWeight = FontWeight.Bold)
                ShipmentSection(app, o.id, o.orderStatus, o.trackingNo, o.courier,
                    choice?.optString("name").orEmpty(), choice?.optDouble("rate", 0.0) ?: 0.0) { awb, courierName, pickup ->
                    val newStatus = if (pickup) "Shipped" else status
                    status = newStatus
                    if (awb.isNotBlank()) tracking = awb
                    if (courierName.isNotBlank()) courier = courierName
                    // Save at once, so the order knows it is booked and the button stops offering a second booking.
                    scope.launch {
                        app.repo.updateOrder(o.id, newStatus, awb.ifBlank { tracking }, courierName.ifBlank { courier },
                            shipping.toDoubleOrNull() ?: 0.0)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    scope.launch {
                        app.repo.updateOrder(o.id, status, tracking.trim(), courier.trim(), shipping.toDoubleOrNull() ?: 0.0)
                        toast(ctx, "Order updated")
                        nav.back()
                    }
                },
                modifier = Modifier.fillMaxWidth().height(54.dp)
            ) { Text("Save order") }
            Spacer(Modifier.height(32.dp))
        }
    }
}
