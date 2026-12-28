package com.shivtej.staff

import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

data class SSize(val size: String, val inStock: Boolean, val mrp: Double = 0.0)
data class SColour(val colour: String, val images: List<String>, val sizes: List<SSize>)
data class SProduct(
    val id: String,
    val article: String,
    val name: String,
    val brand: String,
    val category: String,
    val type: String,
    val mrp: Double,
    val isNew: Boolean,
    val description: String,
    val images: List<String>,
    val colours: List<SColour>,
    val setCategory: String = ""
) {
    val cats: List<String> = category.split(",").map { c ->
        openCat(c).split(" ").filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }.filter { it.isNotEmpty() }.distinct()

    /** Men, Women, Kids, Boys, Girls of this item ([category] can hold its own category instead, e.g. V BELT). */
    val people: Set<String> = setCategory.ifBlank { category }.split(",").mapNotNull { peopleOf(it) }.toSet()
    val title: String get() = article.ifBlank { name }
}

/** The Senior categories are closed: "SENIOR MEN" counts as men, "SENIOR WOMEN" as ladies. */
private fun openCat(c: String): String = c.trim().lowercase().let { if (!it.startsWith("senior")) it else if ("wom" in it || "lad" in it) "ladies" else "men" }

/** The people category a name stands for ("LADIES" -> Women), or null for an own category (V BELT, LACE ...). */
fun peopleOf(c: String): String? = when (openCat(c)) {
    "men", "man", "gents" -> "Men"
    "women", "woman", "ladies", "lady" -> "Women"
    "kids", "kid" -> "Kids"
    "boys", "boy" -> "Boys"
    "girls", "girl" -> "Girls"
    else -> null
}

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { i -> optString(i, "").takeIf { it.isNotBlank() } }

fun parseCatalog(a: JSONArray): List<SProduct> = (0 until a.length()).mapNotNull { i ->
    val o = a.optJSONObject(i) ?: return@mapNotNull null
    val cols = o.optJSONArray("colours") ?: JSONArray()
    SProduct(
        id = o.optString("id"), article = o.optString("article"), name = o.optString("name"),
        brand = o.optString("brand").trim(), category = o.optString("category"), type = o.optString("type").trim(),
        mrp = o.optDouble("mrp", 0.0), isNew = o.optBoolean("new", false), description = o.optString("description"),
        images = o.optJSONArray("images").strings(),
        setCategory = o.optString("set_category").ifBlank { o.optString("category") },
        colours =(0 until cols.length()).mapNotNull { j ->
            val c: JSONObject = cols.optJSONObject(j) ?: return@mapNotNull null
            val sz = c.optJSONArray("sizes") ?: JSONArray()
            SColour(
                c.optString("colour").trim(), c.optJSONArray("images").strings(),
                (0 until sz.length()).mapNotNull { k ->
                    val s = sz.optJSONObject(k) ?: return@mapNotNull null
                    SSize(s.optString("size"), s.optBoolean("in", false), s.optDouble("mrp", 0.0))
                }
            )
        }
    )
}

private val inr: NumberFormat = NumberFormat.getNumberInstance(Locale("en", "IN")).apply { maximumFractionDigits = 2 }
fun money(v: Double): String = "₹" + inr.format(v)
