package com.shivtej.owner.data

/**
 * The website description of a NEW item, written from the boxes above (brand, article, product type, category)
 * and from the Use and the Material picked in Add Item. Example:
 * "MID FIT MF-01 CHAPPAL for men. Soft material that is light and comfortable. Made for daily wear at home and in the office."
 */
object ItemDescription {
    const val REGULAR = "Regular"
    const val FANCY = "Fancy (function)"
    const val DEFAULT_USE = REGULAR
    const val DEFAULT_MATERIAL = "Soft material"

    val USES = listOf(REGULAR, FANCY)
    val BUILT_IN_MATERIALS = listOf("Soft material", "PU", "Leather", "Rubber", "TPR", "Hard (stiff)")

    private val MATERIAL_TEXT = mapOf(
        "Soft material" to "Soft material that is light and comfortable.",
        "PU" to "PU that is soft, durable and easy to wipe clean.",
        "Leather" to "Leather that looks smart and softens with use.",
        "Rubber" to "Rubber that gives good grip and lasts long, but is a little heavier.",
        "TPR" to "TPR that is light, flexible and gives good grip.",
        "Hard (stiff)" to "Firm, stiff material that holds its shape."
    )
    private val USE_TEXT = mapOf(
        REGULAR to "Made for daily wear at home and in the office.",
        FANCY to "Made for functions and occasions, not for daily use."
    )
    private val AUDIENCE = mapOf("MEN" to "men", "LADIES" to "women", "KIDS" to "kids", "BOY" to "boys", "GIRL" to "girls")

    fun materialSentence(material: String): String =
        MATERIAL_TEXT[material] ?: "Made of ${material.trim()}."

    fun useSentence(use: String): String = USE_TEXT[use] ?: USE_TEXT.getValue(DEFAULT_USE)

    /** "MEN" -> "men"; "MEN, LADIES" -> "men and women". A category not in the table is written in lower case. */
    fun audience(category: String): String {
        val words = openCategories(category).map { AUDIENCE[it] ?: it.lowercase() }
        return when (words.size) {
            0 -> ""
            1 -> words[0]
            else -> words.dropLast(1).joinToString(", ") + " and " + words.last()
        }
    }

    fun build(brand: String, article: String, productType: String, category: String, use: String, material: String): String {
        val name = listOf(brand, article, productType).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        val who = audience(category)
        val head = when {
            name.isEmpty() -> ""
            who.isEmpty() -> "$name."
            else -> "$name for $who."
        }
        return listOf(head, materialSentence(material), useSentence(use)).filter { it.isNotBlank() }.joinToString(" ")
    }
}
