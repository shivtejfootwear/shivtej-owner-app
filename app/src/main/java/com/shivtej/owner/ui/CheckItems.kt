@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.Product
import com.shivtej.owner.data.openCategories
import com.shivtej.owner.util.DayGroups
import com.shivtej.owner.util.ItemCheck
import com.shivtej.owner.util.ItemCheck.Kind
import kotlinx.coroutines.launch

/** What is picked or typed for one item. Nothing is saved until SAVE is pressed. */
private class Pick {
    var article by mutableStateOf("")
    var category by mutableStateOf("")
    var type by mutableStateOf("")
    var brand by mutableStateOf("")
    val prices = mutableStateMapOf<ItemCheck.PriceGap, Pair<String, String>>()      // MRP and selling price as typed

    fun fix() = ItemCheck.Fix(article, category, type, brand,
        prices.toMap().mapValues { (it.value.first.toDoubleOrNull() ?: 0.0) to (it.value.second.toDoubleOrNull() ?: 0.0) })
}

private fun priceText(s: String): String = s.filter { it.isDigit() || it == '.' }.take(8)

/** The strip on the Products screen: how many items need a look. It goes away when everything is complete. */
@Composable
fun CheckItemsStrip(products: List<Product>, onOpen: () -> Unit) {
    val rows = remember(products) { ItemCheck.rows(products) }
    if (rows.isEmpty()) return
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp).clip(shape).background(Color(0xFFFFF3E0))
            .border(1.dp, Color(0xFFFFB74D), shape).clickable { onOpen() }.padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Warning, null, tint = AmberLow, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
            Text(if (rows.size == 1) "1 item to check" else "${rows.size} items to check", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFF111111))
            Text(ItemCheck.countText(rows), fontSize = 11.5.sp, color = Color(0xFF6B4A1F), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("CHECK", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = RedOut)
        Icon(Icons.Filled.ChevronRight, null, tint = RedOut, modifier = Modifier.size(20.dp))
    }
}

/**
 * "Check items": every item with no article number, no category, a selling price above the MRP, no product type or no brand.
 * The right value is picked on the item itself; SAVE keeps all of them together. Stock, barcodes and photos are never touched.
 */
@Composable
fun CheckItemsScreen(app: App, nav: Nav) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val products by app.repo.products.collectAsStateWithLifecycle(null)
    val all = products ?: emptyList()
    val rows = remember(all) { ItemCheck.rows(all) }
    val counts = remember(rows) { ItemCheck.counts(rows) }
    val categories = remember { categoriesFrom(app.repo.prefs.categoryList) }
    val types = remember(all) { ItemCheck.choices(all, Kind.TYPE, app.repo.categoryTree().map { it.name }) }
    val brands = remember(all) { ItemCheck.choices(all, Kind.BRAND) }
    var kind by remember { mutableStateOf<Kind?>(null) }
    val picks = remember { mutableStateMapOf<String, Pick>() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(counts) { if (kind != null && kind !in counts) kind = null }      // the last one of this kind is done
    val shown = rows.filter { kind == null || kind in it.kinds }
    val ready = rows.filter { r -> picks[r.product.id]?.let { ItemCheck.corrected(r.product, it.fix()) } != null }

    fun save() {
        busy = true; error = null
        val todo = ready.map { it.product.id }
        scope.launch {
            var done = 0
            for (id in todo) {
                try {
                    // the item as it is on the phone now (a sale or a scan may have changed its stock meanwhile)
                    val fixed = app.repo.load(id)?.let { p -> picks[id]?.let { ItemCheck.corrected(p, it.fix()) } }
                    if (fixed != null) { app.repo.saveProduct(fixed, isNew = false, stockDeltas = false); done++ }
                    picks.remove(id)
                } catch (e: Exception) {
                    error = (rows.firstOrNull { it.product.id == id }?.let { titleFor(it.product) + ": " } ?: "") + (e.message ?: "Not saved")
                }
            }
            busy = false
            if (done > 0) toast(ctx, if (done == 1) "1 item saved" else "$done items saved")
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (rows.isNotEmpty()) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            PickChip("All", rows.size, kind == null) { kind = null }
            counts.forEach { (k, n) -> PickChip(k.label, n, kind == k) { kind = k } }
        }
        if (rows.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (products != null) {
                Icon(Icons.Filled.CheckCircle, null, tint = GreenOk, modifier = Modifier.size(54.dp))
                Text("All items are complete", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(top = 10.dp))
                Text("Article, category, type, brand and price are right on every item.", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            } else CircularProgressIndicator()
        } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown, key = { it.product.id }) { r ->
                CheckCard(r, kind, picks[r.product.id], r in ready, all, categories, types, brands,
                    pick = { picks.getOrPut(r.product.id) { Pick() } }, onOpen = { nav.go(Route.ProductEdit(r.product.id)) })
            }
        }
        if (rows.isNotEmpty()) {
            HorizontalDivider()
            error?.let { Text(it, color = RedOut, fontSize = 12.5.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp)) }
            Button(onClick = { save() }, enabled = ready.isNotEmpty() && !busy,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(46.dp)) {
                Text(when { busy -> "Saving..."; ready.isEmpty() -> "SAVE"; ready.size == 1 -> "SAVE 1 ITEM"; else -> "SAVE ${ready.size} ITEMS" },
                    fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** "INDUS IG-205"; only the brand when the article is the brand name again. */
private fun titleFor(p: Product): String =
    (if (ItemCheck.onlyBrand(p.article, p.brand)) p.brand else listOf(p.brand, p.article).filter { it.isNotBlank() }.joinToString(" ")).trim().ifEmpty { "No name" }

@Composable
private fun CheckCard(
    r: ItemCheck.Row, only: Kind?, picked: Pick?, ready: Boolean, all: List<Product>,
    categories: List<String>, types: List<String>, brands: List<String>, pick: () -> Pick, onOpen: () -> Unit
) {
    val p = r.product
    val shape = RoundedCornerShape(12.dp)
    val stock = DayGroups.sizesText(p.variants.flatMap { v -> v.sizes.filter { it.qty > 0 }.map { it.size } })
    Column(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)
            .border(if (ready) 2.dp else 1.dp, if (ready) GreenOk else MaterialTheme.colorScheme.outlineVariant, shape).padding(8.dp)
    ) {
        Row(Modifier.fillMaxWidth().clickable { onOpen() }) {
            Thumb(p.allImages.firstOrNull(), 44.dp)
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(titleFor(p), fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(if (stock.isEmpty()) "Out of stock" else "Size $stock", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        color = if (stock.isEmpty()) RedOut else GreenOk, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                }
                Text((listOf(openCategories(p.category).joinToString(", "), p.productType, p.variants.joinToString(", ") { it.colour }).filter { it.isNotBlank() } +
                    (if (p.active) emptyList() else listOf("INACTIVE"))).joinToString(" · "),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        r.kinds.filter { only == null || it == only }.forEach { k ->
            val usual = remember(p, all, k) { ItemCheck.usual(p, all, k) }
            when (k) {
                Kind.ARTICLE -> {
                    Problem("Article not written", if (p.article.isBlank()) "" else "only the brand name")
                    val typed = picked?.article ?: ""
                    MiniField("Article number", typed, Modifier.fillMaxWidth(), bad = typed.isBlank() || ItemCheck.onlyBrand(typed, p.brand),
                        hint = "Type the article number") { pick().article = it }
                    if (ItemCheck.sameArticle(p.id, p.brand, typed, all) != null) Text("This article is already saved on another item", fontSize = 11.5.sp, color = AmberLow)
                }
                Kind.CATEGORY -> {
                    Problem("Category not selected", usual?.let { "other ${it.of}: ${it.value}" } ?: "")
                    ChoiceRow(categories, picked?.category ?: "") { n -> pick().let { it.category = ItemCheck.toggle(it.category, n, categories) } }
                }
                Kind.TYPE -> {
                    Problem("Type not selected", usual?.let { "other ${it.of}: ${it.value}" } ?: "")
                    ChoiceRow(types, picked?.type ?: "") { n -> pick().let { it.type = ItemCheck.toggle(it.type, n) } }
                }
                Kind.BRAND -> {
                    Problem("Brand not written", usual?.let { "other ${it.of}: ${it.value}" } ?: "")
                    val typed = picked?.brand ?: ""
                    val names = if (typed.isBlank() || brands.any { it.equals(typed, true) }) (listOfNotNull(usual?.value) + brands).distinct().take(12) else suggestionsFor(typed, brands)
                    MiniField("Brand", typed, Modifier.fillMaxWidth(), bad = typed.isBlank(), hint = "Type or tap the brand") { pick().brand = it }
                    if (names.isNotEmpty()) ChoiceRow(names, typed) { n -> pick().let { it.brand = if (it.brand.equals(n, true)) "" else n } }
                }
                Kind.MRP -> r.gaps.forEach { g ->
                    Problem(if (g.sizes.isEmpty()) "Selling ₹${ItemCheck.rs(g.price)} is more than MRP ₹${ItemCheck.rs(g.mrp)}"
                        else "Size ${DayGroups.sizesText(g.sizes)}: selling ₹${ItemCheck.rs(g.price)}, MRP ₹${ItemCheck.rs(g.mrp)}", "")
                    val now = picked?.prices?.get(g) ?: (ItemCheck.rs(g.mrp) to ItemCheck.rs(g.price))
                    val right = ItemCheck.priceOk(now.first.toDoubleOrNull() ?: 0.0, now.second.toDoubleOrNull() ?: 0.0)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniField("MRP", now.first, Modifier.width(84.dp), number = true) { v -> pick().prices[g] = priceText(v) to now.second }
                        MiniField("Selling", now.second, Modifier.width(84.dp), bad = !right, number = true) { v -> pick().prices[g] = now.first to priceText(v) }
                        Spacer(Modifier.weight(1f))
                        if (!right && (now.first.toDoubleOrNull() ?: 0.0) > 0) Text("MAKE SELLING ₹${now.first}", fontWeight = FontWeight.Bold, fontSize = 11.5.sp,
                            color = Color(0xFF1B5E20), maxLines = 1,
                            modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFFE8F5E9)).clickable { pick().prices[g] = now.first to now.first }
                                .padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
            }
        }
    }
}

/** The red line that says what is wrong, with a grey hint after it. */
@Composable
private fun Problem(text: String, hint: String) {
    Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Error, null, tint = RedOut, modifier = Modifier.size(14.dp))
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = RedOut, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
        if (hint.isNotEmpty()) Text(" · $hint", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChoiceRow(names: List<String>, value: String, onTap: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        names.forEach { n -> ChoiceChip(n, ItemCheck.has(value, n)) { onTap(n) } }
    }
}

@Composable
private fun ChoiceChip(label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val red = MaterialTheme.colorScheme.primary
    Box(
        Modifier.height(30.dp).clip(shape).background(if (on) red else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (on) red else MaterialTheme.colorScheme.outline, shape).clickable { onClick() }.padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1,
            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
    }
}

/** A small box to type in: its name sits on the border, the border is red while the value is not right. */
@Composable
private fun MiniField(label: String, value: String, modifier: Modifier = Modifier, bad: Boolean = false, hint: String = "", number: Boolean = false, onChange: (String) -> Unit) {
    val tint = if (bad) RedOut else MaterialTheme.colorScheme.onSurfaceVariant
    val ink = if (bad && number) RedOut else MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(6.dp)
    Box(modifier) {
        BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = ink),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text),
            modifier = Modifier.fillMaxWidth().padding(top = 7.dp).height(34.dp).border(if (bad) 2.dp else 1.dp, if (bad) RedOut else MaterialTheme.colorScheme.outline, shape),
            decorationBox = { inner ->
                Row(Modifier.fillMaxSize().padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (number) Text("₹", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = ink)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty() && hint.isNotEmpty()) Text(hint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        inner()
                    }
                }
            }
        )
        Text(label, fontSize = 10.sp, lineHeight = 13.sp, color = tint, maxLines = 1,
            modifier = Modifier.padding(start = 6.dp).background(MaterialTheme.colorScheme.surface).padding(horizontal = 3.dp))
    }
}

/** Sizes with a price of their own that is above the MRP get [mrp] and [price]; the item's own price when the gap has no sizes. */
private fun ProductDraft.setPrice(gap: ItemCheck.PriceGap, mrp: Double, price: Double) {
    if (gap.sizes.isEmpty()) { this.mrp = ItemCheck.rs(mrp); this.price = ItemCheck.rs(price); return }
    val itemMrp = this.mrp.toDoubleOrNull() ?: 0.0
    val itemPrice = this.price.toDoubleOrNull() ?: 0.0
    variants.flatMap { it.sizes }.forEach { s ->
        val m = s.mrp.toDoubleOrNull() ?: 0.0
        val r = s.price.toDoubleOrNull() ?: 0.0
        if ((m > 0 || r > 0) && (if (m > 0) m else itemMrp) == gap.mrp && (if (r > 0) r else itemPrice) == gap.price) {
            s.mrp = ItemCheck.rs(mrp); s.price = ItemCheck.rs(price)
        }
    }
}

/**
 * Shown when "Save item" is pressed and something is missing: article number, category, product type, or a selling price above the MRP.
 * All of it can be put right here; SAVE works only when every line is green.
 */
@Composable
internal fun SaveCheckDialog(draft: ProductDraft, isNew: Boolean, categories: List<String>, types: List<String>, all: List<Product>, onBack: () -> Unit, onSave: () -> Unit) {
    val item = draft.build()
    val wrong = ItemCheck.blockers(item, isNew)
    val ok = wrong.isEmpty()
    var more by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(if (ok) "All details are ready" else "Check before saving", fontWeight = FontWeight.Bold, fontSize = 19.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (ok) "Now the item can be saved." else "The item is saved only when all 4 are green.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                CheckLine("1. Article number", Kind.ARTICLE !in wrong)
                OutlinedTextField(draft.article, { draft.article = it }, singleLine = true, isError = Kind.ARTICLE in wrong,
                    placeholder = { Text("Type the article number") }, modifier = Modifier.fillMaxWidth())
                if (Kind.ARTICLE in wrong && draft.article.isNotBlank()) Text("This is only the brand name. Type the article number too.", fontSize = 12.sp, color = RedOut)
                CheckLine("2. Category", Kind.CATEGORY !in wrong)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val now = openCategories(draft.category).joinToString(", ")
                    categories.forEach { n -> ChoiceChip(n, ItemCheck.has(now, n)) { draft.category = ItemCheck.toggle(now, n, categories) } }
                }
                CheckLine("3. Product type", Kind.TYPE !in wrong)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (if (more) types else types.filterIndexed { i, t -> i < 7 || ItemCheck.has(draft.productType, t) })
                        .forEach { n -> ChoiceChip(n, ItemCheck.has(draft.productType, n)) { draft.productType = ItemCheck.toggle(draft.productType, n) } }
                    if (!more && types.size > 7) ChoiceChip("+ More", false) { more = true }
                }
                val gaps = ItemCheck.priceGaps(item)
                CheckLine(if (item.price <= 0) "4. Selling price not written" else if (gaps.isNotEmpty()) "4. Selling price is more than MRP" else "4. Selling price is not above MRP", Kind.MRP !in wrong)
                val own = item.price <= 0 || gaps.any { it.sizes.isEmpty() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(draft.mrp, { draft.mrp = priceText(it) }, label = { Text("MRP") }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(draft.price, { draft.price = priceText(it) }, label = { Text("Selling price") }, singleLine = true, isError = own, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                if (gaps.any { it.sizes.isEmpty() }) Text("Selling price must be ₹${ItemCheck.rs(item.mrp)} or less.", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                gaps.filter { it.sizes.isNotEmpty() }.forEach { g ->
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Size ${DayGroups.sizesText(g.sizes)}: selling ₹${ItemCheck.rs(g.price)}, MRP ₹${ItemCheck.rs(g.mrp)}", fontSize = 12.5.sp, color = RedOut, modifier = Modifier.weight(1f))
                        TextButton(onClick = { draft.setPrice(g, g.mrp, g.mrp) }) { Text("MAKE ₹${ItemCheck.rs(g.mrp)}", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                    }
                }
                if (isNew && ItemCheck.sameArticle(item.id, item.brand, item.article, all) != null)
                    Text("${titleFor(item)} is already saved as another item.", fontSize = 12.sp, color = AmberLow, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { Button(onClick = onSave, enabled = ok) { Text(if (isNew) "SAVE ITEM" else "SAVE CHANGES", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onBack) { Text("GO BACK", fontWeight = FontWeight.Bold) } }
    )
}

/** One numbered line of the dialog: green when it is right, red when it is not. */
@Composable
private fun CheckLine(text: String, ok: Boolean) {
    Row(Modifier.padding(top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Error, null, tint = if (ok) GreenOk else RedOut, modifier = Modifier.size(17.dp))
        Text(text, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = if (ok) GreenOk else RedOut, modifier = Modifier.padding(start = 5.dp))
    }
}
