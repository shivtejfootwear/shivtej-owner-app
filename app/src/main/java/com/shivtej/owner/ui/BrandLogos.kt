package com.shivtej.owner.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.R

/** Brand logos the owner sent (same files as the website). LAKHANI TOUCH is the same company as LAKHANI. */
object BrandLogos {
    private val JOIN = mapOf("LAKHANI TOUCH" to "LAKHANI")
    private val RES = mapOf(
        "VKC" to R.drawable.brand_vkc, "WALKAROO" to R.drawable.brand_walkaroo, "SPARX" to R.drawable.brand_sparx,
        "RED CHIEF" to R.drawable.brand_red_chief, "PARAGON" to R.drawable.brand_paragon, "LAKHANI" to R.drawable.brand_lakhani,
        "EKKEN" to R.drawable.brand_ekken, "ABROS" to R.drawable.brand_abros, "CAMPUS" to R.drawable.brand_campus
    )
    /** One name per company for the brand filter (LAKHANI TOUCH -> LAKHANI). */
    fun group(b: String): String = b.trim().uppercase().let { JOIN[it] ?: it }
    fun res(b: String): Int? = RES[group(b)]
}

/** The brand as its logo when there is one, else as text. */
@Composable
fun BrandMark(brand: String, height: Dp, fontSize: TextUnit = 11.sp, modifier: Modifier = Modifier) {
    val r = BrandLogos.res(brand)
    if (r != null) Image(painterResource(r), brand, contentScale = ContentScale.Fit,
        modifier = modifier.heightIn(max = height).widthIn(max = height * 3.2f))
    else Text(brand.uppercase(), fontSize = fontSize, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = modifier)
}
