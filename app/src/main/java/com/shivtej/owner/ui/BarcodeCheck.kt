package com.shivtej.owner.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import kotlinx.coroutines.launch

/** One size where the barcodes are more than the stock. */
private data class Mismatch(val pid: String, val title: String, val colour: String, val size: String, val qty: Int, val codes: List<String>)

/**
 * Barcode check: every size that has more barcodes than pieces in stock.
 * "Make stock N" = all those barcodes are pieces in the shop. "Remove" = an old barcode only (stock stays).
 * The 0-stock button removes only the barcodes of sizes with stock 0 (old receipt items); the items stay as they are.
 */
@Composable
fun BarcodeCheckScreen(app: App) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    var busy by remember { mutableStateOf(false) }
    var askZero by remember { mutableStateOf(false) }

    val list = remember(products) {
        products.flatMap { p ->
            val title = listOf(p.brand, p.article.ifBlank { p.name }).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            p.variants.flatMap { v ->
                v.sizes.filter { it.barcodes.size > it.qty }.map { s -> Mismatch(p.id, title, v.colour, s.size, s.qty, s.barcodes) }
            }
        }.sortedWith(compareBy({ it.qty == 0 }, { it.title }))
    }
    val zero = list.filter { it.qty == 0 }
    // one barcode on two or more items: scanning it could put the wrong item on a bill
    val dups = remember(products) {
        val m = HashMap<String, LinkedHashSet<String>>()
        for (p in products) {
            val title = listOf(p.brand, p.article.ifBlank { p.name }).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            for (v in p.variants) for (sz in v.sizes) for (c in (sz.barcodes + sz.barcode).map { it.trim() }.filter { it.isNotEmpty() }.toSet())
                m.getOrPut(c) { LinkedHashSet() }.add("$title · ${v.colour} · Size ${sz.size}")
        }
        m.filter { it.value.size > 1 }.toList().sortedBy { it.first }
    }

    fun run(block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { block() }.onSuccess { toast(ctx, it) }.onFailure { toast(ctx, it.message ?: "Not done") }
            busy = false
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("Barcode check", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Sizes where the barcodes are more than the stock. Nothing changes until you tap a button.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            if (zero.isNotEmpty()) OutlinedButton(
                onClick = { askZero = true }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            ) { Text("Remove barcodes of all 0-stock sizes (${zero.size})") }
            if (dups.isNotEmpty()) {
                Text("Same barcode on 2 or more items (${dups.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    color = Color(0xFFC62828), modifier = Modifier.padding(top = 12.dp))
                Text("Scanning these can put the wrong item on a bill. Open Size folder of the wrong item and remove the barcode there.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                dups.forEach { (code, where) ->
                    Card(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Column(Modifier.padding(10.dp)) {
                            Text("Barcode $code", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            where.forEach { Text("• $it", fontSize = 13.sp) }
                        }
                    }
                }
            }
            if (list.isEmpty() && dups.isEmpty()) EmptyState("All good. Stock and barcodes match.")
        }
        items(list, key = { "${it.pid}|${it.colour}|${it.size}" }) { m ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${m.title} · ${m.colour} · ${m.size}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Stock ${m.qty} · Barcodes ${m.codes.size}", color = Color(0xFFA35A00), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    m.codes.forEach { code ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(code, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(enabled = !busy, onClick = {
                                run { app.repo.removeBarcodeOnly(m.pid, m.colour, m.size, code); "Barcode removed. Stock not changed" }
                            }) { Text("Remove", color = Color(0xFFC62828)) }
                        }
                    }
                    Button(enabled = !busy, onClick = {
                        run { val n = app.repo.matchStockToBarcodes(m.pid, m.colour, m.size); "Stock is now $n" }
                    }, modifier = Modifier.fillMaxWidth()) { Text("All ${m.codes.size} are in shop: make stock ${m.codes.size}") }
                }
            }
        }
    }

    if (askZero) AlertDialog(
        onDismissRequest = { askZero = false },
        title = { Text("Remove barcodes?") },
        text = { Text("Barcodes of ${zero.size} sizes with stock 0 will be removed. Articles, photos, colours, sizes, prices and bills stay as they are.") },
        confirmButton = {
            TextButton(onClick = {
                askZero = false
                val sizes = zero.map { Triple(it.pid, it.colour, it.size) }
                run { val n = app.repo.clearZeroStockBarcodes(sizes); "$n barcodes removed" }
            }) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = { askZero = false }) { Text("Cancel") } }
    )
}
