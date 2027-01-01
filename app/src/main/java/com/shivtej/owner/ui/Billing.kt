@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.*
import com.shivtej.owner.util.BillMath
import com.shivtej.owner.util.BillTheme
import com.shivtej.owner.util.Fmt
import com.shivtej.owner.util.Invoice
import com.shivtej.owner.util.Ledger
import com.shivtej.owner.util.MathLine
import com.shivtej.owner.util.Receipt
import com.shivtej.owner.util.ReceiptData
import com.shivtej.owner.util.ThermalText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The WhatsApp / share text of a bill: (1) the bill line, (2) the shop's Instagram link, (3) the bill's Notes
 * (the same points printed on the bill).
 */
fun withBillNotes(first: String, notes: List<String>, instagram: String = ""): String {
    val sb = StringBuilder(first)
    val insta = com.shivtej.owner.util.Links.instagram(instagram.trim().lowercase())
    if (insta.isNotEmpty()) sb.append("\n\n📸 Follow us on Instagram:\n").append(insta)
    val ns = notes.map { it.trim() }.filter { it.isNotEmpty() }
    if (ns.isNotEmpty()) sb.append("\n\nNotes:\n").append(ns.joinToString("\n"))
    return sb.toString()
}

// ================================================================== POS BILLING
@Composable
fun PosScreen(app: App, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val staff by app.repo.staff.collectAsStateWithLifecycle(emptyList())
    val posCustomers by app.repo.posCustomers.collectAsStateWithLifecycle(emptyList())
    val webCustomers by app.repo.customers.collectAsStateWithLifecycle(emptyList())
    val bills by app.repo.bills.collectAsStateWithLifecycle(emptyList())
    val cart = app.cart
    val draft = cart.draft
    val withCamera = rememberWithCamera()

    var query by remember { mutableStateOf("") }
    // "Scan & bill" shortcut: POS opens with the scanner already on
    var scanning by remember { mutableStateOf(com.shivtej.owner.util.AppShortcuts.openScanner.also { com.shivtej.owner.util.AppShortcuts.openScanner = false }) }
    var unknownCode by remember { mutableStateOf<String?>(null) }
    // a sold piece was scanned: its one bill (the next ones only when its barcode is on no bill)
    var soldScan by remember { mutableStateOf<List<com.shivtej.owner.data.Repo.SaleMatch>?>(null) }
    var returnPick by remember { mutableStateOf<com.shivtej.owner.data.Repo.SaleMatch?>(null) }
    var assignCode by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf<Product?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var shortFix by remember { mutableStateOf<List<ShortLine>>(emptyList()) }
    var confirmClear by remember { mutableStateOf(false) }
    var twoItems by remember { mutableStateOf<List<com.shivtej.owner.data.Hit>?>(null) }
    // leaving POS while a saved bill is being edited: the edit ends, the bill stays as it was
    DisposableEffect(Unit) {
        onDispose { if (cart.cancelEditing()) toast(ctx, "Edit cancelled. The bill was not changed.") }
    }

    // The Bluetooth scanner (Netum NT-1228BL, keyboard mode) types the code into whichever box has focus.
    // The search box keeps focus while no dialog is open, so a scan always lands there.
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val idle = unknownCode == null && assignCode == null && picker == null && !scanning && soldScan == null && returnPick == null
    LaunchedEffect(idle) { if (idle) { searchFocus.requestFocus(); keyboard?.hide() } }

    /** The scanner types the code and then stops: after a short pause the whole code is looked up (no Enter, no button). */
    val scanJob = remember { mutableStateOf<Job?>(null) }

    /** A scanned piece goes into the bill at once: one piece, no popup, no size or quantity to choose. */
    fun handleCode(code: String) {
        val c = code.trim()
        query = ""   // the box is empty for the next scan
        searchFocus.requestFocus()   // every scan lands in the search box, even after a tap somewhere else
        if (c.isEmpty()) return
        scope.launch {
            // one barcode found on two or more items: never guess, the owner picks the right one
            val all = app.repo.lookupAll(c)
            if (all.size > 1 && cart.lines.none { line -> c in line.barcode.split(",") }) { Beeps.again(ctx); twoItems = all; return@launch }
            val h = all.firstOrNull()
            when {
                h == null -> {
                    val sold = app.repo.soldInfo(c)
                    Beeps.fail(ctx)
                    if (sold == null) unknownCode = c
                    else {
                        val sales = app.repo.billsForReturn(sold.pid, sold.colour, sold.size, c)
                        if (sales.isNotEmpty()) soldScan = sales
                        else toast(ctx, "This piece was sold on bill ${sold.bill} and is already returned")
                    }
                }
                cart.lines.any { line -> c in line.barcode.split(",") } -> { Beeps.again(ctx); toast(ctx, "This piece is already in the bill") }
                else -> {
                    val err = cart.add(CartLine(h.product.id, h.product.article, h.product.name, h.colour, h.size.size,
                        c, 1, lineRate(h.product, h.size), h.size.qty, lineMrpOf(h.product, h.size), h.product.imageFor(h.colour)))
                    if (err != null) {
                        Beeps.fail(ctx)
                        // out of stock: a customer is bringing it back, so the bill it was sold on is opened
                        val sales = if (h.size.qty <= 0) app.repo.billsForReturn(h.product.id, h.colour, h.size.size, c) else emptyList()
                        if (sales.isNotEmpty()) soldScan = sales else toast(ctx, err)
                    } else { Beeps.ok(ctx); toast(ctx, "Added: ${h.product.article} · ${h.colour} · Size ${h.size.size}") }
                }
            }
        }
    }

    /** Enter or the search icon: only a barcode (digits) is looked up and added. Typed words just filter the list below. */
    fun submitSearch() {
        val t = query.trim()
        if (t.length >= 6 && t.none { it.isWhitespace() } && t.any { it.isDigit() }) { scanJob.value?.cancel(); handleCode(t) }
    }

    // every match, the closest article first (804: 804, XK804 ... then 78045); name, brand, category and colour matches after them
    val results = remember(query, products) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList() else com.shivtej.owner.util.ArticleSearch.find(products.filter { it.active }, q, { it.article }, orElse = { p ->
            listOf(p.name, p.brand, p.category).any { it.lowercase().contains(q) } ||
                p.variants.any { v -> v.colour.lowercase().contains(q) || v.sizes.any { s ->
                    (listOf(s.barcode) + s.barcodes).any { it.lowercase() == q } } }
        })
    }

    // ---- the numbers of this bill (all arithmetic is in BillMath)
    val taxPct = if (draft.taxText.isBlank()) app.prefs.taxPercent else (BillMath.parseAmount(draft.taxText) ?: 0.0)
    val totals = BillMath.compute(cart.lines.map { MathLine(it.mrp, it.price, it.qty) }, taxPct)
    val paidTyped = if (draft.paidText.isBlank()) null else BillMath.parseAmount(draft.paidText)
    val paidNow = paidTyped ?: totals.grandTotal
    val balance = BillMath.balance(totals.grandTotal, paidNow)
    val shop = BillMeta.currentShop(app.prefs)

    Column(Modifier.fillMaxSize()) {
        // ---------------- search / scan: pinned at the top, never scrolled away, so a scan always lands here
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { v ->
                    query = v
                    scanJob.value?.cancel()
                    val t = v.trim()
                    if (isScannedCode(t))
                        scanJob.value = scope.launch { delay(500); handleCode(t) }
                },
                singleLine = true,
                placeholder = { Text("Scan or search product") },
                leadingIcon = {
                    IconButton(onClick = { withCamera { scanning = true } }) { Icon(Icons.Filled.QrCodeScanner, "Scan with camera", tint = BrandRed) }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                trailingIcon = {
                    IconButton(onClick = { submitSearch() }) { Icon(Icons.Filled.Search, "Find barcode") }
                },
                modifier = Modifier.weight(1f).focusRequester(searchFocus)
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = { withCamera { scanning = true } }, modifier = Modifier.size(56.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = BrandRed)
            ) { Icon(Icons.Filled.QrCodeScanner, "Scan") }
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (results.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth()) {
                    LazyColumn(Modifier.heightIn(max = 260.dp)) {
                        items(results, key = { it.id }) { p ->
                            Row(Modifier.fillMaxWidth().clickable { picker = p }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Thumb(p.allImages.firstOrNull(), 44.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text("${p.article} · ${money(app, p.price)}", fontSize = 12.sp)
                                }
                                StockBadge(p.totalStock, app.prefs.lowThreshold)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }

            // ---------------- edit banner (when a saved bill is being changed)
            if (cart.editingBillId.isNotBlank()) item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = BrandRed)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Edit, null, tint = Color.White)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text("EDITING OLD BILL ${cart.editingBillNo}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("This is not a new bill. Saving changes this bill.", fontSize = 12.sp, color = Color.White)
                        }
                        OutlinedButton(onClick = { cart.cancelEditing(); toast(ctx, "Edit cancelled. The bill was not changed.") },
                            border = BorderStroke(1.dp, Color.White)) { Text("Cancel edit", color = Color.White) }
                    }
                }
            }

            // ---------------- banner when this bill came from a manager (Staff Bills)
            if (cart.fromPendingId.isNotBlank()) item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFE8ECF8))) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Inbox, null, tint = Color(0xFF283593))
                        Text("  From a manager - set the customer and rate, then Complete bill", fontSize = 12.sp,
                            fontWeight = FontWeight.Bold, color = Color(0xFF283593))
                    }
                }
            }

            // ---------------- customer: layout A keeps the customer right under the scan box
            item { CustomerCard(app, nav, posCustomers, webCustomers, bills) }

            // ---------------- items
            item { SectionTitle("Items (${cart.lines.size})") }
            if (cart.lines.isEmpty()) item { EmptyState("Scan a barcode or search a product to start a bill.") }
            items(cart.lines.size, key = { i -> "$i|" + (cart.lines.getOrNull(i)?.let { it.productId + "|" + it.size + "|" + it.barcode } ?: "x") }) { i ->
                val l = cart.lines.getOrNull(i)
                if (l != null) CartLineCard(app, i, l, onRateDone = { keyboard?.hide(); searchFocus.requestFocus() })
            }

            // ---------------- sales person (layout A: after the items, before the totals)
            if (cart.lines.isNotEmpty()) item { BillInfoCard(app, staff) }

            // ---------------- totals
            if (cart.lines.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = SoftGrey)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TotalRow("Total MRP", moneyG(app, totals.totalMrp))
                            TotalRow("Total Discount", "-" + moneyG(app, totals.totalDiscount), GreenOk)
                            // GST is inside the rate (MRP is inclusive of all taxes): the customer pays the same, the bill splits the tax
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("GST %", modifier = Modifier.weight(1f))
                                listOf("0", "5", "18").forEach { g ->
                                    val on = BillMath.plain(taxPct) == g
                                    FilterChip(selected = on, onClick = { cart.updateDraft { it.copy(taxText = g) } },
                                        label = { Text("$g%", fontWeight = FontWeight.Bold) },
                                        modifier = Modifier.padding(start = 6.dp))
                                }
                            }
                            if (totals.taxAmount > 0.0) {
                                val cgst = BillMath.round2(totals.taxAmount / 2.0)
                                TotalRow("Taxable value", moneyG(app, BillMath.round2(totals.grandTotal - totals.taxAmount)))
                                TotalRow("CGST " + BillMath.plain(taxPct / 2.0) + "%", moneyG(app, cgst))
                                TotalRow("SGST " + BillMath.plain(taxPct / 2.0) + "%", moneyG(app, BillMath.round2(totals.taxAmount - cgst)))
                                Text("GST bill: GSTIN and TAX INVOICE show on the bill", fontSize = 12.sp, color = GreenOk)
                            }
                            HorizontalDivider()
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Grand Total", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text(moneyG(app, totals.grandTotal), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = BrandRed)
                            }
                        }
                    }
                }

                // ---------------- payment
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Payment", fontWeight = FontWeight.Bold)
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                payMethods().forEach { m ->
                                    Chip(payLabel(m), draft.method == m) { cart.updateDraft { it.copy(method = m) } }
                                }
                            }
                            OutlinedTextField(
                                value = draft.paidText, onValueChange = { v ->
                                    cart.updateDraft { it.copy(paidText = v.filter { c -> c.isDigit() || c == '.' }.take(10)) }
                                },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                                label = { Text("Amount paid (empty = full ${moneyG(app, totals.grandTotal)})") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                isError = draft.paidText.isNotBlank() && paidTyped == null
                            )
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Balance", modifier = Modifier.weight(1f))
                                Text(moneyG(app, balance), fontWeight = FontWeight.Bold, fontSize = 18.sp,
                                    color = if (balance <= 0.0) GreenOk else RedOut)
                            }
                        }
                    }
                }
                if (shop.notes.isNotEmpty()) item {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = SoftGrey)) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Notes (printed on the bill)", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), fontSize = 14.sp)
                                TextButton(onClick = { nav.go(Route.ShopSettings) }) { Text("Edit") }
                            }
                            shop.notes.forEach { Text("• $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        // ---------------- sticky bottom bar
        HorizontalDivider()
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp)) }
            if (shortFix.isNotEmpty()) {
                // the piece may be on the shelf but never added: this adds the missing count, recorded as a stock change
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            try {
                                shortFix.forEach { s -> app.repo.adjustStock(s.pid, s.colour, s.size, s.want - s.have, "STOCK_ADDED_AT_SALE") }
                                shortFix = emptyList()
                                error = "Missing stock added and recorded. Tap Save bill again."
                            } catch (e: Exception) {
                                error = e.message ?: "Could not add stock"
                            }
                        }
                    },
                    modifier = Modifier.padding(bottom = 4.dp)
                ) { Text("Add missing stock to this phone") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { confirmClear = true }, enabled = (cart.lines.isNotEmpty() || draft.customerMobile.isNotBlank()) && !busy,
                    modifier = Modifier.weight(1f).height(54.dp)
                ) { Text("Clear") }
                Button(
                    enabled = cart.lines.isNotEmpty() && !busy,
                    modifier = Modifier.weight(2.4f).height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandRed),
                    onClick = {
                        if (busy) return@Button // a second tap must not record a second bill
                        error = null
                        shortFix = emptyList()
                        val mob = draft.customerMobile
                        val bad: String? = when {
                            mob.isNotBlank() && !BillMath.isValidMobile(mob) -> "Customer mobile number must be 10 digits (or leave it empty)."
                            cart.lines.any { it.price <= 0.0 } -> "Selling rate must be more than 0 for every item."
                            draft.taxText.isNotBlank() && BillMath.parseAmount(draft.taxText) == null -> "GST % is not a number."
                            draft.paidText.isNotBlank() && paidTyped == null -> "Amount paid is not a number."
                            paidTyped != null && paidTyped < 0.0 -> "Amount paid can not be negative."
                            paidTyped != null && paidTyped > totals.grandTotal + 0.005 -> "Amount paid is more than the bill total."
                            else -> null
                        }
                        if (bad != null) { error = bad } else {
                            busy = true
                            val editingId = cart.editingBillId
                            scope.launch {
                                try {
                                    val d = cart.draft
                                    val extra = BillExtra(
                                        salesPersonId = d.salesPersonId, salesPerson = d.salesPersonName,
                                        customerName = d.customerName, customerMobile = d.customerMobile,
                                        customerAddress = d.customerAddress, customerGender = d.customerGender,
                                        taxPercent = taxPct, amountPaid = paidTyped, billDate = d.billDateMillis
                                    )
                                    if (editingId.isNotBlank()) {
                                        // editing a saved bill: replaceBill checks the stock itself (old items come back first)
                                        val bill = app.repo.replaceBill(editingId, cart.lines.toList(), d.method, extra)
                                        cart.clear()
                                        nav.replace(Route.Receipt(bill.id))
                                    } else {
                                        // new bill: a refresh from the server only when the last one is old (5 min), and never more
                                        // than 2.5 s; before, a full download ran first every time and the bill took 5-6 s
                                        if (app.net.online.value) withTimeoutOrNull(2500) { app.sync.syncIfStale(5 * 60_000L) }
                                        val fresh = app.repo.productsNow()
                                        // several lines can hold pieces of one size: their total must fit in the stock
                                        val problems = cart.lines.groupBy { Triple(it.productId, it.colour, it.size) }.mapNotNull { (k, ls) ->
                                            val q = fresh.firstOrNull { it.id == k.first }?.variants?.firstOrNull { it.colour == k.second }
                                                ?.sizes?.firstOrNull { it.size == k.third }?.qty ?: 0
                                            val want = ls.sumOf { it.qty }
                                            if (want > q) ShortLine(k.first, k.second, k.third, ls.first().name, q, want) else null
                                        }
                                        if (problems.isNotEmpty()) {
                                            shortFix = problems
                                            error = problems.joinToString("\n") { "${it.name} ${it.colour}/${it.size}: only ${it.have} left" }
                                        } else {
                                            val pendingId = cart.fromPendingId   // set when this came from a manager's Staff Bill
                                            val bill = app.repo.createBill(cart.lines.toList(), d.method, extra)
                                            if (pendingId.isNotBlank()) com.shivtej.owner.util.StaffRequests.close(app, pendingId, bill.id)
                                            // a manager's bill with these same pieces is closed, so it is never billed again
                                            else app.scope.launch { runCatching { com.shivtej.owner.util.StaffRequests.load(app) } }
                                            cart.clear()
                                            nav.replace(Route.Receipt(bill.id))
                                        }
                                    }
                                } catch (e: Exception) {
                                    error = e.message ?: "Could not complete the bill"
                                } finally { busy = false }
                            }
                        }
                    }
                ) {
                    val editing = cart.editingBillId.isNotBlank()
                    Text(
                        if (busy) "Please wait..." else if (cart.lines.isEmpty()) (if (editing) "Update bill" else "Complete bill")
                        else (if (editing) "Update bill · " else "Complete bill · ") + moneyG(app, totals.grandTotal),
                        fontSize = 16.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // ---- scanner
    if (scanning) ScannerDialog(onResult = { scanning = false; handleCode(it) }, onDismiss = { scanning = false })

    // ---- a barcode that is on two or more items: pick the one in the customer's hand
    twoItems?.let { hits ->
        AlertDialog(
            onDismissRequest = { twoItems = null },
            title = { Text("This barcode is on ${hits.size} items") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Barcode ${hits.first().scanned}. Tap the item in the customer's hand. Then fix the barcode in Size folder.", fontSize = 13.sp)
                    hits.forEach { h ->
                        OutlinedButton(onClick = {
                            twoItems = null
                            val err = cart.add(CartLine(h.product.id, h.product.article, h.product.name, h.colour, h.size.size,
                                h.scanned, 1, lineRate(h.product, h.size), h.size.qty, lineMrpOf(h.product, h.size), h.product.imageFor(h.colour)))
                            if (err != null) toast(ctx, err) else toast(ctx, "Added: ${h.product.article} · ${h.colour} · Size ${h.size.size}")
                        }, modifier = Modifier.fillMaxWidth()) { Text("${h.product.article} · ${h.colour} · Size ${h.size.size}") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { twoItems = null }) { Text("Cancel") } }
        )
    }

    // ---- unknown barcode
    // a sold piece was scanned at the counter: is it a return to stock, or only a look?
    // a sold piece scanned: small Return / Exchange / Cancel icons
    soldScan?.let { sales ->
        SoldPieceDialog(app, sales,
            onReturn = { m -> soldScan = null; returnPick = m },
            onExchange = { sold -> soldScan = null; nav.go(Route.Exchange(app.repo.rememberSale(sold))) },
            onCancel = { soldScan = null })
    }
    returnPick?.let { m ->
        ReturnBillDialog(app, remember(m) { listOf(m) }, onClose = { returnPick = null }, onReturned = { r, _ ->
            returnPick = null
            toast(ctx, "Returned. " + stockMove(r))
            nav.go(Route.ReturnReceipt(r.id))
        })
    }

    unknownCode?.let { code ->
        AlertDialog(
            onDismissRequest = { unknownCode = null },
            title = { Text("Barcode not registered") },
            text = { Text("Barcode $code is not assigned to any item yet. Assign it to a product, colour and size?") },
            confirmButton = { TextButton(onClick = { assignCode = code; unknownCode = null }) { Text("Assign barcode") } },
            dismissButton = { TextButton(onClick = { unknownCode = null }) { Text("Cancel") } }
        )
    }

    // ---- assign: first choose a product
    assignCode?.let { code ->
        if (picker == null) ProductSearchDialog(app, products, "Assign $code to...", { assignCode = null }) { picker = it }
    }

    // ---- colour / size picker (add from search, or assign barcode)
    picker?.let { p ->
        val assigning = assignCode
        VariantPickerDialog(
            app, p, if (assigning != null) "Assign barcode" else "Add to bill",
            onDismiss = { picker = null; assignCode = null },
            pickCodes = if (assigning != null) null else { colour, size, codes ->
                // the ticked barcodes: exactly these pieces leave the stock on this bill
                val err = cart.add(CartLine(p.id, p.article, p.name, colour, size.size, codes.joinToString(","), codes.size,
                    lineRate(p, size), size.qty, lineMrpOf(p, size), p.imageFor(colour)))
                if (err != null) toast(ctx, err) else { picker = null; query = ""; toast(ctx, "Added ${codes.size}: ${p.article} · $colour · Size ${size.size}") }
            },
            codesInBill = cart.lines.flatMap { it.barcode.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        ) { colour, size, qty ->
            if (assigning != null) {
                scope.launch {
                    try {
                        app.repo.assignBarcode(p.id, colour, size.size, assigning)
                        toast(ctx, "Barcode assigned")
                        picker = null; assignCode = null
                        handleCode(assigning)
                    } catch (e: Exception) { toast(ctx, e.message ?: "Failed") }
                }
            } else {
                // no barcode ticked: no piece is named on the line (any piece of that size leaves the stock)
                val err = cart.add(CartLine(p.id, p.article, p.name, colour, size.size, "", qty, lineRate(p, size), size.qty, lineMrpOf(p, size), p.imageFor(colour)))
                if (err != null) toast(ctx, err) else { picker = null; query = "" }
            }
        }
    }

    if (confirmClear) ConfirmDialog("Clear bill?", "Remove all items and the customer details from the current bill?", "Clear",
        { cart.clear(); cart.updateDraft { BillDraft(salesPersonId = it.salesPersonId, salesPersonName = it.salesPersonName, method = it.method) } },
        { confirmClear = false })
}

val MaleBlue = Color(0xFF1A56C4)
val FemalePink = Color(0xFFB5277E)

/** A small MALE / FEMALE toggle button (tap, no typing). Shows its colour when chosen. */
/** One size that the bill needs more of than the phone holds. */
private data class ShortLine(val pid: String, val colour: String, val size: String, val name: String, val have: Int, val want: Int)

@Composable
private fun GenderButton(label: String, icon: String, code: String, selected: Boolean, colour: Color, onClick: () -> Unit) {
    val bg = if (selected) colour.copy(alpha = 0.12f) else Color.Transparent
    val fg = if (selected) colour else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(onClick = onClick, color = bg, shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.2.dp, if (selected) colour else MaterialTheme.colorScheme.outlineVariant)) {
        Text("$icon $label", color = fg, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.5.sp,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp))
    }
}

@Composable
private fun TotalRow(label: String, value: String, color: Color = Color.Unspecified, bold: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        Text(value, fontWeight = FontWeight.SemiBold, color = color)
    }
}

/** One item of the bill: quantity, MRP, the selling rate (editable) and the automatic discount. */
@Composable
private fun CartLineCard(app: App, i: Int, l: CartLine, onRateDone: () -> Unit) {
    val ctx = LocalContext.current
    val cart = app.cart
    var rateText by remember(l.productId, l.colour, l.size, l.barcode) { mutableStateOf(BillMath.plain(l.price)) }
    val mrp = BillMath.lineMrp(l.mrp, l.price)
    val discount = BillMath.lineDiscount(l.mrp, l.price, l.qty)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            // small product photo on the left (about 1/4 of the card), details on the right
            Row(verticalAlignment = Alignment.Top) {
                Thumb(l.image.ifBlank { null }, 56.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("${l.article} · ${l.colour} / Size ${l.size}", fontSize = 12.sp)
                    Text("Barcode ${l.barcode.ifBlank { "-" }} · in stock ${l.maxQty}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { cart.remove(i) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.Delete, "Remove") }
            }
            // one barcode = one piece: no quantity buttons (scan the next piece to add it)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("MRP ${moneyG(app, mrp)}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Amount ${moneyG(app, BillMath.round2(l.price * l.qty))}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (l.qty > 1) Text("Qty ${l.qty}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (discount > 0.0) Text("Discount ${moneyG(app, discount)}", fontSize = 12.sp, color = GreenOk)
                }
                Spacer(Modifier.width(8.dp))
                // the selling rate: a bold box so it is easy to see and tap (the owner sets it here)
                OutlinedTextField(
                    value = rateText,
                    onValueChange = { v ->
                        val f = v.filter { c -> c.isDigit() || c == '.' }.take(9)
                        rateText = f
                        // a cleared or invalid rate must not keep the old price in the cart (Complete bill then refuses it)
                        cart.setPrice(i, f.toDoubleOrNull() ?: 0.0)
                    },
                    label = { Text("RATE ₹", fontWeight = FontWeight.Bold) }, singleLine = true, modifier = Modifier.width(112.dp),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                    isError = rateText.toDoubleOrNull() == null || (rateText.toDoubleOrNull() ?: 0.0) <= 0.0,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = BrandRed, unfocusedBorderColor = BrandRed),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onRateDone() })
                )
            }
        }
    }
}

/** Customer name / mobile / city. Matching saved customers appear under the fields as you type; choosing one loads everything. */
@Composable
private fun CustomerCard(
    app: App, nav: Nav, posCustomers: List<PosCustomerE>, webCustomers: List<CustomerE>, bills: List<BillE>
) {
    val cart = app.cart
    val d = cart.draft
    val m = d.customerMobile
    var autoLoaded by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    val pays by app.repo.customerPayments.collectAsStateWithLifecycle(emptyList())
    val orderRows by app.repo.orders.collectAsStateWithLifecycle(emptyList())
    val returnRows by app.repo.returns.collectAsStateWithLifecycle(emptyList())
    val saved = if (m.length == 10) posCustomers.firstOrNull { it.mobile == m } else null
    val web = if (m.length == 10 && saved == null) webCustomers.firstOrNull { BillMath.normMobile(it.mobile) == m } else null
    val past = if (m.length == 10) bills.filter { it.customerMobile == m }.sortedByDescending { it.createdAt } else emptyList()
    // what the customer owes BEFORE this bill (the bill being made is not saved yet)
    val owed = if (m.length == 10 && (saved != null || web != null || past.isNotEmpty())) {
        Ledger.summaryOf(m, bills, pays, ledgerOrders(orderRows), ledgerReturns(returnRows), openingsOf(posCustomers))
    } else null
    // suggestions while the owner types; hidden once a full saved number has been found
    val matches = if (!typing || (m.length == 10 && (saved != null || web != null))) emptyList()
        else customerMatches(m, d.customerName, posCustomers, webCustomers)

    LaunchedEffect(m, saved?.name, saved?.address, saved?.gender, web?.name) {
        if (m.length == 10 && (saved != null || web != null)) {
            val name = saved?.name?.ifBlank { null } ?: web?.name?.ifBlank { null } ?: ""
            val addr = saved?.address ?: ""
            val gen = saved?.gender ?: ""
            if (autoLoaded || (cart.draft.customerName.isBlank() && cart.draft.customerAddress.isBlank())) {
                cart.updateDraft { it.copy(customerName = name, customerAddress = addr,
                    customerGender = if (gen.isNotBlank()) gen else it.customerGender) }
                autoLoaded = true
            }
        } else if (m.length != 10 && autoLoaded) {
            cart.updateDraft { it.copy(customerName = "", customerAddress = "") }
            autoLoaded = false
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            // header: "Customer" on the left, MALE / FEMALE on the right (tap, no typing)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Customer", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                GenderButton("MALE", "♂", "M", d.customerGender == "M", MaleBlue) {
                    cart.updateDraft { it.copy(customerGender = if (it.customerGender == "M") "" else "M") }
                }
                Spacer(Modifier.width(6.dp))
                GenderButton("FEMALE", "♀", "F", d.customerGender == "F", FemalePink) {
                    cart.updateDraft { it.copy(customerGender = if (it.customerGender == "F") "" else "F") }
                }
            }
            // mobile + name on one row to save space (layout A)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = d.customerMobile,
                    onValueChange = { v -> typing = true; cart.updateDraft { it.copy(customerMobile = BillMath.normMobile(v)) } },
                    label = { Text("Mobile") }, singleLine = true, modifier = Modifier.weight(1f),
                    leadingIcon = { Icon(Icons.Filled.Phone, null) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    isError = m.isNotEmpty() && m.length != 10
                )
                OutlinedTextField(
                    value = d.customerName, onValueChange = { v -> autoLoaded = false; typing = true; cart.updateDraft { it.copy(customerName = v) } },
                    label = { Text("Name") }, singleLine = true, modifier = Modifier.weight(1f),
                    leadingIcon = { Icon(Icons.Filled.Person, null) }
                )
            }
            if (m.isNotEmpty() && m.length != 10) Text("Mobile number must be 10 digits", color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
            if (matches.isNotEmpty()) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = SoftRed)) {
                    Column {
                        Text("Saved customers that match. Tap one to load it.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp))
                        matches.forEach { c ->
                            Row(Modifier.fillMaxWidth().clickable {
                                typing = false; autoLoaded = true
                                cart.updateDraft { it.copy(customerMobile = c.mobile, customerName = c.name, customerAddress = c.address) }
                            }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(c.name.ifBlank { "Customer" }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text(c.mobile + if (c.address.isNotBlank()) " · " + c.address else "", fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                Text("Select", color = BrandRed, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = d.customerAddress, onValueChange = { v -> autoLoaded = false; cart.updateDraft { it.copy(customerAddress = v) } },
                label = { Text("City / Address") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Filled.LocationOn, null) }
            )
            if (m.length == 10) {
                if (saved != null || web != null || past.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Saved customer · ${past.size} earlier bill(s)" + if (past.isNotEmpty()) " · " + moneyG(app, past.sumOf { it.total }) else "",
                            fontSize = 12.sp, color = GreenOk, modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { nav.go(Route.CustomerDetail(m)) }) { Text("History") }
                    }
                    owed?.let { s ->
                        Text(
                            if (s.outstanding > 0.0) "Owes now (before this bill): ${moneyG(app, s.outstanding)}" else "No balance due before this bill",
                            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (s.outstanding > 0.0) RedOut else GreenOk
                        )
                    }
                    past.take(3).forEach { b ->
                        Row(Modifier.fillMaxWidth().clickable { nav.go(Route.Receipt(b.id)) }.padding(vertical = 2.dp)) {
                            Text(b.billNo + " · " + SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH).format(Date(b.createdAt)),
                                fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(moneyG(app, b.total), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    Text("New customer - will be saved with this bill.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private data class CustomerPick(val mobile: String, val name: String, val address: String)

/** Saved customers whose name contains the text typed, or whose mobile contains the digits typed (spaces and +91 ignored). */
private fun customerMatches(mobileText: String, nameText: String, posCustomers: List<PosCustomerE>, webCustomers: List<CustomerE>): List<CustomerPick> {
    val digits = mobileText.filter(Char::isDigit)
    val name = nameText.trim()
    if (digits.isEmpty() && name.length < 2) return emptyList()
    val all = LinkedHashMap<String, CustomerPick>()
    posCustomers.forEach { c -> val mm = BillMath.normMobile(c.mobile); if (mm.length == 10) all[mm] = CustomerPick(mm, c.name, c.address) }
    webCustomers.forEach { c -> val mm = BillMath.normMobile(c.mobile); if (mm.length == 10 && mm !in all) all[mm] = CustomerPick(mm, c.name, "") }
    // "919..." typed with the country code also finds the 10 digit number after it
    val alt = if (digits.length > 2 && digits.startsWith("91")) digits.drop(2) else null
    return all.values.filter { c ->
        (digits.isNotEmpty() && (c.mobile.contains(digits) || (alt != null && c.mobile.contains(alt)))) ||
            (name.length >= 2 && c.name.contains(name, ignoreCase = true))
    }.sortedBy { it.name.lowercase() }.take(5)
}

/** Bill number, date and the sales person who made this sale. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BillInfoCard(app: App, staff: List<StaffE>) {
    val cart = app.cart
    val d = cart.draft
    val active = staff.filter { it.active }
    var open by remember { mutableStateOf(false) }
    val now = remember { System.currentTimeMillis() }
    var showDatePick by remember { mutableStateOf(false) }
    var showTimePick by remember { mutableStateOf(false) }
    if (showDatePick) {
        val shownNow = d.billDateMillis ?: now
        val dpState = rememberDatePickerState(initialSelectedDateMillis = shownNow)
        DatePickerDialog(
            onDismissRequest = { showDatePick = false },
            confirmButton = {
                TextButton(onClick = {
                    val picked = dpState.selectedDateMillis
                    showDatePick = false
                    if (picked != null) {
                        // the picker gives the day in UTC; keep the time of day already shown
                        val day = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = picked }
                        val c = java.util.Calendar.getInstance().apply { timeInMillis = shownNow }
                        c.set(day.get(java.util.Calendar.YEAR), day.get(java.util.Calendar.MONTH), day.get(java.util.Calendar.DAY_OF_MONTH))
                        cart.updateDraft { it.copy(billDateMillis = c.timeInMillis) }
                        showTimePick = true
                    }
                }) { Text("Next") }
            },
            dismissButton = { TextButton(onClick = { showDatePick = false }) { Text("Cancel") } }
        ) { DatePicker(state = dpState) }
    }
    if (showTimePick) {
        val base = java.util.Calendar.getInstance().apply { timeInMillis = d.billDateMillis ?: now }
        val tState = rememberTimePickerState(initialHour = base.get(java.util.Calendar.HOUR_OF_DAY), initialMinute = base.get(java.util.Calendar.MINUTE), is24Hour = false)
        AlertDialog(
            onDismissRequest = { showTimePick = false },
            title = { Text("Choose time") },
            text = { TimePicker(state = tState) },
            confirmButton = {
                TextButton(onClick = {
                    val c = java.util.Calendar.getInstance().apply {
                        timeInMillis = d.billDateMillis ?: now
                        set(java.util.Calendar.HOUR_OF_DAY, tState.hour); set(java.util.Calendar.MINUTE, tState.minute)
                        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                    }
                    cart.updateDraft { it.copy(billDateMillis = c.timeInMillis) }
                    showTimePick = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showTimePick = false }) { Text("Cancel") } }
        )
    }
    // editing a saved bill: its own number and date are shown (they do not change); a new bill shows the next number
    val editingId = cart.editingBillId
    val editing by produceState<BillE?>(null, editingId) { value = if (editingId.isBlank()) null else app.repo.bill(editingId) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Column(Modifier.weight(1f)) {
                    Text("Bill No.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val nextNo by produceState("...", cart.lines.size, editingId) { value = app.repo.peekBillNo() }
                    Text(if (editingId.isNotBlank()) editing?.billNo ?: "..." else nextNo, fontWeight = FontWeight.Bold)
                }
                if (editingId.isNotBlank()) Column(Modifier.weight(1.3f)) {
                    Text("Date & time (stays the same)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(editing?.let { Fmt.dateTime(it.createdAt) } ?: "...", fontWeight = FontWeight.Bold)
                } else Column(Modifier.weight(1.3f)) {
                    Text("Date & time (tap to change)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Fmt.dateTime(d.billDateMillis ?: now), fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { showDatePick = true })
                    if (d.billDateMillis != null) {
                        TextButton(onClick = { cart.updateDraft { it.copy(billDateMillis = null) } }) { Text("Use current date") }
                    }
                }
            }
            Text("Sales person", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box {
                OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Badge, null)
                    Spacer(Modifier.width(8.dp))
                    Text(d.salesPersonName.ifBlank { "Choose sales person" }, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.ArrowDropDown, null)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    if (active.isEmpty()) DropdownMenuItem(text = { Text("No staff yet - add them in Staff") }, onClick = { open = false })
                    active.forEach { s ->
                        DropdownMenuItem(text = { Text(s.name) }, onClick = {
                            cart.updateDraft { it.copy(salesPersonId = s.id, salesPersonName = s.name) }
                            open = false
                        })
                    }
                    if (d.salesPersonId.isNotBlank()) DropdownMenuItem(text = { Text("No sales person") }, onClick = {
                        cart.updateDraft { it.copy(salesPersonId = "", salesPersonName = "") }
                        open = false
                    })
                }
            }
            if (d.salesPersonId.isBlank()) Text(
                "No sales person selected - this sale will not count for any staff member.",
                fontSize = 12.sp, color = AmberLow
            )
        }
    }
}

// ================================================================== RECEIPT
private class Rendered(val data: ReceiptData?, val theme: BillTheme?, val bmp: Bitmap)

// Receipt buttons: each action has its own colour, and the icons are a little smaller and lighter.
private val ActBtnH = 46.dp
private val ActIcon = 18.dp
private val ColIndigo = Color(0xFF3949AB)   // Print Bill (Bluetooth)
private val ColPurple = Color(0xFF7B3FA0)   // Share PDF
private val ColWhatsApp = Color(0xFF25D366) // WhatsApp (brand green)
private val ColBlue = Color(0xFF1E63C8)     // Edit bill
private val ColTeal = Color(0xFF00897B)     // Add item, Save PDF
private val ColOrange = Color(0xFFEF6C00)   // Print (other)
private val ColSlate = Color(0xFF455A64)    // New bill
private val ColBrown = Color(0xFF6D4C41)    // Return / Exchange
private val ColRed = Color(0xFFC62828)      // Delete (kept red: it is a warning action)

@Composable
fun ReceiptScreen(app: App, nav: Nav, billId: String, focus: String = "") {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var bill by remember { mutableStateOf<BillE?>(null) }
    LaunchedEffect(billId) { bill = app.repo.bill(billId) }
    val pays by app.repo.customerPayments.collectAsStateWithLifecycle(emptyList())
    val b = bill ?: run { EmptyState("Loading receipt..."); return }

    // the picture is drawn off the main thread; if the new design fails for any reason the plain receipt is used
    val rendered by produceState<Rendered?>(null, b) {
        value = withContext(Dispatchers.Default) {
            try {
                val (data, theme) = BillMeta.buildReceipt(app.prefs, b)
                Rendered(data, theme, Invoice.invoice(ctx, data, theme))
            } catch (e: Exception) {
                Rendered(null, null, Receipt.render(app.prefs, b, parseBillItems(b.itemsJson)))
            }
        }
    }
    val r = rendered ?: run { EmptyState("Preparing the bill..."); return }
    if (!b.deleted) SaveCustomerOffer(app, b)

    var printing by remember { mutableStateOf(false) }
    var printMsg by remember { mutableStateOf<String?>(null) }
    var printOk by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var askRestore by remember { mutableStateOf(false) }
    var restoredNow by remember { mutableStateOf(false) }
    val history by produceState(emptyList<com.shivtej.owner.data.ChangeE>(), b.billNo, b.deleted, b.total) { value = app.repo.billHistory(b.billNo) }
    var restoring by remember { mutableStateOf(false) }
    val withBt = rememberWithBluetooth(app)

    fun printBill() {
        withBt {
            printing = true; printMsg = null
            scope.launch {
                val res = try {
                    val data = r.data
                    val theme = r.theme
                    if (data == null || theme == null) {
                        app.printer.printBitmap(r.bmp)
                    } else if (app.prefs.printMode == "text") {
                        app.printer.printText(ThermalText.build(data))
                    } else {
                        val thermal = withContext(Dispatchers.Default) { Invoice.thermal(ctx, data, theme) }
                        app.printer.printBitmap(thermal)
                    }
                } catch (e: Exception) { Result.failure<Unit>(e) }
                printing = false
                printOk = res.isSuccess
                printMsg = if (res.isSuccess) "Sent to printer." else (res.exceptionOrNull()?.message ?: "Could not print.")
            }
        }
    }

    // Restore: the bill counts again, its items leave stock again (refused, with nothing changed, if stock is short)
    if (askRestore) {
        AlertDialog(
            onDismissRequest = { askRestore = false },
            title = { Text("Restore bill ${b.billNo}?") },
            text = {
                Text("Items will leave stock again and the customer's money comes back into the accounts. If an item has too little stock, it will not restore.",
                    fontSize = 13.sp)
            },
            confirmButton = {
                TextButton(onClick = {
                    askRestore = false
                    restoring = true
                    scope.launch {
                        try {
                            app.repo.restoreBill(b.id)
                            // stay on this bill: it is back in the bills list and sales, and the owner sees it
                            bill = app.repo.bill(b.id)
                            restoredNow = true
                            askRestore = false
                            restoring = false
                        } catch (e: Exception) {
                            restoring = false
                            toast(ctx, e.message ?: "Bill could not be restored")
                        }
                    }
                }) { Text("Restore", color = GreenOk, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { askRestore = false }) { Text("Cancel") } }
        )
    }

    // Delete = full reversal: stock goes back, the customer's payments on this bill are reversed (see Repo.deleteBill)
    if (askDelete) {
        val received = b.paid + pays.filter { it.billId == b.id }.sumOf { it.amount }
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("Delete bill ${b.billNo}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Items go back into stock (same product, colour and size, with barcode).", fontSize = 13.sp)
                    if (received > 0.0) Text("The money received on this bill (${money(app, received)}) will be removed from the accounts. If it must go back to the customer, return it yourself.", fontSize = 13.sp)
                    Text("It will be deleted on the server too. This cannot be undone.", fontSize = 13.sp, color = RedOut)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askDelete = false
                    deleting = true
                    scope.launch {
                        try {
                            val notBack = app.repo.deleteBill(b.id)
                            toast(ctx, if (notBack == 0) "Bill deleted, items added back to stock"
                                else "Bill deleted. $notBack items could not go back to stock (the product no longer exists)")
                            nav.back()
                        } catch (e: Exception) {
                            deleting = false
                            toast(ctx, e.message ?: "Bill could not be deleted")
                        }
                    }
                }) { Text("Delete", color = RedOut, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Cancel") } }
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (restoredNow && !b.deleted) Card(Modifier.fillMaxWidth().padding(bottom = 8.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)), border = BorderStroke(1.dp, GreenOk)) {
            Text("✓ Bill restored. ${b.billNo} is back in the bills list and in sales. Its items left the stock again.",
                color = GreenOk, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
        }
        if (b.deleted) {
            val df = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.ENGLISH) }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE)), border = BorderStroke(1.dp, RedOut)) {
                Column(Modifier.padding(12.dp)) {
                    Text("DELETED · not counted in sales. Its stock was added back.", color = RedOut, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Column(Modifier.weight(1f)) { Text("Bill date", fontSize = 11.sp); Text(df.format(Date(b.createdAt)), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                        Column(Modifier.weight(1f)) { Text("Deleted on", fontSize = 11.sp); Text(if (b.deletedAt > 0L) df.format(Date(b.deletedAt)) else "-", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            }
            Button(
                onClick = { askRestore = true }, enabled = !restoring,
                colors = ButtonDefaults.buttonColors(containerColor = GreenOk),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(50.dp)
            ) {
                Icon(Icons.Filled.Restore, null); Spacer(Modifier.width(6.dp))
                Text("Recover bill", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            OutlinedButton(
                onClick = { askDelete = true }, enabled = !deleting,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ColRed),
                border = BorderStroke(1.dp, ColRed.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth().height(ActBtnH)
            ) {
                Icon(Icons.Filled.Delete, null, Modifier.size(ActIcon)); Spacer(Modifier.width(6.dp))
                Text("Delete", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        // opened from an item's sales: say clearly which item of this bill it was, so a 2-item bill is never confusing
        if (focus.isNotBlank()) {
            val (fa, fc, fs) = (focus.split("|") + listOf("", "", "")).let { Triple(it[0], it[1], it[2]) }
            val items = parseBillItems(b.itemsJson)
            val at = items.indexOfFirst { it.article.equals(fa, true) && it.colour.equals(fc, true) && (fs.isBlank() || it.size == fs) }
            Card(Modifier.fillMaxWidth().padding(top = 8.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF4D6))) {
                Column(Modifier.padding(12.dp)) {
                    Text("Bill ${b.billNo} · opened for $fa · $fc" + (if (fs.isNotBlank()) " · Size $fs" else ""),
                        fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(if (at >= 0) "This item is line ${at + 1} of ${items.size} in this bill (bill total ${money(app, b.total)})."
                         else "This item is not on this bill.", fontSize = 13.sp)
                }
            }
        }
        Card(Modifier.fillMaxWidth().padding(top = 8.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Image(r.bmp.asImageBitmap(), "Receipt", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        }
        // the phone that made this bill, shown right here on the receipt screen (not printed on paper)
        val madeOn = BillMeta.deviceOf(b.metaJson)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (b.synced) "Saved and synced" else "Saved on this phone - will sync when online",
                color = if (b.synced) GreenOk else AmberLow, modifier = Modifier.weight(1f))
            if (madeOn.isNotBlank()) {
                Surface(shape = RoundedCornerShape(50), color = Color(0xFFEEEEEE)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Smartphone, null, Modifier.size(18.dp), tint = Color(0xFF333333))
                        Spacer(Modifier.width(6.dp))
                        Text(madeOn, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFF222222))
                    }
                }
            }
        }
        // bill history: created, deleted, restored, edited (with what it was)
        run {
            val hf = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH) }
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text("Bill history", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                if (history.isNotEmpty()) Text("Last activity: " + history.last().text.removePrefix("Bill ${b.billNo} ").substringBefore(" ·") +
                    " · " + hf.format(Date(history.last().at)), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                Text("• ${hf.format(Date(b.createdAt))}  Created", fontSize = 12.sp)
                history.forEach { h -> Text("• ${hf.format(Date(h.at))}  " + h.text.removePrefix("Bill ${b.billNo} "), fontSize = 12.sp) }
            }
        }

        // Edit this bill: re-open its items and customer in POS Billing. The bill number stays the same.
        if (!b.deleted) {
            fun reopen() {
                scope.launch {
                    try {
                        val lines = app.repo.cartLinesFromBill(b)
                        if (lines.isEmpty()) { toast(ctx, "This bill has no items to edit"); return@launch }
                        val d = BillDraft(
                            customerMobile = b.customerMobile, customerName = b.customerName, customerAddress = b.customerAddress,
                            customerGender = b.customerGender, salesPersonId = b.salesPersonId, salesPersonName = b.salesPerson,
                            method = b.method.ifBlank { "Cash" },
                            taxText = if (b.taxPercent > 0.0) BillMath.plain(b.taxPercent) else "",
                            paidText = if (b.amountPaid >= 0.0) BillMath.plain(b.amountPaid) else ""
                        )
                        app.cart.startEditing(b.id, b.billNo, lines, d)
                        nav.replace(Route.Pos)
                    } catch (e: Exception) { toast(ctx, e.message ?: "Could not open the bill for editing") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                OutlinedButton(onClick = { reopen() }, modifier = Modifier.weight(1f).height(ActBtnH),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ColBlue),
                    border = BorderStroke(1.dp, ColBlue.copy(alpha = 0.6f))) {
                    Icon(Icons.Filled.Edit, null, Modifier.size(ActIcon)); Spacer(Modifier.width(6.dp)); Text("Edit bill", fontSize = 14.sp)
                }
            }
        }

        Button(
            onClick = { printBill() }, enabled = !printing,
            colors = ButtonDefaults.buttonColors(containerColor = ColIndigo),
            modifier = Modifier.fillMaxWidth().height(ActBtnH)
        ) {
            Icon(Icons.Filled.Print, null, Modifier.size(ActIcon)); Spacer(Modifier.width(8.dp))
            Text(if (printing) "Printing..." else "Print Bill (Bluetooth)", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        printMsg?.let {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, color = if (printOk) GreenOk else RedOut, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (!printOk) TextButton(onClick = { nav.go(Route.Printer) }) { Text("Printer") }
            }
        }
        val billShop = r.data?.shop ?: BillMeta.currentShop(app.prefs)
        val billText = withBillNotes("Bill ${b.billNo} - ${Fmt.moneyG(app.prefs.currency.ifBlank { "₹" }, b.total)}. Thank you for shopping with " +
            app.prefs.storeName + ".", billShop.notes, billShop.instagram.ifBlank { BillMeta.currentShop(app.prefs).instagram })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Button(onClick = {
                val mobile = BillMath.normMobile(b.customerMobile)
                val file = Receipt.savePdf(ctx, r.bmp, b.billNo)
                if (mobile.length == 10) {
                    // straight to the customer's WhatsApp chat (no contact to save or search)
                    val saved = Receipt.saveToDownloads(ctx, file)
                    val opened = Receipt.whatsAppToCustomer(ctx, file, billText, mobile)
                    when {
                        !opened -> toast(ctx, "WhatsApp did not open. Is WhatsApp installed?")
                        saved -> toast(ctx, "Chat opened. Press 📎 and pick Receipt-${b.billNo}.pdf from Downloads.")
                        else -> toast(ctx, "Chat opened, but the PDF was not saved in Downloads.")
                    }
                } else {
                    // no number on the bill: the normal share list (owner picks the chat)
                    Receipt.shareWhatsApp(ctx, file, billText, mobile)
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = ColWhatsApp),
                modifier = Modifier.weight(1f).height(ActBtnH)) {
                Icon(Icons.Filled.Chat, null, Modifier.size(ActIcon)); Spacer(Modifier.width(6.dp)); Text("WhatsApp", fontSize = 14.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            OutlinedButton(onClick = { nav.replace(Route.Pos) },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ColSlate),
                border = BorderStroke(1.dp, ColSlate.copy(alpha = 0.6f)),
                modifier = Modifier.weight(1f).height(ActBtnH)) {
                Icon(Icons.Filled.Add, null, Modifier.size(ActIcon)); Spacer(Modifier.width(6.dp)); Text("New bill", fontSize = 14.sp)
            }
        }
    }
}

/** After a bill for a mobile number that is not saved yet: offer to save the customer (name and address can be changed first). */
@Composable
fun SaveCustomerOffer(app: App, bill: BillE) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var isNew by remember(bill.id) { mutableStateOf(false) }
    var dismissed by remember(bill.id) { mutableStateOf(false) }
    var name by remember(bill.id) { mutableStateOf(bill.customerName) }
    var address by remember(bill.id) { mutableStateOf(bill.customerAddress) }
    LaunchedEffect(bill.id) { isNew = app.repo.isNewShopCustomer(bill.customerMobile) }
    if (!isNew || dismissed) return
    AlertDialog(
        onDismissRequest = { dismissed = true },
        title = { Text("Save this customer?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mobile " + BillMath.normMobile(bill.customerMobile) + ". Saved customers are found next time you type their name or number.",
                    fontSize = 13.sp)
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(address, { address = it }, label = { Text("City / Address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                scope.launch {
                    try {
                        app.repo.saveCustomer(bill.customerMobile, name, address, gender = bill.customerGender)
                        isNew = false
                        toast(ctx, "Customer saved")
                    } catch (e: Exception) { toast(ctx, e.message ?: "Could not save the customer") }
                }
            }) { Text("Save customer") }
        },
        dismissButton = { TextButton(onClick = { dismissed = true }) { Text("Not now") } }
    )
}
