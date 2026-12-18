@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shivtej.owner.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.util.DayClose
import com.shivtej.owner.util.Transport
import com.shivtej.owner.util.TransportEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
private val showFmt = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)
private fun showDay(k: String): String = runCatching { showFmt.format(keyFmt.parse(k)!!) }.getOrDefault(k)
private fun dayMillis(k: String): Long? = runCatching { keyFmt.parse(k)!!.time }.getOrNull()

/** Days from the supplier's bill date to the day the goods came. */
private fun daysTaken(billDate: Long?, received: String): Int? {
    val r = dayMillis(received) ?: return null
    val b = billDate ?: return null
    val d = ((r - com.shivtej.owner.util.Periods.startOfDay(b)) / 86_400_000L).toInt()
    return if (d >= 0) d else null
}

/** All transports (or one supplier's): what came on which day, by which transport, with the bill. */
@Composable
fun TransportScreen(app: App, nav: Nav, supplierId: String = "") {
    val ctx = LocalContext.current
    val suppliers by app.repo.suppliers.collectAsStateWithLifecycle(emptyList())
    val purchases by app.repo.purchases.collectAsStateWithLifecycle(emptyList())
    val list = remember { Transport.all(ctx) }
    var sup by remember { mutableStateOf(supplierId) }
    var monthOnly by remember { mutableStateOf(false) }
    val monthKey = remember { DayClose.dayKey(System.currentTimeMillis()).take(7) }
    val supName = suppliers.associate { it.id to it.name }
    val shown = list.filter { (sup.isEmpty() || it.supplierId == sup) && (!monthOnly || it.receivedOn.startsWith(monthKey)) }
    val thisMonth = list.filter { (sup.isEmpty() || it.supplierId == sup) && it.receivedOn.startsWith(monthKey) }
    val bills = purchases.associateBy { it.id }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(sup.isEmpty(), { sup = "" }, { Text("All suppliers") })
                    suppliers.filter { s -> list.any { it.supplierId == s.id } || s.id == supplierId }.forEach { s ->
                        FilterChip(sup == s.id, { sup = s.id }, { Text(s.name) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!monthOnly, { monthOnly = false }, { Text("All") })
                    FilterChip(monthOnly, { monthOnly = true }, { Text("This month") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Mini("Parcels this month", thisMonth.sumOf { it.parcels }.toString(), Modifier.weight(1f))
                    Mini("Freight this month", moneyG(app, thisMonth.sumOf { it.freight }), Modifier.weight(1f))
                    Mini("Bills this month", moneyG(app, thisMonth.sumOf { t -> bills[t.purchaseId]?.amount ?: 0.0 }), Modifier.weight(1f))
                }
                if (shown.isEmpty()) Text("No transport yet. Tap + Add transport when goods come.", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
            }
            shown.groupBy { it.receivedOn }.forEach { (day, l) ->
                item(key = "d_$day") { Text(showDay(day) + " · received", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
                items(l, key = { it.id }) { t ->
                    val b = bills[t.purchaseId]
                    Card(Modifier.fillMaxWidth().clickable { nav.go(Route.TransportEdit(t.id, t.supplierId, t.purchaseId)) }) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(supName[t.supplierId] ?: "Supplier", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(listOf(t.transport, if (t.lr.isNotBlank()) "LR ${t.lr}" else "").filter { it.isNotBlank() }.joinToString(" · "), fontSize = 13.sp)
                            val days = daysTaken(b?.billDate, t.receivedOn)
                            Text(listOfNotNull(if (t.parcels > 0) "${t.parcels} parcels" else null,
                                if (t.freight > 0) "freight ${moneyG(app, t.freight)}" else null,
                                days?.let { "$it days" }).joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (b != null) Text("Bill ${b.billNo.ifBlank { "-" }} · ${moneyG(app, b.amount)}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            if (t.note.isNotBlank()) Text(t.note, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (b != null && (b.billFile.isNotBlank() || b.billFileUrl.isNotBlank()))
                                    AssistChip(onClick = { openBillFile(ctx, b.billFile, b.billFileUrl) }, label = { Text("Bill") }, leadingIcon = { Icon(Icons.Filled.Description, null) })
                                if (t.lrPhoto.isNotBlank() || t.lrPhotoUrl.isNotBlank())
                                    AssistChip(onClick = { openBillFile(ctx, t.lrPhoto, t.lrPhotoUrl) }, label = { Text("LR") }, leadingIcon = { Icon(Icons.Filled.Image, null) })
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
        ExtendedFloatingActionButton(
            onClick = { nav.go(Route.TransportEdit("", sup, "")) },
            icon = { Icon(Icons.Filled.LocalShipping, null) }, text = { Text("Add transport") },
            containerColor = BrandRed, contentColor = Color.White,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        )
    }
}

@Composable
private fun Mini(title: String, value: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(8.dp)) {
            Text(title, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** Add or change the transport of a purchase bill. Freight goes into the Day close of the received day by itself. */
@Composable
fun TransportEditScreen(app: App, nav: Nav, id: String, supplierId: String, purchaseId: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val suppliers by app.repo.suppliers.collectAsStateWithLifecycle(emptyList())
    val purchases by app.repo.purchases.collectAsStateWithLifecycle(emptyList())
    val old = remember { if (id.isNotBlank()) Transport.get(ctx, id) else Transport.forBill(ctx, purchaseId).takeIf { purchaseId.isNotBlank() } }
    val today = remember { DayClose.dayKey(System.currentTimeMillis()) }
    var sup by remember { mutableStateOf(old?.supplierId ?: supplierId) }
    var bill by remember { mutableStateOf(old?.purchaseId ?: purchaseId) }
    var transport by remember { mutableStateOf(old?.transport ?: "") }
    var lr by remember { mutableStateOf(old?.lr ?: "") }
    var booked by remember { mutableStateOf(old?.bookedOn ?: "") }
    var received by remember { mutableStateOf(old?.receivedOn ?: today) }
    var parcels by remember { mutableStateOf(old?.parcels?.takeIf { it > 0 }?.toString() ?: "") }
    var freight by remember { mutableStateOf(old?.freight?.takeIf { it > 0 }?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var note by remember { mutableStateOf(old?.note ?: "") }
    var photo by remember { mutableStateOf(old?.lrPhoto ?: "") }
    var busy by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val names = remember { Transport.names(ctx) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) com.shivtej.owner.util.Images.importUri(ctx, uri)?.let { photo = it }
    }
    fun pickDay(cur: String, set: (String) -> Unit) {
        val c = Calendar.getInstance().apply { timeInMillis = dayMillis(cur) ?: System.currentTimeMillis() }
        android.app.DatePickerDialog(ctx, { _, y, mo, d ->
            set(DayClose.dayKey(Calendar.getInstance().apply { set(y, mo, d) }.timeInMillis))
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }
    val supBills = purchases.filter { it.supplierId == sup && !it.deleted && it.status != "REJECTED" }.sortedByDescending { it.billDate }.take(30)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (old == null) "Add transport" else "Change transport", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Supplier", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suppliers.filter { it.active || it.id == sup }.forEach { s -> FilterChip(sup == s.id, { sup = s.id; bill = "" }, { Text(s.name) }) }
        }
        if (sup.isNotBlank()) {
            Text("Bill (optional)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(bill.isBlank(), { bill = "" }, { Text("No bill") })
                supBills.forEach { b ->
                    FilterChip(bill == b.id, { bill = b.id }, { Text("${b.billNo.ifBlank { "Bill" }} · ${showFmt.format(java.util.Date(b.billDate))} · ${moneyG(app, b.amount)}", fontSize = 12.sp) })
                }
            }
        }
        OutlinedTextField(transport, { transport = it.uppercase().take(40) }, label = { Text("Transport name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        val sugg = names.filter { transport.isNotBlank() && it.startsWith(transport, true) && !it.equals(transport, true) }.take(4)
        if (sugg.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { sugg.forEach { n -> SuggestionChip({ transport = n }, { Text(n) }) } }
        OutlinedTextField(lr, { lr = it.uppercase().take(30) }, label = { Text("LR / Docket no.") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickDay(booked) { booked = it } }, modifier = Modifier.weight(1f)) {
                Text(if (booked.isBlank()) "Booked on (optional)" else "Booked ${showDay(booked)}", fontSize = 12.sp)
            }
            OutlinedButton(onClick = { pickDay(received) { received = it } }, modifier = Modifier.weight(1f)) {
                Text("Received ${showDay(received)}", fontSize = 12.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(parcels, { parcels = it.filter { c -> c.isDigit() }.take(4) }, label = { Text("Parcels") }, singleLine = true,
                modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(freight, { freight = it.filter { c -> c.isDigit() || c == '.' }.take(8) }, label = { Text("Freight paid ₹") }, singleLine = true,
                modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
        if ((freight.toDoubleOrNull() ?: 0.0) > 0) Text("Freight goes into the Day close of ${showDay(received)} by itself.", fontSize = 11.sp, color = Color(0xFF1F6FEB))
        OutlinedTextField(note, { note = it.take(120) }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pick.launch("image/*") }) { Icon(Icons.Filled.Image, null); Spacer(Modifier.width(6.dp)); Text(if (photo.isBlank()) "LR photo" else "Change LR photo") }
            if (photo.isNotBlank() || (old?.lrPhotoUrl ?: "").isNotBlank())
                TextButton(onClick = { openBillFile(ctx, photo, old?.lrPhotoUrl ?: "") }) { Text("Open") }
        }
        val b = purchases.firstOrNull { it.id == bill }
        daysTaken(b?.billDate, received)?.let { Text("Took $it days (bill ${showFmt.format(java.util.Date(b!!.billDate))} → received ${showDay(received)})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1F6FEB)) }
        Button(enabled = !busy && sup.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BrandRed), onClick = {
                val e = (old ?: TransportEntry()).copy(supplierId = sup, purchaseId = bill, transport = transport.trim(), lr = lr.trim(),
                    bookedOn = booked, receivedOn = received, parcels = parcels.toIntOrNull() ?: 0, freight = freight.toDoubleOrNull() ?: 0.0,
                    note = note.trim(), lrPhoto = photo, lrPhotoUrl = if (photo != (old?.lrPhoto ?: "")) "" else (old?.lrPhotoUrl ?: ""),
                    savedAt = System.currentTimeMillis())
                busy = true
                scope.launch {
                    val online = withContext(Dispatchers.IO) { Transport.save(app, e) }
                    toast(ctx, if (online) "Transport saved" else "Saved on this phone. It goes to the server when internet is back.")
                    busy = false
                    nav.back()
                }
            }) { Text("Save transport", fontWeight = FontWeight.Bold) }
        if (sup.isBlank()) Text("Choose the supplier first.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        if (old != null) TextButton(onClick = { askDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete transport", color = BrandRed) }
        Spacer(Modifier.height(20.dp))
    }
    if (askDelete && old != null) AlertDialog(
        onDismissRequest = { askDelete = false },
        title = { Text("Delete transport?") },
        text = { Text("This transport entry is removed. Its freight leaves the Day close. The purchase bill stays.") },
        confirmButton = { TextButton(onClick = {
            askDelete = false
            scope.launch {
                withContext(Dispatchers.IO) { Transport.save(app, old.copy(deleted = true, savedAt = System.currentTimeMillis())) }
                toast(ctx, "Transport deleted"); nav.back()
            }
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Cancel") } }
    )
}
