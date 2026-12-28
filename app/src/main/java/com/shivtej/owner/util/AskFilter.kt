package com.shivtej.owner.util

import com.shivtej.owner.data.Product
import com.shivtej.owner.data.Variant
import com.shivtej.owner.data.SizeStock
import com.shivtej.owner.data.openCategories
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the owner picked above the assistant's chat: for whom (Men, Ladies ...), what (chappal, sandal ...), and more.
 * Every stock and sales answer is then made only from this part of the shop. Nothing picked = the whole shop, as before.
 * Values are kept in capitals, sizes as they are written.
 */
data class AskFilter(
    val group: String = "",
    val type: String = "",
    val brands: Set<String> = emptySet(),
    val sizes: Set<String> = emptySet(),
    val colours: Set<String> = emptySet(),
    val price: Int = -1,                 // place in AskFilters.PRICES, -1 = any price
    val stock: String = ""               // "" = all, LAST = last 1 pair, OUT = finished, NEW = new item
) {
    val isOn: Boolean get() = this != AskFilter()

    /** "Ladies › Sandal › PARAGON › Size 7" ("" = no filter). */
    val label: String get() = listOfNotNull(
        group.ifEmpty { null }?.let { AskFilters.nice(it) },
        type.ifEmpty { null }?.let { if (it == AskFilters.NO_TYPE) "No type" else AskFilters.nice(it) },
        brands.ifEmpty { null }?.joinToString(" + "),
        colours.ifEmpty { null }?.joinToString(" + "),
        sizes.ifEmpty { null }?.let { "Size " + AskFilters.sortSizes(it).joinToString(", ") },
        AskFilters.PRICES.getOrNull(price)?.label,
        AskFilters.STOCKS.firstOrNull { it.first == stock && stock.isNotEmpty() }?.second
    ).joinToString(" › ")
}

object AskFilters {
    class Price(val label: String, val min: Double, val max: Double)
    val PRICES = listOf(Price("Under ₹300", 0.0, 299.999), Price("₹300 - 500", 300.0, 500.0),
        Price("₹500 - 1000", 500.0, 1000.0), Price("Above ₹1000", 1000.001, Double.MAX_VALUE))
    const val LAST = "LAST"
    const val OUT = "OUT"
    const val NEW = "NEW"
    const val NO_TYPE = "-"
    val STOCKS = listOf("" to "All", LAST to "Last 1 pair", OUT to "Finished", NEW to "New item")
    private const val NEW_MS = 30L * 86_400_000L      // the same 30 days as "naya maal" in a question

    /** One thing that can be picked, with the pairs in stock behind it. */
    class Choice(val value: String, val label: String, val pairs: Int)

    /** "SENIOR MEN" -> "Senior Men" (Hindi names stay as they are). */
    fun nice(s: String): String = s.trim().lowercase().split(" ").filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    fun sortSizes(l: Collection<String>): List<String> = l.sortedWith(compareBy({ it.toDoubleOrNull() ?: 999.0 }, { it }))

    private fun sizeKey(s: String): String = s.trim().uppercase().trimStart('0').ifEmpty { s.trim().uppercase() }

    private fun groupsOf(p: Product): List<String> = openCategories(p.category)      // the closed Senior categories count as Men / Ladies
    private val KIDS = setOf("KIDS", "KID", "BOY", "BOYS", "GIRL", "GIRLS")

    /** Kids also has the boys' and girls' items (as in the catalog and on the website). */
    private fun inGroup(p: Product, g: String): Boolean = groupsOf(p).let { l -> if (g == "KIDS") l.any { it in KIDS } else g in l }

    /** "SPORTS SHOES, SNEAKER" is in both types, as in the catalog. */
    private fun typesOf(p: Product): List<String> = ColourGroup.split(p.productType).map { it.uppercase() }.distinct().ifEmpty { listOf(NO_TYPE) }

    /** The part of the shop the filter asks for: other items, colours and sizes are left out. */
    fun narrow(products: List<Product>, f: AskFilter, now: Long): List<Product> {
        if (!f.isOn) return products
        val band = PRICES.getOrNull(f.price)
        val sizes = f.sizes.map { sizeKey(it) }.toSet()
        val whole = f.colours.isEmpty() && sizes.isEmpty() && band == null && f.stock != LAST && f.stock != OUT
        fun ok(p: Product, s: SizeStock): Boolean {
            if (sizes.isNotEmpty() && sizeKey(s.size) !in sizes) return false
            if (band != null && (if (s.price > 0.0) s.price else p.price) !in band.min..band.max) return false
            return when (f.stock) { LAST -> s.qty == 1; OUT -> s.qty <= 0; else -> true }
        }
        return products.mapNotNull { p ->
            when {
                f.group.isNotEmpty() && !inGroup(p, f.group) -> null
                f.type.isNotEmpty() && f.type !in typesOf(p) -> null
                f.brands.isNotEmpty() && p.brand.trim().uppercase() !in f.brands -> null
                f.stock == NEW && p.createdAt !in (now - NEW_MS)..now -> null
                whole -> p
                else -> {
                    val vs = p.variants.filter { f.colours.isEmpty() || it.colour.trim().uppercase() in f.colours }
                        .map { v: Variant -> v.copy(sizes = v.sizes.filter { ok(p, it) }) }.filter { it.sizes.isNotEmpty() }
                    if (vs.isEmpty()) null else p.copy(variants = vs)
                }
            }
        }
    }

    private fun pairsOf(p: Product): Int = p.variants.sumOf { v -> v.sizes.sumOf { it.qty.coerceAtLeast(0) } }

    /** "214 pairs · 38 articles" of an already narrowed list ("45 sizes finished · 20 articles" for finished stock). */
    fun summary(list: List<Product>, f: AskFilter): String =
        if (f.stock == OUT) "${list.sumOf { p -> p.variants.sumOf { it.sizes.size } }} sizes finished · ${list.size} articles"
        else "${list.sumOf { pairsOf(it) }} pairs · ${list.count { pairsOf(it) > 0 }} articles"

    /** The words on the big button of the filter sheet. */
    fun showText(list: List<Product>, f: AskFilter): String =
        if (f.stock == OUT) "Show ${list.sumOf { p -> p.variants.sumOf { it.sizes.size } }} sizes" else "Show ${list.sumOf { pairsOf(it) }} pairs"

    private fun count(m: Map<String, Int>): List<Choice> = m.entries.map { Choice(it.key, nice(it.key), it.value) }.sortedByDescending { it.pairs }

    /** Men, Ladies, Boy, Girl ... of this shop's own data. [order] = the owner's own category order. */
    fun groups(products: List<Product>, order: List<String>): List<Choice> {
        val m = LinkedHashMap<String, Int>()
        products.forEach { p -> groupsOf(p).distinct().forEach { g -> m[g] = (m[g] ?: 0) + pairsOf(p) } }
        if ("KIDS" in m || order.any { it.equals("KIDS", true) }) products.filter { inGroup(it, "KIDS") }.sumOf { pairsOf(it) }.let { if (it > 0) m["KIDS"] = it }
        val own = order.map { it.trim().uppercase() }
        return count(m).sortedWith(compareBy({ c -> own.indexOf(c.value).let { if (it < 0) 99 else it } }, { -it.pairs }))
    }

    /** Chappal, Sandal ... that the chosen group has. */
    fun types(products: List<Product>, f: AskFilter, now: Long): List<Choice> {
        val m = LinkedHashMap<String, Int>()
        narrow(products, AskFilter(group = f.group), now).forEach { p -> typesOf(p).forEach { t -> m[t] = (m[t] ?: 0) + pairsOf(p) } }
        if (m.keys.all { it == NO_TYPE }) return emptyList()
        return count(m - NO_TYPE) + listOfNotNull(m[NO_TYPE]?.let { Choice(NO_TYPE, "No type", it) })
    }

    fun brands(products: List<Product>, f: AskFilter, now: Long): List<Choice> =
        narrow(products, f.copy(brands = emptySet()), now).filter { it.brand.isNotBlank() }.groupBy { it.brand.trim().uppercase() }
            .map { e -> Choice(e.key, e.key, e.value.sumOf { pairsOf(it) }) }.sortedByDescending { it.pairs }

    fun colours(products: List<Product>, f: AskFilter, now: Long): List<Choice> =
        narrow(products, f.copy(colours = emptySet()), now).flatMap { it.variants }.filter { it.colour.isNotBlank() }.groupBy { it.colour.trim().uppercase() }
            .map { e -> Choice(e.key, e.key, e.value.sumOf { v -> v.sizes.sumOf { it.qty.coerceAtLeast(0) } }) }.sortedByDescending { it.pairs }

    fun sizes(products: List<Product>, f: AskFilter, now: Long): List<String> =
        sortSizes(narrow(products, f.copy(sizes = emptySet()), now).flatMap { p -> p.variants.flatMap { v -> v.sizes.map { sizeKey(it.size) } } }.toSet())

    /** A filter that is changed at the top (Men -> Ladies) keeps the rest only when something is left with it. */
    fun fit(products: List<Product>, f: AskFilter, now: Long): AskFilter =
        if (narrow(products, f, now).isNotEmpty()) f
        else f.copy(brands = emptySet(), sizes = emptySet(), colours = emptySet(), price = -1, stock = "").let { g ->
            if (narrow(products, g, now).isNotEmpty()) g else AskFilter(group = f.group) }

    /**
     * The phone's data as the assistant may see it with this filter: only the picked items, and of every bill and website order only
     * the picked pieces. Dues, tasks and bills asked by number keep the whole data (allBills, allOrders).
     */
    fun apply(d: AssistantData, f: AskFilter): AssistantData {
        if (!f.isOn) return d
        val list = narrow(d.products, f, d.now)
        val ids = list.map { it.id }.toSet()
        fun key(pid: String, colour: String, size: String) = pid + "|" + colour.trim().uppercase() + "|" + sizeKey(size)
        val cells = if (f.colours.isEmpty() && f.sizes.isEmpty() && f.price < 0 && f.stock != LAST && f.stock != OUT) null
            else list.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { key(p.id, v.colour, it.size) } } }.toSet()

        /** Only the picked pieces of a bill or order: all of them = null, else the items left and their money. */
        fun own(json: String): Pair<String, Double>? {
            val a = try { JSONArray(json) } catch (e: Exception) { return "[]" to 0.0 }
            val out = JSONArray()
            var sum = 0.0
            for (i in 0 until a.length()) {
                val o: JSONObject = a.optJSONObject(i) ?: continue
                val pid = o.optString("productId", "").ifBlank { o.optString("id", "") }
                if (pid !in ids || (cells != null && key(pid, o.optString("colour", ""), o.optString("size", "")) !in cells)) continue
                out.put(o)
                sum += o.optDouble("price", 0.0).let { if (it.isNaN()) 0.0 else it } * (if (o.has("qty")) o.optInt("qty", 1) else o.optInt("q", 1))
            }
            return if (out.length() == a.length()) null else out.toString() to BillMath.round2(sum)
        }
        val bills = d.bills.mapNotNull { b ->
            val x = own(b.itemsJson) ?: return@mapNotNull b
            if (x.first == "[]") null else b.copy(itemsJson = x.first, total = x.second, amountPaid = x.second, balance = 0.0)
        }
        val orders = d.orders.mapNotNull { o ->
            val x = own(o.itemsJson) ?: return@mapNotNull o
            if (x.first == "[]") null else o.copy(itemsJson = x.first, total = x.second)
        }
        return AssistantData(
            products = list, bills = bills, orders = orders, payments = d.payments, customerNames = d.customerNames, supplierOwed = d.supplierOwed,
            openTasks = d.openTasks, lowThreshold = d.lowThreshold, money = d.money, now = d.now, webOrders = d.webOrders,
            ledgerReturns = d.ledgerReturns, openings = d.openings, words = d.words, saveWords = d.saveWords,
            known = d.known, allBills = d.allBills, allOrders = d.allOrders, filterLabel = f.label,
            moves = d.moves.filter { it.pid in ids && (cells == null || key(it.pid, it.colour, it.size) in cells) }
        )
    }
}
