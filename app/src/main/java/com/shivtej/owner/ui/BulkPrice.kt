package com.shivtej.owner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.Product
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * Bulk price change: pick many items (company, type, search) and change the MRP or the selling price of all of them
 * at once. Nothing changes until "Apply" is pressed and confirmed. Stock is never touched.
 */
@Composable
fun BulkPriceScreen(app: App) {
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var brand by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var mode by remember { mutableStateOf("MRP_PCT") }      // MRP_PCT, MRP_SET, PRICE_OFF
    var value by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val brands = remember(products) { products.map { it.brand }.filter { it.isNotBlank() }.distinct().sorted() }
    val q = query.trim().lowercase()
    val list = products.filter { p ->
        (brand.isBlank() || p.brand == brand) &&
            (q.isEmpty() || listOf(p.article, p.name, p.brand, p.productType, p.category).any { it.lowercase().contains(q) })
    }
    val v = value.toDoubleOrNull()
    fun r(x: Double) = (x).roundToLong().toDouble()
    fun newMrp(old: Double): Double = when {
        v == null || old <= 0.0 -> old
        mode == "MRP_PCT" -> r(old * (1 + v / 100.0))
        mode == "MRP_SET" -> r(v)
        else -> old
    }
    fun newPrice(oldPrice: Double, oldMrp: Double): Double = when {
        v == null -> oldPrice
        mode == "PRICE_OFF" -> if (oldMrp > 0.0) r(oldMrp * (1 - v / 100.0)) else oldPrice
        // the MRP changes: a selling price above the new MRP comes down to it
        else -> if (oldPrice > 0.0) minOf(oldPrice, newMrp(oldMrp).takeIf { it > 0.0 } ?: oldPrice) else oldPrice
    }
    fun changed(p: Product): Product = p.copy(
        mrp = newMrp(p.mrp), price = newPrice(p.price, p.mrp),
        variants = p.variants.map { va -> va.copy(sizes = va.sizes.map { s ->
            s.copy(mrp = if (s.mrp > 0.0) newMrp(s.mrp) else s.mrp, price = if (s.price > 0.0) newPrice(s.price, s.mrp.takeIf { it > 0.0 } ?: p.mrp) else s.price)
        }) })
    val chosen = products.filter { it.id in picked }
    val valid = v != null && v > -100 && (mode != "MRP_SET" || v > 0) && (mode != "PRICE_OFF" || v in 0.0..90.0)

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text("Pick items, choose the change, check the preview, then Apply. Stock is not changed.", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            OutlinedTextField(query, { query = it }, label = { Text("Search article, type, category") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(brand.isBlank(), { brand = "" }, { Text("All companies") })
                brands.forEach { b -> FilterChip(brand == b, { brand = b }, { Text(b) }) }
            }
            Text("Change", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(mode == "MRP_PCT", { mode = "MRP_PCT" }, { Text("MRP + / − %") })
                FilterChip(mode == "MRP_SET", { mode = "MRP_SET" }, { Text("Set MRP ₹") })
                FilterChip(mode == "PRICE_OFF", { mode = "PRICE_OFF" }, { Text("Selling price = MRP − %") })
            }
            OutlinedTextField(value, { value = it.filter { c -> c.isDigit() || c == '.' || c == '-' }.take(8) },
                label = { Text(when (mode) { "MRP_PCT" -> "Percent (10 = +10%, -5 = −5%)"; "MRP_SET" -> "New MRP in ₹"; else -> "Percent off MRP" }) },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${list.size} items shown · ${picked.size} picked", Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { picked = picked + list.map { it.id } }) { Text("Pick all shown") }
                TextButton(onClick = { picked = emptySet() }) { Text("Clear") }
            }
            if (valid && chosen.isNotEmpty()) {
                Text("Preview", fontWeight = FontWeight.Bold)
                chosen.take(3).forEach { p ->
                    val n = changed(p)
                    Text("${p.brand} ${p.article}: MRP ${moneyG(app, p.mrp)} → ${moneyG(app, n.mrp)} · Price ${moneyG(app, p.price)} → ${moneyG(app, n.price)}", fontSize = 12.sp)
                }
                if (chosen.size > 3) Text("…and ${chosen.size - 3} more", fontSize = 12.sp)
            }
            Button(onClick = { ask = true }, enabled = valid && chosen.isNotEmpty() && !busy,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(if (busy) "Saving…" else "Apply to ${chosen.size} items") }
            HorizontalDivider()
        }
        items(list, key = { it.id }) { p ->
            Row(Modifier.fillMaxWidth().clickable { picked = if (p.id in picked) picked - p.id else picked + p.id }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(p.id in picked, { picked = if (it) picked + p.id else picked - p.id })
                Column(Modifier.weight(1f)) {
                    Text("${p.brand} ${p.article}".trim(), fontWeight = FontWeight.SemiBold)
                    Text("MRP ${moneyG(app, p.mrp)} · Price ${moneyG(app, p.price)} · ${p.productType}", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Change ${chosen.size} items?") },
        text = { Text("The new prices are saved on these items (app, website and bills from now). Old bills keep their prices. Stock is not changed.") },
        confirmButton = { TextButton(onClick = {
            ask = false; busy = true
            scope.launch {
                var done = 0
                var failed = 0
                for (p in chosen) {
                    try { app.repo.saveProduct(changed(p), isNew = false, stockDeltas = false); done++ } catch (e: Exception) { failed++ }
                }
                busy = false; picked = emptySet()
                toast(ctx, if (failed == 0) "New prices saved on $done items"
                    else "Saved on $done items. $failed items NOT saved, check them and try again")
            }
        }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Cancel") } }
    )
}
