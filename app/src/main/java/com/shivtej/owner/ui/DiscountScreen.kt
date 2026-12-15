package com.shivtej.owner.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    var companies by remember { mutableStateOf<List<String>>(emptyList()) }
    var discounts by remember { mutableStateOf<List<BrandDisc>>(emptyList()) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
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
            companies = (0 until all.length()).mapNotNull { all.optJSONObject(it)?.optString("brand") }
            discounts = (0 until d.length()).mapNotNull { d.optJSONObject(it) }
                .map { BrandDisc(it.optString("brand"), it.optDouble("pct")) }
        } catch (e: Exception) {
            error = "No internet or server problem. Try again."
        } finally { loading = false }
    }

    fun save(brand: String, pct: Double) = scope.launch {
        busy = true; error = null
        try {
            withContext(Dispatchers.IO) {
                Api.rpc("owner_set_discount", JSONObject().put("p_code", code).put("p_brand", brand).put("p_pct", pct))
            }
            chosen = null; pctText = ""
            load()
        } catch (e: Exception) {
            val m = e.message.orEmpty()
            error = if (m.contains("PCT_TOO_HIGH")) "Discount must be less than 100." else "Could not save. Check internet and try again."
        } finally { busy = false }
    }

    LaunchedEffect(Unit) { load() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text("Company discount", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("The discount is taken on the selling price. The website shows the selling price struck through and the discounted price. Checkout charges the discounted price. Offline store is not changed.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))

        Text("Choose company", fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Box {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(chosen ?: "Select company", modifier = Modifier.weight(1f))
                Text("▾")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                companies.forEach { c ->
                    DropdownMenuItem(text = { Text(c) }, onClick = { chosen = c; menu = false })
                }
            }
        }
        OutlinedTextField(
            value = pctText,
            onValueChange = { pctText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(5) },
            label = { Text("Discount on selling price (%)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
        Button(
            onClick = { save(chosen!!, pctText.toDoubleOrNull() ?: 0.0) },
            enabled = chosen != null && (pctText.toDoubleOrNull() ?: 0.0) > 0.0 && !busy,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        ) { Text("Save discount") }

        Text("Current discounts", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
        if (discounts.isEmpty() && !loading) {
            Text("No company discount yet.", fontSize = 12.sp)
        }
        discounts.forEach { d ->
            Card(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(d.brand, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("${trimPct(d.pct)}% OFF", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    TextButton(enabled = !busy, onClick = { save(d.brand, 0.0) }) { Text("Remove") }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun trimPct(v: Double): String = if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()
