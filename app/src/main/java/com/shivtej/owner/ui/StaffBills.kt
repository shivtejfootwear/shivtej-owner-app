@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.App
import com.shivtej.owner.data.BillItem
import com.shivtej.owner.data.Repo
import com.shivtej.owner.data.codeList
import com.shivtej.owner.data.parseTime
import com.shivtej.owner.net.Api
import com.shivtej.owner.util.StaffRequests
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Staff Bills: the bills managers sent from the Shivtej Managers app, waiting to be made.
 * Tap "Bill" to open one in POS Billing with its items already in - set the customer and rate, then complete it.
 * When completed it disappears here and the manager's list moves up.
 */
private data class SBill(val id: String, val staffName: String, val items: JSONArray, val at: String, val kind: String = "bill")

private val tFmt = DateTimeFormatter.ofPattern("d MMM, h:mm a")
private fun whenText(iso: String): String = try {
    val t = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault())
    val mins = (System.currentTimeMillis() - t.toInstant().toEpochMilli()) / 60_000
    when { mins < 1 -> "just now"; mins < 60 -> "$mins min ago"; mins < 24 * 60 -> "${mins / 60} h ago"; else -> t.format(tFmt) }
} catch (e: Exception) { "" }

/** "Today", "Yesterday" or the date, from the bill's time (phone time zone). */
private fun dayOf(iso: String): String = try {
    val d = OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    when (d) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> d.format(DateTimeFormatter.ofPattern("d MMM yyyy")) }
} catch (e: Exception) { "" }

/** Every piece of a manager's return, one by one, each with its own barcode ("" = not known). */
private fun piecesOf(items: JSONArray): List<BillItem> = (0 until items.length()).mapNotNull { items.optJSONObject(it) }.flatMap { o ->
    val codes = codeList(o.optString("barcode"))
    List(o.optInt("qty", 1).coerceAtLeast(1)) { n ->
        BillItem(o.optString("productId"), o.optString("article"), o.optString("name"), o.optString("colour"), o.optString("size"),
            codes.getOrNull(n) ?: "", 1, 0.0)
    }
}

/** The piece of a manager's return that is open now ([index] of [total]) and the bill it comes back from. */
private class ReturnJob(val b: SBill, val index: Int, val total: Int, val sales: List<Repo.SaleMatch>)
/** What was really saved, shown after a return. */
private class ReturnDone(val sale: Repo.SoldInfo, val r: Repo.Returned, val closed: Boolean, val b: SBill)

@Composable
fun StaffBillsScreen(app: App, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val code = app.prefs.ownerCode
    var bills by remember { mutableStateOf<List<SBill>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf<SBill?>(null) }
    var askRemove by remember { mutableStateOf<SBill?>(null) }
    var soldNote by remember { mutableStateOf<String?>(null) }
    // a manager's customer return: each piece opens on its own one bill; after the last piece the request closes by itself
    var job by remember { mutableStateOf<ReturnJob?>(null) }
    var done by remember { mutableStateOf<ReturnDone?>(null) }
    var noBill by remember { mutableStateOf<Pair<SBill, BillItem>?>(null) }

    fun load(quiet: Boolean = false) {
        if (!quiet) { loading = true; error = null }
        scope.launch {
            try {
                // a request whose pieces were already billed or returned (e.g. scanned in POS) is closed, not shown again
                val got = StaffRequests.load(app)
                if (got.closedNow > 0) toast(ctx, "${got.closedNow} finished request(s) closed automatically")
                val a = got.list
                bills = (0 until a.length()).mapNotNull { i ->
                    val o = a.optJSONObject(i) ?: return@mapNotNull null
                    SBill(o.optString("id"), o.optString("staff_name", "Manager"), o.optJSONArray("items") ?: JSONArray(), o.optString("at"), o.optString("kind", "bill"))
                }
            } catch (e: Exception) {
                val m = e.message.orEmpty()
                if (!quiet) error = when {
                    m.contains("INVALID_OWNER_CODE") -> "Owner code is wrong. Check it in Settings."
                    m.contains("Could not find the function") || m.contains("PGRST202") -> "Run owner_update_17_staff_bills.sql in Supabase first."
                    else -> "Could not load. Check the internet and tap ⟳."
                }
            } finally { loading = false }
        }
    }
    LaunchedEffect(Unit) { load() }
    // keep it fresh while open
    LaunchedEffect(Unit) { while (true) { delay(30_000); load(quiet = true) } }

    fun openInPos(b: SBill) {
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { app.repo.cartLinesFromPending(b.items) }
                val soldText = r.alreadySold.joinToString("\n") { "• ${it.article} ${it.colour}/${it.size} (barcode ${it.code}) → bill ${it.bill}" }
                if (r.lines.isEmpty()) {
                    if (r.alreadySold.isNotEmpty()) {
                        // already billed: this staff bill is closed so it does not stay in the list
                        StaffRequests.close(app, b.id, r.alreadySold.first().billId)
                        soldNote = "All pieces of this bill are already sold:\n$soldText\n\nThis bill will not be made again; it has been closed."
                    }
                    else toast(ctx, "This bill has no items")
                    return@launch
                }
                if (r.alreadySold.isNotEmpty()) android.widget.Toast.makeText(ctx,
                    "Pieces already sold were not added to the bill:\n$soldText", android.widget.Toast.LENGTH_LONG).show()
                app.cart.startFromPending(b.id, r.lines)
                nav.go(Route.Pos)
            } catch (e: Exception) { toast(ctx, e.message ?: "Could not open") }
        }
    }

    /** The request leaves the list and the red number at once; the server and the manager's phone follow. */
    fun closeRequest(b: SBill, ref: String) {
        bills = bills?.filterNot { it.id == b.id }
        app.scope.launch { runCatching { StaffRequests.close(app, b.id, ref) } }
    }

    /** Opens the next piece of this return on its bill (the pieces already returned are skipped). */
    fun openReturn(b: SBill) {
        scope.launch { try {
            val pcs = piecesOf(b.items)
            // a piece that already came back another way (scanned in POS) is not returned twice
            val codes = app.repo.returnedSince(parseTime(b.at)).keys
            val back = app.prefs.returnedPieces(b.id) + pcs.indices.filter { pcs[it].barcode in codes }
            app.prefs.setReturnedPieces(b.id, back)
            val i = pcs.indices.firstOrNull { it !in back }
            if (i == null) { job = null; closeRequest(b, "return"); return@launch }
            val p = pcs[i]
            val sales = withContext(Dispatchers.Default) { app.repo.billsForReturn(p.productId, p.colour, p.size, p.barcode, pcs) }
            if (sales.isEmpty()) { job = null; noBill = b to p } else job = ReturnJob(b, i, pcs.size, sales)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { toast(ctx, e.message ?: "Could not open the return") } }
    }

    fun deleteBill(b: SBill) {
        // gone from the list at once; the server marks it cancelled, so the manager's phone drops it too
        bills = bills?.filterNot { it.id == b.id }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { Api.rpc("owner_staff_bill_delete", JSONObject().put("p_code", code).put("p_id", b.id)) }
                toast(ctx, "Bill removed")
                load(quiet = true)
            } catch (e: Exception) {
                val m = e.message.orEmpty()
                toast(ctx, if (m.contains("PGRST202") || m.contains("Could not find the function")) "Run owner_update_28 SQL first" else "Could not remove, try again")
                load(quiet = true)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Bills and returns sent by managers. A finished one goes away by itself.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            IconButton(onClick = { load() }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(12.dp)) }

        val list = bills
        if (list != null) {
            if (list.isEmpty()) EmptyState("No bills from managers right now.")
            val grouped = list.groupBy { it.staffName }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                grouped.forEach { (staff, items) ->
                    item(key = "h_$staff") {
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFFE65100)), contentAlignment = Alignment.Center) {
                                Text(staff.trim().firstOrNull()?.uppercase() ?: "M", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                            }
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(staff, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                val rets = items.count { it.kind == "return" }; val made = items.size - rets
                                Text(listOfNotNull(if (made > 0) "$made bill(s)" else null, if (rets > 0) "$rets return(s)" else null).joinToString(" · "),
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    items.groupBy { dayOf(it.at) }.forEach { (day, dayBills) ->
                        item(key = "d_${staff}_$day") {
                            Text(day, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BrandRed,
                                modifier = Modifier.padding(top = 6.dp, start = 4.dp))
                        }
                        dayBills.forEachIndexed { idx, b ->
                            item(key = b.id) {
                                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Column(Modifier.padding(10.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF283593)), contentAlignment = Alignment.Center) {
                                                Text("${idx + 1}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            }
                                            val n = (0 until b.items.length()).sumOf { b.items.optJSONObject(it)?.optInt("qty", 0) ?: 0 }
                                            Text("  $n pcs · ${whenText(b.at)}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                        }
                                        for (k in 0 until b.items.length()) {
                                            val it = b.items.optJSONObject(k) ?: continue
                                            Text("${it.optString("article")} · ${it.optString("colour")} · Size ${it.optString("size")} × ${it.optInt("qty", 1)}",
                                                fontSize = 13.sp, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
                                        }
                                        if (b.kind == "return") Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text("Return", fontWeight = FontWeight.Bold, color = BrandRed, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                            Button(onClick = { openReturn(b) }, colors = ButtonDefaults.buttonColors(containerColor = BrandRed)) { Text("Make return", fontSize = 12.sp) }
                                            OutlinedButton(onClick = { askRemove = b }) { Text("Remove", fontSize = 12.sp) }
                                        } else Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Button(onClick = { openInPos(b) }, colors = ButtonDefaults.buttonColors(containerColor = BrandRed), modifier = Modifier.weight(1f)) { Text("Make bill", fontSize = 12.sp) }
                                            OutlinedButton(onClick = { openInPos(b) }, modifier = Modifier.weight(1f)) { Text("Edit", fontSize = 12.sp) }
                                            OutlinedButton(onClick = { askDelete = b }, modifier = Modifier.weight(1f)) {
                                                Text("Delete", fontSize = 12.sp, color = BrandRed)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (error == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }

    job?.let { j ->
        ReturnBillDialog(app, j.sales, step = if (j.total > 1) "Piece ${j.index + 1} of ${j.total}" else "",
            onClose = { job = null },
            onExchange = { sold ->
                job = null
                val key = app.repo.rememberSale(sold)
                StaffRequests.exchangeFor(key, j.b.id, j.index, j.total)      // the request closes when the exchange is saved
                nav.go(Route.Exchange(key))
            },
            onReturned = { r, sold ->
                scope.launch {
                    val closed = withContext(NonCancellable) { runCatching { StaffRequests.pieceDone(app, j.b.id, j.index, j.total, r.id) }.getOrDefault(false) }
                    if (closed) bills = bills?.filterNot { it.id == j.b.id }
                    job = null
                    done = ReturnDone(sold, r, closed, j.b)
                }
            })
    }

    done?.let { d ->
        AlertDialog(
            onDismissRequest = { done = null },
            title = { Text("Return saved", color = GreenOk, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${d.sale.article} · ${d.sale.colour} · Size ${d.sale.size}", fontWeight = FontWeight.Bold)
                    Text("Bill ${d.sale.bill}", fontSize = 13.sp)
                    Text(stockMove(d.r), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = GreenOk)
                    Text(if (d.closed) "The request is closed." else "More pieces of this request are waiting.", fontSize = 13.sp)
                }
            },
            confirmButton = {
                if (d.closed) TextButton(onClick = { done = null }) { Text("OK") }
                else TextButton(onClick = { done = null; openReturn(d.b) }) { Text("Next piece") }
            },
            dismissButton = { TextButton(onClick = { done = null; nav.go(Route.ReturnReceipt(d.r.id)) }) { Text("Return bill") } })
    }

    noBill?.let { (b, p) ->
        AlertDialog(
            onDismissRequest = { noBill = null },
            title = { Text("No bill for this piece") },
            text = { Text("${p.article} · ${p.colour} · Size ${p.size}\nIt is on no bill, or it was already returned. Nothing was changed. If the box is back in the shop, add it from Size folder.") },
            confirmButton = { TextButton(onClick = { noBill = null }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { noBill = null; closeRequest(b, "return") }) { Text("Remove request", color = BrandRed) } })
    }

    askRemove?.let { b ->
        AlertDialog(
            onDismissRequest = { askRemove = null },
            title = { Text("Remove this return?") },
            text = { Text("No return is made and the stock does not change.") },
            confirmButton = { TextButton(onClick = { askRemove = null; closeRequest(b, "return") }) { Text("Remove", color = BrandRed) } },
            dismissButton = { TextButton(onClick = { askRemove = null }) { Text("Cancel") } })
    }

    soldNote?.let { t ->
        AlertDialog(
            onDismissRequest = { soldNote = null },
            title = { Text("Pieces already sold") },
            text = { Text(t) },
            confirmButton = { TextButton(onClick = { soldNote = null; load(quiet = true) }) { Text("OK") } })
    }

    askDelete?.let { b ->
        AlertDialog(
            onDismissRequest = { askDelete = null },
            title = { Text("Delete this bill?") },
            text = { Text("This bill from ${b.staffName} will be removed here and from their phone list too. Delete only if the customer did not buy.") },
            confirmButton = { TextButton(onClick = { askDelete = null; deleteBill(b) }) { Text("Yes, remove", color = BrandRed) } },
            dismissButton = { TextButton(onClick = { askDelete = null }) { Text("Cancel") } })
    }
}
