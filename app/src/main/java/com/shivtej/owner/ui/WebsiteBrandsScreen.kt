@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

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

/**
 * Website brands (its own menu item): the brands chosen here show first on the website brand list, in this order.
 * Any number can be on top. All brands show together below: one tap puts a brand on top, one more tap takes it off.
 * The brands not on top sit behind "+ Show more" on the website.
 */
@Composable
fun WebsiteBrandsScreen(app: App) {
    val scope = rememberCoroutineScope()
    val code = app.prefs.ownerCode
    var top by remember { mutableStateOf<List<String>>(emptyList()) }     // chosen brands, in order
    var others by remember { mutableStateOf<List<String>>(emptyList()) }  // every other brand, A to Z
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }

    fun load() = scope.launch {
        loading = true; error = null
        try {
            val a = withContext(Dispatchers.IO) { Api.rpc("owner_list_brand_list", JSONObject().put("p_code", code)) } as? JSONArray
                ?: JSONArray()
            val all = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            top = all.filter { !it.isNull("sort_order") }.sortedBy { it.optInt("sort_order") }.map { it.optString("brand") }
            others = all.filter { it.isNull("sort_order") }.map { it.optString("brand") }
            saved = false
        } catch (e: Exception) {
            error = "No internet or server problem. Try again."
        } finally { loading = false }
    }

    fun save() = scope.launch {
        busy = true; error = null
        try {
            val arr = JSONArray(); top.forEach { arr.put(it) }
            withContext(Dispatchers.IO) {
                Api.rpc("owner_save_brand_list", JSONObject().put("p_code", code).put("p_brands", arr))
            }
            saved = true
            load()
        } catch (e: Exception) {
            error = "Could not save: " + (e.message ?: "check internet and try again")
        } finally { busy = false }
    }

    fun move(i: Int, d: Int) {
        val j = i + d
        if (j < 0 || j >= top.size) return
        val l = top.toMutableList(); val t = l[i]; l[i] = l[j]; l[j] = t
        top = l; saved = false
    }

    // one tap on a brand: on top -> off top; not on top -> added to the end of the top list
    fun toggle(b: String) {
        if (b in top) { top = top - b; others = (others + b).sorted() }
        else { top = top + b; others = others - b }
        saved = false
    }

    LaunchedEffect(Unit) { load() }

    val allBrands = (top + others).sorted()   // A to Z, so a tap never moves a chip to another place

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text("Website brands", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("Brands in the top list show first on the website. Any number. The rest show after + Show more.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        if (saved) Text("Saved. The website shows the new list.", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))

        // ---- all brands together: tap to put on top / take off top
        Text("All brands (tap to put on top)", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            allBrands.forEach { b ->
                FilterChip(
                    selected = b in top,
                    enabled = !busy,
                    onClick = { toggle(b) },
                    label = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (BrandLogos.res(b) != null) { BrandMark(b, 18.dp); Spacer(Modifier.width(4.dp)) }
                            Text(b, fontSize = 12.sp)
                        }
                    }
                )
            }
        }
        if (allBrands.isEmpty() && !loading) Text("No brand yet. Add products with a brand first.", fontSize = 12.sp)

        // ---- top list, in order (the website shows these first)
        Text("On top of website (${top.size}), in this order", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
        if (top.isEmpty() && !loading) Text("No brand on top yet. Tap a brand above.", fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        top.forEachIndexed { i, b ->
            Card(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.width(28.dp))
                    Text(b, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton(enabled = i > 0 && !busy, onClick = { move(i, -1) }) { Text("Up") }
                    TextButton(enabled = i < top.size - 1 && !busy, onClick = { move(i, 1) }) { Text("Down") }
                    TextButton(enabled = !busy, onClick = { toggle(b) }) { Text("Remove") }
                }
            }
        }

        Button(
            onClick = { save() },
            enabled = !busy && !loading,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
        ) { Text("Save") }
        Spacer(Modifier.height(24.dp))
    }
}
