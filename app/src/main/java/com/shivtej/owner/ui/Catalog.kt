@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import com.shivtej.owner.util.SizeSets
import com.shivtej.owner.util.ColourGroup
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.shivtej.owner.App
import com.shivtej.owner.data.Product
import kotlin.math.ceil
import kotlin.math.floor

/*
 * Catalog: the products that are on the website (active and with stock), with the same filters as the website
 * (search, category, product type, brand, size, colour, price range, new only, sort).
 * Only the MRP is shown - never the selling price or a discount - so it can be shown to a customer in the shop.
 */

/** The MRP shown in the catalog. When no MRP was entered, the rate is used (same rule as the offline bill). */
fun catalogMrp(p: Product): Double = if (p.mrp > 0) p.mrp else p.price

/** Category names of a product, written like on the website ("LADIES" -> "Ladies"). The closed Senior categories show as Men / Ladies. */
private fun catsOf(p: Product): List<String> =
    com.shivtej.owner.data.openCategories(p.category).map { c -> c.lowercase().split(" ").filter { it.isNotEmpty() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } }.filter { it.isNotEmpty() }

/** Kids shows Kids, Boy and Girl products (as on the website); other categories match exactly. */
private val KIDS_CATS = listOf("Kids", "Boy", "Girl")
private fun inCat(p: Product, cat: String): Boolean =
    if (cat == "Kids") catsOf(p).any { it in KIDS_CATS } else cat in catsOf(p)

/** Search text without spaces, dashes and dots, so IG-251 = IG 251 = IG251 (as on the website). */
private fun normQ(s: String): String = s.lowercase().replace(Regex("[^a-z0-9\\u0900-\\u097F]+"), "")

private val COLOUR_HEX: Map<String, Long> = mapOf(
    "red" to 0xFFC62828, "लाल" to 0xFFC62828, "blue" to 0xFF1E63C8, "नीला" to 0xFF1E63C8, "नीले" to 0xFF1E63C8,
    "navy" to 0xFF1F2F5A, "नेवी" to 0xFF1F2F5A, "brown" to 0xFF7B4A2A, "ब्राउन" to 0xFF7B4A2A, "भूरा" to 0xFF7B4A2A,
    "olive" to 0xFF6B7A2A, "ऑलिव" to 0xFF6B7A2A, "ऑलिव्ह" to 0xFF6B7A2A, "black" to 0xFF111111, "काला" to 0xFF111111,
    "white" to 0xFFFFFFFF, "सफ़ेद" to 0xFFFFFFFF, "सफेद" to 0xFFFFFFFF, "grey" to 0xFF8A8A8A, "gray" to 0xFF8A8A8A,
    "ग्रे" to 0xFF8A8A8A, "green" to 0xFF2E8B57, "हरा" to 0xFF2E8B57, "yellow" to 0xFFF2C200, "पीला" to 0xFFF2C200,
    "maroon" to 0xFF800000, "मैरून" to 0xFF800000, "pink" to 0xFFE77FA6, "गुलाबी" to 0xFFE77FA6,
    "orange" to 0xFFF08A24, "नारंगी" to 0xFFF08A24, "beige" to 0xFFD8C3A5, "बेज" to 0xFFD8C3A5, "tan" to 0xFFC69C6D,
    "cream" to 0xFFF3E9D2, "क्रीम" to 0xFFF3E9D2, "purple" to 0xFF7B3FA0, "बैंगनी" to 0xFF7B3FA0,
    "gold" to 0xFFD4A017, "सुनहरा" to 0xFFD4A017, "silver" to 0xFFBFC3C8, "चांदी" to 0xFFBFC3C8
)
private fun colourOf(name: String): Color = Color(COLOUR_HEX[name.trim().lowercase()] ?: 0xFFC9C9C9)

private val sizeOrder: (String) -> Double = { it.toDoubleOrNull() ?: 9999.0 }

@Composable
fun CatalogScreen(app: App) {
    val all by app.repo.products.collectAsStateWithLifecycle(emptyList())
    // same products as the website: switched on, and at least one size in stock
    val products = remember(all) { all.filter { p -> p.active && p.variants.any { v -> v.sizes.any { it.qty > 0 } } } }

    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("All") }
    var type by remember { mutableStateOf("") }
    var sub by remember { mutableStateOf("") }          // category under the product type (LACE, WITHOUT LACE ...)
    var brand by remember { mutableStateOf("") }
    var size by remember { mutableStateOf("") }
    var colour by remember { mutableStateOf("") }
    var newOnly by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf("new") }
    var open by remember { mutableStateOf<Product?>(null) }

    val cats = remember(products) { products.flatMap { catsOf(it) }.distinct().sorted() }
    // products of the chosen category: the type, category-of-type, colour and size lists show only what it has
    val inCatList = remember(products, cat) { products.filter { cat == "All" || cat == "NEW" || inCat(it, cat) } }
    // an item saved as "SPORTS SHOES, SNEAKER" is in both types; the joined name is never a type of its own
    val types = remember(inCatList) {
        inCatList.flatMap { ColourGroup.split(it.productType) }.distinctBy { it.uppercase() }.sortedBy { it.uppercase() }
    }
    val tree = remember { app.repo.categoryTree() }
    val subs = remember(inCatList, type, tree) {
        if (type.isEmpty()) emptyList() else {
            val order = tree.firstOrNull { it.name.equals(type, true) }?.cats?.map { it.uppercase() } ?: emptyList()
            inCatList.filter { p -> ColourGroup.split(p.productType).any { it.equals(type, true) } }
                .flatMap { ColourGroup.split(it.subCategory) }.distinctBy { it.uppercase() }
                .sortedWith(compareBy({ order.indexOf(it.uppercase()).let { i -> if (i < 0) 9999 else i } }, { it.uppercase() }))
        }
    }
    // one name per company (LAKHANI TOUCH sits under LAKHANI); brands with a logo first
    val brands = remember(products) { products.map { BrandLogos.group(it.brand) }.filter { it.isNotEmpty() }.distinct().sortedWith(compareBy({ BrandLogos.res(it) == null }, { it })) }
    // main colours only (BLACK, WHITE, GREY ...), with how many products have that colour in stock
    val colours = remember(inCatList) {
        inCatList.flatMap { p -> p.variants.filter { v -> v.sizes.any { it.qty > 0 } }.map { ColourGroup.of(it.colour) }.filter { it.isNotEmpty() }.distinct() }
            .groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key to it.value }
    }
    val pool = remember(products) {
        products.flatMap { p -> listOf(p.article.ifBlank { p.name }, p.brand.trim()) + ColourGroup.split(p.productType) + catsOf(p) + p.variants.map { it.colour.trim() } }
            .filter { it.isNotBlank() }.distinct()
    }
    val sizes = remember(inCatList, cat) {
        val set = SizeSets.setFor(cat)
        // a category with a size set (Girl, Ladies ...) shows only its own sizes, in its order
        inCatList.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { it.size } } }.distinct()
            .filter { set == null || SizeSets.rank(set, it) < 1000 }
            .sortedBy { if (set != null) SizeSets.rank(set, it) else sizeOrder(it) }
    }
    // MRP range: from the cheapest to the dearest product, in steps of 10
    val lo = remember(products) { products.minOfOrNull { catalogMrp(it) }?.let { floor(it / 10) * 10 } ?: 0.0 }
    val hi = remember(products) { products.maxOfOrNull { catalogMrp(it) }?.let { ceil(it / 10) * 10 } ?: 0.0 }
    var range by remember(lo, hi) { mutableStateOf(lo.toFloat()..hi.toFloat()) }

    fun clear() { query = ""; cat = "All"; type = ""; sub = ""; brand = ""; size = ""; colour = ""; newOnly = false; sort = "new"; range = lo.toFloat()..hi.toFloat() }

    val shown = products.filter { p ->
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val text = (listOf(p.name, p.article, p.brand, p.productType, p.category) + p.variants.map { it.colour }).joinToString(" ").lowercase()
        val textN = normQ(text)
        (cat == "All" || cat == "NEW" || inCat(p, cat)) &&
            (!(cat == "NEW" || newOnly) || p.isNewNow) &&
            (brand.isEmpty() || BrandLogos.group(p.brand) == brand) &&
            (type.isEmpty() || ColourGroup.split(p.productType).any { it.equals(type, true) }) &&
            (sub.isEmpty() || ColourGroup.split(p.subCategory).any { it.equals(sub, true) }) &&
            (catalogMrp(p) >= range.start - 0.001 && catalogMrp(p) <= range.endInclusive + 0.001) &&
            (colour.isEmpty() || p.variants.any { ColourGroup.of(it.colour) == colour }) &&
            (size.isEmpty() || p.variants.any { v -> v.sizes.any { it.size == size && it.qty > 0 } }) &&
            words.all { w -> text.contains(w) || (normQ(w).isNotEmpty() && textN.contains(normQ(w))) }
    }.let { list ->
        when (sort) {
            "low" -> list.sortedBy { catalogMrp(it) }
            "high" -> list.sortedByDescending { catalogMrp(it) }
            else -> list.sortedByDescending { it.isNewNow }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(158.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchWithSuggestions(query, { query = it }, pool)
                FilterRow("Category") {
                    Chip("All", cat == "All") { cat = "All"; type = ""; sub = "" }
                    Chip("New", cat == "NEW") { cat = "NEW"; type = ""; sub = "" }
                    cats.forEach { c -> Chip(c, cat == c) { cat = c; type = ""; sub = "" } }
                }
                if (types.isNotEmpty()) FilterRow("Product type") {
                    Chip("All", type.isEmpty()) { type = ""; sub = "" }
                    types.forEach { t -> Chip(t, type == t) { type = t; sub = "" } }
                }
                // the categories of the chosen product type (for example LACE, WITHOUT LACE), in the order of the CATEGORY screen
                if (type.isNotEmpty() && subs.isNotEmpty()) FilterRow("Category of type") {
                    Chip("All", sub.isEmpty()) { sub = "" }
                    subs.forEach { c -> Chip(c, sub == c) { sub = c } }
                }
                if (sizes.isNotEmpty()) FilterRow("Size") {
                    Chip("All sizes", size.isEmpty()) { size = "" }
                    sizes.forEach { s -> Chip(s, size == s) { size = s } }
                }
                if (brands.isNotEmpty()) FilterRow("Brand") {
                    Chip("All brands", brand.isEmpty()) { brand = "" }
                    brands.forEach { b -> FilterChip(selected = brand == b, onClick = { brand = b },
                            label = { if (BrandLogos.res(b) != null) BrandMark(b, 22.dp) else Text(b) }) }
                }
                if (colours.isNotEmpty()) FilterRow("Colour") {
                    Chip("All colours", colour.isEmpty()) { colour = "" }
                    colours.forEach { (c, n) ->
                        FilterChip(selected = colour == c, onClick = { colour = c }, label = { Text("$c ($n)") },
                            leadingIcon = { ColourDot(c, 14) })
                    }
                }
                if (hi > lo) {
                    Text("MRP  ${money(app, range.start.toDouble())} – ${money(app, range.endInclusive.toDouble())}",
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    RangeSlider(
                        value = range, onValueChange = { r -> range = (Math.round(r.start / 10f) * 10f)..(Math.round(r.endInclusive / 10f) * 10f) },
                        valueRange = lo.toFloat()..hi.toFloat()
                    )
                }
                FilterRow("Sort") {
                    Chip("New first", sort == "new") { sort = "new" }
                    Chip("MRP low to high", sort == "low") { sort = "low" }
                    Chip("MRP high to low", sort == "high") { sort = "high" }
                    Chip("New items only", newOnly) { newOnly = !newOnly }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${shown.size} product" + if (shown.size == 1) "" else "s", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { clear() }) { Text("Clear filters") }
                }
                if (shown.isEmpty()) EmptyState(if (products.isEmpty()) "No products on the website yet." else "No products match this filter.")
            }
        }
        items(shown, key = { it.id }) { p -> CatalogCard(app, p, colour) { open = p } }
    }

    open?.let { p -> CatalogDetail(app, p, colour) { open = null } }
}

/** Suggestions while typing (like the website): matching articles, brands, product types, categories and colours. */
private fun suggest(q: String, pool: List<String>): List<String> {
    val n = normQ(q)
    if (n.isEmpty()) return emptyList()
    return pool.filter { val p = normQ(it); p.contains(n) && p != n }
        .sortedWith(compareBy<String>({ !normQ(it).startsWith(n) }, { it.length })).take(6)
}

@Composable
private fun SearchWithSuggestions(query: String, onChange: (String) -> Unit, pool: List<String>) {
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val list = remember(query, pool) { suggest(query, pool) }
    Column {
        OutlinedTextField(
            query, onChange, singleLine = true,
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            placeholder = { Text("Search article, brand, colour, type") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, "Clear") } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
        )
        if (focused && list.isNotEmpty()) Card(
            Modifier.fillMaxWidth().padding(top = 2.dp), elevation = CardDefaults.cardElevation(4.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            list.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().clickable { onChange(s); focus.clearFocus() }.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Search, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s, modifier = Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun FilterRow(label: String, content: @Composable RowScope.() -> Unit) {
    Column {
        Text(label.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
private fun ColourDot(name: String, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).clip(CircleShape).background(colourOf(ColourGroup.of(name).ifBlank { name })).border(1.dp, Color(0x33000000), CircleShape))
}

/** A product photo that fills the width (square). Private B2 photos get a signed link first. */
@Composable
internal fun CatalogPhoto(src: String?, modifier: Modifier) {
    val isPrivate = PhotoCache.isProductPhoto(src)
    val ctx = LocalContext.current
    val remoteUrl by produceState<Any?>(null, src) {
        // a photo is downloaded once to the phone and shown from there (no second download through a signed link)
        value = if (src != null && isPrivate) (PhotoCache.localOrFetch(ctx, src) ?: (if (isVideoName(src)) privatePhotoUrl(src) else if (src.startsWith("http")) src else null)) else null
    }
    val model: Any? = when {
        src == null -> null
        isPrivate -> remoteUrl
        else -> imgModel(src)
    }
    if (model == null) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        // the whole shoe shows (fit), on a white background: nothing is cut off
        AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier.background(Color.White))
    }
}

/** The colour shown first: the one in the chosen colour group (if a colour filter is on), else the first with stock. */
private fun shownVariant(p: Product, colourGroup: String): Int {
    if (colourGroup.isNotEmpty()) {
        val i = p.variants.indexOfFirst { v -> ColourGroup.of(v.colour) == colourGroup && v.sizes.any { it.qty > 0 } }
        if (i >= 0) return i
    }
    return p.variants.indexOfFirst { v -> v.sizes.any { it.qty > 0 } }.coerceAtLeast(0)
}

private val QTY_BLACK = Color(0xFF111111)
private val QTY_RED = Color(0xFFC62828)
private val QTY_BLUE = Color(0xFF1F6FEB)

/** One size: the size on top, its pieces under it. Black = in stock, red = 0, blue = the size tapped. */
@Composable
private fun QtyBox(size: String, qty: Int, selected: Boolean, small: Boolean, onClick: () -> Unit) {
    val c = when { selected -> QTY_BLUE; qty > 0 -> QTY_BLACK; else -> QTY_RED }
    val top = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
    val bottom = RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp)
    val h = if (small) 19.dp else 24.dp
    val fs = if (small) 11.sp else 13.sp
    Column(Modifier.width(IntrinsicSize.Max).widthIn(min = if (small) 30.dp else 40.dp).clickable { onClick() }) {
        Box(Modifier.fillMaxWidth().height(h).background(if (selected) c else Color.White, top).border(1.dp, c, top),
            contentAlignment = Alignment.Center) {
            Text(size, fontSize = fs, fontWeight = FontWeight.Bold, color = if (selected) Color.White else c,
                maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
        }
        Box(Modifier.fillMaxWidth().height(h).background(c, bottom), contentAlignment = Alignment.Center) {
            Text("$qty", fontSize = fs, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
        }
    }
}

/** MRP of the tapped size (its own MRP, or the product MRP); the product MRP when no size is tapped. */
private fun mrpFor(p: Product, s: com.shivtej.owner.data.SizeStock?): Double =
    if (s != null && s.mrp > 0) s.mrp else catalogMrp(p)

@Composable
private fun CatalogCard(app: App, p: Product, colourGroup: String, onOpen: () -> Unit) {
    val v = p.variants.getOrNull(shownVariant(p, colourGroup))
    val photo = (v?.images ?: emptyList()).firstOrNull() ?: p.allImages.firstOrNull()
    val sizeSet = SizeSets.setFor(p.category) ?: SizeSets.setFor(p.subCategory)
    val sz = (v?.sizes ?: emptyList()).sortedBy { SizeSets.rank(sizeSet, it.size) }
    var picked by remember(p.id, v?.colour) { mutableStateOf<String?>(null) }
    val ps = sz.firstOrNull { it.size == picked }
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onOpen() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Box {
            CatalogPhoto(photo, Modifier.fillMaxWidth().aspectRatio(1f))
            if (p.isNewNow) Text("NEW", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(6.dp)).background(BrandRed).padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (p.brand.isNotBlank()) BrandMark(p.brand, 18.dp, 10.sp)
            Text(p.article.ifBlank { p.name }, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val cols = p.variants.map { it.colour }.filter { it.isNotBlank() }
            if (cols.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                cols.take(6).forEach { ColourDot(it, 12) }
                if (cols.size > 6) Text("+${cols.size - 6}", fontSize = 10.sp)
            }
            // tap a size: this MRP becomes that size's MRP; tap it again: back to the product MRP
            Text("MRP ${money(app, mrpFor(p, ps))}", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            if (ps != null) Text("Size ${ps.size} · ${ps.qty} pcs", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = QTY_BLUE)
            if (sz.isNotEmpty()) {
                val total = sz.sumOf { it.qty }
                Text(if (p.variants.size > 1 && !v?.colour.isNullOrBlank()) "${v?.colour}: $total pcs" else "Total: $total pcs",
                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    sz.forEach { s -> QtyBox(s.size, s.qty, s.size == picked, small = true) { picked = if (picked == s.size) null else s.size } }
                }
            }
        }
    }
}

/** One product, full screen: big photos (swipe; tap to zoom), colours, sizes with pieces, and the MRP. */
@Composable
private fun CatalogDetail(app: App, p: Product, colourGroup: String, onClose: () -> Unit) {
    var vi by remember(p.id) { mutableStateOf(shownVariant(p, colourGroup)) }
    val v = p.variants.getOrNull(vi)
    val photos: List<String?> = ((v?.images ?: emptyList()) + p.images).distinct().ifEmpty { listOf(null) }
    val sizeSet = SizeSets.setFor(p.category) ?: SizeSets.setFor(p.subCategory)
    val sz = (v?.sizes ?: emptyList()).sortedBy { SizeSets.rank(sizeSet, it.size) }
    var picked by remember(p.id, vi) { mutableStateOf<String?>(null) }
    val ps = sz.firstOrNull { it.size == picked }
    var zoom by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (p.brand.isNotBlank()) BrandMark(p.brand, 24.dp)
                        Text(p.article.ifBlank { p.name }, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    key(vi) {
                        val pager = rememberPagerState(pageCount = { photos.size })
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
                            HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                                val src = photos[i]
                                CatalogPhoto(src, Modifier.fillMaxSize().clickable(enabled = src != null) { zoom = src })
                            }
                            if (photos.size > 1) Text("${pager.currentPage + 1} / ${photos.size}", color = Color.White, fontSize = 11.sp,
                                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x88000000)).padding(horizontal = 8.dp, vertical = 3.dp))
                            if (photos.firstOrNull() != null) Text("Tap to zoom", color = Color.White, fontSize = 11.sp,
                                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x88000000)).padding(horizontal = 8.dp, vertical = 3.dp))
                            if (photos.size > 1) Row(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                repeat(photos.size) { i ->
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (i == pager.currentPage) BrandRed else Color(0xFFBBBBBB)))
                                }
                            }
                        }
                    }
                    Text("MRP ${money(app, mrpFor(p, ps))}", fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                    if (ps != null) Text("Size ${ps.size} · ${ps.qty} pcs", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = QTY_BLUE)
                    if (p.productType.isNotBlank() || p.category.isNotBlank()) Text(
                        listOf(p.productType, p.subCategory, catsOf(p).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (p.variants.size > 1 || (v?.colour ?: "").isNotBlank()) {
                        Text("Colour", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            p.variants.forEachIndexed { i, va ->
                                FilterChip(selected = i == vi, onClick = { vi = i }, label = { Text(va.colour.ifBlank { "-" }) },
                                    leadingIcon = { ColourDot(va.colour, 14) })
                            }
                        }
                    }
                    if (sz.isNotEmpty()) {
                        Text("Sizes (pieces)  ·  Total: ${sz.sumOf { it.qty }} pcs", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            sz.forEach { s -> QtyBox(s.size, s.qty, s.size == picked, small = false) { picked = if (picked == s.size) null else s.size } }
                        }
                    }
                    if (p.description.isNotBlank()) Text(p.description, fontSize = 13.sp)
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
    zoom?.let { src -> ZoomPhoto(src) { zoom = null } }
}

/** A photo full screen: pinch with two fingers to zoom, drag to move, Close to go back. */
@Composable
private fun ZoomPhoto(src: String, onClose: () -> Unit) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            CatalogPhoto(src, Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, z, _ ->
                        scale = (scale * z).coerceIn(1f, 5f)
                        offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
                    }
                }
                .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y))
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape).background(Color(0x88000000))) {
                Icon(Icons.Filled.Close, "Close", tint = Color.White)
            }
        }
    }
}
