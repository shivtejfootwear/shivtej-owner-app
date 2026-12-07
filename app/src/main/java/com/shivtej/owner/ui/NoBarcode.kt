@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PhotoCamera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.util.UUID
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
        // a colour is listed when THAT colour has no photo, even if other colours of the item have photos
        val title = titleOf(p.brand, p.article, p.name)
        p.variants.forEach { v ->
            if (v.images.isEmpty()) out.add(NoPhotoRow(p.id, title, p.article, p.brand, p.name, v.colour,
                v.sizes.sumOf { it.qty }, p.allImages.firstOrNull()))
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
/** Turns a saved photo 90 degrees clockwise and saves it as a new file. Returns the new path, or null. */
private fun rotatePhotoFile(ctx: Context, path: String): String? = try {
    val src = BitmapFactory.decodeFile(path)
    val m = Matrix().apply { postRotate(90f) }
    val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    val dir = File(ctx.filesDir, "images").apply { mkdirs() }
    val f = File(dir, UUID.randomUUID().toString() + ".jpg")
    FileOutputStream(f).use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    File(path).delete()
    f.absolutePath
} catch (e: Exception) { null }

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
    var openPid by remember { mutableStateOf<String?>(null) }
    var addRow by remember { mutableStateOf<NoPhotoRow?>(null) }
    var askSource by remember { mutableStateOf(false) }
    var pickedPaths by remember { mutableStateOf<List<String>>(emptyList()) }   // chosen photos, waiting for Done
    var camFile by remember { mutableStateOf<File?>(null) }
    // path bar under the header: No photo > article (the photo sheet stays inside the article)
    val openTitle = openPid?.let { id -> shown.find { it.pid == id }?.title }
    androidx.compose.runtime.SideEffect {
        FolderPath.crumbs.value = if (openPid == null) listOf(
            Crumb("No photo", Icons.Filled.PhotoCamera) {}
        ) else listOf(
            Crumb("No photo", Icons.Filled.PhotoCamera) { openPid = null; addRow = null; askSource = false; pickedPaths = emptyList() },
            Crumb(openTitle ?: "Article", Icons.Filled.Inventory2) { addRow = null; askSource = false; pickedPaths = emptyList() }
        )
    }
    DisposableEffect(Unit) { onDispose { FolderPath.crumbs.value = emptyList() } }
    // Back goes one level up: photo sheet > article detail > article list > Dashboard
    DisposableEffect(openPid, addRow, askSource, pickedPaths) {
        BackSteps.handler.value = {
            when {
                askSource -> { askSource = false; addRow = null; true }
                addRow != null -> { pickedPaths = emptyList(); addRow = null; true }
                openPid != null -> { openPid = null; true }
                else -> false
            }
        }
        onDispose { BackSteps.handler.value = null }
    }

    // Done: the chosen photos are saved to the colour as they are (full photo, no crop)
    fun upload(row: NoPhotoRow?, photos: List<String>) {
        addRow = null
        if (row == null || photos.isEmpty()) return
        scope.launch {
            runCatching {
                val p = app.repo.load(row.pid) ?: error("Item not found")
                val updated = p.copy(variants = p.variants.map { v ->
                    if (v.colour == row.colour) v.copy(images = v.images + photos) else v
                })
                app.repo.saveProduct(updated, isNew = false, stockDeltas = false)
            }.onSuccess { toast(ctx, "Photos submitted: ${row.title} · ${row.colour}") }
                .onFailure { toast(ctx, it.message ?: "Photos not saved") }
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        pickedPaths = pickedPaths + uris.mapNotNull { Images.importUri(ctx, it) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = camFile
        val path = if (ok && f != null) Images.importUri(ctx, Uri.fromFile(f)) else null
        f?.delete()
        if (path != null) pickedPaths = pickedPaths + path
    }
    fun pickGallery() = gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    val pending = addRow
    if (askSource && pending != null) {
        AlertDialog(
            onDismissRequest = { askSource = false; addRow = null },
            title = { Text("Add photo: ${pending.title} · ${pending.colour}") },
            text = { Text("Pick one or more photos from gallery, or take a new photo.") },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        askSource = false
                        val (f, uri) = Images.newCameraTarget(ctx)
                        camFile = f
                        camera.launch(uri)
                    }) { Text("Camera") }
                    TextButton(onClick = { askSource = false; pickGallery() }) { Text("Gallery") }
                }
            },
            dismissButton = { TextButton(onClick = { askSource = false; addRow = null }) { Text("Cancel") } }
        )
    }

    // confirmation: the chosen photos are shown; Done submits them all
    if (pickedPaths.isNotEmpty() && pending != null) {
        ModalBottomSheet(onDismissRequest = { pickedPaths = emptyList(); addRow = null }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${pending.title} · ${pending.colour}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${pickedPaths.size} photo(s) chosen. They are sent as they are, full photo.", fontSize = 12.sp)
                Column(Modifier.verticalScroll(rememberScrollState()).heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    pickedPaths.chunked(3).forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            line.forEach { path ->
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Thumb(path, 96.dp, crop = false)
                                    TextButton(onClick = {
                                        scope.launch {
                                            val np = withContext(Dispatchers.IO) { rotatePhotoFile(ctx, path) }
                                            if (np != null) pickedPaths = pickedPaths.map { if (it == path) np else it }
                                        }
                                    }) { Text("Rotate", fontSize = 12.sp) }
                                }
                            }
                            repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickGallery() }, modifier = Modifier.weight(1f)) { Text("Add more") }
                    Button(onClick = { val photos = pickedPaths; pickedPaths = emptyList(); upload(pending, photos) },
                        modifier = Modifier.weight(1f)) { Text("Done (${pickedPaths.size})") }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Text("Colours without photo: ${rows.size} · Pieces: ${rows.sumOf { it.pieces }}", fontWeight = FontWeight.Bold, fontSize = 15.sp,
            modifier = Modifier.padding(top = 8.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it; openPid = null }, singleLine = true,
            label = { Text("Search article, brand, name or colour") },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
        )

        if (rows.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Every colour has a photo.", fontSize = 15.sp)
            }
        } else if (groups.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No item found for this search", fontSize = 15.sp)
            }
        } else {
            // small boxes, 4 in a line: one box per article
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                gridItems(groups, key = { it.first().pid }) { group ->
                    val first = group.first()
                    val selected = openPid == first.pid
                    Card(
                        onClick = { openPid = if (selected) null else first.pid },
                        colors = CardDefaults.cardColors(containerColor = if (selected) Color(0xFFFDECEA) else Color(0xFFF2F2F2))
                    ) {
                        Column(Modifier.padding(4.dp)) {
                            Box(Modifier.fillMaxWidth().height(46.dp), contentAlignment = Alignment.Center) {
                                Thumb(null, 40.dp, crop = false)   // no article photo on the tile; only colours without photo are named
                            }
                            Text(first.title, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(group.joinToString(", ") { it.colour }, fontWeight = FontWeight.SemiBold, fontSize = 9.sp,
                                color = Color(0xFFC62828), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // the colours of the chosen article, each with its own Add photo
        val open = openPid?.let { id -> groups.firstOrNull { it.first().pid == id } }
        if (open != null) {
            Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(open.first().title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Article: ${open.first().article}", fontSize = 11.sp)
                        }
                        TextButton(onClick = { openPid = null }) { Text("Close") }
                    }
                    open.forEach { r ->
                        HorizontalDivider(Modifier.padding(vertical = 4.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Colour: ${r.colour}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("Stock: ${r.pieces} pieces", fontSize = 11.sp)
                            }
                            Button(onClick = { addRow = r; askSource = true }) { Text("Add photo", fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
    }
}
