package com.shivtej.owner.util

/**
 * Finds articles by any part of their number, whatever the series in front of it is:
 * "804" finds 804, XK804, WL-804, 8041, GOLD-4804 and 78045. The closest ones come first and none of them is left out.
 * (The Managers app has the same rule in staff/.../ArticleSearch.kt: change both together.)
 */
object ArticleSearch {
    private val PARTS = Regex("[0-9]+|\\p{L}+")

    /** Letters and digits only, in small letters: "WL-804", "wl 804" and "WL804" are the same. Hindi digits count as digits. */
    fun plain(s: String): String = buildString {
        for (c in s) if (c.isLetterOrDigit()) append(if (c in '\u0966'..'\u096F') '0' + (c - '\u0966') else c.lowercaseChar())
    }

    /**
     * How close an article is to what was typed: 0 = the article itself, 1 = the same number with a series before or after it (XK804, 804-A),
     * 2 = it starts with it (8041), 3 = a number or word inside starts with it (WL8041), 4 = anywhere inside (GOLD-4804, 78045), null = not in it.
     */
    fun rank(article: String, typed: String): Int? = rankOf(article, plain(typed))

    private fun rankOf(article: String, q: String): Int? {
        if (q.isEmpty()) return null
        val a = plain(article)
        if (a == q) return 0
        if (!a.contains(q)) return null
        val parts = PARTS.findAll(article).map { plain(it.value) }.toList()
        return when {
            q.all { it.isDigit() } && q in parts -> 1
            a.startsWith(q) -> 2
            parts.any { it.startsWith(q) } -> 3
            else -> 4
        }
    }

    /**
     * Every item with [typed] in its article, the closest first; items that only match in another way ([orElse]: name, brand, colour ...) come after them.
     * Articles of the company that is already chosen ([first]) come before equal ones of the other companies.
     */
    fun <T> find(items: List<T>, typed: String, article: (T) -> String, first: (T) -> Boolean = { false }, orElse: (T) -> Boolean = { false }): List<T> {
        val q = plain(typed)
        val hits = ArrayList<Pair<T, Int>>()
        val rest = ArrayList<T>()
        for (x in items) {
            val r = rankOf(article(x), q)
            if (r != null) hits.add(x to r) else if (orElse(x)) rest.add(x)
        }
        return hits.sortedWith(compareBy({ TIER[it.second] }, { !first(it.first) }, { it.second }, { plain(article(it.first)).length })).map { it.first } + rest
    }

    /** The number itself (804, XK804), then what starts with it, then the rest. */
    private val TIER = intArrayOf(0, 0, 1, 1, 2)

    /** Where [typed] stands in [article], to show it in colour; null when it is written differently there (WL 804 for WL-804). */
    fun mark(article: String, typed: String): IntRange? {
        val t = typed.trim()
        val i = if (t.isEmpty()) -1 else article.indexOf(t, ignoreCase = true)
        return if (i < 0) null else i until i + t.length
    }
}
