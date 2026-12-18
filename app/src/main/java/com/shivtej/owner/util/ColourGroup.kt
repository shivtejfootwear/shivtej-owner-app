package com.shivtej.owner.util

/**
 * Catalog filter groups.
 * Colour: the first colour word decides the group (BLACK/RED, BLK/GOLD -> BLACK; L GREY, D.GREY -> GREY).
 * Light/dark words (L, D, LIGHT, DARK...) are skipped, short names are read in full (BLK = BLACK).
 * The colour saved on the product is never changed; this is only for the filter.
 */
object ColourGroup {
    private val SKIP = setOf("L", "D", "LT", "DK", "LIGHT", "DARK", "DRK", "LITE", "LGT", "DRAK")
    private val ALIAS = mapOf(
        "BLK" to "BLACK", "BLCK" to "BLACK", "BK" to "BLACK",
        "WHT" to "WHITE", "WHIT" to "WHITE", "WH" to "WHITE",
        "GRY" to "GREY", "GRAY" to "GREY",
        "NVY" to "NAVY", "NAV" to "NAVY",
        "BLU" to "BLUE", "RD" to "RED",
        "ORG" to "ORANGE", "ORNG" to "ORANGE", "ORANG" to "ORANGE",
        "BRN" to "BROWN", "BRWN" to "BROWN", "BROWEN" to "BROWN",
        "GRN" to "GREEN", "YLW" to "YELLOW", "YEL" to "YELLOW", "PNK" to "PINK",
        "MRN" to "MAROON", "SLV" to "SILVER", "SLVR" to "SILVER", "GLD" to "GOLD",
        "CRM" to "CREAM", "OLV" to "OLIVE", "PRPL" to "PURPLE"
    )

    fun of(name: String): String {
        val words = name.uppercase().split(Regex("[^A-Z\\u0900-\\u097F]+")).filter { it.isNotEmpty() }
        val w = words.firstOrNull { it !in SKIP } ?: words.firstOrNull() ?: return ""
        return ALIAS[w] ?: w
    }

    /** "SPORTS SHOES, SNEAKER" -> [SPORTS SHOES, SNEAKER]: an item saved under two types shows under each one. */
    fun split(s: String): List<String> = s.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}
