package com.shivtej.owner.util

import com.shivtej.owner.data.Product
import com.shivtej.owner.data.SizeStock
import com.shivtej.owner.data.Variant
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** The assistant understands a series (the letters an article number starts with) and a few other everyday words. */
class StockQuerySeriesTest {
    private val sz = listOf(SizeStock("6", 1, ""), SizeStock("7", 2, ""), SizeStock("8", 1, ""))
    private fun p(id: String, brand: String, art: String, cat: String, price: Double) =
        Product(id, art, "", brand, cat, "", price, price, true, false, emptyList(), listOf(Variant("BLACK", emptyList(), sz)), productType = "CHAPPAL")
    private val products = listOf(
        p("1", "INDUS", "IG-1003", "MEN", 499.0), p("2", "INDUS", "IG-1005", "MEN", 549.0), p("3", "INDUS", "CLS-04", "MEN", 410.0),
        p("4", "INDUS", "ELITE-02", "MEN", 689.0), p("5", "PARAGON", "PU-7712", "MEN", 299.0), p("6", "PARAGON", "PU-7720", "LADIES", 279.0),
        p("7", "INDUS", "SWITCH-01", "MEN", 449.0), p("8", "SPARX", "SM-801", "MEN", 1299.0)
    )
    private val d = AssistantData(products, emptyList(), emptyList(), emptyList(), emptyMap(), emptyList(), emptyList(), 2, { "₹" + it.toInt() }, System.currentTimeMillis())
    private fun ask(q: String) = StockQuery.answer(q, d, StockQuery.Ctx()) ?: ""

    @Test fun seriesKeepsOnlyThatSeries() {
        val a = ask("indus IG Series ka 7 number ka mal kitna hai")
        assertTrue(a, a.contains("IG-1003") && a.contains("IG-1005"))
        assertFalse(a, a.contains("CLS-04") || a.contains("ELITE-02"))
        assertFalse(a, a.contains("did not understand"))
    }
    @Test fun hindiSeries() {
        val a = ask("इंडस आईजी सीरीज का 7 नंबर")
        assertTrue(a, a.contains("IG-1003") && !a.contains("CLS-04"))
    }
    @Test fun seriesWithSection() {
        val a = ask("PU series ladies me")
        assertTrue(a, a.contains("PU-7720") && !a.contains("PU-7712"))
    }
    @Test fun seriesWiseList() {
        val a = ask("indus ki sabhi series")
        assertTrue(a, a.contains("IG series") && a.contains("CLS series") && a.contains("ELITE series"))
    }
    @Test fun articleWithLettersIsNotAPrice() {
        val a = ask("ig 1003 ki price kya hai")
        assertTrue(a, a.contains("IG-1003") && !a.contains("IG-1005"))
    }
    @Test fun costliestFirst() {
        val a = ask("indus ka sabse mehenga article")
        assertTrue(a, a.indexOf("ELITE-02") in 0 until a.indexOf("CLS-04"))
    }
    @Test fun unknownArticleWithSize() {
        assertTrue(ask("4008 me 8 number").contains("not in this phone"))
    }
    @Test fun duesAreNotStock() {
        assertTrue(ask("udhaar kitna hai").isEmpty())
    }

    @Test fun longSeriesTypoAndHindi() {
        assertTrue(ask("swich series").contains("SWITCH-01"))
        assertTrue(ask("स्विच सीरीज").contains("SWITCH-01"))
        assertTrue(ask("एसएम सीरीज").contains("SM-801"))
        assertTrue(ask("I G series").contains("IG-1003"))
    }
    @Test fun bachaIsLeftNotKids() {
        val a = ask("indus ki ig series ka stock bacha hai bhai")
        assertTrue(a, a.contains("IG-1003") && !a.contains("KIDS"))
    }
    @Test fun yesNoIsStock() {
        assertTrue(ask("ig series me 7 number hai ya nahi").contains("IG-1003"))
    }
}
