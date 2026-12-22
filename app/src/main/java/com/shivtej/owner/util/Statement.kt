package com.shivtej.owner.util

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.shivtej.owner.App
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One customer's account statement (udhaar): every bill, payment and return with the running balance, as a PDF. */
object Statement {
    private const val W = 595
    private const val H = 842

    fun make(ctx: Context, app: App, name: String, mobile: String, rows: List<Ledger.Entry>, due: Double, advance: Double): File {
        val money: (Double) -> String = { Fmt.moneyG(app.prefs.currency.ifBlank { "₹" }, it) }
        val fmt = SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)
        val doc = PdfDocument()
        val title = Paint().apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val bold = Paint().apply { textSize = 11f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        val text = Paint().apply { textSize = 10.5f; isAntiAlias = true }
        val small = Paint().apply { textSize = 9.5f; color = 0xFF555555.toInt(); isAntiAlias = true }
        val right = Paint(text).apply { textAlign = Paint.Align.RIGHT }
        val rightBold = Paint(bold).apply { textAlign = Paint.Align.RIGHT }
        val line = Paint().apply { color = 0xFFCCCCCC.toInt(); strokeWidth = 0.7f }
        var pageNo = 0
        var page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++pageNo).create())
        var c = page.canvas
        var y = 48f

        fun header(first: Boolean) {
            if (first) {
                c.drawText(app.prefs.storeName.ifBlank { "Shivtej Footwear" }, 36f, y, title); y += 16f
                listOf(app.prefs.storeAddress, app.prefs.storePhone).filter { it.isNotBlank() }.forEach { c.drawText(it, 36f, y, small); y += 13f }
                y += 8f
                c.drawText("Account statement", 36f, y, bold); y += 16f
                c.drawText("$name · $mobile", 36f, y, text)
                c.drawText("Printed " + fmt.format(Date()), W - 36f, y, Paint(small).apply { textAlign = Paint.Align.RIGHT }); y += 18f
            }
            c.drawText("Date", 36f, y, bold); c.drawText("Details", 110f, y, bold)
            c.drawText("Bill / owed", 390f, y, rightBold); c.drawText("Paid / credit", 480f, y, rightBold); c.drawText("Balance", W - 36f, y, rightBold)
            y += 6f; c.drawLine(36f, y, W - 36f, y, line); y += 14f
        }
        header(true)
        for (e in rows) {
            if (y > H - 80f) {
                doc.finishPage(page)
                page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++pageNo).create()); c = page.canvas; y = 48f
                header(false)
            }
            c.drawText(if (e.kind == "OPENING") "Before" else fmt.format(Date(e.at)), 36f, y, text)
            c.drawText(e.title.take(48), 110f, y, text)
            if (e.debit > 0.0) c.drawText(money(e.debit), 390f, y, right)
            if (e.credit > 0.0) c.drawText(money(e.credit), 480f, y, right)
            c.drawText(money(e.balance), W - 36f, y, right)
            y += 6f; c.drawLine(36f, y, W - 36f, y, line); y += 14f
        }
        y += 8f
        c.drawText(if (advance > 0.005) "Advance with the shop" else "Amount due", 36f, y, bold)
        c.drawText(money(if (advance > 0.005) advance else due), W - 36f, y, rightBold)
        doc.finishPage(page)
        val dir = File(ctx.filesDir, "receipts").apply { mkdirs() }
        val f = File(dir, "Statement-$mobile.pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    /** Makes the PDF and opens WhatsApp to this customer's chat (or the share list). */
    fun share(ctx: Context, app: App, name: String, mobile: String, rows: List<Ledger.Entry>, due: Double, advance: Double) {
        val f = make(ctx, app, name, mobile, rows, due, advance)
        val msg = if (due > 0.005) "Namaste $name, your account statement from ${app.prefs.storeName.ifBlank { "Shivtej Footwear" }}. Amount due: " +
            Fmt.moneyG(app.prefs.currency.ifBlank { "₹" }, due) else "Namaste $name, your account statement from ${app.prefs.storeName.ifBlank { "Shivtej Footwear" }}."
        Receipt.shareWhatsApp(ctx, f, msg, mobile)
    }
}
