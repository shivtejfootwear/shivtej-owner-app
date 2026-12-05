@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.shivtej.owner.data.Product
import com.shivtej.owner.data.titleOf
import com.shivtej.owner.util.Images
import kotlinx.coroutines.launch
import java.io.File

/** One size that still has pieces without a barcode. */
internal data class NoBcRow(
    val pid: String, val title: String, val article: String, val colour: String, val size: String,
    val total: Int, val barcoded: Int, val photo: String?
) {
    val missing: Int get() = total - barcoded
}

/** The size a scan is being assigned to. */
private data class NoBcTarget(val pid: String, val colour: String, val size: String, val label: String)

/** Every size where the stock is more than the barcoded pieces: those pieces have no barcode yet. */
internal fun noBarcodeRows(products: List<Product>): List<NoBcRow> {
    val out = ArrayList<NoBcRow>()
    products.forEach { p ->
        val title = titleOf(p.brand, p.article, p.name)
        p.variants.forEach { v ->
            v.sizes.forEach { s ->
                val barcoded = minOf(s.qty, s.barcodes.size)
                if (s.qty > barcoded) out.add(NoBcRow(p.id, title, p.article, v.colour, s.size, s.qty, barcoded,
                    v.images.firstOrNull() ?: p.allImages.firstOrNull()))
            }
        }
    }
    return out.sortedWith(compareBy({ it.title }, { it.colour }))
}

/**
 * Dashboard shortcut "No barcode pieces": every piece in stock that has no barcode yet, by item and colour.
 * Pressing "बारकोड लगाएँ" on a size and scanning the piece's label gives it that barcode;
 * one less piece is then in the list, and when none is left the size goes off the list.
 */
@Composable
private fun NoBarcodeBody(app: App) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val rows = remember(products) { noBarcodeRows(products) }
    var query by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<NoBcTarget?>(null) }

    val shown = remember(rows, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) rows else rows.filter {
            it.title.lowercase().contains(q) || it.colour.lowercase().contains(q) || it.size.lowercase().contains(q)
        }
    }
    val totalPieces = rows.sumOf { it.total }
    val missingPieces = rows.sumOf { it.missing }
    // groups: one card per item and colour
    val groups = remember(shown) { shown.groupBy { it.pid to it.colour }.values.toList() }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("बिना बारकोड वाले पीस: $missingPieces", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("स्टॉक में कुल पीस: $totalPieces · बारकोड वाले: ${totalPieces - missingPieces}",
                    fontSize = 13.sp)
                Text("किसी साइज़ पर \"बारकोड लगाएँ\" दबाइए, फिर उस पीस का लेबल स्कैन कीजिए। स्कैन होते ही वह पीस लिस्ट से हट जाएगा।",
                    fontSize = 12.sp)
            }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            label = { Text("आर्टिकल, रंग या साइज़ खोजें") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        )

        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("सभी पीस पर बारकोड लगा है। कोई पीस बाकी नहीं।", fontSize = 15.sp)
            }
        } else if (groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("खोज से कोई आइटम नहीं मिला", fontSize = 15.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(groups, key = { g -> g.first().pid + "|" + g.first().colour }) { group ->
                    val first = group.first()
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // the item's photo, as it is (not cropped), so the owner knows which article this is
                                Thumb(first.photo, 84.dp, crop = false)
                                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                    Text(first.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("रंग: ${first.colour}", fontSize = 13.sp)
                                }
                            }
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            group.forEach { r ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("साइज़ ${r.size}", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                        Text("बिना बारकोड: ${r.missing} (कुल ${r.total}, बारकोड वाले ${r.barcoded})", fontSize = 12.sp)
                                    }
                                    Button(onClick = {
                                        target = NoBcTarget(r.pid, r.colour, r.size, "${r.title} · ${r.colour} · ${r.size}")
                                    }) { Text("बारकोड लगाएँ") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    target?.let { t ->
        ScannerDialog(
            title = "Scan barcode for ${t.label}",
            onResult = { code ->
                val c = code.trim()
                target = null
                if (c.isNotEmpty()) scope.launch {
                    val hit = app.repo.lookup(c)
                    when {
                        hit != null && hit.product.id == t.pid && hit.colour == t.colour && hit.size.size == t.size -> {
                            Beeps.again(ctx); toast(ctx, "यह बारकोड इसी साइज़ पर पहले से लगा है")
                        }
                        hit != null -> {
                            Beeps.fail(ctx)
                            toast(ctx, "यह बारकोड दूसरे आइटम पर लगा है: ${titleOf(hit.product.brand, hit.product.article, hit.product.name)} ${hit.colour} ${hit.size.size}")
                        }
                        else -> runCatching { app.repo.assignBarcode(t.pid, t.colour, t.size, c) }
                            .onSuccess { Beeps.ok(ctx); toast(ctx, "बारकोड लग गया: ${t.label}") }
                            .onFailure { Beeps.fail(ctx); toast(ctx, it.message ?: "बारकोड नहीं लगा") }
                    }
                }
            },
            onDismiss = { target = null }
        )
    }
}

/** One colour of an item that has no photo yet. */
internal data class NoPhotoRow(
    val pid: String, val title: String, val article: String, val brand: String, val name: String,
    val colour: String, val pieces: Int, val photo: String?
)

/** Every colour of an item that has no photo at all. */
internal fun noPhotoRows(products: List<Product>): List<NoPhotoRow> {
    val out = ArrayList<NoPhotoRow>()
    products.forEach { p ->
        // only an item with not one photo (no item photo and no colour photo) is listed; all its colours are shown
        if (p.allImages.isEmpty()) {
            val title = titleOf(p.brand, p.article, p.name)
            p.variants.forEach { v ->
                out.add(NoPhotoRow(p.id, title, p.article, p.brand, p.name, v.colour, v.sizes.sumOf { it.qty }, null))
            }
        }
    }
    return out.sortedWith(compareBy({ it.title }, { it.colour }))
}

/**
 * Stock screen with two tabs: "No barcode pieces" (the existing list) and "No photo pieces"
 * (colours with no photo; the owner adds one or more photos per colour, each cropped to a square).
 */
@Composable
fun NoBarcodeScreen(app: App) {
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val noBc = remember(products) { noBarcodeRows(products).sumOf { it.missing } }
    val noPhoto = remember(products) { noPhotoRows(products).sumOf { it.pieces } }
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("No barcode pieces ($noBc)", maxLines = 1, fontSize = 13.sp) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("No photo pieces ($noPhoto)", maxLines = 1, fontSize = 13.sp) })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tab == 0) NoBarcodeBody(app) else NoPhotoPanel(app)
        }
    }
}

/**
 * "No photo pieces" tab. Pressing "Add photo" on a colour asks for gallery or camera,
 * then each chosen photo opens the square crop, and the cropped photos are saved to that colour.
 */
@Composable
private fun NoPhotoPanel(app: App) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val rows = remember(products) { noPhotoRows(products) }
    var query by remember { mutableStateOf("") }
    val shown = remember(rows, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) rows else rows.filter {
            it.title.lowercase().contains(q) || it.article.lowercase().contains(q) || it.brand.lowercase().contains(q) ||
                it.name.lowercase().contains(q) || it.colour.lowercase().contains(q)
        }
    }
    val groups = remember(shown) { shown.groupBy { it.pid }.values.toList() }

    var addRow by remember { mutableStateOf<NoPhotoRow?>(null) }
    var askSource by remember { mutableStateOf(false) }
    var queue by remember { mutableStateOf<List<String>>(emptyList()) }   // photos waiting for the crop
    var done by remember { mutableStateOf<List<String>>(emptyList()) }    // cropped photos ready to save
    var camFile by remember { mutableStateOf<File?>(null) }

    // all photos handled: save them to the colour
    fun finish() {
        val row = addRow; val photos = done
        addRow = null; done = emptyList(); queue = emptyList()
        if (row == null || photos.isEmpty()) return
        scope.launch {
            runCatching {
                val p = app.repo.load(row.pid) ?: error("Item not found")
                val updated = p.copy(variants = p.variants.map { v ->
                    if (v.colour == row.colour) v.copy(images = v.images + photos) else v
                })
                app.repo.saveProduct(updated, isNew = false)
            }.onSuccess { toast(ctx, "Photo added: ${row.title} · ${row.colour}") }
                .onFailure { toast(ctx, it.message ?: "Photo not saved") }
        }
    }

    // one photo finished (cropped) or skipped (out == null)
    fun advance(out: String?) {
        if (out != null) done = done + out
        queue = queue.drop(1)
        if (queue.isEmpty()) finish()
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        val paths = uris.mapNotNull { Images.importUri(ctx, it) }
        if (paths.isEmpty()) addRow = null else { done = emptyList(); queue = paths }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = camFile
        val path = if (ok && f != null) Images.importUri(ctx, Uri.fromFile(f)) else null
        f?.delete()
        if (path == null) addRow = null else { done = emptyList(); queue = listOf(path) }
    }

    val pending = addRow
    if (askSource && pending != null) {
        AlertDialog(
            onDismissRequest = { askSource = false; addRow = null },
            title = { Text("Add photo: ${pending.title} · ${pending.colour}") },
            text = { Text("Pick one or more photos from gallery, or take a new photo. Each photo is cropped to a square before it is saved.") },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        askSource = false
                        val (f, uri) = Images.newCameraTarget(ctx)
                        camFile = f
                        camera.launch(uri)
                    }) { Text("Camera") }
                    TextButton(onClick = {
                        askSource = false
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text("Gallery") }
                }
            },
            dismissButton = { TextButton(onClick = { askSource = false; addRow = null }) { Text("Cancel") } }
        )
    }

    queue.firstOrNull()?.let { src ->
        key(src) {
            CropPhotoDialog(srcPath = src, onSave = { out -> advance(out) }, onCancel = { advance(null) })
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Colours without photo: ${rows.size}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Press \"Add photo\" on a colour. You can add more than one photo per colour. Each photo is cropped before it is saved.",
                    fontSize = 12.sp)
            }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            label = { Text("Search article, brand, name or colour") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        )

        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Every colour has a photo.", fontSize = 15.sp)
            }
        } else if (groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No item found for this search", fontSize = 15.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(groups, key = { g -> g.first().pid }) { group ->
                    val first = group.first()
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Thumb(first.photo, 84.dp, crop = false)
                                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                    Text(first.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("Article: ${first.article}", fontSize = 12.sp)
                                }
                            }
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            group.forEach { r ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Colour: ${r.colour}", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                        Text("Stock: ${r.pieces} pieces", fontSize = 12.sp)
                                    }
                                    Button(onClick = { addRow = r; askSource = true }) { Text("Add photo") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
