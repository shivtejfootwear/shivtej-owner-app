@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.data.Product
import com.shivtej.owner.util.AskFilter
import com.shivtej.owner.util.AskFilters

/** One thing to pick, small as in the approved preview: name, pairs in stock, red when it is picked. */
@Composable
internal fun PickChip(label: String, pairs: Int? = null, on: Boolean = false, down: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val red = MaterialTheme.colorScheme.primary
    val ink = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.height(32.dp).clip(shape).background(if (on) red else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (on) red else MaterialTheme.colorScheme.outline, shape).clickable { onClick() }
            .padding(start = 10.dp, end = if (down) 4.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = ink, maxLines = 1)
        if (pairs != null) Text("  $pairs", fontSize = 11.sp, color = if (on) ink else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        if (down) Icon(Icons.Filled.ArrowDropDown, null, tint = ink, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PickRow(name: String, content: @Composable RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(36.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) { content(); Spacer(Modifier.width(6.dp)) }
    }
}

/** The open filter: for whom, what, more, and how much of it is in stock. */
@Composable
fun AskFilterPanel(all: List<Product>, summary: String, f: AskFilter, order: List<String>, onChange: (AskFilter) -> Unit, onMore: () -> Unit) {
    val now = remember(all) { System.currentTimeMillis() }
    val groups = remember(all, order) { AskFilters.groups(all, order) }
    val types = remember(all, f.group) { AskFilters.types(all, f, now) }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        PickRow("For") {
            PickChip("All", on = f.group.isEmpty()) { onChange(AskFilters.fit(all, f.copy(group = "", type = ""), now)) }
            groups.forEach { g -> PickChip(g.label, g.pairs, f.group == g.value) { onChange(AskFilters.fit(all, f.copy(group = g.value, type = ""), now)) } }
        }
        if (types.isNotEmpty()) PickRow("Type") {
            PickChip("All", on = f.type.isEmpty()) { onChange(f.copy(type = "")) }
            types.forEach { t -> PickChip(t.label, t.pairs, f.type == t.value) { onChange(AskFilters.fit(all, f.copy(type = t.value), now)) } }
        }
        PickRow("More") {
            fun name(set: Set<String>, one: String, many: String, first: String = "") = if (set.isEmpty()) one else if (set.size == 1) first + set.first() else "${set.size} $many"
            PickChip(name(f.brands, "Brand", "brands"), on = f.brands.isNotEmpty(), down = true) { onMore() }
            PickChip(name(f.sizes, "Size", "sizes", "Size "), on = f.sizes.isNotEmpty(), down = true) { onMore() }
            PickChip(name(f.colours, "Colour", "colours"), on = f.colours.isNotEmpty(), down = true) { onMore() }
            PickChip(AskFilters.PRICES.getOrNull(f.price)?.label ?: "Price", on = f.price >= 0, down = true) { onMore() }
            PickChip(if (f.stock.isEmpty()) "Stock" else AskFilters.STOCKS.first { it.first == f.stock }.second, on = f.stock.isNotEmpty(), down = true) { onMore() }
        }
        Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)) {
                Text(if (f.isOn) f.label else "All items", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                Text("  ·  $summary", fontSize = 13.sp, maxLines = 1)
            }
            if (f.isOn) Text("Clear", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onChange(AskFilter()) }.padding(horizontal = 6.dp, vertical = 4.dp))
        }
    }
}

/** The closed filter, one line above the answers: what is picked and how much of it there is. */
@Composable
fun AskFilterBar(f: AskFilter, summary: String, onOpen: () -> Unit, onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onOpen() }.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Tune, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(if (f.isOn) f.label else "All items", fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(summary, fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Text(if (f.isOn) "Change" else "Filter", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = if (f.isOn) 0.dp else 12.dp))
        if (f.isOn) IconButton(onClick = onClear) { Icon(Icons.Filled.Close, "Remove the filter", modifier = Modifier.size(20.dp)) }
    }
}

/** "More filters": brand, size, colour, price, stock. Only what the shop really has (with the rest of the filter) can be picked. */
@Composable
fun AskFilterSheet(all: List<Product>, picked: List<Product>, f: AskFilter, onChange: (AskFilter) -> Unit, onShow: () -> Unit, onClose: () -> Unit) {
    val now = remember(all) { System.currentTimeMillis() }
    val brands = remember(all, f) { AskFilters.brands(all, f, now) }
    val sizes = remember(all, f) { AskFilters.sizes(all, f, now) }
    val colours = remember(all, f) { AskFilters.colours(all, f, now) }
    var allBrands by remember { mutableStateOf(false) }
    var allColours by remember { mutableStateOf(false) }
    fun Set<String>.flip(v: String) = if (v in this) this - v else this + v
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("More filters", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val top = f.copy(brands = emptySet(), sizes = emptySet(), colours = emptySet(), price = -1, stock = "")
                if (top.isOn) Text(top.label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { onChange(AskFilter(group = f.group, type = f.type)) }) { Text("Clear all", color = MaterialTheme.colorScheme.primary) }
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            // a picked value stays in the list even when nothing is left of it, so it can be taken off
            PickGroup("Brand") {
                val shown = if (allBrands || brands.size <= 9) brands else brands.filterIndexed { i, b -> i < 8 || b.value in f.brands }
                (f.brands - shown.map { it.value }.toSet()).forEach { b -> PickChip(b, 0, true) { onChange(f.copy(brands = f.brands - b)) } }
                shown.forEach { b -> PickChip(b.label, b.pairs, b.value in f.brands) { onChange(f.copy(brands = f.brands.flip(b.value))) } }
                if (shown.size < brands.size) PickChip("+ ${brands.size - shown.size} more") { allBrands = true }
            }
            PickGroup("Size") {
                AskFilters.sortSizes((sizes + f.sizes).toSet()).forEach { s -> PickChip(s, on = s in f.sizes) { onChange(f.copy(sizes = f.sizes.flip(s))) } }
            }
            PickGroup("Colour") {
                val shown = if (allColours || colours.size <= 9) colours else colours.filterIndexed { i, c -> i < 8 || c.value in f.colours }
                (f.colours - shown.map { it.value }.toSet()).forEach { c -> PickChip(c, 0, true) { onChange(f.copy(colours = f.colours - c)) } }
                shown.forEach { c -> PickChip(c.label, c.pairs, c.value in f.colours) { onChange(f.copy(colours = f.colours.flip(c.value))) } }
                if (shown.size < colours.size) PickChip("+ ${colours.size - shown.size} more") { allColours = true }
            }
            PickGroup("Price") {
                AskFilters.PRICES.forEachIndexed { i, p -> PickChip(p.label, on = f.price == i) { onChange(f.copy(price = if (f.price == i) -1 else i)) } }
            }
            PickGroup("Stock") {
                AskFilters.STOCKS.forEach { (k, name) -> PickChip(name, on = f.stock == k) { onChange(f.copy(stock = k)) } }
            }
        }
        Button(onClick = onShow, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).height(46.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)) {
            Text(AskFilters.showText(picked, f), fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun PickGroup(name: String, content: @Composable () -> Unit) {
    Text(name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}
