package com.shivtej.owner.ui

import androidx.compose.foundation.layout.*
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
import com.shivtej.owner.data.BillMeta
import com.shivtej.owner.util.DayClose
import com.shivtej.owner.util.DayCloseEntry
import com.shivtej.owner.util.MoneyLine
import com.shivtej.owner.util.Periods
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

private val GREEN = Color(0xFF16A34A)
private val RED = Color(0xFFC62828)

private fun num(s: String): Double = s.toDoubleOrNull() ?: 0.0
private fun txt(v: Double): String = if (v <= 0.0) "" else if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
private fun clean(s: String) = s.filter { it.isDigit() || it == '.' }.take(9)

/** An editable line (name + amount) for staff money or an expense. */
private class EditLine(name: String, amount: String) {
    var name by mutableStateOf(name)
    var amount by mutableStateOf(amount)
}

/**
 * Day close: today's cash and online sale (from bills), money given out (pigmy, staff, expenses),
 * and the cash that should be in the drawer, checked against the cash counted.
 */
@Composable
fun DayCloseScreen(app: App, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bills by app.repo.bills.collectAsStateWithLifecycle(emptyList())
    val pays by app.repo.customerPayments.collectAsStateWithLifecycle(emptyList())
    val staffAll by app.repo.staff.collectAsStateWithLifecycle(emptyList())
    val staffNames = staffAll.filter { it.active }.map { it.name }
    var dayStart by remember { mutableStateOf(Periods.startOfDay(System.currentTimeMillis())) }
    val day = DayClose.dayKey(dayStart)
    val dayEnd = dayStart + 86_400_000L - 1
    val title = remember(dayStart) { SimpleDateFormat("EEE, dd MMM yyyy", Locale.ENGLISH).format(java.util.Date(dayStart)) }

    // ---- what the bills say for this day
    val dayBills = bills.filter { it.createdAt in dayStart..dayEnd }
    val sale = dayBills.sumOf { billPaid(it) }          // money received on today's bills (cash and online together)
    val dayPays = pays.filter { it.paidAt in dayStart..dayEnd && it.status == "OK" }
    val udhaar = dayPays.sumOf { it.amount }
    // returns and exchanges of this day: cash given back leaves the drawer, a difference the customer paid comes in
    val rets by app.repo.returns.collectAsStateWithLifecycle(emptyList())
    val dayRets = rets.filter { it.createdAt in dayStart..dayEnd && it.refType == "BILL" && it.status != "REJECTED" }
    val refunded = dayRets.filter { it.refund > 0.0 && BillMeta.returnMethod(it) == "Cash" }.sumOf { it.refund }
    val exchangeIn = dayRets.sumOf { maxOf(0.0, -it.refund) }

    // ---- what the owner types (loaded again when the date changes)
    val saved = remember(day) { DayClose.get(ctx, day) }
    var online by remember(day) { mutableStateOf(txt(saved?.online ?: 0.0)) }
    var pigmy by remember(day) { mutableStateOf(txt(saved?.pigmy ?: 0.0)) }
    val staffLines = remember(day) { mutableStateListOf<EditLine>().apply { saved?.staff?.forEach { add(EditLine(it.name, txt(it.amount))) } } }
    val expLines = remember(day) { mutableStateListOf<EditLine>().apply { saved?.expenses?.forEach { add(EditLine(it.name, txt(it.amount))) } } }
    var counted by remember(day) { mutableStateOf(saved?.counted?.takeIf { it >= 0 }?.let { txt(it) } ?: "") }
    var busy by remember { mutableStateOf(false) }

    // freight of the transports entered for this day comes in by itself
    val supNames = app.repo.suppliers.collectAsStateWithLifecycle(emptyList()).value.associate { it.id to it.name }
    val freightList = remember(day) { com.shivtej.owner.util.Transport.freightOn(ctx, day) }
    val freight = freightList.sumOf { it.freight }
    val givenOut = num(pigmy) + staffLines.sumOf { num(it.amount) } + expLines.sumOf { num(it.amount) } + freight + refunded
    // Option A: total sale - online typed (PhonePe) - given out = cash that should be in the drawer
    val shouldBe = sale + udhaar + exchangeIn - num(online) - givenOut

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { dayStart = Periods.startOfDay(dayStart - 43_200_000L) }) { Icon(Icons.Filled.ChevronLeft, "Day before") }
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            val today = Periods.startOfDay(System.currentTimeMillis())
            IconButton(enabled = dayStart < today, onClick = { dayStart = Periods.startOfDay(dayStart + 129_600_000L).coerceAtMost(today) }) {
                Icon(Icons.Filled.ChevronRight, "Next day")
            }
        }
        if (saved != null && saved.savedAt > 0) Text("Saved for this day. You can change it and save again.", fontSize = 12.sp, color = GREEN)

        Box2("SALES (from bills)") {
            Line("Total sale · ${dayBills.size} bills", money(app, sale), null, bold = true)
            if (udhaar > 0) Line("Udhaar received", money(app, udhaar), GREEN)
            if (exchangeIn > 0) Line("Exchange difference received · auto", money(app, exchangeIn), GREEN)
        }

        Box2("CASH GIVEN OUT") {
            AmountRow("Pigmy", pigmy) { pigmy = clean(it) }
            Text("Staff", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            staffLines.forEachIndexed { i, l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    var open by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(l.name.ifBlank { "Choose staff" }, maxLines = 1, modifier = Modifier.weight(1f))
                            Icon(Icons.Filled.ArrowDropDown, null)
                        }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            if (staffNames.isEmpty()) DropdownMenuItem(text = { Text("No staff yet - add them in Staff") }, onClick = { open = false })
                            staffNames.forEach { n -> DropdownMenuItem(text = { Text(n) }, onClick = { l.name = n; open = false }) }
                        }
                    }
                    MoneyField(l.amount) { l.amount = clean(it) }
                    IconButton(onClick = { staffLines.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove", tint = RED) }
                }
            }
            OutlinedButton(onClick = { staffLines.add(EditLine("", "")) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add staff payment")
            }
            Text("Other expenses", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            expLines.forEachIndexed { i, l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(l.name, { l.name = it.take(40) }, singleLine = true, label = { Text("Expense") }, modifier = Modifier.weight(1f))
                    MoneyField(l.amount) { l.amount = clean(it) }
                    IconButton(onClick = { expLines.removeAt(i) }) { Icon(Icons.Filled.Close, "Remove", tint = RED) }
                }
            }
            freightList.forEach { t ->
                Line("Freight - ${supNames[t.supplierId] ?: "Supplier"}" + (if (t.transport.isNotBlank()) " (${t.transport})" else "") + " · auto",
                    money(app, t.freight), RED)
            }
            if (refunded > 0) Line("Returns, cash given back · auto", money(app, refunded), RED)
            OutlinedButton(onClick = { expLines.add(EditLine("", "")) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add expense")
            }
            Line("Total given out", money(app, givenOut), RED, bold = true)
        }

        Box2("CASH IN DRAWER") {
            Line("Total sale" + (if (udhaar > 0) " + udhaar" else "") + (if (exchangeIn > 0) " + exchange" else ""), money(app, sale + udhaar + exchangeIn), GREEN)
            AmountRow("- Online received (PhonePe)", online) { online = clean(it) }
            Line("- Given out", money(app, givenOut), RED)
            Line("Should be in drawer", money(app, shouldBe), null, bold = true)
            AmountRow("Cash you counted", counted) { counted = clean(it) }
            if (counted.isNotBlank()) {
                val diff = num(counted) - shouldBe
                val (msg, c) = when {
                    kotlin.math.abs(diff) < 0.5 -> "Cash matches" to GREEN
                    diff < 0 -> "Short by ${money(app, -diff)}" to RED
                    else -> "Extra ${money(app, diff)}" to RED
                }
                Text(msg, color = c, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
            }
            Text("Type the online amount from PhonePe, then the cash you counted.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), onClick = {
            val e = DayCloseEntry(day, 0.0, num(pigmy),
                staffLines.filter { num(it.amount) > 0 }.map { MoneyLine(it.name.ifBlank { "Staff" }, num(it.amount)) },
                expLines.filter { num(it.amount) > 0 }.map { MoneyLine(it.name.ifBlank { "Expense" }, num(it.amount)) },
                if (counted.isBlank()) -1.0 else num(counted), num(online), freight, System.currentTimeMillis(), refunds = refunded)
            busy = true
            scope.launch {
                val online = withContext(Dispatchers.IO) { DayClose.save(app, e) }
                toast(ctx, if (online) "Day close saved" else "Saved on this phone. It goes to the server when internet is back.")
                busy = false
                nav.home()   // after Save, straight back to the home screen
            }
        }) { Text("Save day close") }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun Box2(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun Line(label: String, value: String, color: Color?, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, fontSize = 14.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
        Text(value, fontSize = if (bold) 16.sp else 14.sp, fontWeight = FontWeight.Bold, color = color ?: MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MoneyField(v: String, on: (String) -> Unit) {
    OutlinedTextField(v, on, singleLine = true, label = { Text("₹") }, modifier = Modifier.width(110.dp).padding(start = 6.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

@Composable
private fun AmountRow(label: String, v: String, on: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        MoneyField(v, on)
    }
}
