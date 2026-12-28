package com.shivtej.owner.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "804" has to find XK804 too, whatever series is in front of the number, and nothing may be cut off the list. */
class ArticleSearchTest {
    private val saved = listOf("MOJRI" to "804", "SPARX" to "804", "SHIKEN" to "GOLD-4804", "WALKAROO" to "78045", "WALKAROO" to "WL78041", "WALKAROO" to "XK804")
    private fun find(typed: String, brand: String = "") = ArticleSearch.find(saved, typed, { it.second }, first = { it.first == brand }).map { it.second }

    @Test fun numberFindsEverySeries() {
        assertEquals(listOf("XK804", "804", "804", "78045", "WL78041", "GOLD-4804"), find("804", "WALKAROO"))
        assertEquals(6, find("804").size)
    }

    @Test fun writtenInAnotherWay() {
        for (t in listOf("xk", "XK 804", "xk-804", " xk804 ")) assertEquals("XK804", find(t).first())
        assertEquals(6, find("\u096E\u0966\u096A").size)      // Hindi digits
    }

    @Test fun closestFirst() {
        assertEquals(listOf(0, 1, 2, 3, 4), listOf("7428", "WR-7428", "74281", "WL74289", "17428").map { ArticleSearch.rank(it, "7428") })
        assertNull(ArticleSearch.rank("BATA", "7428"))
    }
}
