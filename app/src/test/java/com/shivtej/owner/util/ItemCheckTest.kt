package com.shivtej.owner.util

import com.shivtej.owner.data.Product
import com.shivtej.owner.data.SizeStock
import com.shivtej.owner.data.Variant
import com.shivtej.owner.util.ItemCheck.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An item is saved only with an article, a category, a product type and a selling price that is not above the MRP. */
class ItemCheckTest {
    private fun item(article: String = "SM-1", brand: String = "SPARX", category: String = "MEN", type: String = "SPORTS SHOES", mrp: Double = 599.0, price: Double = 499.0,
                     sizes: List<SizeStock> = listOf(SizeStock("7", 2, "B7", listOf("B7")))) =
        Product("1", article, "", brand, category, "", mrp, price, true, false, emptyList(), listOf(Variant("BLACK", emptyList(), sizes)), productType = type)

    @Test fun completeItemIsSaved() {
        assertTrue(ItemCheck.blockers(item(), true).isEmpty())
        assertTrue(ItemCheck.blockers(item(price = 599.0), true).isEmpty())      // equal to the MRP
        assertTrue(ItemCheck.blockers(item(mrp = 0.0), true).isEmpty())          // no MRP typed
        assertTrue(ItemCheck.kinds(item(category = "SENIOR MEN")).isEmpty())     // closed category = men
    }

    @Test fun missingDetailsStopTheItem() {
        assertEquals(listOf(Kind.ARTICLE, Kind.CATEGORY, Kind.TYPE, Kind.MRP), ItemCheck.blockers(item("", "", "", "", 100.0, 120.0), true))
        assertEquals(listOf(Kind.ARTICLE), ItemCheck.blockers(item(article = "sparx"), true))   // only the brand name
        assertTrue(ItemCheck.blockers(item(article = "sparx"), false).isEmpty())                // an older item can still be edited
        assertEquals(listOf(Kind.ARTICLE), ItemCheck.kinds(item(article = "sparx")))            // but it stays in the list
    }

    @Test fun oneSizeAboveItsMrp() {
        val p = item(price = 549.0, sizes = listOf(SizeStock("9", 1, "A", listOf("A")), SizeStock("13", 3, "B", listOf("B"), 499.0, 0.0)))
        assertEquals(listOf(ItemCheck.PriceGap(499.0, 549.0, listOf("13"))), ItemCheck.priceGaps(p))
        val fixed = ItemCheck.corrected(p, ItemCheck.Fix(prices = mapOf(ItemCheck.priceGaps(p)[0] to (499.0 to 499.0))))!!
        assertTrue(ItemCheck.priceGaps(fixed).isEmpty())
        assertEquals(p.variants[0].sizes[0], fixed.variants[0].sizes[0])                        // the other size is not touched
        assertEquals(3, fixed.variants[0].sizes[1].qty); assertEquals(listOf("B"), fixed.variants[0].sizes[1].barcodes)
    }
}
