package com.shivtej.owner.util

import com.shivtej.owner.data.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Everything the assistant may read. All of it comes from this phone's own database.
 * Money is formatted by the caller ([money]) so the currency and separators match the rest of the app.
 */
class AssistantData(
    val products: List<Product>,
    val bills: List<BillE>,
    val orders: List<OrderE>,
    val payments: List<CustomerPaymentE>,
    val customerNames: Map<String, String>,        // normalised mobile -> saved name
    val supplierOwed: List<Pair<String, Double>>,  // supplier name -> still to pay (only amounts above 0)
    val openTasks: List<TaskE>,
    val lowThreshold: Int,
    val money: (Double) -> String,
    val now: Long,
    val webOrders: List<Ledger.WebOrder> = emptyList(),        // the same orders as `orders`, for the udhaar ledger
    val ledgerReturns: List<Ledger.LedgerReturn> = emptyList(), // returns and exchanges, for the udhaar ledger
    val openings: Map<String, Double> = emptyMap(),            // opening balances (dues before the app), keyed by mobile
    val words: () -> String = { "" },                          // words taught to the assistant ("pairvan = PARAGON"), see StockQuery
    val saveWords: (String) -> Unit = {},                      // saves them (phone + server)
    // with a filter above the chat (AskFilters.apply) products / bills / orders hold only the picked part; these keep the whole shop
    val known: List<Product> = products,                       // to understand names that are not in the picked part
    val allBills: List<BillE> = bills,                         // dues, and a bill asked by its number
    val allOrders: List<OrderE> = orders,                      // pending website orders
    val filterLabel: String = "",                              // "Ladies › Sandal", "" = no filter
    val moves: List<StockMove> = emptyList()                   // stock put in (+) or taken out (-) by hand, for "kitna maal add hua"
) {
    fun withMoves(m: List<StockMove>) = AssistantData(products, bills, orders, payments, customerNames, supplierOwed, openTasks, lowThreshold, money, now,
        webOrders, ledgerReturns, openings, words, saveWords, known, allBills, allOrders, filterLabel, m)
}

/** Pieces of one size put into stock (+) or taken out (-) by hand. */
class StockMove(val at: Long, val pid: String, val article: String, val colour: String, val size: String, val pcs: Int)

/** The items of a website order as bill items (product, colour, size, qty, price), for the assistant's sales answers. */
internal fun orderBillItems(json: String): List<BillItem> = try {
    val a = org.json.JSONArray(json)
    (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        fun str(k: String) = if (o.isNull(k)) "" else o.optString(k, "")
        BillItem(
            str("productId").ifBlank { str("id") }, str("article"), str("name"), str("colour"), str("size"), "",
            if (o.has("qty")) o.optInt("qty", 1) else o.optInt("q", 1), o.optDouble("price", 0.0)
        )
    }
} catch (e: Exception) { emptyList() }

/**
 * The offline assistant. It understands English, Hinglish (Roman Hindi) and some Hindi words,
 * and answers ONLY from [AssistantData]. It never needs internet. Pure Kotlin, so it can be unit-tested on a JVM.
 */
object Assistant {

    private class StockRow(val p: Product, val colour: String, val size: String, val qty: Int)

    /** The last article or brand asked about, so follow-up questions work. Kept in memory only (cleared when the app restarts). */
    private val stockCtx = StockQuery.Ctx()

    private fun startOfDay(offsetDays: Int): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, offsetDays)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dt(ms: Long): String = SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH).format(Date(ms))

    private fun rows(d: AssistantData): List<StockRow> =
        d.products.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { StockRow(p, v.colour, it.size, it.qty) } } }

    private fun StockRow.line(): String = "• ${p.article} ${p.name} - $colour / size $size: $qty pcs"

    private fun velocityKey(productId: String, colour: String, size: String) = "$productId|${colour.lowercase()}|$size"

    private fun soldSince(d: AssistantData, since: Long): List<BillItem> =
        d.bills.filter { it.createdAt >= since }.flatMap { parseBillItems(it.itemsJson) }

    private fun salesIn(d: AssistantData, from: Long, until: Long): Pair<Double, Int> {
        val list = d.bills.filter { it.createdAt >= from && it.createdAt < until }
        return list.sumOf { it.total } to list.size
    }

    /** An answer. picked = it was made from the part of the shop picked in the filter (dues, tasks and help are not). */
    class Reply(val text: String, val picked: Boolean)

    /** The filter changed: the next question starts fresh ("aur 8 number" no longer means the item asked before). */
    fun forget() = stockCtx.clear()

    /** Answers one question from the phone's data. */
    fun offline(question: String, d: AssistantData): String = reply(question, d).text

    fun reply(question: String, d: AssistantData): Reply {
        val t = question.lowercase().trim()
        val words = t.split(Regex("[^a-z0-9\\u0900-\\u097F]+")).filter { it.isNotEmpty() }
        fun has(vararg k: String) = k.any { t.contains(it) }
        fun hasWord(vararg k: String) = k.any { it in words }
        checkText(t, d)?.let { return Reply(it, false) }
        val byArticle = productByToken(words, d)
        // article / brand / size / colour stock questions (see StockQuery); null when the question is not about stock
        val stockReply = StockQuery.answer(question, d, stockCtx)

        fun whole(text: String) = Reply(text, false)
        if (stockReply != null) return Reply(stockReply, stockCtx.picked)
        if (has("help", "madad", "what can", "kya pooch", "kya puch", "मदद")) return whole(helpText())
        if (has("task", "reminder", "yaad", "kaam", "याद", "काम")) return whole(tasksText(d))
        if (has("supplier", "suplier", "vendor", "सप्लायर") &&
            has("due", "baaki", "owe", "pay", "bill", "dena", "बाकी", "देना")) return whole(supplierText(d))
        if (has("udhaar", "udhar", "udhari", "due", "baaki", "outstanding", "ledger", "credit", "dues", "उधार", "बाकी"))
            return whole(customerDuesText(t, d))
        var ofOrders = false
        val text = when {
            has("compare", "tulna", "pichle", "last week", "7 din", "7 days", "hafte", "हफ्ते") -> compareText(d)
            has("konsa", "kaunsa", "kaun sa", "kya bika", "kya kya bika", "kitne bike", "bika", "बिका") -> todayItemsText(d)
            byArticle != null -> stockOfProductText(words, byArticle, d.money)
            has("reorder", "restock", "mangwa", "order karna", "kya lena", "khareed", "buy", "मंगवा") -> reorderText(d)
            hasWord("out") || has("out of stock", "khatam", "stock out", "zero stock", "nahi hai", "खत्म") -> outText(d)
            hasWord("low", "kam", "less", "कम") || has("kam stock", "low stock") -> lowText(d)
            hasWord("best", "top", "selling", "सबसे") || has("zyada bik", "most sold") -> bestText(d)
            has("pending", "naya order", "new order", "order") -> { ofOrders = true; ordersText(d) }
            has("aaj", "today", "sale", "bikri", "bill", "total", "आज", "बिक्री") -> todayText(d)
            else -> searchText(words, d)
        }
        return Reply(text, !ofOrders)
    }

    private val ASK_ABOVE = Regex("(mrp|एमआरपी)\\s*(se|sey|से|than|ke|के)\\s*(jyada|zyada|jada|zada|jyda|adhik|upar|uper|ज्यादा|ज़्यादा|ज़्यादा|अधिक|ऊपर)|(above|over|more than|higher than)\\s*(the\\s*)?mrp")
    /** The word next to "not written / not selected": the detail itself has to be named, so "without lace" or "khali paragon ka maal" stay stock questions. */
    private fun missing(noun: String): Regex {
        val not = "(nahi|nahin|nai|nhi|not|नहीं|नही|नाही)"
        val put = "(likh|dal|daal|chun|select|lag|bhar|written|लिख|डाल|चुन|सिलेक्ट|सेलेक्ट|लग|भर)\\S*"
        return Regex("($noun)\\S*\\s+(\\S+\\s+)?$not\\s+(\\S+\\s+)?$put|($noun)\\S*\\s+$put\\s+(\\S+\\s+)?$not|(bina|without|missing|khali|blank|बिना|खाली)\\s+(product\\s+)?($noun)|($noun)\\S*\\s+(missing|khali|blank|empty|खाली)")
    }
    private val ASK_WHAT = listOf(
        ItemCheck.Kind.ARTICLE to missing("article|artical|आर्टिकल"),
        ItemCheck.Kind.CATEGORY to missing("category|categori|catagory|कैटेगरी|कैटेगिरी|केटेगरी|(men|mens|मेन|मैन)\\W+(women|ladies|वुमेन|वूमेन|लेडीज)"),
        ItemCheck.Kind.TYPE to missing("\\btype|टाइप"),
        ItemCheck.Kind.BRAND to missing("brand|company|ब्रांड|ब्रैंड|कंपनी"))

    /** "kiski category nahi likhi", "bina article ke item", "mrp se zyada selling kiska hai": the items of the Check items screen. */
    private fun checkText(t: String, d: AssistantData): String? {
        val kinds = if (ASK_ABOVE.containsMatchIn(t) && t.none { it.isDigit() }) listOf(ItemCheck.Kind.MRP)
            else ASK_WHAT.filter { it.second.containsMatchIn(t) }.map { it.first }
        val all = kinds.isEmpty() && Regex("check items|adhure item|adhura item|incomplete item|अधूरे आइटम").containsMatchIn(t)
        if (kinds.isEmpty() && !all) return null
        val rows = ItemCheck.rows(d.products).filter { r -> all || r.kinds.any { it in kinds } }
        val what = if (all) "" else kinds.joinToString(" / ") { k ->
            when (k) { ItemCheck.Kind.MRP -> "Selling price above the MRP"; ItemCheck.Kind.ARTICLE -> "Article not written"; ItemCheck.Kind.CATEGORY -> "Category (Men / Ladies / Kids) not selected"
                ItemCheck.Kind.TYPE -> "Type not selected"; ItemCheck.Kind.BRAND -> "Brand not written" } }
        if (rows.isEmpty()) return (if (all) "All items are complete." else "$what: no item. Everything is right.")
        val lines = rows.take(25).joinToString("\n") { r ->
            val p = r.product
            val name = (if (ItemCheck.onlyBrand(p.article, p.brand)) p.brand else listOf(p.brand, p.article).filter { it.isNotBlank() }.joinToString(" ")).ifBlank { "No name" }
            "• $name" + (if (all) " - " + r.kinds.joinToString(", ") { it.label } else "") +
                (if (ItemCheck.Kind.MRP in kinds) r.gaps.joinToString("; ", " - ") { g -> (if (g.sizes.isEmpty()) "" else "size " + g.sizes.joinToString(", ") + ": ") + "MRP ${d.money(g.mrp)}, selling ${d.money(g.price)}" } else "")
        }
        return (if (all) "${rows.size} items to check: ${ItemCheck.countText(rows)}" else "$what: ${rows.size} item(s)") + "\n" + lines +
            (if (rows.size > 25) "\n…and ${rows.size - 25} more" else "") + "\nOpen Products > CHECK to correct them."
    }

    fun helpText(): String =
        "I answer from this phone's data, even without internet:\n" +
            "• Today's sales, last 7 days compared with the 7 days before\n" +
            "• What sold today, best sellers (30 days)\n" +
            "• Low stock, out of stock, what to reorder\n" +
            "• Stock in your own words (Hindi, Hinglish, Marathi, voice typing): 'men me chappal ka 7 number kitna hai',\n" +
            "  'men chappal paragon 7 number', 'ladies me ekken ka maal', 'black 8 number', 'paragon 6 se 9 number'\n" +
            "• An article: '4008', '4008 me 8 number', 'cw306 black'\n" +
            "• What is missing, low or too much: 'men chappal me kya khatam hai', 'paragon kam hai', 'kaunse size jyada hai'\n" +
            "• Totals: 'men chappal size wise', 'paragon kaunse size hai', 'sabse jyada maal kis company ka', '500 ke niche chappal'\n" +
            "• Follow-ups: 'aur 8 number?', 'aur ekken me?', 'aur black?' keep the last question and change only that\n" +
            "• Teach me a word: 'pairvan = PARAGON' (I remember it on every phone; 'forget pairvan' removes it)\n" +
            "• Sales in your words: 'paragon ka is mahine kitna bika', 'men chappal 7 number kitna bika pichle 30 din',\n" +
            "  'kal ka sale', 'cash kitna aaya aaj', 'kaunsa size sabse jyada bikta hai', 'staff wise sale', 'roz ka sale is mahine',\n" +
            "  'ramesh ne kya liya', 'bill 0005', 'is mahine aur pichle mahine compare'\n" +
            "• Stock value: 'kitne ka maal hai', not selling: 'kaunsa maal nahi bik raha' / '90 din se nahi bika', what to order: 'paragon ka kya mangwana hai'\n" +
            "• Stock that was added: 'aaj kitna maal add hua', 'paragon ka kal aur aaj kitna maal aaya'\n" +
            "• Items to correct: 'kiski category nahi likhi', 'bina article ke item', 'mrp se zyada selling kiska hai'\n" +
            "• Customer dues (udhaar): type 'udhaar' for all, or a name or mobile number\n" +
            "• Supplier dues, pending website orders\n" +
            "• Filter above the chat: pick Men / Ladies, then chappal / sandal, company, size, colour or price, and I answer only from that\n" +
            "• Open tasks and reminders"

    private fun productByToken(words: List<String>, d: AssistantData): Product? =
        d.products.firstOrNull { p -> words.any { w -> w.length >= 3 && p.article.lowercase() == w } }

    private fun stockOfProductText(words: List<String>, p: Product, money: (Double) -> String): String {
        val wantedSize: String? = run {
            val i = words.indexOf("size")
            if (i >= 0 && i + 1 < words.size) words[i + 1]
            else words.firstOrNull { w -> p.variants.any { v -> v.sizes.any { it.size.equals(w, true) } } }
        }
        val lines = ArrayList<String>()
        for (v in p.variants) {
            val sizes = v.sizes.filter { wantedSize == null || it.size.equals(wantedSize, true) }
            if (sizes.isEmpty()) continue
            lines.add("${v.colour}: " + sizes.joinToString(", ") { "${it.size} = ${it.qty}" })
        }
        val head = "${p.article} ${p.name} (price ${money(p.price)})" +
            if (wantedSize != null) " - size $wantedSize" else ""
        return if (lines.isEmpty()) "$head\nNo stock entry found for that size." else "$head\n" + lines.joinToString("\n")
    }

    private fun tasksText(d: AssistantData): String {
        val open = d.openTasks.filter { !it.done }
            .sortedWith(compareBy<TaskE>({ if (it.dueAt == 0L) 1 else 0 }, { it.dueAt }))
        if (open.isEmpty()) return "You have no open tasks. Open Tasks & Reminders from the menu and tap + to add one."
        val overdue = open.count { it.dueAt in 1 until d.now }
        val head = "Open tasks: ${open.size}" + if (overdue > 0) " ($overdue overdue)" else ""
        return head + "\n" + open.take(10).joinToString("\n") {
            "• " + it.title + if (it.dueAt > 0L) " - due ${dt(it.dueAt)}" else " (no date)"
        } + if (open.size > 10) "\n...and ${open.size - 10} more." else ""
    }

    private fun customerDuesText(t: String, d: AssistantData): String {
        val sums = Ledger.summaries(d.allBills, d.payments, d.webOrders, d.ledgerReturns, d.openings)
        val mobileTyped = Regex("\\d{10}").find(t.filter { it.isDigit() || it == ' ' }.replace(" ", ""))?.value
        val mobileByName = d.customerNames.entries.firstOrNull { (_, name) -> name.length >= 3 && t.contains(name.lowercase()) }?.key
        val mobile = mobileTyped ?: mobileByName
        if (mobile != null) {
            val s = sums[mobile] ?: Ledger.summaryOf(mobile, d.allBills, d.payments, d.webOrders, d.ledgerReturns, d.openings)
            val name = d.customerNames[mobile] ?: "Customer"
            val tail = if (s.advance > 0) "\nAdvance with the shop: ${d.money(s.advance)}" else ""
            return "$name: billed ${d.money(s.billed)}, received ${d.money(s.payments)}, due ${d.money(s.outstanding)}$tail\n" +
                "Open Customers > this customer > Account ledger for the full history."
        }
        val owing = sums.values.filter { it.outstanding > 0.0 }.sortedByDescending { it.outstanding }
        if (owing.isEmpty()) return "No customer owes money right now."
        val total = owing.sumOf { it.outstanding }
        return "Total due from ${owing.size} customer(s): ${d.money(total)}\n" +
            owing.take(10).joinToString("\n") { "• ${d.customerNames[it.mobile] ?: "Customer"}: ${d.money(it.outstanding)}" } +
            if (owing.size > 10) "\n...and ${owing.size - 10} more." else ""
    }

    private fun supplierText(d: AssistantData): String {
        val owed = d.supplierOwed.sortedByDescending { it.second }
        if (owed.isEmpty()) return "No supplier payment is pending."
        return "Total still to pay suppliers: ${d.money(owed.sumOf { it.second })}\n" +
            owed.take(10).joinToString("\n") { "• ${it.first}: ${d.money(it.second)}" }
    }

    private fun compareText(d: AssistantData): String {
        val (last, lastN) = salesIn(d, startOfDay(-6), Long.MAX_VALUE)
        val (prev, _) = salesIn(d, startOfDay(-13), startOfDay(-6))
        val change = if (prev > 0.0) {
            val pct = (last - prev) / prev * 100.0
            "Change: " + (if (pct >= 0) "+" else "") + String.format(Locale.ENGLISH, "%.0f", pct) + "%"
        } else "No POS sales in the 7 days before, so no change to compare."
        return "Last 7 days (POS): ${d.money(last)} from $lastN bill(s)\nThe 7 days before: ${d.money(prev)}\n$change"
    }

    private fun todayItemsText(d: AssistantData): String {
        // per item with its company: 804 of SPARX and 804 of MOJRI are two lines
        val items = soldSince(d, startOfDay(0)).groupBy { it.productId.ifBlank { it.article + "|" + it.name } }.values
            .map { v -> Triple(v[0].name.ifBlank { v[0].article }, v.sumOf { it.qty }, v.sumOf { it.price * it.qty }) }
            .sortedByDescending { it.second }
        if (items.isEmpty()) return "Nothing has been sold in the shop today yet."
        return "Sold today:\n" + items.take(15).joinToString("\n") { "• ${it.first}: ${it.second} pcs (${d.money(BillMath.round2(it.third))})" }
    }

    private fun reorderText(d: AssistantData): String {
        val sold30 = soldSince(d, startOfDay(-29)).groupBy { velocityKey(it.productId, it.colour, it.size) }
            .mapValues { e -> e.value.sumOf { it.qty } }
        val list = rows(d).filter { it.qty <= d.lowThreshold }
            .sortedByDescending { sold30[velocityKey(it.p.id, it.colour, it.size)] ?: 0 }
        if (list.isEmpty()) return "Nothing needs reordering right now."
        return StockQuery.boxes("Reorder first (fast sellers in the last 30 days)",
            list.take(15).map { StockQuery.Cell(it.p, it.colour, it.size, it.qty) }, d.money)
    }

    private fun outText(d: AssistantData): String {
        val l = rows(d).filter { it.qty <= 0 }
        if (l.isEmpty()) return "Nothing is out of stock."
        return StockQuery.boxes("${l.size} size(s) are out of stock",
            l.take(60).map { StockQuery.Cell(it.p, it.colour, it.size, it.qty) }, d.money)
    }

    private fun lowText(d: AssistantData): String {
        val l = rows(d).filter { it.qty in 1..d.lowThreshold }.sortedBy { it.qty }
        if (l.isEmpty()) return "No sizes are low (limit ${d.lowThreshold})."
        return StockQuery.boxes("${l.size} size(s) are low (${d.lowThreshold} or fewer)",
            l.take(60).map { StockQuery.Cell(it.p, it.colour, it.size, it.qty) }, d.money)
    }

    private fun bestText(d: AssistantData): String {
        val top = soldSince(d, startOfDay(-29)).groupBy { it.article + " " + it.name }
            .map { it.key to it.value.sumOf { x -> x.qty } }
            .sortedByDescending { it.second }.take(8)
        if (top.isEmpty()) return "No POS sales in the last 30 days yet."
        return "Best sellers (30 days):\n" + top.joinToString("\n") { "• ${it.first.trim()}: ${it.second} pcs" }
    }

    private fun ordersText(d: AssistantData): String {
        if (d.allOrders.isEmpty()) return "There are no website orders yet."
        val news = d.allOrders.filter { it.orderStatus == "New" }
        val ready = d.allOrders.count { it.orderStatus == "Confirmed" || it.orderStatus == "Packed" }
        return "${news.size} new order(s) waiting for confirmation, $ready confirmed or packed." +
            if (news.isNotEmpty()) "\n" + news.take(8).joinToString("\n") { "• #${it.id} - ${d.money(it.total)}" } else ""
    }

    private fun todayText(d: AssistantData): String {
        val from = startOfDay(0)
        val (pos, posN) = salesIn(d, from, Long.MAX_VALUE)
        val online = d.orders.filter { it.createdAt >= from && it.orderStatus != "Cancelled" }
        return "Today: $posN POS bill(s) = ${d.money(pos)}, ${online.size} online order(s) = ${d.money(online.sumOf { it.total })}."
    }

    private fun searchText(words: List<String>, d: AssistantData): String {
        val found = d.products.filter { p ->
            words.any { w -> w.length >= 2 && (p.name.lowercase().contains(w) || p.article.lowercase().contains(w) ||
                p.brand.lowercase().contains(w) || p.variants.any { it.colour.lowercase().contains(w) }) }
        }.take(5)
        if (found.isEmpty()) return "I could not find that. Try: \"paragon 7 number kitna hai\", \"6775 kitna maal hai\" or \"7 number kaun sa maal nahi hai\". Type \"help\" for more."
        return found.joinToString("\n\n") { p ->
            "${p.article} ${p.name} (${d.money(p.price)}) - total ${p.totalStock}\n" +
                p.variants.joinToString("\n") { v -> "  ${v.colour}: " + v.sizes.joinToString(", ") { "${it.size}=${it.qty}" } }
        }
    }

    /**
     * A short summary of the business for the optional online AI. It has totals and the top few names only:
     * no customer phone numbers and no full customer list.
     */
    fun summaryForAi(d: AssistantData): String {
        val sb = StringBuilder()
        val from = startOfDay(0)
        val (pos, posN) = salesIn(d, from, Long.MAX_VALUE)
        val online = d.orders.filter { it.createdAt >= from && it.orderStatus != "Cancelled" }
        sb.append("Now: ${dt(d.now)}\n")
        if (d.filterLabel.isNotEmpty()) sb.append("Only this part of the shop is asked about (sales and stock below are of it): ${d.filterLabel}\n")
        sb.append("Today: $posN POS bills = ${d.money(pos)}; ${online.size} online orders = ${d.money(online.sumOf { it.total })}\n")
        val (last, _) = salesIn(d, startOfDay(-6), Long.MAX_VALUE)
        val (prev, _) = salesIn(d, startOfDay(-13), startOfDay(-6))
        sb.append("Last 7 days POS sales: ${d.money(last)}; the 7 days before: ${d.money(prev)}\n")
        val all = rows(d)
        sb.append("Stock: ${all.count { it.qty <= 0 }} size(s) out of stock; ${all.count { it.qty in 1..d.lowThreshold }} size(s) low (limit ${d.lowThreshold}).\n")
        val lowList = all.filter { it.qty <= d.lowThreshold }.sortedBy { it.qty }.take(15)
        if (lowList.isNotEmpty()) sb.append("Low or out items: " + lowList.joinToString("; ") { "${it.p.article} ${it.p.name} ${it.colour} size ${it.size} = ${it.qty}" } + "\n")
        val owing = Ledger.summaries(d.allBills, d.payments, d.webOrders, d.ledgerReturns, d.openings).values.filter { it.outstanding > 0.0 }.sortedByDescending { it.outstanding }
        sb.append("Customers who owe money: ${owing.size}; total due ${d.money(owing.sumOf { it.outstanding })}\n")
        if (owing.isNotEmpty()) sb.append("Top dues: " + owing.take(10).joinToString("; ") { "${d.customerNames[it.mobile] ?: "Customer"} ${d.money(it.outstanding)}" } + "\n")
        sb.append("Suppliers still to pay: ${d.money(d.supplierOwed.sumOf { it.second })}\n")
        sb.append("Website orders waiting confirmation: ${d.allOrders.count { it.orderStatus == "New" }}\n")
        val tasks = d.openTasks.filter { !it.done }.take(10)
        if (tasks.isNotEmpty()) sb.append("Open tasks: " + tasks.joinToString("; ") { it.title + if (it.dueAt > 0) " (due ${dt(it.dueAt)})" else "" } + "\n")
        return sb.toString().take(3500)
    }
}
