package com.shivtej.owner.util

import com.shivtej.owner.data.ActivityRow
import com.shivtej.owner.data.sortShoeSizes

/** One size in a box: pieces moved, and the stock after the last change. */
data class DaySize(val article: String, val colour: String, val size: String, val pieces: Int, val after: Int?, val pid: String = "")

/** The sizes of one colour (box of an article) or of one item (box of a bill). */
data class DayPart(val name: String, val sizes: List<DaySize>) {
    val pieces: Int get() = sizes.sumOf { it.pieces }
    val text: String get() = "$name · Size ${DayGroups.sizesText(sizes.map { it.size })}"
}

/** One box on the Day activity screen. rows = its lines, newest first. parts = its stock by colour. notes = other changes of the same save. */
data class DayBox(val key: String, val kind: String, val at: Long, val title: String, val detail: String, val rows: List<ActivityRow>,
                  val parts: List<DayPart> = emptyList(), val notes: List<String> = emptyList()) {
    val pieces: Int get() = parts.sumOf { it.pieces }
    val sizes: Int get() = parts.sumOf { it.sizes.size }
    /** The bill of this box ("" = none). A box never holds two bills. */
    val billId: String get() = rows.firstOrNull()?.billId.orEmpty()
}

/**
 * Day activity: one article = one box. Adding a full set (4 colours, sizes 7 to 10) is one box with everything inside, not 16.
 * Stock added and stock removed stay apart, and every bill or return keeps its own box.
 */
object DayGroups {
    /** "7 to 10", "5, 7 to 9", "7, 9": three or more sizes in a row are written as a range. */
    fun sizesText(sizes: List<String>): String {
        val s = sortShoeSizes(sizes.map { it.trim() }.distinct()) { it }
        val out = ArrayList<String>()
        var i = 0
        while (i < s.size) {
            var j = i
            while (j + 1 < s.size && s[j].toIntOrNull() != null && s[j + 1].toIntOrNull() == s[j].toInt() + 1) j++
            if (j - i >= 2) out.add("${s[i]} to ${s[j]}") else for (k in i..j) out.add(s[k])
            i = j + 1
        }
        return out.joinToString(", ")
    }

    fun signed(n: Int): String = if (n > 0) "+$n" else "$n"

    private val CHANGE = Regex("^(ADDED|EDITED|COLOUR RENAMED|COLOUR ADDED|COLOUR REMOVED|SIZE ADDED|SIZE REMOVED) (.+)$")

    /** The article a photo, price or product line is about ("" = not known). */
    private fun articleOf(r: ActivityRow): String = when (r.kind) {
        "PRODUCT", "PRODUCT_DELETE" -> CHANGE.find(r.title)?.groupValues?.get(2).orEmpty()
        "PHOTO", "PRICE" -> r.title
        else -> ""
    }.substringBefore(" · ").substringBefore(": ").trim()

    fun boxes(rows: List<ActivityRow>): List<DayBox> {
        fun stock(r: ActivityRow) = r.kind == "STOCK_ADD" || r.kind == "STOCK_REMOVE"
        // changes saved together with new stock of the same article (new item, new colour, its photos) go into that stock box
        val saves = rows.filter { it.kind == "STOCK_ADD" && it.group.isEmpty() }.associateBy({ it.article to it.at }, { it.pid })
        val notes = HashMap<String, ArrayList<String>>()
        val groups = LinkedHashMap<String, ArrayList<ActivityRow>>()
        var single = 0
        for (r in rows) {
            val art = articleOf(r)
            val with = if (art.isEmpty()) null else saves[art to r.at]
            if (with != null) { notes.getOrPut("STOCK_ADD||$with") { ArrayList() }.add(r.title); continue }
            val key = when {
                stock(r) -> "${r.kind}|${r.group}|${if (r.group.isEmpty()) r.pid else ""}"
                art.isNotEmpty() -> "${r.kind}|$art"
                else -> "${r.kind}|${r.at}|${r.title}|${single++}"
            }
            groups.getOrPut(key) { ArrayList() }.add(r)
        }
        return groups.map { (key, l) -> if (stock(l[0])) stockBox(key, l, notes[key].orEmpty()) else otherBox(key, l) }
            .sortedByDescending { it.at }
    }

    private fun stockBox(key: String, l: List<ActivityRow>, notes: List<String>): DayBox {
        val first = l[0]      // the newest line
        val items = l.groupBy { it.pid }
        val parts = l.groupBy { it.pid to it.colour }.map { (k, rs) ->
            val sizes = rs.groupBy { it.size }.map { (z, x) -> DaySize(x[0].article, k.second, z, x.sumOf { it.pieces }, x.maxBy { it.at }.after, x[0].pid) }
            DayPart(if (items.size > 1) "${rs[0].article} · ${k.second}" else k.second, sortShoeSizes(sizes) { it.size })
        }
        val times = l.map { it.at }.distinct().size
        val sizes = parts.sumOf { it.sizes.size }
        val title = when {
            parts.size == 1 -> "${first.article} · ${parts[0].text}"
            items.size == 1 -> first.article
            first.billNo.isNotEmpty() -> "Bill ${first.billNo}"
            else -> "${items.size} items"
        }
        val detail = listOfNotNull(
            if (parts.size == 1) signed(l.sumOf { it.pieces }) + (if (sizes > 1) " pcs" else "") else null,
            if (sizes == 1) "now ${parts[0].sizes[0].after ?: "-"}" else null,
            if (notes.any { it.startsWith("ADDED ") }) "new item" else null,
            l.map { it.why }.filter { it.isNotBlank() }.distinct().joinToString(", ").ifBlank { null },
            if (times > 1) "$times times" else null,
            if (first.billNo.isNotEmpty() && title != "Bill ${first.billNo}") "Bill ${first.billNo}" else null
        ).joinToString(" · ")
        return DayBox(key, first.kind, l.maxOf { it.at }, title, detail, l, parts, notes)
    }

    private fun otherBox(key: String, l: List<ActivityRow>): DayBox =
        if (l.size == 1) DayBox(key, l[0].kind, l[0].at, l[0].title, l[0].detail, l)
        else DayBox(key, l[0].kind, l.maxOf { it.at }, articleOf(l[0]), "${l.size} changes", l)
}
