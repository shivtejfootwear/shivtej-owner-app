package com.shivtej.owner.util

/**
 * The size order of each shop category, as the owner set it (2026-10-27):
 *  - Kids / Boys: 8 to 13, then 1 to 5
 *  - Girls: 8 to 13, then 1 to 4
 *  - Men and Senior Men: 6 to 14
 *  - Ladies and Senior Women: 4 to 12, then the fancy sizes 37 to 44
 * Sizes that are not in the set come after, in number order.
 */
object SizeSets {
    private fun seq(a: Int, b: Int): List<String> = (a..b).map { it.toString() }

    private val SETS: Map<String, List<List<String>>> = mapOf(
        "Boys" to listOf(seq(8, 13), seq(1, 5)),
        "Girls" to listOf(seq(8, 13), seq(1, 4)),
        "Men" to listOf(seq(6, 14)),
        "Senior Men" to listOf(seq(6, 14)),
        "Ladies" to listOf(seq(4, 12), seq(37, 44)),
        "Senior Women" to listOf(seq(4, 12), seq(37, 44))
    )

    /** The set for a category text, in any case or spelling. Null when it is not one of the shop sets. */
    fun setFor(category: String?): String? {
        val w = (category ?: "").lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }.toSet()
        return when {
            "senior" in w && ("women" in w || "ladies" in w || "lady" in w) -> "Senior Women"
            "senior" in w && ("men" in w || "man" in w) -> "Senior Men"
            "ladies" in w || "lady" in w || "women" in w -> "Ladies"
            "girls" in w || "girl" in w -> "Girls"
            "boys" in w || "boy" in w || "kids" in w || "kid" in w -> "Boys"
            "men" in w || "man" in w -> "Men"
            else -> null
        }
    }

    /** The position of a size in its set order. Sizes outside the set come after, in number order. */
    fun rank(set: String?, size: String): Double {
        val s = size.trim()
        val parts = set?.let { SETS[it] }
        if (parts != null) {
            var pos = 0
            for (part in parts) {
                val i = part.indexOf(s)
                if (i >= 0) return pos + i.toDouble()
                pos += part.size
            }
        }
        return 1000.0 + (s.toDoubleOrNull() ?: 9999.0)
    }
}
