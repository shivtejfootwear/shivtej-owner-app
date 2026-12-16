package com.shivtej.owner.util

import com.shivtej.owner.data.Product

/**
 * Offline stock questions (English, Hinglish and some Hindi), answered only from this phone's data.
 * Word order does not matter, and common spellings, Hindi number words and small typos are understood.
 * It finds four things in any order: an article ("6775"), a company / brand ("paragon"), a size ("7 number",
 * "saat number") and a colour ("black"). The words "nahi", "kitna", "maal" and similar decide what is asked.
 * Examples (all give the same answer):
 *   "paragon 6775 ka mal kitna hai colour and size"
 *   "6775 paragon kitna maal hai, colour aur size batao"
 *   "paragon ka 7 number kitna hai"  /  "7 number paragon ka kitna hai"
 *   "7 number mein kaun sa maal nahi hai"
 *   "matlb kya size available hai"   (follow-up about the last article or company)
 *   "bata 851-6096 ka stock and colour bolo"   (article: each colour, each size as a box: size, dash, quantity; 0 shown too)
 *   "bata ka 851-6096 ka mal kitna hai ya size kya he"   (article found by its number; "bata" is not read as the brand)
 *   "८५१-६०९६ का माल कितना है" / "सभी आइटम का स्टॉक"   (Hindi digits and Hindi words are read the same way)
 *   "851-6096 black ka quantity"   (only the BLACK colour of that article, 0 shown)
 *   "bata all items all colours detail"   (every BATA article with each colour and its boxes)
 * Returns null when the question is not a stock question, so the other answers can handle it.
 */
internal object StockQuery {

    /**
     * A colour block is sent as one line the chat screen draws as real boxes (not text art):
     * BOX_MARK + colour + BOX_SEP + "N pcs" + BOX_SEP + "size:qty;size:qty;..."
     */
    internal const val BOX_MARK = "\u0001"
    internal const val BOX_SEP = "\u0002"

    /**
     * An article header line, drawn by the chat as: title and brand on the left, price and total under it,
     * and the article photo on the right. Parts after HEAD_MARK are split by BOX_SEP: title, price, total, photo path (or https url).
     */
    internal const val HEAD_MARK = "\u0003"

    /** One stock cell for the box answers of the other screens (reorder, out of stock, low stock). */
    class Cell(val p: Product, val colour: String, val size: String, val qty: Int)

    /** The last thing answered (kind "article" or "brand"), so a follow-up like "aur 8 number" knows what it means. */
    class Ctx {
        var kind: String? = null
        var value: String? = null
    }

    private class Entry(val p: Product, val colour: String, val size: String, val qty: Int)

    /** Different spellings of the same word, mapped to one form. */
    private val SYN: Map<String, String> = mapOf(
        "maal" to "maal", "mal" to "maal", "maall" to "maal", "mall" to "maal", "माल" to "maal",
        "stok" to "stock", "stoke" to "stock", "stoc" to "stock", "stck" to "stock", "स्टॉक" to "stock",
        "avail" to "available", "avaialble" to "available", "availble" to "available", "avlbl" to "available",
        "avilable" to "available", "aviable" to "available", "avalible" to "available", "avaible" to "available",
        "उपलब्ध" to "available",
        "nambar" to "number", "nmbr" to "number", "nmber" to "number", "नंबर" to "number", "numbr" to "number",
        "colour" to "colour", "color" to "colour", "clr" to "colour", "rang" to "colour", "कलर" to "colour", "रंग" to "colour",
        "artical" to "article", "aarticle" to "article", "arti" to "article", "आर्टिकल" to "article",
        "size" to "size", "saiz" to "size", "sizee" to "size", "साइज" to "size", "साइज़" to "size",
        "nhi" to "nahi", "nahin" to "nahi", "nai" to "nahi", "nh" to "nahi", "नहीं" to "nahi", "नही" to "nahi",
        "na" to "nahi", "ना" to "nahi", "न" to "nahi", "ख़त्म" to "khatam",
        "kitna" to "kitna", "kitne" to "kitna", "kitni" to "kitna", "kitnaa" to "kitna", "kitnay" to "kitna",
        "कितना" to "kitna", "कितने" to "kitna", "कितनी" to "kitna",
        "kaunsa" to "konsa", "kaunsi" to "konsa", "kaun" to "konsa", "konsa" to "konsa", "konsi" to "konsa",
        "kon" to "konsa", "which" to "konsa", "कौनसा" to "konsa", "कौन" to "konsa",
        "matlb" to "matlab", "mtlb" to "matlab", "मतलब" to "matlab",
        "rkha" to "rakha", "rakha" to "rakha", "hain" to "hai", "h" to "hai"
    )

    /** More Hindi / Hinglish / English words: items, all, details, colour names in Hindi, quantity words. */
    private val EXTRA: Map<String, String> = mapOf(
        "item" to "article", "items" to "article", "articles" to "article", "आइटम" to "article", "आइटम्स" to "article",
        "all" to "all", "sab" to "all", "saare" to "all", "saari" to "all", "saara" to "all", "sara" to "all",
        "poora" to "all", "pura" to "all", "सब" to "all", "सारे" to "all", "सारी" to "all", "सारा" to "all",
        "पूरा" to "all", "ऑल" to "all", "सभी" to "all", "पूरी" to "all", "पूरे" to "all", "हर" to "all", "हरेक" to "all",
        "सबके" to "all", "सबकी" to "all", "सबका" to "all", "सभ" to "all",
        "detail" to "detail", "details" to "detail", "detailed" to "detail", "डिटेल" to "detail", "डिटेल्स" to "detail",
        "विस्तार" to "detail",
        "bacha" to "stock", "bache" to "stock", "बचा" to "stock", "बचे" to "stock",
        "quantity" to "kitna", "qty" to "kitna", "मात्रा" to "kitna",
        "pcs" to "kitna", "pc" to "kitna", "piece" to "kitna", "pieces" to "kitna", "pair" to "kitna", "pairs" to "kitna",
        "jode" to "kitna", "joda" to "kitna", "jodi" to "kitna", "jodey" to "kitna", "जोड़ी" to "kitna", "जोड़े" to "kitna",
        "पीस" to "kitna",
        "saman" to "maal", "सामान" to "maal",
        "बाटा" to "bata",
        "ब्लैक" to "black", "काला" to "black", "काली" to "black",
        "ब्राउन" to "brown", "भूरा" to "brown", "भूरे" to "brown",
        "टैन" to "tan", "रेड" to "red", "ग्रे" to "grey", "व्हाइट" to "white", "सफेद" to "white"
    )

    /** Hindi number words for sizes (saat = 7 ...). Used only when that number is a size in the data. */
    private val NUMBER_WORDS: Map<String, String> = mapOf(
        "teen" to "3", "char" to "4", "chaar" to "4", "paanch" to "5", "panch" to "5",
        "chhe" to "6", "chhah" to "6", "saat" to "7", "sat" to "7", "aath" to "8", "aat" to "8", "nau" to "9",
        "das" to "10", "gyarah" to "11", "barah" to "12", "terah" to "13", "chaudah" to "14",
        "सात" to "7", "आठ" to "8", "नौ" to "9", "दस" to "10"
    )

    /** Words that mean another feature (sales, dues, tasks, orders...). A question with one of these is not a stock question. */
    private val SKIP = setOf(
        "out", "low", "reorder", "best", "order", "orders", "pending", "sale", "sales", "bikri", "bika", "today", "aaj",
        "bill", "bills", "udhaar", "udhar", "due", "dues", "baaki", "supplier", "suplier", "vendor", "task", "tasks",
        "reminder", "yaad", "kaam", "help", "madad", "compare", "tulna", "pichle", "hafte", "week",
        "बिका", "बिक्री", "आज", "उधार", "बाकी", "सप्लायर", "मदद"
    )

    /** Words that make a question a stock question even without an article, brand, size or colour. */
    private val STRONG = setOf(
        "stock", "maal", "available", "article", "colour", "size", "number", "kitna", "konsa",
        "stok", "माल", "स्टॉक", "साइज", "साइज़", "नंबर", "कलर", "आर्टिकल", "उपलब्ध"
    )

    /** Words that mean "not in stock / missing". */
    private val MISSING = setOf("nahi", "not", "missing", "zero", "khatam", "finish", "नहीं", "खत्म", "ख़त्म")

    private const val MAX_LINES = 30

    /** How many articles the detail answer shows at once. */
    private const val MAX_ARTICLES = 80

    /** Hindi digits (८५१) and long dashes become the normal ones, so "८५१-६०९६" is read as "851-6096". */
    private fun plainDigits(q: String): String = buildString {
        for (c in q) append(
            when (c) {
                in '०'..'९' -> '0' + (c - '०')
                '–', '—' -> '-'
                else -> c
            }
        )
    }

    private fun normalise(question: String): List<String> =
        // a hyphen stays inside a word, so an article like "851-6096" is one word
        plainDigits(question).lowercase().split(Regex("[^a-z0-9\\-\\u0900-\\u097F]+")).map { it.trim('-') }.filter { it.isNotEmpty() }
            .map { SYN[it] ?: EXTRA[it] ?: it }

    fun answer(question: String, d: AssistantData, ctx: Ctx): String? {
        val raw = normalise(question)
        if (raw.isEmpty() || raw.any { it in SKIP }) return null

        val products = d.products
        val allSizes = products.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { it.size.trim().lowercase() } } }.toSet()
        val allColours = products.flatMap { p -> p.variants.map { it.colour.trim().lowercase() } }.filter { it.isNotBlank() }.toSet()
        val brands = products.map { it.brand.trim() }.filter { it.isNotBlank() }.distinct()

        // "saat number" -> "7 number" when 7 is a size in the data
        val words = raw.map { w -> NUMBER_WORDS[w]?.takeIf { it in allSizes } ?: w }

        // an article number: a word with 4+ digits that is not a size ("851-6096", "8516096")
        val codeWord = words.firstOrNull { w -> w !in allSizes && w.count { it.isDigit() } >= 4 }
        val sizeWord = words.firstOrNull { it in allSizes }
        val colourWord = words.firstOrNull { w -> allColours.any { c -> c == w || near(c, w) } }
        val brandName = words.firstNotNullOfOrNull { w ->
            if (w.length < 3) null
            else brands.firstOrNull { b -> b.lowercase().split(" ").any { bw -> bw == w || near(bw, w) || (w.length >= 4 && bw.startsWith(w)) } }
        }
        val missing = words.any { it in MISSING }
        val strong = codeWord != null || brandName != null || sizeWord != null || colourWord != null || words.any { it in STRONG }
        if (!strong) return null
        // an article number that is not in the data: say so, never fall back to a brand summary
        val codeArticle = codeWord?.let { findArticle(products, it) }
        if (codeWord != null && codeArticle == null) {
            return "Article $codeWord is not in this phone's data. Check the number and try again."
        }

        var article: Product? = codeArticle
        // "bata" is a brand only when the question has no article number ("bata ka 851-6096" is the article)
        var brand: String? = if (codeWord == null) brandName else null
        if (article == null && brand == null) {
            // no article or brand in this question: it is about the last one asked
            when (ctx.kind) {
                "article" -> article = products.firstOrNull { it.id == ctx.value }
                "brand" -> brand = ctx.value
            }
        }
        val colour: String? = colourWord?.let { w -> allColours.firstOrNull { c -> c == w || near(c, w) } }

        return when {
            article != null -> {
                ctx.kind = "article"; ctx.value = article.id
                articleText(article, sizeWord, colour, missing, d.money)
            }
            brand != null -> {
                val b: String = brand
                ctx.kind = "brand"; ctx.value = b
                val brandProducts = products.filter { it.brand.trim().equals(b, true) }
                // every brand stock answer uses the box layout; only "what is missing" stays a text list
                if (!missing) brandDetail(brandProducts, b, sizeWord, colour, d.money)
                else report(brandProducts, b, sizeWord, colour, missing)
            }
            // "all / sab / सभी" or any stock question without a brand: every article in the box layout
            else -> if (!missing) brandDetail(products, "All brands", sizeWord, colour, d.money)
                else report(products, "All brands", sizeWord, colour, missing)
        }
    }

    /**
     * Finds an article typed in any form: "851-6096" or "8516096". Product articles can carry a prefix
     * such as "JALSA 851-6096", so each part of the article is checked too.
     */
    private fun findArticle(products: List<Product>, word: String): Product? {
        products.firstOrNull { it.article.trim().lowercase() == word }?.let { return it }
        val digits = word.filter { it.isDigit() }
        return products.firstOrNull { p ->
            p.article.lowercase().split(Regex("[^a-z0-9\\-]+")).any { t ->
                t == word || (t.any { it.isDigit() } && t.filter { it.isDigit() } == digits)
            }
        }
    }

    /** Typing mistakes: one letter wrong in a word of 4+ letters (two in a word of 8+). */
    private fun near(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 4 || b.length < 4) return false
        return distance(a, b) <= if (a.length >= 8) 2 else 1
    }

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    /** The header line of an article: title, brand, price, total, and its first photo. */
    private fun headLine(p: Product, total: Int, money: (Double) -> String): String {
        val name = p.name.trim()
        val article = p.article.trim()
        val title = if (name.contains(article, true)) name else "$article $name".trim()
        val brandTxt = p.brand.trim().takeIf { it.isNotBlank() && !title.contains(it, true) }?.let { " ($it)" } ?: ""
        val photo = p.images.firstOrNull() ?: p.variants.firstNotNullOfOrNull { it.images.firstOrNull() } ?: ""
        return HEAD_MARK + title + brandTxt + BOX_SEP + "Price: ${money(p.price)}" + BOX_SEP + "Total in stock: $total pcs" + BOX_SEP + photo
    }

    /**
     * Stock cells of many articles (reorder, out of stock, low stock) in the same box layout as an article answer:
     * each article with its photo and header, then each colour with its boxes.
     */
    fun boxes(title: String, cells: List<Cell>, money: (Double) -> String): String {
        if (cells.isEmpty()) return title
        val groups = cells.groupBy { it.p.id }.values.toList()
        val shown = groups.take(MAX_ARTICLES).joinToString("\n\n") { g ->
            val total = g.sumOf { it.qty.coerceAtLeast(0) }
            val blocks = g.groupBy { it.colour }.map { (colour, list) ->
                boxLine(colour.uppercase(), list.sumOf { it.qty.coerceAtLeast(0) }, list.map { it.size.trim() to it.qty })
            }
            headLine(g[0].p, total, money) + "\n" + blocks.joinToString("\n")
        }
        val more = if (groups.size > MAX_ARTICLES) "\n\n...and ${groups.size - MAX_ARTICLES} more article(s)." else ""
        return "$title\n\n" + shown + more
    }

    /** One article: each colour with its sizes as boxes (size, dash, quantity). Colours at 0 are shown too. */
    private fun articleText(p: Product, size: String?, colour: String?, missing: Boolean, money: (Double) -> String): String {
        // the name often already holds the article and brand ("BATA JALSA 851-6096"), so do not repeat them
        val title = if (p.name.contains(p.article.trim(), true)) p.name.trim() else "${p.article.trim()} ${p.name.trim()}".trim()
        val brandTxt = p.brand.trim().takeIf { it.isNotBlank() && !title.contains(it, true) }?.let { " ($it)" } ?: ""
        val head = "$title$brandTxt\nPrice: ${money(p.price)}"
        if (colour != null && p.variants.none { it.colour.equals(colour, true) }) {
            return "$head\n${colour.uppercase()} colour is not in this article."
        }
        if (missing) return missingText(p, head, size, colour)
        val blocks = ArrayList<String>()
        var total = 0
        for (v in p.variants) {
            if (colour != null && !v.colour.equals(colour, true)) continue
            val cells = v.sizes.filter { size == null || it.size.trim().equals(size, true) }
            if (cells.isEmpty()) continue
            val sum = cells.sumOf { it.qty.coerceAtLeast(0) }
            total += sum
            blocks.add(boxLine(v.colour.uppercase(), sum, cells.map { it.size.trim() to it.qty }))
        }
        if (blocks.isEmpty()) {
            return if (size != null) "$head\nThis article has no size $size." else "$head\nNo colour in this article."
        }
        return headLine(p, total, money) + "\n" + blocks.joinToString("\n")
    }

    /** Only the sizes at 0 (for "what is missing" questions). */
    private fun missingText(p: Product, head: String, size: String?, colour: String?): String {
        val lines = ArrayList<String>()
        for (v in p.variants) {
            if (colour != null && !v.colour.equals(colour, true)) continue
            val zero = v.sizes.filter { (size == null || it.size.trim().equals(size, true)) && it.qty <= 0 }
            if (zero.isNotEmpty()) lines.add("${v.colour.uppercase()}: " + zero.joinToString(", ") { it.size.trim() })
        }
        val sizeTxt = if (size != null) " - size $size" else ""
        return if (lines.isEmpty()) "$head\nNothing is missing$sizeTxt."
        else "$head\nNot in stock$sizeTxt:\n" + lines.joinToString("\n")
    }

    /** One colour as a box line: colour name, its total, then every size with its quantity (0 included). */
    private fun boxLine(colour: String, sum: Int, cells: List<Pair<String, Int>>): String {
        fun clean(s: String) = s.replace(BOX_MARK, " ").replace(BOX_SEP, " ").replace(';', ' ').replace(':', ' ').trim()
        val body = cells.joinToString(";") { "${clean(it.first)}:${it.second.coerceAtLeast(0)}" }
        return BOX_MARK + clean(colour) + BOX_SEP + "$sum pcs" + BOX_SEP + body
    }

    /** Every article of a brand in detail: each one with its colours and boxes (first MAX_ARTICLES). */
    private fun brandDetail(prods: List<Product>, title: String, size: String?, colour: String?, money: (Double) -> String): String {
        val list = prods.filter { colour == null || it.variants.any { v -> v.colour.equals(colour, true) } }
            .sortedBy { it.article }
        val total = list.sumOf { p ->
            p.variants.filter { colour == null || it.colour.equals(colour, true) }.sumOf { v ->
                v.sizes.filter { size == null || it.size.trim().equals(size, true) }.sumOf { s -> s.qty.coerceAtLeast(0) }
            }
        }
        val shown = list.take(MAX_ARTICLES).map { articleText(it, size, colour, false, money) }
        val more = if (list.size > MAX_ARTICLES) "\n\n...and ${list.size - MAX_ARTICLES} more article(s). Ask one article number to see it." else ""
        return "$title - ${list.size} article(s), $total pcs in stock\n\n" + shown.joinToString("\n\n") + more
    }

    /** A brand (or all brands): totals per article, or the article list for a size, or what is missing. */
    private fun report(prods: List<Product>, title: String, size: String?, colour: String?, missing: Boolean): String {
        val sizeTxt = if (size != null) " in size $size" else ""
        val colTxt = if (colour != null) " ($colour)" else ""
        val entries = prods.flatMap { p ->
            p.variants.filter { colour == null || it.colour.equals(colour, true) }.flatMap { v ->
                v.sizes.filter { size == null || it.size.trim().equals(size, true) }.map { Entry(p, v.colour, it.size, it.qty) }
            }
        }
        if (missing) {
            val zero = entries.filter { it.qty <= 0 }
            if (zero.isEmpty()) return "$title: nothing is missing$sizeTxt$colTxt."
            val groups = zero.groupBy { it.p.id }.values.toList()
            val lines = groups.take(MAX_LINES).map { list ->
                "• ${list.first().p.article} ${list.first().p.name}: " + list.joinToString(", ") { "${it.colour} ${it.size}" }
            }
            return "$title - not in stock$sizeTxt$colTxt (${groups.size} article(s)):\n" + lines.joinToString("\n") + more(groups.size)
        }
        val ok = entries.filter { it.qty > 0 }
        if (ok.isEmpty()) return "$title has no piece in stock$sizeTxt$colTxt."
        val total = ok.sumOf { it.qty }
        val groups = ok.groupBy { it.p.id }.values.sortedByDescending { list -> list.sumOf { it.qty } }
        val lines = groups.take(MAX_LINES).map { list ->
            "• ${list.first().p.article} ${list.first().p.name}: " +
                list.joinToString(", ") { "${it.colour} ${it.size} = ${it.qty}" } + " (${list.sumOf { it.qty }} pcs)"
        }
        return "$title stock$sizeTxt$colTxt: $total pcs in ${groups.size} article(s)\n" + lines.joinToString("\n") + more(groups.size)
    }

    private fun more(count: Int): String = if (count > MAX_LINES) "\n...and ${count - MAX_LINES} more." else ""
}
