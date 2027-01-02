@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.App
import com.shivtej.owner.data.CatType
import com.shivtej.owner.data.CustomMaterial
import com.shivtej.owner.data.CustomMaterials
import com.shivtej.owner.data.ItemDescription
import com.shivtej.owner.data.PRODUCT_TYPE_START
import com.shivtej.owner.data.Product
import com.shivtej.owner.data.capName
import com.shivtej.owner.data.openCategories
import com.shivtej.owner.data.SizePreset
import com.shivtej.owner.data.SizePresets
import com.shivtej.owner.data.SizeStock
import com.shivtej.owner.data.Variant
import com.shivtej.owner.util.ArticleSearch
import com.shivtej.owner.util.Images
import com.shivtej.owner.util.ItemCheck
import com.shivtej.owner.util.Videos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Round see-through red badge: total pieces of the colour being scanned. */
@Composable
internal fun StockTotalBadge(total: Int, modifier: Modifier = Modifier) {
    Box(modifier.size(46.dp).clip(CircleShape).background(Color(0x8CC62828))
        .border(2.dp, Color(0xB3FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
        Text("$total", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

/** One size of one colour. Every piece has its own barcode: qty 3 means 3 barcodes in [codes]. */
class SizeDraft(size: String = "", qty: String = "0", initial: List<String> = emptyList(), mrp: String = "", price: String = "") {
    var size by mutableStateOf(size)
    var qty by mutableStateOf(qty)
    var mrp by mutableStateOf(mrp)              // Extra size groups only: MRP for this size; empty = the product MRP
    var price by mutableStateOf(price)          // Extra size groups only: selling price; empty = the product price
    val codes = mutableStateListOf<String>().apply { addAll(initial.map { it.trim() }.filter { it.isNotEmpty() }) }
    var scanText by mutableStateOf("")          // what the scanner typed into this size's scan box
    var scanJob: Job? = null                    // waits a moment so the whole code is in before it is added
    val scanFocus = FocusRequester()            // the scan box of this size
}


class VariantDraft(colour: String = "", images: List<String> = emptyList(), sizes: List<SizeDraft> = emptyList()) {
    var origColour = ""                         // the colour name as saved before this edit ("" = a new colour)
    var colour by mutableStateOf(colour)
    val images = mutableStateListOf<String>().apply { addAll(images) }
    val sizes = mutableStateListOf<SizeDraft>().apply { addAll(sizes) }
}

class ProductDraft(var id: String) {
    var article by mutableStateOf("")
    var name by mutableStateOf("")
    var brand by mutableStateOf("")
    var category by mutableStateOf("")
    var productType by mutableStateOf("")
    var subCategory by mutableStateOf("")   // category under the product type (e.g. V BELT under चप्पल)
    var description by mutableStateOf("")
    var use by mutableStateOf(ItemDescription.DEFAULT_USE)              // Add Item only: Regular or Fancy (function)
    var material by mutableStateOf(ItemDescription.DEFAULT_MATERIAL)    // Add Item only: one material, built-in or custom
    var mrp by mutableStateOf("")
    var price by mutableStateOf("")
    var active by mutableStateOf(true)
    var newItem by mutableStateOf(true)   // a new product is NEW by default; the owner can switch it off
    val images = mutableStateListOf<String>()
    val videos = mutableStateListOf<String>()
    val variants = mutableStateListOf<VariantDraft>()
    val renames = mutableMapOf<String, String>()   // old colour name -> new colour name, sent with the save

    /**
     * A colour renamed in this form (e.g. TAN -> BLACK) keeps its sizes, barcodes and photos.
     * If the new name already exists on this product, its sizes are added to that colour (same size: qty and barcodes added).
     */
    fun mergeRenamed() {
        for (v in variants.toList()) {
            val old = v.origColour.trim()
            val new = v.colour.trim()
            if (old.isEmpty() || new.isEmpty() || old == new) continue
            renames[old] = new
            val target = variants.firstOrNull { it !== v && it.origColour.trim() == new && it.colour.trim().equals(new, ignoreCase = true) }
                ?: continue
            for (s in v.sizes.toList()) {
                val t = target.sizes.firstOrNull { it.size.trim().equals(s.size.trim(), ignoreCase = true) }
                if (t == null) target.sizes.add(s) else {
                    t.qty = ((t.qty.toIntOrNull() ?: 0) + (s.qty.toIntOrNull() ?: 0)).toString()
                    for (c in s.codes.toList()) if (c !in t.codes) t.codes.add(c)
                }
            }
            for (img in v.images.toList()) if (img !in target.images) target.images.add(img)
            variants.remove(v)
        }
    }

    fun fill(p: Product) {
        renames.clear()
        article = p.article; name = p.name; brand = p.brand; category = p.category; description = p.description
        productType = p.productType
        subCategory = p.subCategory
        mrp = p.mrp.toBigDecimal().stripTrailingZeros().toPlainString()
        price = p.price.toBigDecimal().stripTrailingZeros().toPlainString()
        active = p.active; newItem = p.newItem
        images.clear(); images.addAll(p.images)
        videos.clear(); videos.addAll(p.videos)
        variants.clear()
        p.variants.forEach { v ->
            variants.add(VariantDraft(v.colour, v.images, v.sizes.map {
                SizeDraft(it.size, it.qty.toString(), it.barcodes.ifEmpty { listOfNotNull(it.barcode.takeIf { b -> b.isNotBlank() }) },
                    mrpText(it.mrp), mrpText(it.price))
            }).also { it.origColour = v.colour })
        }
    }

    /** Every barcode already on this product (so new ones never repeat them). */
    fun takenCodes(): MutableSet<String> =
        variants.flatMap { it.sizes }.flatMap { it.codes }.map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()

    fun build() = Product(
        id, article.trim(), name.trim(), brand.trim(), category.trim(), description.trim(),
        mrp.toDoubleOrNull() ?: 0.0, price.toDoubleOrNull() ?: 0.0, active, newItem, images.toList(),
        variants.map { v ->
            Variant(v.colour.trim(), v.images.toList(),
                v.sizes.map { SizeStock(it.size.trim(), it.qty.toIntOrNull() ?: 0, it.codes.firstOrNull() ?: "", it.codes.toList(),
                    it.mrp.toDoubleOrNull()?.takeIf { m -> m > 0 } ?: 0.0,
                    it.price.toDoubleOrNull()?.takeIf { p -> p > 0 } ?: 0.0) })
        },
        videos.toList(),
        productType.trim(),
        subCategory = subCategory.trim()
    )
}

@Composable
fun ProductEditScreen(app: App, nav: Nav, id: String?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val draft = remember {
        ProductDraft(id ?: UUID.randomUUID().toString()).also { d ->
            // a NEW item starts with the saved defaults filled in
            if (id == null) {
                d.brand = ItemDefaults.get(ctx, "brand") ?: ""
                d.productType = ItemDefaults.get(ctx, "type") ?: ""
                d.subCategory = ItemDefaults.get(ctx, "subcat") ?: ""
                d.category = ItemDefaults.get(ctx, "category") ?: ""
                // the last Use and Material picked stay the default for the next new item (saved on this phone)
                d.use = ItemDefaults.get(ctx, "use") ?: ItemDescription.DEFAULT_USE
                d.material = ItemDefaults.get(ctx, "material") ?: ItemDescription.DEFAULT_MATERIAL
            }
        }
    }
    // the stock of each size as this screen loaded it ("colour|size" -> qty). Save applies only the owner's own change
    // on top of the stock that is current at save time, so a sync that happened while this screen was open is not undone
    val loadedQty = remember { HashMap<String, Int>() }
    // the defaults shown as green dots (only on a NEW item); null = no default for that box
    var defaults by remember {
        mutableStateOf(if (id == null) listOf("brand", "type", "subcat", "category").associateWith { ItemDefaults.get(ctx, it) } else emptyMap())
    }
    fun setDefault(key: String, value: String?) {
        ItemDefaults.set(ctx, key, value)
        defaults = defaults + (key to value)
    }
    // the green / red dot for a box: tap = set the typed value as default, or remove it. Tapping the box to type removes it.
    fun dotFor(key: String, current: () -> String): (@Composable () -> Unit)? {
        if (id != null) return null
        return {
            DefaultDot(isDefault = defaults[key] != null) {
                if (defaults[key] != null) setDefault(key, null)
                else current().trim().takeIf { it.isNotEmpty() }?.let { setDefault(key, it) }
            }
        }
    }
    val onFocusClear: (String) -> () -> Unit = { key -> { if (defaults[key] != null) setDefault(key, null) } }
    val blankId = remember { draft.id }   // the id a NEW item gets; used again when the owner types over a suggested article
    // a scanned barcode that belongs to another product: shown at once, not added
    var foreignCode by remember { mutableStateOf<Pair<String, String>?>(null) }
    foreignCode?.let { (code, owner) ->
        AlertDialog(
            onDismissRequest = { foreignCode = null },
            title = { Text("Barcode already in use") },
            text = { Text("$code belongs to:\n$owner\n\nIt is not added to this product.") },
            confirmButton = { TextButton(onClick = { foreignCode = null }) { Text("OK") } })
    }
    var loaded by remember { mutableStateOf(id == null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var scanTarget by remember { mutableStateOf<SizeDraft?>(null) }
    val withCamera = rememberWithCamera()
    var brandList by remember { mutableStateOf<List<String>>(emptyList()) }
    var typeList by remember { mutableStateOf<List<String>>(PRODUCT_TYPE_START) }
    val categoryTree = app.repo.categoryTree()   // read again on every change, so a new category shows at once
    var articleList by remember { mutableStateOf<List<String>>(emptyList()) }
    var savedProducts by remember { mutableStateOf<List<Product>>(emptyList()) }   // article suggestions (with photo)
    var pickedFrom by remember { mutableStateOf<Product?>(null) }   // a suggestion was tapped: this item is updated, not a new one
    // Save is pressed but something is missing: article, category, product type, or a selling price above the MRP
    var checking by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }          // the empty boxes are red after that
    val saveNow: () -> Unit = {
        scope.launch {
            try {
                draft.mergeRenamed()
                val built = draft.build()
                val toSave = if (id == null) built else built.copy(variants = built.variants.map { v ->
                    v.copy(sizes = v.sizes.map { s ->
                        val base = loadedQty[v.colour + "|" + s.size]
                        val now = app.repo.stockNow(built.id, v.colour, s.size)
                        // the owner's change = typed qty minus the qty this screen loaded; applied on the stock that is current now
                        if (base == null || now == null) s else s.copy(qty = (now + (s.qty - base)).coerceAtLeast(0))
                    })
                })
                app.repo.saveProduct(toSave, isNew = id == null && pickedFrom == null, moves = draft.renames.toMap())
                toast(ctx, "Saved")
                nav.back()
            } catch (e: IllegalArgumentException) {
                error = e.message
            }
        }
    }
    var colourList by remember { mutableStateOf<List<String>>(COLOUR_START) }
    var categories by remember { mutableStateOf(categoriesFrom(app.repo.prefs.categoryList)) }
    var customMats by remember { mutableStateOf(app.repo.customMaterials()) }   // "+ Add custom" materials (update 51)
    fun pickUse(u: String) { draft.use = u; ItemDefaults.set(ctx, "use", u) }
    fun pickMaterial(m: String) { draft.material = m; ItemDefaults.set(ctx, "material", m) }
    var reorderingCategories by remember { mutableStateOf(false) }
    // update 21: the saved size groups ("+ Custom" / "+ Extra size") and the dialogs that use them
    var presets by remember { mutableStateOf(app.repo.sizePresets()) }
    var openColour by remember { mutableStateOf<VariantDraft?>(null) }                // colour being scanned into (Add Item badge)
    var groupFor by remember { mutableStateOf<Pair<VariantDraft, String>?>(null) }   // colour + kind of the group dialog
    var extraFor by remember { mutableStateOf<VariantDraft?>(null) }                 // colour for the Small / Big chooser
    var plusAfter by remember { mutableStateOf<SizeDraft?>(null) }   // the size whose "+ Size" box is open
    var plusText by remember { mutableStateOf("") }                  // what was typed in that box

    LaunchedEffect(id) {
        if (id != null) {
            app.repo.load(id)?.let { p ->
                draft.fill(p)
                loadedQty.clear()
                p.variants.forEach { v -> v.sizes.forEach { s -> loadedQty[v.colour + "|" + s.size] = s.qty } }
            }
            loaded = true
        }
    }
    // a NEW item's description is written from the boxes above, the Use and the Material.
    // A saved article loaded from the suggestions keeps its own saved description.
    LaunchedEffect(id, pickedFrom, draft.brand, draft.article, draft.productType, draft.category, draft.use, draft.material) {
        if (id == null && pickedFrom == null) {
            draft.description = ItemDescription.build(
                draft.brand, draft.article, draft.productType, draft.category, draft.use, draft.material)
        }
    }
    LaunchedEffect(Unit) {
        brandList = app.repo.knownBrands()
        typeList = (app.repo.knownProductTypes() + app.repo.categoryTree().map { it.name }).distinctBy { it.lowercase() }
        articleList = app.repo.knownArticles()
        savedProducts = app.repo.productsNow()
        colourList = (COLOUR_START + app.repo.productsNow().flatMap { p -> p.variants.map { it.colour.trim() } })
            .map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
    }

    // ---- image pickers
    var target by remember { mutableStateOf<SnapshotStateList<String>?>(null) }
    var camFile by remember { mutableStateOf<File?>(null) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        uris.forEach { u -> Images.importUri(ctx, u)?.let { target?.add(it) } }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = camFile
        if (ok && f != null) {
            Images.importUri(ctx, Uri.fromFile(f))?.let { target?.add(it) }
            f.delete()
        }
    }
    fun pickGallery(list: SnapshotStateList<String>) {
        target = list
        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    fun takePhoto(list: SnapshotStateList<String>) {
        withCamera {
            target = list
            val (f, uri) = Images.newCameraTarget(ctx)
            camFile = f
            camera.launch(uri)
        }
    }

    // ---- video picker (gallery only). Replace uses the position of the video that was tapped.
    var videoReplaceAt by remember { mutableStateOf(-1) }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { uris ->
        val at = videoReplaceAt
        videoReplaceAt = -1
        if (uris.isNotEmpty()) scope.launch {
            var first = true
            for (u in uris) {
                try {
                    val path = withContext(Dispatchers.IO) { Videos.importUri(ctx, u) }
                    if (path == null) toast(ctx, "This video can not be read.")
                    else if (at >= 0 && first && at < draft.videos.size) draft.videos[at] = path
                    else draft.videos.add(path)
                } catch (e: IllegalArgumentException) {
                    toast(ctx, e.message ?: Videos.TOO_BIG)
                }
                first = false
            }
        }
    }
    fun pickVideos(replaceAt: Int) {
        videoReplaceAt = replaceAt
        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    if (!loaded) { EmptyState("Loading..."); return }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (reorderingCategories) {
            CategoryOrderDialog(categories,
                onSave = { list ->
                    app.repo.prefs.categoryList = list.joinToString(",")
                    categories = list
                    reorderingCategories = false
                },
                onCancel = { reorderingCategories = false })
        }

        SectionTitle("Photos")
        ImageRow(draft.images, { pickGallery(draft.images) }, { takePhoto(draft.images) }, colours = draft.variants)

        SectionTitle("Videos (optional, up to 25 MB each)")
        VideoList(draft.videos, onAdd = { pickVideos(-1) }, onReplace = { i -> pickVideos(i) })

        SectionTitle("Product details")
        if (id == null) ArticleSuggestField(draft.article, savedProducts, pickedFrom, draft.brand, bad = tried && draft.article.isBlank(),
            onTyped = { draft.article = it; pickedFrom = null; draft.id = blankId },
            onPick = { p -> draft.fill(p); draft.id = p.id; pickedFrom = p })
        else ArticleField(draft.article, articleList) { draft.article = it }
        BrandField(draft.brand, brandList, dot = dotFor("brand") { draft.brand }, onFocus = onFocusClear("brand")) { draft.brand = it }
        TypeField(draft.productType, typeList, dot = dotFor("type") { draft.productType }, onFocus = onFocusClear("type"), bad = tried && draft.productType.isBlank()) { draft.productType = it }
        SubCategoryField(draft.productType, draft.subCategory, categoryTree, dot = dotFor("subcat") { draft.subCategory }, onFocus = onFocusClear("subcat")) { draft.subCategory = it }
        CategoryField(draft.category, categories,
            onChange = { draft.category = it },
            onChangeOrder = { reorderingCategories = true },
            dot = dotFor("category") { draft.category }, onFocus = onFocusClear("category"), bad = tried && draft.category.isBlank())
        if (id == null) {
            UseAndMaterialPicks(
                use = draft.use, onUse = { pickUse(it) },
                material = draft.material, custom = customMats, onMaterial = { pickMaterial(it) },
                onAddCustom = { typed ->
                    val clean = typed.trim()
                    val builtIn = ItemDescription.BUILT_IN_MATERIALS.firstOrNull { CustomMaterials.sameName(it, clean) }
                    when {
                        clean.isEmpty() -> Unit
                        clean.length > 40 -> toast(ctx, "A material name can be up to 40 letters")
                        builtIn != null -> pickMaterial(builtIn)
                        else -> scope.launch {
                            // the same name already on the server comes back as it is: no copy is made
                            val m = app.repo.addCustomMaterial(clean)
                            customMats = app.repo.customMaterials()
                            pickMaterial(m.name)
                        }
                    }
                })
        }
        Field("Description", draft.description, single = false) { draft.description = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("MRP", draft.mrp, Modifier.weight(1f), KeyboardType.Number) { draft.mrp = it }
            Field("Selling price *", draft.price, Modifier.weight(1f), KeyboardType.Number) { draft.price = it }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(draft.active, { draft.active = it }); Spacer(Modifier.width(8.dp)); Text("Active (visible for sale)")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(draft.newItem, { draft.newItem = it }); Spacer(Modifier.width(8.dp)); Text("New item")
        }

        SectionTitle("Colours, sizes and stock")
        Text("Each colour has its own sizes and stock.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        draft.variants.forEach { v ->
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            SuggestField("Colour *", v.colour, suggestionsFor(v.colour, colourList)) { v.colour = it }
                        }
                        IconButton(onClick = {
                            pendingRemove = "Remove colour \"${v.colour}\" with all its sizes and stock?" to { draft.variants.remove(v); Unit }
                        }) { Icon(Icons.Filled.Delete, "Remove colour") }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Photos of this colour", fontSize = 12.sp)
                    ImageRow(v.images, { pickGallery(v.images) }, { takePhoto(v.images) })
                    Spacer(Modifier.height(8.dp))
                    Text("Sizes", fontWeight = FontWeight.SemiBold)
                    // a scanned piece is added to the size whose scan box has the focus; no button press needed
                    // puts the cursor back on this size's scan box, so the next piece goes to the same size
                    fun keepHere(size: SizeDraft) { runCatching { size.scanFocus.requestFocus() } }
                    fun acceptScan(size: SizeDraft, code: String) {
                        openColour = v
                        size.scanText = ""
                        if (code.isEmpty()) return
                        if (size.codes.contains(code)) { Beeps.again(ctx); toast(ctx, "This barcode is already on this size"); keepHere(size); return }
                        if (draft.takenCodes().contains(code)) { Beeps.fail(ctx); toast(ctx, "This barcode is already used on this product"); keepHere(size); return }
                        scope.launch {
                            val other = app.repo.otherOwnerOf(code, draft.id)
                            if (other != null) { Beeps.fail(ctx); foreignCode = code to other; keepHere(size); return@launch }
                            size.codes.add(code)
                            Beeps.ok(ctx)
                            // every scan adds one piece to this size's quantity by itself
                            size.qty = ((size.qty.toIntOrNull() ?: 0) + 1).toString()
                            keepHere(size)
                        }
                    }
                    // one finished scan: with Barcode check ON a code that is not a valid 13-digit barcode is refused
                    fun finishScan(size: SizeDraft, code: String) {
                        if (code.isEmpty()) return
                        if (app.repo.prefs.barcodeCheck && !isValidEan13(code)) {
                            Beeps.notScanned(ctx)
                            toast(ctx, if (code.length != 13 || code.any { it !in '0'..'9' }) "Not 13 digits: scan again" else "Wrong check digit: scan again")
                            size.scanText = ""
                            keepHere(size)
                            return
                        }
                        acceptScan(size, code)
                    }
                    v.sizes.forEach { s ->
                        Column(Modifier.padding(top = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(s.size, { s.size = it }, label = { Text("Size") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.width(78.dp))
                                Spacer(Modifier.width(6.dp))
                                OutlinedTextField(s.qty, { s.qty = it.filter(Char::isDigit) }, label = { Text("Qty") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.width(78.dp))
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { withCamera { openColour = v; scanTarget = s } }) { Icon(Icons.Filled.QrCodeScanner, "Scan barcode") }
                                IconButton(onClick = {
                                    if ((s.qty.toIntOrNull() ?: 0) > 0)
                                        pendingRemove = "Remove size ${s.size} (${s.qty} in stock) from ${v.colour}?" to { v.sizes.remove(s); Unit }
                                    else v.sizes.remove(s)
                                }) { Icon(Icons.Filled.Close, "Remove size") }
                            }
                            // the scanner types here. Barcode check ON: a valid 13-digit code is added at once; otherwise the
                            // code is judged after a short pause (or Enter). Barcode check OFF: any scan, as before
                            OutlinedTextField(
                                s.scanText,
                                { typed ->
                                    s.scanText = typed
                                    s.scanJob?.cancel()
                                    val code = typed.trim()
                                    val on = app.repo.prefs.barcodeCheck
                                    if (on && isValidEan13(code)) {
                                        finishScan(s, code)
                                    } else if (on && code.isNotEmpty() || isScannedCode(code)) {
                                        s.scanJob = scope.launch { delay(500); finishScan(s, code) }
                                    }
                                },
                                label = { Text("Scan barcode for this size") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = {
                                    s.scanJob?.cancel()
                                    finishScan(s, s.scanText.trim())
                                }),
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).focusRequester(s.scanFocus)
                                    .onFocusChanged { if (it.isFocused) openColour = v }
                            )
                            // one barcode per piece: qty 3 = 3 barcodes, each scanned or made separately
                            if (s.price.isNotBlank()) Text(
                                "MRP ₹${s.mrp.ifBlank { "-" }}  ·  Selling ₹${s.price}",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val want = s.qty.toIntOrNull() ?: 0
                            Text("Barcodes: ${s.codes.size} of $want pieces", fontSize = 12.sp,
                                color = if (s.codes.size == want) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                            s.codes.forEach { code ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(code, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(start = 4.dp))
                                    IconButton(onClick = { s.codes.remove(code) }) { Icon(Icons.Filled.Close, "Remove barcode") }
                                }
                            }
                            // "+ Size" only under the last size of a run with its own price: a size typed here gets that MRP and price at once
                            val nextSize = v.sizes.getOrNull(v.sizes.indexOf(s) + 1)
                            val lastOfRun = s.price.isNotBlank() && (nextSize == null || nextSize.price != s.price || nextSize.mrp != s.mrp)
                            if (lastOfRun && plusAfter === s) {
                                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedTextField(plusText, { plusText = it.filter { c -> c.isDigit() || c == ',' || c == '-' || c == ' ' } },
                                        label = { Text("Sizes (2 or 2, 3 or 2-4)") }, singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f))
                                    IconButton(onClick = {
                                        val list = SizePresets.parseSizes(plusText)
                                        if (list == null || list.isEmpty()) { toast(ctx, "Type sizes like 2, or 2, 3, or 2-4"); return@IconButton }
                                        var at = v.sizes.indexOf(s)
                                        list.forEach { sz ->
                                            if (v.sizes.any { it.size.trim() == sz }) toast(ctx, "Size $sz is already on this colour")
                                            else { at++; v.sizes.add(at, SizeDraft(sz, "0", emptyList(), s.mrp, s.price)) }
                                        }
                                        plusAfter = null; plusText = ""
                                    }) { Icon(Icons.Filled.Check, "Add size") }
                                    IconButton(onClick = { plusAfter = null; plusText = "" }) { Icon(Icons.Filled.Close, "Cancel") }
                                }
                            } else if (lastOfRun) {
                                AssistChip(onClick = { plusAfter = s; plusText = "" },
                                    label = { Text(if (s.mrp.isNotBlank()) "+ Size · ₹${s.mrp}" else "+ Size") },
                                    modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(onClick = { v.sizes.add(SizeDraft()) }, label = { Text("+ Size") })
                        AssistChip(onClick = { groupFor = v to SizePresets.NORMAL }, label = { Text("+ Custom") })
                        AssistChip(onClick = { extraFor = v }, label = { Text("+ Extra size") })
                    }
                }
            }
        }
        OutlinedButton(onClick = { draft.variants.add(VariantDraft()) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Add colour")
        }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp)) }
        Spacer(Modifier.height(16.dp))
        Button(
            modifier = Modifier.fillMaxWidth().height(54.dp),
            onClick = {
                error = null
                if (ItemCheck.blockers(draft.build(), id == null && pickedFrom == null).isEmpty()) saveNow() else { tried = true; checking = true }
            }
        ) { Text(if (id == null && pickedFrom == null) "Save item" else "Save changes") }
        if (checking) SaveCheckDialog(draft, id == null && pickedFrom == null, categories, ItemCheck.choices(savedProducts, ItemCheck.Kind.TYPE, typeList), savedProducts,
            onBack = { checking = false }, onSave = { checking = false; saveNow() })

        if (id != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) { Text("Delete product", color = RedOut) }
        }
        Spacer(Modifier.height(40.dp))
    }
    // Add Item only: total of the colour being scanned, fixed on screen, taps pass through
    val oc = openColour
    if (id == null && oc != null && draft.variants.contains(oc))
        StockTotalBadge(oc.sizes.sumOf { it.qty.toIntOrNull() ?: 0 }, Modifier.align(Alignment.TopEnd).padding(top = 80.dp, end = 12.dp))
    }

    if (confirmDelete) ConfirmDialog(
        "Delete product?", "\"${draft.name}\" goes to the Recycle Bin and is taken off the website. Restore there brings it back with its colours, sizes, stock and photos.", "Delete",
        { scope.launch { app.repo.deleteProduct(draft.id); nav.back() } }, { confirmDelete = false }
    )
    pendingRemove?.let { (msg, action) ->
        ConfirmDialog("Remove?", msg, "Remove", { action() }, { pendingRemove = null })
    }
    groupFor?.let { (v, kind) ->
        val saveAll: (List<SizePreset>) -> Unit = { list -> presets = list; scope.launch { app.repo.saveSizePresets(list) } }
        if (kind == SizePresets.NORMAL) SizeGroupsDialog(kind, presets,
            onPick = { p -> applySizeGroup(v, p); groupFor = null },
            onSaveAll = saveAll,
            onDismiss = { groupFor = null })
        else ExtraSizeDialog(kind, presets,
            onApply = { p -> applyExtraSizes(v, p); groupFor = null },
            onSaveAll = saveAll,
            onDismiss = { groupFor = null })
    }
    extraFor?.let { v ->
        SizeKindDialog(onPick = { kind -> extraFor = null; groupFor = v to kind }, onDismiss = { extraFor = null })
    }
    scanTarget?.let { s ->
        ScannerDialog(onResult = { code ->
            val c = code.trim()
            when {
                c.isEmpty() -> Unit
                app.repo.prefs.barcodeCheck && !isValidEan13(c) -> { Beeps.notScanned(ctx); toast(ctx, "Not scanned: a valid 13-digit barcode is needed") }
                s.codes.contains(c) -> { Beeps.again(ctx); toast(ctx, "This barcode is already on this size") }
                draft.takenCodes().contains(c) -> { Beeps.fail(ctx); toast(ctx, "This barcode is already used on this product") }
                else -> scope.launch {
                    val other = app.repo.otherOwnerOf(c, draft.id)
                    if (other != null) { Beeps.fail(ctx); foreignCode = c to other }
                    else {
                        Beeps.ok(ctx)
                        s.codes.add(c)
                        s.qty = ((s.qty.toIntOrNull() ?: 0) + 1).toString()
                    }
                }
            }
            scanTarget = null
        }, onDismiss = { scanTarget = null })
    }
}

@Composable
internal fun Field(
    label: String, value: String, modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text, single: Boolean = true,
    trailing: (@Composable () -> Unit)? = null, bad: Boolean = false, onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = single, isError = bad,
        trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

/** A scanner's code: no spaces, 8 or more characters, with a digit. A typed name is never looked up as a code. */
internal fun isScannedCode(t: String): Boolean = t.length >= 8 && t.none { it.isWhitespace() } && t.any { it.isDigit() }

/** Barcode check: exactly 13 digits and a right EAN-13 check digit (weights 1,3,1,3 ...). */
internal fun isValidEan13(t: String): Boolean {
    if (t.length != 13 || t.any { it !in '0'..'9' }) return false
    val sum = (0 until 12).sumOf { i -> (t[i] - '0') * (if (i % 2 == 0) 1 else 3) }
    return (10 - sum % 10) % 10 == (t[12] - '0')
}

/** Colours offered while typing; the colours already saved on products are added to these. */
private val COLOUR_START = listOf("BLACK", "BROWN", "TAN", "OLIVE", "WHITE", "NAVY", "BLUE", "RED", "MAROON", "GREY", "BEIGE", "GREEN", "CREAM", "MUSTARD", "PINK", "ORANGE", "YELLOW", "PURPLE", "LAVENDER", "WINE", "D.BRN", "W.CREAM")

/** Suggestions while typing: saved values that start with what is typed (then those that contain it). Tap one to fill the field. */
internal fun suggestionsFor(typed: String, known: List<String>): List<String> {
    val q = typed.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    fun words(s: String) = s.lowercase().split(' ', '-', '/', '(', ')', '.').filter { it.isNotEmpty() }
    val start = known.filter { it.lowercase().startsWith(q) }
    val word = known.filter { k -> !k.lowercase().startsWith(q) && words(k).any { it.startsWith(q) } }
    val contains = known.filter { k -> !k.lowercase().startsWith(q) && words(k).none { it.startsWith(q) } && k.lowercase().contains(q) }
    return (start + word + contains).filter { it.lowercase() != q }.distinct().take(8)
}

/** Saved article numbers with the typed part anywhere in them, the closest first ("804" gives XK804 before 78045). */
internal fun articleSuggestions(typed: String, known: List<String>): List<String> =
    ArticleSearch.find(known, typed, { it }).filter { !it.equals(typed.trim(), true) }.distinct().take(12)

/** A text field with its suggestion list under it. Nothing is forced: after a tap the text can still be changed (2001 to 2002). */
@Composable
internal fun SuggestField(
    label: String, value: String, matches: List<String>,
    trailing: (@Composable () -> Unit)? = null, onFocus: () -> Unit = {}, bad: Boolean = false, onChange: (String) -> Unit
) {
    // The list shows while the owner types. A tap on one suggestion closes the whole list; it comes back only
    // after the text changes again. An empty field opens its list when tapped (e.g. the Category lists).
    var open by remember { mutableStateOf(false) }
    // the value that was tapped from the list: while the text still is that value, no list shows
    var picked by remember { mutableStateOf<String?>(null) }
    Column {
        Field(label, value,
            modifier = Modifier.onFocusChanged { st ->
                if (!st.isFocused) open = false
                else {
                    onFocus()   // tapping the box to type removes the default
                    if (value.isBlank()) open = true
                }
            },
            trailing = trailing, bad = bad,
            onChange = { onChange(it); open = true; picked = null })
        if (open && matches.isNotEmpty() && value != picked) {
            Card(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Column {
                    matches.forEach { m ->
                        Text(m, fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().clickable { onChange(m); picked = m; open = false }.padding(horizontal = 12.dp, vertical = 10.dp))
                    }
                }
            }
        }
    }
}

/** Brand field: brands already saved on products. */
@Composable
private fun BrandField(value: String, known: List<String>, dot: (@Composable () -> Unit)?, onFocus: () -> Unit, onChange: (String) -> Unit) =
    SuggestField("Brand", value, suggestionsFor(value, known), trailing = dot, onFocus = onFocus, onChange = onChange)

/** Article field: article numbers already saved on products. */
@Composable
private fun ArticleField(value: String, known: List<String>, onChange: (String) -> Unit) =
    SuggestField("Article *", value, articleSuggestions(value, known), onChange = onChange)

/** Product type (चप्पल, सैंडल, शूज़ ...): saved types and the starter types, also found by their Latin spelling. */
@Composable
private fun TypeField(value: String, known: List<String>, dot: (@Composable () -> Unit)?, onFocus: () -> Unit, bad: Boolean, onChange: (String) -> Unit) {
    // suggestions are English only (the Hindi / Marathi starter names are not offered).
    // A saved value like "LOAFER, JOOTI" counts as two types.
    val english = (known.flatMap { it.split(",") }.map { it.trim() } + QUICK_TYPES)
        .filter { t -> t.isNotBlank() && t.none { it in '\u0900'..'\u097F' } }
        .distinctBy { it.lowercase() }
    val matches = suggestionsFor(value, english)
    Column {
        SuggestField("Product type *", value, matches, trailing = dot, onFocus = onFocus, bad = bad, onChange = onChange)
        // quick taps: tap a type to add it, tap again to remove it. Two or more types = the product shows under each one on the website
        val picked = value.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            english.forEach { t ->
                FilterChip(
                    selected = t.lowercase() in picked,
                    onClick = { onFocus(); onChange(toggleType(value, t)) },
                    label = { Text(t, fontSize = 13.sp) }
                )
            }
        }
    }
}

/** Starter product types for the quick taps (the owner's saved types are added to them). */
private val QUICK_TYPES = listOf("LOAFER", "JUTTI", "SANDAL", "SHOE")

/** Adds the type to the comma list, or removes it when it is already in the list. */
private fun toggleType(current: String, type: String): String {
    val parts = current.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    val has = parts.any { it.equals(type, ignoreCase = true) }
    val next = if (has) parts.filterNot { it.equals(type, ignoreCase = true) } else parts + type.uppercase()
    return next.joinToString(", ")
}

/** Category under the product type: the suggestions are the categories saved for that type (CATEGORY button on the Products screen). */
@Composable
private fun SubCategoryField(type: String, value: String, tree: List<CatType>, dot: (@Composable () -> Unit)?, onFocus: () -> Unit, onChange: (String) -> Unit) {
    // a product with two or more types: its category belongs to the FIRST type (the one it was saved with)
    val firstType = type.split(",").first().trim()
    val cats = tree.firstOrNull { it.name == firstType }?.cats ?: emptyList()
    val q = value.trim().lowercase()
    val matches = if (q.isEmpty()) cats.take(8) else suggestionsFor(value, cats)
    SuggestField("Category (under the product type)", value, matches, trailing = dot, onFocus = onFocus) { onChange(it.uppercase()) }
}

/**
 * Category field: tick one or more categories (a product can be for both BOY and GIRL).
 * The menu stays open while you tick. "Change order" moves the categories up or down (saved permanently).
 * The value is saved as one text, for example "BOY, GIRL"; the website shows the product under each of them.
 */
@Composable
private fun CategoryField(
    value: String, categories: List<String>, onChange: (String) -> Unit, onChangeOrder: () -> Unit,
    dot: (@Composable () -> Unit)? = null, onFocus: () -> Unit = {}, bad: Boolean = false
) {
    var open by remember { mutableStateOf(false) }
    val selected = openCategories(value)      // the closed Senior categories are not shown any more (they count as MEN / LADIES)
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        OutlinedTextField(
            value = selected.joinToString(", "), onValueChange = {}, readOnly = true, singleLine = true, isError = bad,
            label = { Text("Category * (Men / Ladies / Boy / Girl)") },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
            modifier = Modifier.fillMaxWidth()
        )
        Box(Modifier.matchParentSize().clickable { onFocus(); open = true })
        // the dot sits just left of the arrow, on top of the tap area, so it can be tapped on its own
        if (dot != null) Box(Modifier.align(Alignment.CenterEnd).padding(end = 40.dp)) { dot() }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            categories.forEach { c ->
                val on = c in selected
                DropdownMenuItem(text = { Text((if (on) "✓  " else "      ") + c) }, onClick = {
                    val next = if (on) selected - c else selected + c
                    // the order of the category list is kept; a name that is not in the list goes at the end
                    onChange((categories.filter { it in next } + next.filter { it !in categories }).joinToString(", "))
                })
            }
            DropdownMenuItem(text = { Text("Change order (up / down)") }, onClick = { open = false; onChangeOrder() })
        }
    }
}

/** Up and down arrows for the category list. Nothing is added or removed here. */
@Composable
private fun CategoryOrderDialog(initial: List<String>, onSave: (List<String>) -> Unit, onCancel: () -> Unit) {
    var list by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Category order") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Top to bottom, as in the dropdown. Use the arrows to change the order.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                list.forEachIndexed { i, c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { list = moveCategory(list, i, i - 1) }, enabled = i > 0) {
                            Icon(Icons.Filled.KeyboardArrowUp, "Move up")
                        }
                        IconButton(onClick = { list = moveCategory(list, i, i + 1) }, enabled = i < list.lastIndex) {
                            Icon(Icons.Filled.KeyboardArrowDown, "Move down")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(list) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

/** Dropdown categories in CAPITAL letters; KIDS is added for phones that were set up before it existed (before BOY). */
internal fun categoriesFrom(csv: String): List<String> {
    val list = csv.split(",").map { capName(it) }.filter { it.isNotEmpty() }.distinct().toMutableList()
    if ("KIDS" !in list) { val at = list.indexOf("BOY"); if (at >= 0) list.add(at, "KIDS") else list.add("KIDS") }
    return list
}

private fun moveCategory(list: List<String>, i: Int, j: Int): List<String> {
    if (i !in list.indices || j !in list.indices) return list
    val m = list.toMutableList()
    val t = m[i]; m[i] = m[j]; m[j] = t
    return m
}

/** Videos of one product: preview in the phone's video player, replace or remove. Shared with the website later. */
@Composable
private fun VideoList(list: SnapshotStateList<String>, onAdd: () -> Unit, onReplace: (Int) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.toList().forEachIndexed { i, src ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayCircle, null, tint = BrandRed, modifier = Modifier.size(36.dp))
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text("Video ${i + 1}", fontWeight = FontWeight.SemiBold)
                            val online = src.startsWith("http") || src.startsWith("products/")
                            Text(if (online) "Saved online" else "On this phone - uploads when online",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { scope.launch { previewVideo(ctx, src) } }) { Text("Preview") }
                        TextButton(onClick = { onReplace(i) }) { Text("Replace") }
                        TextButton(onClick = { list.remove(src) }) { Text("Remove", color = RedOut) }
                    }
                }
            }
        }
        OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Videocam, null); Spacer(Modifier.width(6.dp)); Text("Add videos")
        }
    }
}

/** Opens a video in the phone's own video player (there is no in-app player yet). */
private suspend fun previewVideo(ctx: android.content.Context, src: String) {
    try {
        val uri = when {
            src.startsWith("http") -> android.net.Uri.parse(src)
            // stored in the private B2 bucket: open a short signed link
            src.startsWith("products/") -> {
                val url = privatePhotoUrl(src)
                if (url == null) { toast(ctx, "This video can not be opened now. Check the internet and try again."); return }
                android.net.Uri.parse(url)
            }
            else -> {
                val f = File(src)
                if (!f.exists()) { toast(ctx, "This video file is missing on this phone. Replace it."); return }
                androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            }
        }
        val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, "video/*")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(i)
    } catch (e: Exception) {
        toast(ctx, "No video player app found on this phone.")
    }
}

@Composable
private fun ImageRow(list: SnapshotStateList<String>, onGallery: () -> Unit, onCamera: () -> Unit,
                     colours: List<VariantDraft> = emptyList()) {
    var viewing by remember { mutableStateOf<String?>(null) }
    viewing?.let { src -> PhotoViewer(src, list, colours) { viewing = null } }
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val ctx = LocalContext.current
        list.toList().forEach { src ->
            Box {
                // tap the photo: it opens big, with Download (and Move to colour for the article photos)
                Box(Modifier.clickable { viewing = src }) { Thumb(src, 72.dp) }
                IconButton(onClick = { list.remove(src) }, modifier = Modifier.size(28.dp).align(Alignment.TopEnd)) {
                    Icon(Icons.Filled.Cancel, "Remove photo", tint = RedOut)
                }
                // Rotate: turns this photo 90 degrees each tap. The new photo replaces the old one in this list.
                Box(Modifier.size(28.dp).align(Alignment.BottomEnd).clip(CircleShape).background(Color(0xFF1F6FEB))
                    .clickable {
                        val local = if (PhotoCache.isProductPhoto(src)) PhotoCache.local(ctx, src)?.absolutePath else src
                        val turned = local?.let { Images.rotate90(ctx, it) }
                        if (turned != null) {
                            val i = list.indexOf(src)
                            if (i >= 0) list[i] = turned
                        } else toast(ctx, "Photo not ready yet. Try again in a moment.")
                    },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.RotateRight, "Rotate photo", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
        OutlinedButton(onClick = onGallery) { Icon(Icons.Filled.PhotoLibrary, null); Spacer(Modifier.width(4.dp)); Text("Gallery") }
        OutlinedButton(onClick = onCamera) { Icon(Icons.Filled.PhotoCamera, null); Spacer(Modifier.width(4.dp)); Text("Camera") }
    }
}

/** Article field for a NEW item. While typing, saved items with that article show as small suggestions (photo, brand, name, price, stock). Tap one to load its full details: then save updates that item. Without a tap, the save makes a new article. */
@Composable
private fun ArticleSuggestField(value: String, saved: List<Product>, picked: Product?, brand: String, bad: Boolean,
    onTyped: (String) -> Unit, onPick: (Product) -> Unit) {
    val matches = remember(value, saved, picked, brand) {
        if (value.isBlank() || picked != null) emptyList() else ArticleSearch.find(saved, value, { it.article }, first = { it.brand.isNotBlank() && it.brand.equals(brand.trim(), true) })
    }
    Column {
        Field("Article *", value, bad = bad, onChange = onTyped)
        if (picked != null) Text("Saved article ${picked.article} is loaded. Save changes will update that item.",
            fontSize = 12.sp, color = Color(0xFF2E7D32), modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
        if (matches.isNotEmpty()) {
            Card(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Text("${matches.size} ${if (matches.size == 1) "article" else "articles"} with ${value.trim()}", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 4.dp))
                // every match is in the list: the first six show at once, the others by scrolling inside it
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 366.dp)) {
                    items(matches, key = { it.id }) { p ->
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Thumb(p.allImages.firstOrNull(), 44.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(markedArticle(p.article, value, MaterialTheme.colorScheme.primary), fontWeight = FontWeight.Bold, fontSize = 14.5.sp, lineHeight = 18.sp, maxLines = 1)
                                Text(listOf(p.brand, p.productType, openCategories(p.category).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "-" },
                                    fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("₹${"%.0f".format(p.price)} · ${p.variants.size} colour · ${p.totalStock} pcs",
                                    fontSize = 11.5.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The article with the typed part in colour: XK804 for "804". */
private fun markedArticle(article: String, typed: String, colour: Color): AnnotatedString = buildAnnotatedString {
    append(article)
    ArticleSearch.mark(article, typed)?.let { addStyle(SpanStyle(color = colour), it.first, it.last + 1) }
}


/**
 * Add Item only. Use: two small boxes beside the word. Material: small chips in lines, then "+ Add custom"
 * (a one-line box with Add and Cancel). A tap saves the pick as the default for the next new item.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UseAndMaterialPicks(
    use: String, onUse: (String) -> Unit,
    material: String, custom: List<CustomMaterial>, onMaterial: (String) -> Unit,
    onAddCustom: (String) -> Unit
) {
    var adding by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Use", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        ItemDescription.USES.forEach { u ->
            PickBox(u, on = u == use, onClick = { onUse(u) })
            Spacer(Modifier.width(6.dp))
        }
    }
    Spacer(Modifier.height(6.dp))
    Text("Material", fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (ItemDescription.BUILT_IN_MATERIALS + custom.map { it.name }).forEach { m ->
            PickBox(m, on = m == material, onClick = { onMaterial(m) })
        }
        PickBox("+ Add custom", on = false, addStyle = true, onClick = { adding = !adding })
    }
    if (adding) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            OutlinedTextField(
                value = typed, onValueChange = { typed = it }, singleLine = true,
                label = { Text("Material name") }, modifier = Modifier.weight(1f)
            )
            TextButton(enabled = typed.isNotBlank(), onClick = { onAddCustom(typed); typed = ""; adding = false }) { Text("Add") }
            TextButton(onClick = { typed = ""; adding = false }) { Text("Cancel") }
        }
    }
}

/** A small tappable box: red when picked, outlined otherwise. "+ Add custom" has its own red outline. */
@Composable
private fun PickBox(label: String, on: Boolean, addStyle: Boolean = false, onClick: () -> Unit) {
    val edge = if (on || addStyle) BrandRed else Color(0xFF8CA0AA)
    Box(
        Modifier.clip(RoundedCornerShape(8.dp))
            .background(if (on) BrandRed else Color.White)
            .border(1.dp, edge, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            label, fontSize = 12.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
            color = when {
                on -> Color.White
                addStyle -> BrandRed
                else -> Color(0xFF243440)
            }
        )
    }
}

/** Green tick dot = this box is the default for new items. Red dot = no default. Small, inside the box at its right end. */
@Composable
private fun DefaultDot(isDefault: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).background(if (isDefault) Color(0xFF2E7D32) else Color(0xFFC62828)),
            contentAlignment = Alignment.Center
        ) {
            if (isDefault) Icon(Icons.Filled.Check, "Default set", tint = Color.White, modifier = Modifier.size(14.dp))
        }
    }
}

/** Defaults for a NEW item (brand, product type, category under the type, category). Saved on this phone only. */
internal object ItemDefaults {
    private const val FILE = "item_defaults"
    fun get(ctx: Context, key: String): String? = try {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(key, null)?.takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }
    fun set(ctx: Context, key: String, value: String?) {
        try {
            val e = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            if (value.isNullOrBlank()) e.remove(key) else e.putString(key, value)
            e.apply()
        } catch (_: Exception) { }
    }
}


/**
 * A photo of Add Item, full size. Download saves it in the phone's Gallery (Pictures/Shivtej).
 * For an article photo (top Photos), Move to colour puts it inside that colour's photos in one tap.
 */
@Composable
private fun PhotoViewer(src: String, list: SnapshotStateList<String>, colours: List<VariantDraft>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val targets = colours.filter { it.colour.isNotBlank() }
    var pickColour by remember { mutableStateOf(false) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Photo ${list.indexOf(src) + 1} of ${list.size}", color = Color.White, modifier = Modifier.weight(1f).padding(start = 8.dp))
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            }
            CatalogPhoto(src, Modifier.weight(1f).fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { savePhotoToGallery(ctx, src) }
                        toast(ctx, if (ok) "Saved in Gallery (Pictures/Shivtej)" else "Photo not on the phone yet. Try again in a moment.")
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Download, null); Spacer(Modifier.width(4.dp)); Text("Download")
                }
                if (targets.isNotEmpty()) Button(onClick = {
                    if (targets.size == 1) {
                        val v = targets[0]
                        if (src !in v.images) v.images.add(src)
                        list.remove(src); toast(ctx, "Moved to colour ${v.colour}. Press Save item."); onClose()
                    } else pickColour = true
                }, colors = ButtonDefaults.buttonColors(containerColor = RedOut), modifier = Modifier.weight(1f)) {
                    Text(if (targets.size == 1) "Move to colour: ${targets[0].colour}" else "Move to colour", maxLines = 1)
                }
            }
        }
    }
    if (pickColour) AlertDialog(
        onDismissRequest = { pickColour = false },
        title = { Text("Move photo to which colour?") },
        text = {
            Column {
                targets.forEach { v ->
                    TextButton(onClick = {
                        if (src !in v.images) v.images.add(src)
                        list.remove(src); pickColour = false
                        toast(ctx, "Moved to colour ${v.colour}. Press Save item."); onClose()
                    }, modifier = Modifier.fillMaxWidth()) { Text(v.colour) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { pickColour = false }) { Text("Cancel") } }
    )
}

/** Copies a product photo (on the phone or from the server) into the phone's Gallery, Pictures/Shivtej. */
private suspend fun savePhotoToGallery(ctx: android.content.Context, src: String): Boolean {
  return runCatching {
    val file = if (PhotoCache.isProductPhoto(src)) PhotoCache.localOrFetch(ctx, src) else java.io.File(src).takeIf { it.isFile }
    val f = file as? java.io.File ?: return false
    val name = "Shivtej_" + System.currentTimeMillis() + ".jpg"
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Shivtej")
        }
        val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: return false
    } else {
        @Suppress("DEPRECATION")
        val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "Shivtej").apply { mkdirs() }
        f.copyTo(java.io.File(dir, name), overwrite = true)
        android.media.MediaScannerConnection.scanFile(ctx, arrayOf(java.io.File(dir, name).absolutePath), null, null)
    }
    true
  }.getOrDefault(false)
}
