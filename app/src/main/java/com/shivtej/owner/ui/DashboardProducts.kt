@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import kotlinx.coroutines.launch
import java.util.Calendar

fun startOfToday(): Long {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}

@Composable
fun Banner(text: String, bg: Color) {
    Surface(color = bg, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(text, color = Color.Black, fontSize = 13.sp, modifier = Modifier.padding(10.dp))
    }
}

// ------------------------------------------------------------------ products list
@Composable
fun ProductsScreen(app: App, nav: Nav, initialFilter: String) {
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(initialFilter) }
    var sizeFilter by remember { mutableStateOf("all") }
    var showCategories by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.repo.mergeCategoriesOnce() }
    val allSizes = remember(products) { products.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { it.size } } }
        .distinct().sortedBy { it.toDoubleOrNull() ?: 9999.0 } }

    val shown = products.filter { p ->
        val q = query.trim().lowercase()
        val matches = q.isEmpty() || com.shivtej.owner.util.ArticleSearch.rank(p.article, q) != null || listOf(p.name, p.article, p.brand, p.category).any { it.lowercase().contains(q) } ||
            p.variants.any { v -> v.colour.lowercase().contains(q) || v.sizes.any { s -> (s.barcodes + s.barcode).any { it.lowercase().contains(q) } } }
        // the size chip (if chosen) decides which stock counts: that size's pieces, otherwise the whole product
        val sizeQty = if (sizeFilter == "all") null else sizeQtyOf(p, sizeFilter)
        val stockNow = sizeQty ?: p.totalStock
        val ok = when (filter) {
            "active" -> p.active && stockNow > 0          // switched on AND has stock to sell
            "inactive" -> !p.active                        // switched off, any stock
            "low" -> if (sizeQty != null) sizeQty == 1 else p.variants.any { v -> v.sizes.any { it.qty == 1 } }
            "out" -> stockNow <= 0                         // no stock (that size, or the whole product)
            else -> sizeFilter == "all" || stockNow > 0    // All: with a size chosen, only the sizes in stock
        }
        val sizeOk = sizeFilter == "all" || sizeQty != null   // the product must have that size at all
        matches && ok && sizeOk
    }.let { l -> if (query.isBlank()) l else com.shivtej.owner.util.ArticleSearch.find(l, query, { it.article }, orElse = { true }) }      // the closest article first

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SlimSearch(query, { query = it }, "Search article, brand, colour, barcode", Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                // product type > category: the category box (ProductTypes / CATEGORY)
                FilledTonalButton(onClick = { showCategories = true }, shape = RoundedCornerShape(20.dp), modifier = Modifier.height(40.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Icon(Icons.Filled.Checklist, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("CATEGORY", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("all" to "All", "active" to "Active", "inactive" to "Inactive", "low" to "Low stock", "out" to "Out of stock")
                    .forEach { (k, l) -> SmallChip(l, filter == k) { filter = k } }
            }
            SizeFilterRow(allSizes, sizeFilter) { sizeFilter = it }
            CheckItemsStrip(products) { nav.go(Route.CheckItems) }
            val hidden = products.size - shown.size
            if (hidden > 0 && (filter != "all" || sizeFilter != "all")) Text("$hidden products hidden by this filter", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            if (shown.isEmpty()) EmptyState(if (products.isEmpty()) "No products yet. Tap + to add your first item." else "No products match.")
            LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
                items(shown, key = { it.id }) { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { nav.go(Route.ProductEdit(p.id)) }.padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Thumb(p.allImages.firstOrNull(), 48.dp)
                        Spacer(Modifier.width(10.dp))
                        // two short lines: name, then category · type · price · colours
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
                            Text(listOf(p.category, p.productType, money(app, p.price), "${p.variants.size} col" + if (!p.active) " · INACTIVE" else "")
                                .filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp,
                                color = if (p.active) MaterialTheme.colorScheme.onSurfaceVariant else RedOut, maxLines = 1)
                            if (sizeFilter != "all") Text("Size $sizeFilter: ${sizeQtyOf(p, sizeFilter) ?: 0} pcs", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        StockBadge(p.totalStock, 1)
                    }
                    HorizontalDivider()
                }
            }
        }
        FloatingActionButton(
            onClick = { nav.go(Route.ProductEdit(null)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        ) { Icon(Icons.Filled.Add, "Add item") }
    }
    if (showCategories) CategoryDialog(app, products) { showCategories = false }
}

/** Pieces in stock of one size (all colours), or null when the product has no such size. */
private fun sizeQtyOf(p: com.shivtej.owner.data.Product, size: String): Int? {
    val rows = p.variants.flatMap { it.sizes }.filter { it.size == size }
    return if (rows.isEmpty()) null else rows.sumOf { it.qty }
}
