@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shivtej.staff

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One line in a manager's bill (no rate - the owner sets that). */
private data class MBItem(
    val productId: String, val article: String, val name: String, val colour: String, val size: String,
    val barcode: String, val qty: Int, val mrp: Double,
    val stock: Int = -1 // stock of this colour and size on the server; -1 = not known here (checked when sent)
)

private fun MBItem.key() = "$productId|$colour|$size"
/** The barcodes of the scanned boxes of this line: every box keeps its own barcode, so the owner app knows exactly which piece it is. */
private fun MBItem.codes(): List<String> = barcode.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
/** One piece less: when every piece has a barcode, the last scanned one goes. */
private fun MBItem.less(): MBItem { val q = (qty - 1).coerceAtLeast(1); return copy(qty = q, barcode = codes().take(q).joinToString(",")) }
private fun MBItem.json() = JSONObject().put("productId", productId).put("article", article).put("name", name)
    .put("colour", colour).put("size", size).put("barcode", barcode).put("qty", qty).put("mrp", mrp)

private data class PendingBill(val id: String, val items: List<MBItem>, val at: String)

private fun parseItems(a: JSONArray?): List<MBItem> {
    if (a == null) return emptyList()
    return (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        MBItem(o.optString("productId"), o.optString("article"), o.optString("name"), o.optString("colour"),
            o.optString("size"), o.optString("barcode"), o.optInt("qty", 1), o.optDouble("mrp", 0.0))
    }
}

private fun toast(c: android.content.Context, m: String) = Toast.makeText(c, m, Toast.LENGTH_SHORT).show()

@Composable
fun MakeBillScreen(store: Store, onBack: () -> Unit, onClosed: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val kb = LocalSoftwareKeyboardController.current
    val cart = remember { mutableStateListOf<MBItem>() }
    var editingId by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var products by remember { mutableStateOf<List<SProduct>>(emptyList()) }
    var pending by remember { mutableStateOf<List<PendingBill>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<SProduct?>(null) }
    var scanning by remember { mutableStateOf(false) }
    // "Customer return": the scanned pieces go to the owner as a return (own list, no stock check)
    var returnMode by remember { mutableStateOf(false) }
    val retCart = remember { mutableStateListOf<MBItem>() }
    val shown = if (returnMode) retCart else cart
    val withCamera = rememberWithCamera()

    fun refresh() {
        val t = store.token ?: return onClosed()
        scope.launch {
            try {
                val (cat, pend) = withContext(Dispatchers.IO) {
                    parseCatalog(Api.catalog(t, store.deviceId)) to Api.billsList(t, store.deviceId)
                }
                products = cat
                pending = (0 until pend.length()).mapNotNull { i ->
                    val o = pend.optJSONObject(i) ?: return@mapNotNull null
                    PendingBill(o.optString("id"), parseItems(o.optJSONArray("items")), o.optString("at"))
                }
            } catch (e: NotAllowed) { onClosed() } catch (_: Exception) { }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    // never add more than the stock of that colour and size
    // returns true when the piece was added (false = over the stock, nothing added)
    fun addItem(it: MBItem): Boolean {
        val list = if (returnMode) retCart else cart
        val i = list.indexOfFirst { c -> c.key() == it.key() }
        val have = if (i >= 0) list[i].qty else 0
        if (!returnMode && it.stock >= 0 && have + it.qty > it.stock) { toast(ctx, "Only ${it.stock} in stock"); return false }
        if (i >= 0) list[i] = list[i].copy(qty = have + it.qty, stock = if (it.stock >= 0) it.stock else list[i].stock,
            barcode = (list[i].codes() + it.codes()).distinct().joinToString(","))
        else list.add(it)
        return true
    }

    // resolve a barcode on the server and add it to the bill
    fun lookupAndAdd(raw: String, quiet: Boolean = false) {
        val t = raw.trim()
        if (t.isEmpty()) return
        val tok = store.token ?: return onClosed()
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Api.lookup(tok, store.deviceId, t) }
                if (r.optBoolean("found") && r.optBoolean("sold") && !returnMode) {
                    // one barcode = one piece: a piece already on a shop bill can not be billed again
                    if (!quiet) { Beeps.fail(ctx); toast(ctx, "This piece is already sold on bill ${r.optString("bill")}") }
                } else if (r.optBoolean("found")) {
                    val item = MBItem(r.optString("productId"), r.optString("article"), r.optString("name"),
                        r.optString("colour"), r.optString("size"), r.optString("barcode"), 1, r.optDouble("mrp", 0.0),
                        r.optInt("stock", -1))
                    // same sounds as the owner app: already in the bill = "again", new = "ok", over the stock = "fail"
                    val list = if (returnMode) retCart else cart
                    val already = list.any { c -> c.key() == item.key() }
                    // the same box scanned again is not a second piece (use + for a piece without its own barcode)
                    if (item.barcode.isNotBlank() && list.any { c -> item.barcode.trim() in c.codes() }) {
                        if (!quiet) Beeps.again(ctx)
                        query = ""; toast(ctx, "This box is already added")
                    } else if (addItem(item)) {
                        if (!quiet) { if (already) Beeps.again(ctx) else Beeps.ok(ctx) }
                        query = ""; toast(ctx, "Added: ${r.optString("article")} ${r.optString("size")}")
                    } else if (!quiet) Beeps.fail(ctx)
                } else if (!quiet) { Beeps.fail(ctx); toast(ctx, "Barcode not found") }
            } catch (e: NotAllowed) { onClosed() } catch (_: Exception) { if (!quiet) toast(ctx, "Try again") }
        }
    }

    fun onQuery(v: String) {
        query = v
        val t = v.trim()
        // a typed barcode (digits, 6+): resolve it on the server and add (stay quiet if nothing matches)
        if (t.length >= 6 && t.none { it.isWhitespace() } && t.any { it.isDigit() }) lookupAndAdd(t, quiet = true)
    }

    fun send() {
        val list = shown
        if (list.isEmpty()) { toast(ctx, "Add at least one item"); return }
        val t = store.token ?: return onClosed()
        busy = true
        val items = JSONArray().apply { list.forEach { put(it.json()) } }
        val ret = returnMode
        val ed = if (ret) null else editingId
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (ret) Api.returnSend(t, store.deviceId, items)
                    else if (ed == null) Api.billSend(t, store.deviceId, items) else Api.billUpdate(t, store.deviceId, ed, items)
                }
                toast(ctx, if (ret) "Return sent to owner" else if (ed == null) "Bill sent to owner" else "Bill updated")
                list.clear(); if (!ret) editingId = null; query = ""
                refresh()
            } catch (e: NotAllowed) { onClosed() }
            catch (e: ApiFail) {
                val m = e.message.orEmpty()
                toast(ctx, when {
                    m.contains("OVER_STOCK") -> m.substringAfter("OVER_STOCK: ")
                    m.contains("ALREADY_SOLD") -> m.substringAfter("ALREADY_SOLD: ")
                    else -> "Could not send. Check internet."
                })
            }
            catch (e: Exception) { toast(ctx, "Could not send. Check internet.") }
            finally { busy = false }
        }
    }

    // every match, the closest article first (804: 804, XK804 ... then 78045); brand, name and type matches after them
    val results = remember(query, products) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList() else ArticleSearch.find(products, q, { it.article }, orElse = { p -> listOf(p.brand, p.name, p.type).any { it.lowercase().contains(q) } })
    }

    Column(Modifier.fillMaxSize().background(PanelBg)) {
        PremiumHeader(
            title = if (returnMode) "Customer Return" else if (editingId != null) "Edit Bill" else "Make Bill",
            subtitle = "Add products and send to the owner",
            onBack = onBack
        )
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                query, { onQuery(it) }, singleLine = true,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search article / brand") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { kb?.hide() }),
                shape = RoundedCornerShape(12.dp)
            )
            // live barcode scanner
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(StaffBlue)
                    .clickable { withCamera { scanning = true } },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Filled.QrCodeScanner, "Scan barcode", tint = Color.White, modifier = Modifier.size(30.dp)) }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !returnMode, onClick = { returnMode = false }, label = { Text("Bill") })
            FilterChip(selected = returnMode, onClick = { if (!returnMode) editingId = null; returnMode = true },
                label = { Text("Customer return") })
        }

        LazyColumn(Modifier.weight(1f).padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (results.isNotEmpty()) item {
                Card {
                    LazyColumn(Modifier.heightIn(max = 240.dp)) {
                        items(results, key = { it.id }) { p ->
                            Row(Modifier.fillMaxWidth().clickable { picker = p }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text("${p.brand} · MRP ${money(p.mrp)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.Filled.Add, "Add", tint = StaffBlue)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }

            item { Text(if (returnMode) "Returned pieces (${shown.size})" else "Items in this bill (${shown.size})",
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
            if (shown.isEmpty()) item {
                Text(if (returnMode) "Scan the returned piece. It goes to the owner, who makes the return bill and adds the piece back to stock."
                     else "Search or scan a product to add it. The owner will set the rate and make the final bill.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(shown, key = { it.key() }) { it ->
                val i = shown.indexOf(it)
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(it.name.ifBlank { it.article }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${it.article} · ${it.colour} / ${it.size} · MRP ${money(it.mrp)}${if (it.stock >= 0) " · Stock ${it.stock}" else ""}", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { if (i >= 0) shown[i] = it.less() }) { Icon(Icons.Filled.Remove, "Less") }
                        Text("${it.qty}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        IconButton(onClick = { if (i >= 0) shown[i] = it.copy(qty = it.qty + 1) },
                            enabled = returnMode || it.stock < 0 || it.qty < it.stock) { Icon(Icons.Filled.Add, "More") }
                        IconButton(onClick = { if (i >= 0) shown.removeAt(i) }) { Icon(Icons.Filled.Delete, "Remove", tint = BrandRed) }
                    }
                }
            }

            // pending bills already sent (numbered 1,2,3...), oldest first
            if (pending.isNotEmpty()) {
                item { Text("Sent to owner (waiting) · ${pending.size}", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)) }
                itemsIndexed(pending) { idx, b ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFFF2F6FC))) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(28.dp).clip(CircleShape).background(StaffBlue), contentAlignment = Alignment.Center) {
                                Text("${idx + 1}", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text("${b.items.sumOf { it.qty }} item(s)", fontWeight = FontWeight.SemiBold)
                                Text(b.items.joinToString(", ") { it.article.ifBlank { it.name } }.take(40), fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TextButton(onClick = { returnMode = false; cart.clear(); cart.addAll(b.items); editingId = b.id }) { Text("Edit") }
                            IconButton(onClick = {
                                val t = store.token ?: return@IconButton
                                scope.launch {
                                    try { withContext(Dispatchers.IO) { Api.billDelete(t, store.deviceId, b.id) }; refresh() }
                                    catch (e: NotAllowed) { onClosed() } catch (_: Exception) { }
                                }
                            }) { Icon(Icons.Filled.Delete, "Cancel", tint = BrandRed) }
                        }
                    }
                }
                item { Text("The owner sets the rate and completes these. A completed bill disappears from here.",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)) }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }

        HorizontalDivider()
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (editingId != null) OutlinedButton(onClick = { cart.clear(); editingId = null; query = "" },
                modifier = Modifier.weight(1f).height(52.dp)) { Text("Cancel edit") }
            Button(onClick = { send() }, enabled = shown.isNotEmpty() && !busy,
                colors = ButtonDefaults.buttonColors(containerColor = StaffBlue),
                modifier = Modifier.weight(2f).height(52.dp)) {
                Text(if (busy) "Please wait..." else if (returnMode) "Send return to owner (${shown.size})"
                     else if (editingId != null) "Update bill (${cart.size})" else "Send bill to owner (${cart.size})",
                    fontWeight = FontWeight.Bold)
            }
        }
    }

    // live camera barcode scanner: one scan adds the item, then it closes
    if (scanning) ScannerDialog(
        onResult = { code -> scanning = false; lookupAndAdd(code) },
        onDismiss = { scanning = false }
    )

    // pick a colour + size for a product tapped from the search results
    picker?.let { p ->
        var colour by remember(p.id) { mutableStateOf(p.colours.firstOrNull { c -> c.sizes.any { it.inStock } } ?: p.colours.firstOrNull()) }
        AlertDialog(
            onDismissRequest = { picker = null },
            title = { Text(p.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p.colours.size > 1) {
                        Text("Colour", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            p.colours.forEach { c ->
                                FilterChip(selected = colour?.colour == c.colour, onClick = { colour = c }, label = { Text(c.colour.ifBlank { "-" }) })
                            }
                        }
                    }
                    Text("Size (tap to add)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (colour?.sizes ?: emptyList()).forEach { s ->
                            val c = colour
                            AssistChip(
                                enabled = s.inStock, onClick = {
                                    if (c != null) {
                                        addItem(MBItem(p.id, p.article, p.title, c.colour, s.size, "", 1, if (s.mrp > 0) s.mrp else p.mrp))  // that size's own MRP
                                        toast(ctx, "Added: ${p.article} ${s.size}"); picker = null; query = ""
                                    }
                                },
                                label = { Text(if (s.inStock) s.size else "${s.size} (0)") }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker = null }) { Text("Close") } }
        )
    }
}
