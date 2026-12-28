package com.shivtej.owner.util

import com.shivtej.owner.data.Product
import com.shivtej.owner.data.openCategories

/**
 * Finds what is missing or wrong on an item: no article number, no category (MEN / LADIES ...), a selling price above the MRP,
 * no product type (CHAPPLE, SPORTS SHOES ...), no brand. Add Item uses it before saving, "Check items" lists what is already saved.
 * Nothing here changes an item by itself.
 */
object ItemCheck {
    enum class Kind(val label: String) { ARTICLE("Article"), CATEGORY("Category"), MRP("MRP"), TYPE("Type"), BRAND("Brand") }

    /** A selling price above its MRP. [sizes] = the sizes with this price of their own; empty = the item's own MRP and price. */
    data class PriceGap(val mrp: Double, val price: Double, val sizes: List<String> = emptyList())

    /** What the other items of the same series (IG-205: "IG") or company have. */
    data class Usual(val of: String, val value: String)

    /** One item with everything that has to be corrected. */
    class Row(val product: Product, val kinds: List<Kind>, val gaps: List<PriceGap>)

    /** Nothing typed, or only the brand name again (ALEXA / ALEXA): nobody can tell which article it is. */
    fun noArticle(p: Product): Boolean = p.article.isBlank() || onlyBrand(p.article, p.brand)
    fun onlyBrand(article: String, brand: String): Boolean = brand.isNotBlank() && article.trim().equals(brand.trim(), true)
    fun noCategory(p: Product): Boolean = openCategories(p.category).isEmpty()
    fun noType(p: Product): Boolean = ColourGroup.split(p.productType).isEmpty()
    fun noBrand(p: Product): Boolean = p.brand.isBlank()

    /** MRP 0 = not typed: the selling price is shown as the MRP everywhere, so nothing is above it. */
    private fun above(price: Double, mrp: Double): Boolean = mrp > 0 && price > mrp + 0.004

    /** The MRP and the price a size sells at (its own, otherwise the item's), or null when it has neither of its own. */
    private fun ownPrice(p: Product, mrp: Double, price: Double): Pair<Double, Double>? =
        if (mrp <= 0 && price <= 0) null else (if (mrp > 0) mrp else p.mrp) to (if (price > 0) price else p.price)

    fun priceGaps(p: Product): List<PriceGap> {
        val out = ArrayList<PriceGap>()
        if (above(p.price, p.mrp)) out.add(PriceGap(p.mrp, p.price))
        val bySize = LinkedHashMap<Pair<Double, Double>, MutableList<String>>()
        for (v in p.variants) for (s in v.sizes) {
            val own = ownPrice(p, s.mrp, s.price) ?: continue
            if (above(own.second, own.first)) bySize.getOrPut(own) { ArrayList() }.let { l -> if (s.size !in l) l.add(s.size) }
        }
        bySize.forEach { (k, l) -> out.add(PriceGap(k.first, k.second, l.sortedBy { it.toDoubleOrNull() ?: 9999.0 })) }
        return out
    }

    /** What the owner has picked or typed for one item in "Check items"; empty = not touched. */
    data class Fix(val article: String = "", val category: String = "", val type: String = "", val brand: String = "",
                   val prices: Map<PriceGap, Pair<Double, Double>> = emptyMap())

    /** A price that may be saved: more than 0 and not above its MRP. */
    fun priceOk(mrp: Double, price: Double): Boolean = mrp > 0 && price > 0 && !above(price, mrp)

    /** The item with the owner's corrections, or null when none of them is right yet. Stock, barcodes and photos are not touched. */
    fun corrected(p: Product, f: Fix): Product? {
        val brand = f.brand.trim().ifEmpty { p.brand }
        var n = p
        if (f.article.isNotBlank() && !onlyBrand(f.article, brand)) n = n.copy(article = f.article.trim())
        if (f.category.isNotBlank()) n = n.copy(category = f.category.trim())
        if (f.type.isNotBlank()) n = n.copy(productType = f.type.trim())
        if (f.brand.isNotBlank()) n = n.copy(brand = brand)
        val good = f.prices.filterValues { priceOk(it.first, it.second) }
        if (good.isNotEmpty()) n = withPrices(n, good)
        return n.takeIf { it != p }
    }

    /** All corrected prices of one item. Sizes first: a size without a price of its own follows the item's price. */
    fun withPrices(p: Product, changes: Map<PriceGap, Pair<Double, Double>>): Product =
        changes.entries.sortedBy { it.key.sizes.isEmpty() }.fold(p) { now, (gap, v) -> withPrice(now, gap, v.first, v.second) }

    /** The item with another MRP and selling price at one [gap]; every other price, the stock and the barcodes stay as they are. */
    fun withPrice(p: Product, gap: PriceGap, mrp: Double, price: Double): Product =
        if (gap.sizes.isEmpty()) p.copy(mrp = mrp, price = price)
        else p.copy(variants = p.variants.map { v ->
            v.copy(sizes = v.sizes.map { s ->
                if (ownPrice(p, s.mrp, s.price) == (gap.mrp to gap.price)) s.copy(mrp = mrp, price = price) else s
            })
        })

    /**
     * What stops an item from being saved: no article, no category, no product type, no selling price or one above the MRP.
     * An item that is already saved with only its brand name as article can still be edited ("Check items" keeps it in its list).
     */
    fun blockers(p: Product, isNew: Boolean): List<Kind> = buildList {
        if (p.article.isBlank() || (isNew && noArticle(p))) add(Kind.ARTICLE)
        if (noCategory(p)) add(Kind.CATEGORY)
        if (noType(p)) add(Kind.TYPE)
        if (p.price <= 0 || priceGaps(p).isNotEmpty()) add(Kind.MRP)
    }

    /** Another item that already has this brand and article (only told to the owner: SPARX 323 may be there for ladies and for boys). */
    fun sameArticle(id: String, brand: String, article: String, all: List<Product>): Product? =
        if (article.isBlank()) null else all.firstOrNull { it.id != id && it.article.trim().equals(article.trim(), true) && it.brand.trim().equals(brand.trim(), true) }

    fun kinds(p: Product): List<Kind> = buildList {
        if (noArticle(p)) add(Kind.ARTICLE)
        if (noCategory(p)) add(Kind.CATEGORY)
        if (priceGaps(p).isNotEmpty()) add(Kind.MRP)
        if (noType(p)) add(Kind.TYPE)
        if (noBrand(p)) add(Kind.BRAND)
    }

    /** Every item with something to correct: items on sale first, those in stock before the rest. */
    fun rows(all: List<Product>): List<Row> = all.mapNotNull { p ->
        val k = kinds(p)
        if (k.isEmpty()) null else Row(p, k, priceGaps(p))
    }.sortedWith(compareBy({ !it.product.active }, { it.kinds.first().ordinal }, { it.product.totalStock <= 0 }, { it.product.brand }, { it.product.article }))

    fun counts(rows: List<Row>): Map<Kind, Int> = Kind.values().associateWith { k -> rows.count { k in it.kinds } }.filterValues { it > 0 }

    /** "Category 4 · MRP 2" */
    fun countText(rows: List<Row>): String = counts(rows).entries.joinToString(" · ") { "${it.key.label} ${it.value}" }

    private fun valueOf(p: Product, k: Kind): String = when (k) {
        Kind.CATEGORY -> openCategories(p.category).joinToString(", ")
        Kind.TYPE -> ColourGroup.split(p.productType).joinToString(", ") { it.uppercase() }
        Kind.BRAND -> p.brand.trim().uppercase()
        Kind.MRP, Kind.ARTICLE -> ""
    }

    /** IG-263 -> IG, BOUNCE-12 -> BOUNCE, 17017 -> "" */
    private fun series(p: Product): String = p.article.trim().uppercase().takeWhile { it.isLetter() }

    /** The same value on nearly all (9 of 10) of at least [min] other items. */
    private fun shared(l: List<Product>, k: Kind, min: Int): String? {
        val v = l.map { valueOf(it, k) }.filter { it.isNotEmpty() }
        if (v.size < min) return null
        val top = v.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        return top.key.takeIf { top.value * 10 >= v.size * 9 }
    }

    /** A hint for the owner, never filled in by itself: "other IG: MEN". Null when the other items do not agree. */
    fun usual(p: Product, all: List<Product>, k: Kind): Usual? {
        if (k == Kind.MRP || k == Kind.ARTICLE) return null
        val others = all.filter { it.id != p.id }
        val s = series(p)
        val brand = p.brand.trim()
        if (s.length >= 2) shared(others.filter { series(it) == s && (brand.isEmpty() || it.brand.trim().equals(brand, true)) }, k, 3)
            ?.let { return Usual(s, it) }
        if (brand.isEmpty() || k == Kind.BRAND) return null
        return shared(others.filter { it.brand.trim().equals(brand, true) }, k, 5)?.let { Usual(brand.uppercase(), it) }
    }

    /** Names to pick from, the most used first; [more] are the other saved names. Hindi names are left out, as in Add Item. */
    fun choices(all: List<Product>, k: Kind, more: List<String> = emptyList()): List<String> {
        val used = all.flatMap { p -> if (k == Kind.BRAND) listOf(p.brand.trim().uppercase()) else ColourGroup.split(p.productType).map { it.uppercase() } }
            .filter { it.isNotEmpty() }.groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key }
        return (used + more.flatMap { it.split(",") }.map { it.trim().uppercase() }).filter { t -> t.isNotEmpty() && t.none { it in '\u0900'..'\u097F' } }.distinct()
    }

    /** "MEN" tapped in "LADIES" -> "MEN, LADIES" (in the order of [order]); tapped again -> taken out. */
    fun toggle(value: String, name: String, order: List<String> = emptyList()): String {
        val now = value.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val next = if (now.any { it.equals(name, true) }) now.filterNot { it.equals(name, true) } else now + name
        return (order.filter { o -> next.any { it.equals(o, true) } } + next.filter { n -> order.none { it.equals(n, true) } }).joinToString(", ")
    }

    fun has(value: String, name: String): Boolean = value.split(",").any { it.trim().equals(name, true) }

    /** 599.0 -> "599", 449.5 -> "449.5" */
    fun rs(d: Double): String = d.toBigDecimal().stripTrailingZeros().toPlainString()
}
