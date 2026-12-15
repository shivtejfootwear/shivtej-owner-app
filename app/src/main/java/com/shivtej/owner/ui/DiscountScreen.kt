package com.shivtej.owner.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.App
import com.shivtej.owner.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One company with its website discount in percent (0 = no discount). */
private data class BrandDisc(val brand: String, val pct: Double)

/** One company (brand) with its active product count. */
private data class CompanyRow(val brand: String, val count: Int)

/**
 * Discount shortcut. Tab 1: company discount on the selling price (website and checkout only).
 * Tab 2: the Website MRP switch. Offline store, POS bills and the app keep the real MRP.
 */
@Composable
fun DiscountScreen(app: App) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Company discount") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Website MRP switch") })
        }
        Box(Modifier.weight(1f)) {
            if (tab == 0) CompanyDiscountTab(app) else WebsiteMrpScreen(app)
        }
    }
}

@Composable
private fun CompanyDiscountTab(app: App) {
    val scope = rememberCoroutineScope()
    val code = app.prefs.ownerCode
    var companies by remember { mutableStateOf<List<CompanyRow>>(emptyList()) }
    var discounts by remember { mutableStateOf<List<BrandDisc>>(emptyList()) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var query by remember { mutableStateOf("") }
    var pctText by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load() = scope.launch {
        loading = true; error = null
        try {
            val (all, d) = withContext(Dispatchers.IO) {
                val a = Api.rpc("owner_list_mrp_switch", JSONObject().put("p_code", code)) as? JSONArray ?: JSONArray()
                val b = Api.rpc("owner_list_discounts", JSONObject().put("p_code", code)) as? JSONArray ?: JSONArray()
                a to b
            }
            companies = (0 until all.length()).mapNotNull { all.optJSONObject(it) }
                .map { CompanyRow(it.optString("brand"), it.optInt("product_count")) }
            discounts = (0 until d.length()).mapNotNull { d.optJSONObject(it) }
                .map { BrandDisc(it.optString("brand"), it.optDouble("pct")) }
        } catch (e: Exception) {
            error = "No internet or server problem. Try again."
        } finally { loading = false }
    }

    // the same % goes to every picked company; 0 removes the discount
    fun save(brands: List<String>, pct: Double) = scope.launch {
        busy = true; error = null
        try {
            withContext(Dispatchers.IO) {
                brands.forEach {
                    Api.rpc("owner_set_discount", JSONObject().put("p_code", code).put("p_brand", it).put("p_pct", pct))
                }
            }
            picked = emptySet(); pctText = ""
            load()
        } catch (e: Exception) {
            val m = e.message.orEmpty()
            error = if (m.contains("PCT_TOO_HIGH")) "Discount must be less than 100." else "Could not save. Check internet and try again."
        } finally { busy = false }
    }

    LaunchedEffect(Unit) { load() }

    val shown = companies.filter { query.isBlank() || it.brand.contains(query.trim(), ignoreCase = true) }
    val pct = pctText.toDoubleOrNull() ?: 0.0

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text("Company discount", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("Pick one or many companies, then enter the discount. The discount is taken on the selling price. The website shows the selling price struck through and the discounted price. Checkout charges the discounted price. Offline store is not changed.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Choose companies (${picked.size} selected)", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            TextButton(enabled = shown.isNotEmpty() && !busy, onClick = { picked = picked + shown.map { it.brand } }) {
                Text("Select all shown")
            }
            TextButton(enabled = picked.isNotEmpty() && !busy, onClick = { picked = emptySet() }) { Text("Clear") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search company") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))

        shown.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { c ->
                    val sel = c.brand in picked
                    OutlinedCard(
                        onClick = { picked = if (sel) picked - c.brand else picked + c.brand },
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = if (sel) Color(0xFFFBE9E7) else MaterialTheme.colorScheme.surface)
                    ) {
                        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = sel, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(c.brand, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text("${c.count} products", fontSize = 10.sp)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
        }
        if (shown.isEmpty() && !loading) Text("No company found.", fontSize = 12.sp)

        OutlinedTextField(
            value = pctText,
            onValueChange = { pctText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(5) },
            label = { Text("Discount on selling price (%)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
        )
        Button(
            onClick = { save(picked.toList(), pct) },
            enabled = picked.isNotEmpty() && pct > 0.0 && pct < 100.0 && !busy,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        ) { Text("Apply discount to ${picked.size} selected") }

        Text("Current discounts", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
        if (discounts.isEmpty() && !loading) {
            Text("No company discount yet.", fontSize = 12.sp)
        }
        discounts.forEach { d ->
            Card(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(d.brand, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("${trimPct(d.pct)}% OFF", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    TextButton(enabled = !busy, onClick = { save(listOf(d.brand), 0.0) }) { Text("Remove") }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun trimPct(v: Double): String = if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()
