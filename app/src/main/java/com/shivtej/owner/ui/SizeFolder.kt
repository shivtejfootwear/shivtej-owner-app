@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.titleOf
import kotlinx.coroutines.launch

/**
 * Size folder: pick the article, then the colour, then the size, and scan the barcode of each piece.
 * Every new barcode adds one piece to that size (stock +1) and is saved with it.
 * A barcode that is already in the system is not added again; the log shows "Already in system".
 */
@Composable
fun SizeFolderScreen(app: App) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    var pid by remember { mutableStateOf<String?>(null) }
    var colour by remember { mutableStateOf<String?>(null) }
    var size by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var addingColour by remember { mutableStateOf(false) }
    var addingSize by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf<List<ScanLog>>(emptyList()) }
    // the same label held in front of the camera is counted once: a code seen again within 4 seconds is ignored
    val recent = remember { HashMap<String, Long>() }

    val product = products.firstOrNull { it.id == pid }
    val variant = product?.variants?.firstOrNull { it.colour == colour }
    val sizeStock = variant?.sizes?.firstOrNull { it.size == size }
    val title = product?.let { titleOf(it.brand, it.article, it.name) } ?: ""

    if (product == null) {
        // step 1: find the article
        val matches = remember(products, query) {
            val q = query.trim().lowercase()
            products.filter {
                q.isEmpty() || listOf(it.article, it.brand, it.name, titleOf(it.brand, it.article, it.name))
                    .any { f -> f.lowercase().contains(q) }
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Step 1: Find the article", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("Then pick the colour and the size, and scan the barcodes of the pieces.", fontSize = 12.sp)
                }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("Search article, brand or name") },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            )
            if (matches.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("No article found", fontSize = 15.sp)
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(matches, key = { it.id }) { p ->
                        Card(onClick = { pid = p.id; colour = null; size = null; query = "" }, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Thumb(p.allImages.firstOrNull(), 56.dp)
                                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                    Text(titleOf(p.brand, p.article, p.name), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text("Pieces in stock: ${p.totalStock}", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        // step 2 and 3: colour, then size
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(product.allImages.firstOrNull(), 56.dp)
                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Pieces in stock: ${product.totalStock}", fontSize = 12.sp)
                    }
                    TextButton(onClick = { pid = null; colour = null; size = null }) { Text("Change") }
                }
            }

            Text("Colour", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            ChipGrid(
                options = product.variants.map { it.colour to it.colour },
                selected = colour, perRow = 3,
                onPick = { colour = it; size = null },
                addText = "Add colour", onAdd = { addingColour = true }
            )

            if (variant != null) {
                Text("Size", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
                ChipGrid(
                    options = variant.sizes.map { it.size to "${it.size} · ${it.qty}" },
                    selected = size, perRow = 4,
                    onPick = { size = it },
                    addText = "Add size", onAdd = { addingSize = true }
                )
                Text("Number after the size = pieces in stock now", fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            }

            if (variant != null && sizeStock != null) {
                val pidNow = product.id
                val colNow = variant.colour
                val sizeNow = sizeStock.size
                Card(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("$title · $colNow · $sizeNow", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Pieces in this size: ${sizeStock.qty}", fontSize = 13.sp)
                        Button(
                            onClick = {
                                log = emptyList(); recent.clear(); scanning = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Scan barcode (camera)") }
                        Text("Each new barcode adds 1 piece to this size. A barcode already in the system is not added again.", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(24.dp))

                if (scanning) {
                    ContinuousScanner(
                        title = "$title · $colNow · $sizeNow",
                        log = log,
                        onCode = { raw ->
                            val code = raw.trim()
                            val now = System.currentTimeMillis()
                            val last = recent[code]
                            if (code.isNotEmpty() && (last == null || now - last > 4000)) {
                                recent[code] = now
                                scope.launch {
                                    runCatching { app.repo.scanIn(pidNow, colNow, sizeNow, code) }
                                        .onSuccess { r ->
                                            val entry = if (r == "OK") {
                                                Beeps.ok(ctx); ScanLog(true, "Added to size $sizeNow")
                                            } else {
                                                Beeps.again(ctx); ScanLog(false, "Already in system")
                                            }
                                            log = (listOf(entry) + log).take(50)
                                        }
                                        .onFailure { Beeps.fail(ctx); toast(ctx, it.message ?: "Not saved") }
                                }
                            }
                        },
                        onDone = { scanning = false }
                    )
                }
            }

            if (addingColour) {
                NameDialog(
                    title = "Add colour", label = "Colour name (e.g. BLACK)",
                    onDismiss = { addingColour = false },
                    onSave = { name ->
                        addingColour = false
                        scope.launch {
                            runCatching { app.repo.addColour(product.id, name) }
                                .onSuccess { saved -> colour = saved; size = null; toast(ctx, "Colour added: $saved") }
                                .onFailure { toast(ctx, it.message ?: "Colour not saved") }
                        }
                    }
                )
            }
            if (addingSize && variant != null) {
                val colNow = variant.colour
                NameDialog(
                    title = "Add size to $colNow", label = "Size (e.g. 7)",
                    onDismiss = { addingSize = false },
                    onSave = { name ->
                        addingSize = false
                        scope.launch {
                            runCatching { app.repo.addSize(product.id, colNow, name) }
                                .onSuccess { size = name.trim(); toast(ctx, "Size added: ${name.trim()}. Scan the piece to add 1.") }
                                .onFailure { toast(ctx, it.message ?: "Size not saved") }
                        }
                    }
                )
            }
        }
    }
}

/** Small dialog with one text box. Save is off while the box is empty. */
@Composable
private fun NameDialog(title: String, label: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text(label) }) },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }, enabled = text.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * Chips in rows of [perRow]. options = (key, text); the key is what is selected and given back by onPick.
 * The last chip is the add chip (plus icon): addText + onAdd.
 */
@Composable
private fun ChipGrid(
    options: List<Pair<String, String>>, selected: String?, perRow: Int, onPick: (String) -> Unit,
    addText: String, onAdd: () -> Unit
) {
    val cells: List<Pair<String, String>?> = options + listOf(null)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cells.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { cell ->
                    if (cell == null) {
                        AssistChip(
                            onClick = onAdd,
                            label = { Text(addText, maxLines = 1, fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        FilterChip(
                            selected = selected == cell.first,
                            onClick = { onPick(cell.first) },
                            label = { Text(cell.second, maxLines = 1, fontSize = 13.sp) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
