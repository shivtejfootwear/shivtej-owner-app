package com.shivtej.owner.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.ledgerOrders
import com.shivtej.owner.data.ledgerReturns
import com.shivtej.owner.data.openingsOf
import com.shivtej.owner.data.parseBillItems
import com.shivtej.owner.util.Ledger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun csvCell(v: Any?): String {
    val s = (v ?: "").toString()
    return if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
private fun csvLine(vararg cells: Any?): String = cells.joinToString(",") { csvCell(it) } + "\r\n"

/** Excel export: bills, stock, customers or purchases as a CSV file that opens in Excel / Google Sheets. */
@Composable
fun ExportDataScreen(app: App) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bills by app.repo.bills.collectAsStateWithLifecycle(emptyList())
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val posC by app.repo.posCustomers.collectAsStateWithLifecycle(emptyList())
    val pays by app.repo.customerPayments.collectAsStateWithLifecycle(emptyList())
    val orders by app.repo.orders.collectAsStateWithLifecycle(emptyList())
    val returns by app.repo.returns.collectAsStateWithLifecycle(emptyList())
    val purchases by app.repo.purchases.collectAsStateWithLifecycle(emptyList())
    val suppliers by app.repo.suppliers.collectAsStateWithLifecycle(emptyList())
    var what by remember { mutableStateOf("BILLS") }
    var period by remember { mutableStateOf("MONTH") }
    var busy by remember { mutableStateOf(false) }

    fun range(): Pair<Long, Long> {
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        return when (period) {
            "TODAY" -> c.timeInMillis to Long.MAX_VALUE
            "MONTH" -> c.apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis to Long.MAX_VALUE
            "LAST_MONTH" -> { c.set(Calendar.DAY_OF_MONTH, 1); val to = c.timeInMillis; c.add(Calendar.MONTH, -1); c.timeInMillis to to }
            "YEAR" -> c.apply { set(Calendar.DAY_OF_YEAR, 1) }.timeInMillis to Long.MAX_VALUE
            else -> 0L to Long.MAX_VALUE
        }
    }
    val dated = what == "BILLS" || what == "PURCHASES"

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Makes a CSV file. It opens in Excel and Google Sheets. You can save it or send it on WhatsApp / email.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("What", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("BILLS" to "Bills", "STOCK" to "Stock", "CUSTOMERS" to "Customers", "PURCHASES" to "Purchases").forEach { (k, l) ->
                FilterChip(what == k, { what = k }, { Text(l) })
            }
        }
        if (dated) {
            Text("Dates", fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("TODAY" to "Today", "MONTH" to "This month", "LAST_MONTH" to "Last month", "YEAR" to "This year", "ALL" to "All").forEach { (k, l) ->
                    FilterChip(period == k, { period = k }, { Text(l) })
                }
            }
        }
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), onClick = {
            busy = true
            scope.launch {
                val (from, to) = range()
                val df = SimpleDateFormat("dd-MM-yyyy hh:mm a", Locale.ENGLISH)
                val sb = StringBuilder("\uFEFF")   // so Excel reads ₹ and Hindi correctly
                when (what) {
                    "BILLS" -> {
                        sb.append(csvLine("Bill no", "Date", "Customer", "Mobile", "Items", "Pairs", "MRP total", "Discount", "Total", "Paid", "Balance", "Payment", "Sales person"))
                        bills.filter { it.createdAt in from until to }.sortedBy { it.createdAt }.forEach { b ->
                            val its = parseBillItems(b.itemsJson)
                            sb.append(csvLine(b.billNo, df.format(Date(b.createdAt)), b.customerName, b.customerMobile,
                                its.joinToString(" + ") { "${it.article.ifBlank { it.name }} ${it.colour} ${it.size} x${it.qty}" },
                                its.sumOf { it.qty }, b.totalMrp, b.totalDiscount, b.total,
                                if (b.amountPaid < 0) b.total else b.amountPaid, b.balance, b.method, b.salesPerson))
                        }
                    }
                    "STOCK" -> {
                        sb.append(csvLine("Company", "Article", "Type", "Category", "Colour", "Size", "Stock", "MRP", "Price"))
                        products.sortedWith(compareBy({ it.brand }, { it.article })).forEach { p ->
                            p.variants.forEach { v -> v.sizes.forEach { s ->
                                sb.append(csvLine(p.brand, p.article, p.productType, p.category, v.colour, s.size, s.qty,
                                    if (s.mrp > 0) s.mrp else p.mrp, if (s.price > 0) s.price else p.price))
                            } }
                        }
                    }
                    "CUSTOMERS" -> {
                        sb.append(csvLine("Name", "Mobile", "Address", "Bills", "Total billed", "Paid", "Udhaar due", "Advance"))
                        val sums = Ledger.summaries(bills, pays, ledgerOrders(orders), ledgerReturns(returns), openingsOf(posC))
                        posC.sortedBy { it.name.lowercase() }.forEach { c ->
                            val s = sums[c.mobile]
                            sb.append(csvLine(c.name, c.mobile, c.address, s?.bills ?: 0, s?.billed ?: 0.0, s?.paidTotal ?: 0.0,
                                s?.outstanding ?: 0.0, s?.advance ?: 0.0))
                        }
                    }
                    else -> {
                        sb.append(csvLine("Supplier", "Bill no", "Date", "Amount", "Note"))
                        val names = suppliers.associate { it.id to it.name }
                        purchases.filter { it.status != "REJECTED" && it.billDate in from until to }.sortedBy { it.billDate }.forEach { pu ->
                            sb.append(csvLine(names[pu.supplierId] ?: "", pu.billNo, df.format(Date(pu.billDate)), pu.amount, pu.note))
                        }
                    }
                }
                val name = "Shivtej-${what.lowercase()}-${SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(Date())}.csv"
                val saved = withContext(Dispatchers.IO) { runCatching { saveCsv(ctx, name, sb.toString()) }.getOrNull() }
                busy = false
                if (saved == null) toast(ctx, "Could not make the file") else {
                    toast(ctx, if (saved.second) "Saved in Downloads: $name" else "File ready: $name")
                    shareCsv(ctx, saved.first)
                }
            }
        }) { Text(if (busy) "Making the file…" else "Download Excel (CSV)") }
    }
}

/** Writes the CSV for sharing, and a copy in Downloads where the phone allows it. Returns (file, savedInDownloads). */
private fun saveCsv(ctx: Context, name: String, text: String): Pair<File, Boolean> {
    val dir = File(ctx.filesDir, "receipts").apply { mkdirs() }
    val f = File(dir, name).apply { writeText(text) }
    var inDownloads = false
    if (Build.VERSION.SDK_INT >= 29) runCatching {
        val cv = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
        if (uri != null) { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }; inDownloads = true }
    }
    return f to inDownloads
}

private fun shareCsv(ctx: Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, "Send the Excel file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
