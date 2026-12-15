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

/** One brand on the Website MRP switch screen. */
private data class MrpBrand(val brand: String, val count: Int, val on: Boolean)

/**
 * Website MRP switch: the brands ON here show the selling price as MRP on the website (no discount).
 * Offline store, POS bills and this app keep the real MRP.
 */
@Composable
fun WebsiteMrpScreen(app: App) {
    val scope = rememberCoroutineScope()
    val code = app.prefs.ownerCode
    var brands by remember { mutableStateOf<List<MrpBrand>>(emptyList()) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var masterOn by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load() = scope.launch {
        loading = true; error = null
        try {
            val a = withContext(Dispatchers.IO) { Api.rpc("owner_list_mrp_switch", JSONObject().put("p_code", code)) } as? JSONArray
                ?: JSONArray()
            brands = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                MrpBrand(it.optString("brand"), it.optInt("product_count"), it.optBoolean("in_switch"))
            }
            picked = emptySet()
        } catch (e: Exception) {
            error = "No internet or server problem. Try again."
        } finally { loading = false }
        try {
            masterOn = withContext(Dispatchers.IO) { Api.rpc("owner_get_mrp_master", JSONObject().put("p_code", code)) } as? Boolean ?: true
        } catch (e: Exception) { /* keep the last value */ }
    }

    // master switch: ON = brands in the switch show the selling price as MRP on the website; OFF = normal MRP for all
    fun setMaster(on: Boolean) = scope.launch {
        busy = true; error = null
        try {
            withContext(Dispatchers.IO) {
                Api.rpc("owner_set_mrp_master", JSONObject().put("p_code", code).put("p_on", on))
            }
            masterOn = on
        } catch (e: Exception) {
            error = "Could not save. Check internet and try again."
        } finally { busy = false }
    }

    fun setSwitch(names: List<String>, on: Boolean) = scope.launch {
        busy = true; error = null
        try {
            withContext(Dispatchers.IO) {
                names.forEach { Api.rpc("owner_set_mrp_switch", JSONObject().put("p_code", code).put("p_brand", it).put("p_on", on)) }
            }
            load()
        } catch (e: Exception) {
            error = "Could not save. Check internet and try again."
        } finally { busy = false }
    }

    LaunchedEffect(Unit) { load() }

    val onList = brands.filter { it.on }
    val offList = brands.filter { !it.on }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Website MRP switch", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(if (masterOn) "ON" else "OFF", fontWeight = FontWeight.Bold, fontSize = 13.sp,
                color = if (masterOn) Color(0xFF2E7D32) else Color.Gray)
            Switch(checked = masterOn, enabled = !busy, onCheckedChange = { setMaster(it) },
                modifier = Modifier.padding(start = 8.dp))
        }
        Text(if (masterOn) "ON: brands in the switch show the selling price as MRP on the website, with no discount. Offline store is not changed."
             else "OFF: the website shows the normal MRP for every brand. The brand list below is kept.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))

        Text("In switch (website MRP = selling price)", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
        if (onList.isEmpty()) {
            Text("No brand in the switch yet.", fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        } else {
            onList.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { b ->
                        OutlinedCard(Modifier.weight(1f)) {
                            Row(Modifier.padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(b.brand, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text("${b.count} products", fontSize = 11.sp)
                                }
                                TextButton(enabled = !busy, onClick = { setSwitch(listOf(b.brand), false) }) { Text("Remove") }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
            }
        }

        Text("Not in switch", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
        Text("Tap the numbers to select, then Convert to switch.", fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        if (offList.isEmpty() && !loading) {
            Text("No other brand.", fontSize = 12.sp)
        }
        offList.withIndex().toList().chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { (i, b) ->
                    val sel = b.brand in picked
                    OutlinedCard(
                        onClick = { picked = if (sel) picked - b.brand else picked + b.brand },
                        modifier = Modifier.weight(1f),
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = if (sel) Color(0xFFFBE9E7) else MaterialTheme.colorScheme.surface)
                    ) {
                        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(22.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
                                    color = if (sel) Color(0xFFC62828) else Color.Transparent,
                                    border = androidx.compose.foundation.BorderStroke(1.5.dp, if (sel) Color(0xFFC62828) else Color.Gray),
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text("${i + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                            color = if (sel) Color.White else Color.DarkGray)
                                    }
                                }
                            }
                            Column(Modifier.padding(start = 6.dp).weight(1f)) {
                                Text(b.brand, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text("${b.count} products", fontSize = 10.sp)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
        }

        Button(
            onClick = { setSwitch(picked.toList(), true) },
            enabled = picked.isNotEmpty() && !busy,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
        ) { Text("Convert to switch (${picked.size} selected)") }

        Spacer(Modifier.height(24.dp))
    }
}
