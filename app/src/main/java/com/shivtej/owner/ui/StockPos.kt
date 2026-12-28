@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.shivtej.owner.util.Receipt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ================================================================== STOCK
private data class StockRow(val p: Product, val v: Variant, val s: SizeStock)

@Composable
fun StockScreen(app: App, initialTab: Int, initialFilter: String) {
    var tab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var checking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Button(onClick = { checking = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("Stock check (count by barcode scan)")
        }
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Inventory") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Stock history") })
        }
        if (tab == 0) InventoryTab(app, initialFilter) else HistoryTab(app)
    }
    if (checking) StockCheckDialog(app) { checking = false }
}

@Composable
private fun InventoryTab(app: App, initialFilter: String) {
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    var query by remember { mutableStateOf("") }
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    var editing by remember { mutableStateOf<StockRow?>(null) }
    var sizeFilter by remember { mutableStateOf("all") }
    val low = app.prefs.lowThreshold
    val allSizes = remember(products) { products.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { it.size } } }
        .distinct().sortedBy { it.toDoubleOrNull() ?: 9999.0 } }

    val rows = products.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { StockRow(p, v, it) } } }.filter { r ->
        val q = query.trim().lowercase()
        val m = q.isEmpty() || com.shivtej.owner.util.ArticleSearch.rank(r.p.article, q) != null || listOf(r.p.name, r.p.article, r.p.brand, r.v.colour, r.s.size, (r.s.barcodes + r.s.barcode).joinToString(" ")).any { it.lowercase().contains(q) }
        val f = when (filter) { "low" -> r.s.qty in 1..low; "out" -> r.s.qty <= 0; else -> true }
        val sz = sizeFilter == "all" || r.s.size == sizeFilter
        m && f && sz
    }.let { l -> if (query.isBlank()) l else com.shivtej.owner.util.ArticleSearch.find(l, query, { it.p.article }, orElse = { true }) }      // the closest article first

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        SearchField(query, { query = it }, "Search article, product, colour, size, barcode", Modifier.padding(top = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("all" to "All", "low" to "Low stock", "out" to "Out of stock").forEach { (k, l) -> Chip(l, filter == k) { filter = k } }
            // Overstock: sizes with more than 2 pairs (red chip with a warning sign)
            FilterChip(
                selected = filter == "over", onClick = { filter = "over" },
                label = { Text("Overstock", fontWeight = FontWeight.Bold) },
                leadingIcon = { Icon(Icons.Filled.Warning, null, Modifier.size(16.dp), tint = if (filter == "over") Color.White else RedOut) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = RedOut, selectedLabelColor = Color.White, labelColor = RedOut),
                border = FilterChipDefaults.filterChipBorder(enabled = true, selected = filter == "over", borderColor = RedOut)
            )
        }
        SizeFilterRow(allSizes, sizeFilter) { sizeFilter = it }
        if (filter != "over") Text("${rows.size} item(s) · ${rows.sumOf { it.s.qty }} pairs", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (filter == "over") OverstockGroups(products, query, sizeFilter) { editing = it } else
        if (filter == "out") OutOfStockGroups(products, query, sizeFilter) { editing = it } else {
        if (rows.isEmpty()) EmptyState("Nothing to show.")
        LazyColumn {
            items(rows, key = { it.p.id + "|" + it.v.colour + "|" + it.s.size }) { r ->
                Row(Modifier.fillMaxWidth().clickable { editing = r }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.p.article} · ${r.p.name}", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("${r.v.colour} / Size ${r.s.size}", fontSize = 13.sp)
                        Text("Barcodes: ${r.s.barcodes.size} of ${r.s.qty} pieces", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${r.s.qty}", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        StockBadge(r.s.qty, low)
                    }
                }
                HorizontalDivider()
            }
        }
        }
    }
    editing?.let { StockActionDialog(app, it) { editing = null } }
}

/** "All sizes" or one size (6, 7, 8 ...). Shared by the Products and Inventory lists. */
@Composable
fun SizeFilterRow(sizes: List<String>, selected: String, onPick: (String) -> Unit) {
    if (sizes.isEmpty()) return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip("All sizes", selected == "all") { onPick("all") }
        sizes.forEach { s -> Chip("Size $s", selected == s) { onPick(s) } }
    }
}

@Composable
private fun StockActionDialog(app: App, r: StockRow, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("add") }
    var amount by remember { mutableStateOf("") }
    val n = amount.toIntOrNull()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${r.p.article} · ${r.v.colour} / ${r.s.size}") },
        text = {
            Column {
                Text("Current stock: ${r.s.qty}")
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Add", mode == "add") { mode = "add" }
                    Chip("Remove", mode == "remove") { mode = "remove" }
                    Chip("Set exact", mode == "set") { mode = "set" }
                }
                OutlinedTextField(
                    amount, { amount = it.filter(Char::isDigit).take(6) }, singleLine = true,
                    label = { Text(if (mode == "set") "New stock" else "Quantity") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            }
        },
        confirmButton = {
            TextButton(enabled = n != null && (mode == "set" || n > 0), onClick = {
                scope.launch {
                    try {
                        when (mode) {
                            "add" -> app.repo.adjustStock(r.p.id, r.v.colour, r.s.size, n!!, "ADD")
                            "remove" -> app.repo.adjustStock(r.p.id, r.v.colour, r.s.size, -n!!, "REMOVE")
                            else -> app.repo.setStock(r.p.id, r.v.colour, r.s.size, n!!)
                        }
                        onClose()
                    } catch (e: Exception) { toast(ctx, e.message ?: "Failed") }
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

@Composable
private fun HistoryTab(app: App) {
    val log by app.repo.stockLog.collectAsStateWithLifecycle(emptyList())
    val fmt = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }
    if (log.isEmpty()) { EmptyState("No stock changes yet."); return }
    LazyColumn(Modifier.padding(horizontal = 12.dp)) {
        items(log, key = { it.opId }) { l ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${l.article} · ${l.colour} / ${l.size}", fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("${l.reason} · ${fmt.format(Date(l.createdAt))}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text((if (l.delta > 0) "+" else "") + l.delta, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                        color = if (l.delta >= 0) GreenOk else RedOut)
                    Text(if (l.synced) "synced" else "waiting to sync", fontSize = 10.sp,
                        color = if (l.synced) GreenOk else AmberLow)
                }
            }
            HorizontalDivider()
        }
    }
}

/**
 * Out of stock view: one card per article. Each colour of that article shows ALL its sizes as small
 * joined boxes: size on top, a thick line, quantity below. Sizes at 0 are red, the rest black.
 */
@Composable
private fun OutOfStockGroups(products: List<Product>, query: String, sizeFilter: String, onPick: (StockRow) -> Unit) {
    val q = query.trim().lowercase()
    val arts = products.filter { p ->
        val m = q.isEmpty() || listOf(p.name, p.article, p.brand).any { it.lowercase().contains(q) } ||
            p.variants.any { v -> v.colour.lowercase().contains(q) }
        m && p.variants.any { v -> v.sizes.any { it.qty <= 0 && (sizeFilter == "all" || it.size == sizeFilter) } }
    }
    if (arts.isEmpty()) { EmptyState("Nothing to show."); return }
    LazyColumn(Modifier.fillMaxSize()) {
        item { Text("${arts.size} article(s) with out of stock sizes", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(arts, key = { it.id }) { p ->
            OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(8.dp)) {
                    Text("${p.article} · ${p.name}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                    Text(p.brand, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    p.variants.filter { v -> v.sizes.any { it.qty <= 0 && (sizeFilter == "all" || it.size == sizeFilter) } }.forEach { v ->
                        Text(v.colour, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, bottom = 3.dp))
                        val sizes = v.sizes.filter { sizeFilter == "all" || it.size == sizeFilter }
                        sizes.chunked(8).forEach { chunk ->
                            Row {
                                chunk.forEach { s -> SizeBox(s) { onPick(StockRow(p, v, s)) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** More than this many pairs in one size = overstock (MOST DANGER). */
private const val OVER_LIMIT = 2

/**
 * Overstock view: one card per article that has a size with more than 2 pairs.
 * Each such colour shows ALL its sizes: round size, square quantity under it.
 * Sizes over 2 pairs are fully red; 0 shows a red number; the article photo sits on the right.
 */
@Composable
private fun OverstockGroups(products: List<Product>, query: String, sizeFilter: String, onPick: (StockRow) -> Unit) {
    val q = query.trim().lowercase()
    fun SizeStock.over() = qty > OVER_LIMIT && (sizeFilter == "all" || size == sizeFilter)
    val arts = products.filter { p ->
        val m = q.isEmpty() || listOf(p.name, p.article, p.brand).any { it.lowercase().contains(q) } ||
            p.variants.any { v -> v.colour.lowercase().contains(q) }
        m && p.variants.any { v -> v.sizes.any { it.over() } }
    }
    val overSizes = arts.sumOf { p -> p.variants.sumOf { v -> v.sizes.count { it.over() } } }
    val extra = arts.sumOf { p -> p.variants.sumOf { v -> v.sizes.filter { it.over() }.sumOf { it.qty - OVER_LIMIT } } }
    Text("${arts.size} article(s) · $overSizes sizes over $OVER_LIMIT pairs · $extra extra pairs", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Color(0xFFFFEBEE), MaterialTheme.shapes.small)
            .border(1.dp, Color(0xFFEF9A9A), MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Warning, null, Modifier.size(16.dp), tint = RedOut)
        Text("  MOST DANGER: red sizes have more than $OVER_LIMIT pairs", fontSize = 12.sp, color = Color(0xFFB71C1C))
    }
    if (arts.isEmpty()) { EmptyState("Nothing to show."); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(arts, key = { it.id }) { p ->
            val n = p.variants.sumOf { v -> v.sizes.count { it.over() } }
            OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text("${p.article} · ${p.name}", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2)
                            Text(listOf(p.brand, p.category).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            "$n size" + (if (n == 1) "" else "s") + " over", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White,
                            modifier = Modifier.background(RedOut, MaterialTheme.shapes.medium).padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            p.variants.filter { v -> v.sizes.any { it.over() } }.forEach { v ->
                                Text("${v.colour} · ${v.sizes.sumOf { it.qty }} pairs", fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 3.dp))
                                val sizes = v.sizes.filter { sizeFilter == "all" || it.size == sizeFilter }
                                sizes.chunked(6).forEach { chunk ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                                        chunk.forEach { s -> OverSizeBox(s) { onPick(StockRow(p, v, s)) } }
                                    }
                                }
                            }
                        }
                        Box(Modifier.padding(start = 6.dp, top = 6.dp).border(1.dp, Color(0xFFEEEEEE), MaterialTheme.shapes.small)) {
                            Thumb(p.allImages.firstOrNull(), 68.dp, crop = false)
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(11.dp).background(RedOut)); Text("  More than $OVER_LIMIT (danger)    ", fontSize = 11.sp)
                Box(Modifier.size(11.dp).border(1.dp, GreenOk)); Text("  0–$OVER_LIMIT OK", fontSize = 11.sp)
            }
        }
    }
}

/** Round size on top, square quantity under it. Fully red when over the limit; red number at 0. */
@Composable
private fun OverSizeBox(s: SizeStock, onClick: () -> Unit) {
    val over = s.qty > OVER_LIMIT
    Column(Modifier.width(40.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(30.dp).background(if (over) RedOut else Color.Transparent, androidx.compose.foundation.shape.CircleShape)
                .border(1.dp, if (over) RedOut else Color(0xFF999999), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center
        ) { Text(s.size, fontSize = 11.sp, fontWeight = if (over) FontWeight.Bold else FontWeight.Normal, color = if (over) Color.White else MaterialTheme.colorScheme.onSurface, maxLines = 1) }
        Box(
            Modifier.padding(top = 3.dp).fillMaxWidth().background(if (over) RedOut else Color.Transparent, MaterialTheme.shapes.extraSmall)
                .border(1.dp, if (over) RedOut else Color(0xFFBBBBBB), MaterialTheme.shapes.extraSmall).padding(vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) { Text("${s.qty}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = when { over -> Color.White; s.qty <= 0 -> RedOut; else -> GreenOk }) }
    }
}

/** One size box: size on top, thick line, quantity below. Red when 0, black when in stock. */
@Composable
private fun SizeBox(s: SizeStock, onClick: () -> Unit) {
    val red = s.qty <= 0
    val c = if (red) RedOut else MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.size(width = 32.dp, height = 40.dp)
            .border(1.dp, c)
            .background(if (red) Color(0xFFFFEBEE) else Color.Transparent)
            .clickable(onClick = onClick)
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(s.size, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1)
        }
        HorizontalDivider(thickness = 2.dp, color = c)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("${s.qty}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1)
        }
    }
}

// ================================================================== POS
// PosScreen and ReceiptScreen now live in Billing.kt (update 2). The two pickers below are shared by it.

@Composable
fun ProductSearchDialog(app: App, products: List<Product>, title: String, onDismiss: () -> Unit, onPick: (Product) -> Unit) {
    var q by remember { mutableStateOf("") }
    val list = remember(q, products) {
        val t = q.trim().lowercase()
        if (t.isEmpty()) products else com.shivtej.owner.util.ArticleSearch.find(products, t, { it.article }, orElse = { listOf(it.name, it.brand).any { s -> s.lowercase().contains(t) } })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                SearchField(q, { q = it }, "Search product / article")
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(list, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 10.dp)) {
                            Column {
                                Text(p.name, fontWeight = FontWeight.SemiBold)
                                Text("${p.article} · ${money(app, p.price)}", fontSize = 12.sp)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun VariantPickerDialog(
    app: App, p: Product, confirmLabel: String, onDismiss: () -> Unit,
    /** set (POS "Add to bill"): the owner can tick the exact barcodes being sold; these are left out (already on the bill) */
    pickCodes: ((colour: String, size: SizeStock, codes: List<String>) -> Unit)? = null,
    codesInBill: Set<String> = emptySet(),
    onConfirm: (colour: String, size: SizeStock, qty: Int) -> Unit
) {
    var colour by remember(p.id) { mutableStateOf(p.variants.firstOrNull()?.colour ?: "") }
    var size by remember(p.id) { mutableStateOf<String?>(null) }
    var qty by remember(p.id) { mutableIntStateOf(1) }
    val picked = remember(p.id, colour, size) { mutableStateListOf<String>() }
    val variant = p.variants.firstOrNull { it.colour == colour }
    val sel = variant?.sizes?.firstOrNull { it.size == size }
    val assign = confirmLabel.startsWith("Assign")
    val codes = if (pickCodes == null || sel == null) emptyList()
        else (sel.barcodes + sel.barcode).map { it.trim() }.filter { it.isNotEmpty() && app.repo.soldInfo(it) == null }.distinct()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${p.article} · ${p.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Colour", fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    p.variants.forEach { v -> Chip(v.colour, colour == v.colour) { colour = v.colour; size = null } }
                }
                Text("Size (stock)", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    variant?.sizes?.forEach { s -> Chip("${s.size} (${s.qty})", size == s.size) { size = s.size } }
                }
                if (codes.isNotEmpty()) {
                    // the exact pieces: the barcodes ticked here are the ones that leave the stock
                    Text("Pick the pieces (barcodes) you are selling", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
                    codes.forEach { c ->
                        val onBill = c in codesInBill
                        Row(Modifier.fillMaxWidth().clickable(enabled = !onBill) { if (c in picked) picked.remove(c) else picked.add(c) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = c in picked || onBill, onCheckedChange = null, enabled = !onBill)
                            Text(c + if (onBill) " · already on this bill" else "", fontSize = 14.sp,
                                color = if (onBill) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Text(if (picked.isEmpty()) "Tick a barcode, or skip and use Qty below" else "Picked ${picked.size} (this is the quantity)",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!assign && picked.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Qty")
                        IconButton(onClick = { if (qty > 1) qty-- }) { Icon(Icons.Filled.Remove, "Less") }
                        Text("$qty", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        IconButton(onClick = { qty++ }) { Icon(Icons.Filled.Add, "More") }
                    }
                    Text("Price: ${money(app, p.price)}", fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = sel != null && (assign || sel.qty > 0), onClick = {
                if (pickCodes != null && picked.isNotEmpty()) pickCodes(colour, sel!!, picked.toList()) else onConfirm(colour, sel!!, qty)
            }) { Text(if (picked.isNotEmpty()) "Add ${picked.size} to bill" else confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
