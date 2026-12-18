@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.*
import com.shivtej.owner.util.Periods
import com.shivtej.owner.util.Fmt
import androidx.compose.foundation.background
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class TrendRange(val label: String, val word: String) {
    H1("1H", "hour"), H4("4H", "4 hours"), DAY("Day", "day"), WEEK("Week", "week"), MONTH("Month", "month"), YEAR("Year", "year")
}

/** Shop hours used by the 1H and 4H charts (hours outside are not shown). */
const val SHOP_OPEN_HOUR = 10
const val SHOP_CLOSE_HOUR = 22

/** 1H = one candle per shop hour (12), 4H = 10-2, 2-6, 6-10 (3 a day, last 4 days). Oldest first, ending with the current slot. */
private fun hourBuckets(bills: List<BillE>, hours: Int, count: Int, now: Long): List<TrendBucket> {
    val slots = mutableListOf<Pair<Long, Long>>()
    val day0 = Periods.startOfDay(now)
    for (d in 8 downTo 0) {
        val ds = Calendar.getInstance().apply { timeInMillis = day0; add(Calendar.DAY_OF_MONTH, -d) }.timeInMillis
        var h = SHOP_OPEN_HOUR
        while (h < SHOP_CLOSE_HOUR) {
            val st = Calendar.getInstance().apply { timeInMillis = ds; set(Calendar.HOUR_OF_DAY, h) }.timeInMillis
            val en = Calendar.getInstance().apply { timeInMillis = ds; set(Calendar.HOUR_OF_DAY, minOf(h + hours, SHOP_CLOSE_HOUR)) }.timeInMillis - 1
            if (st <= now) slots.add(st to en)
            h += hours
        }
    }
    val hourFmt = SimpleDateFormat("ha", Locale.ENGLISH)
    val dayFmt = SimpleDateFormat("dd MMM", Locale.ENGLISH)
    return slots.takeLast(count).map { (st, en) ->
        val inside = bills.filter { it.createdAt in st..en }
        val hr = Calendar.getInstance().apply { timeInMillis = st }.get(Calendar.HOUR_OF_DAY)
        val label = if (hours > 1 && hr == SHOP_OPEN_HOUR) dayFmt.format(java.util.Date(st))
            else hourFmt.format(java.util.Date(st)).lowercase().replace("m", "")
        TrendBucket(label, st, en, inside.sumOf { it.total }, inside)
    }
}

/** One bar: a day, a week, a month or a year, with its POS bills. */
data class TrendBucket(val label: String, val start: Long, val end: Long, val total: Double, val bills: List<BillE>)

/**
 * Buckets for a range, oldest first, ending with the current period.
 * Day = last 7 days, Week = last 8 weeks (Monday start), Month = last 12 months, Year = every year since the first bill.
 */
fun trendBuckets(bills: List<BillE>, range: TrendRange, now: Long, extra: Int = 0): List<TrendBucket> {
    if (range == TrendRange.H1) return hourBuckets(bills, 1, 12 + extra, now)
    if (range == TrendRange.H4) return hourBuckets(bills, 4, 12 + extra, now)
    val (field, step, count0) = when (range) {
        TrendRange.H1, TrendRange.H4 -> Triple(Calendar.DAY_OF_MONTH, 1, 7)   // not used (handled above)
        TrendRange.DAY -> Triple(Calendar.DAY_OF_MONTH, 1, 7)
        TrendRange.WEEK -> Triple(Calendar.DAY_OF_MONTH, 7, 8)
        TrendRange.MONTH -> Triple(Calendar.MONTH, 1, 12)
        TrendRange.YEAR -> {
            val firstYear = Calendar.getInstance().apply { timeInMillis = bills.minOfOrNull { it.createdAt } ?: now }.get(Calendar.YEAR)
            val thisYear = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
            Triple(Calendar.YEAR, 1, (thisYear - firstYear + 1).coerceIn(1, 10))
        }
    }
    val count = count0 + extra
    // start of the current period
    val currentStart = Calendar.getInstance().apply {
        timeInMillis = now
        firstDayOfWeek = Calendar.MONDAY
        when (range) {
            TrendRange.DAY, TrendRange.H1, TrendRange.H4 -> return@apply
            TrendRange.WEEK -> set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            TrendRange.MONTH -> set(Calendar.DAY_OF_MONTH, 1)
            TrendRange.YEAR -> { set(Calendar.DAY_OF_YEAR, 1) }
        }
    }.let { Periods.startOfDay(it.timeInMillis) }
    val fmt = SimpleDateFormat(when (range) {
        TrendRange.MONTH -> "MMM yy"
        TrendRange.YEAR -> "yyyy"
        else -> "dd MMM"
    }, Locale.ENGLISH)
    return (count - 1 downTo 0).map { back ->
        val start = Calendar.getInstance().apply { timeInMillis = currentStart; add(field, -back * step) }.timeInMillis
        val next = Calendar.getInstance().apply { timeInMillis = start; add(field, step) }.timeInMillis
        val end = next - 1
        val inside = bills.filter { it.createdAt in start..end }
        TrendBucket(fmt.format(java.util.Date(start)), start, end, inside.sumOf { it.total }, inside)
    }
}

// ================================================================== SALES TREND (detail, opened from the dashboard card)
private val UP = Color(0xFF16A34A)
private val DOWN = Color(0xFFDC2626)
private val AVG = Color(0xFF1F6FEB)
private val TARGET = Color(0xFFE6A100)

/** Money actually received for a bill (an older bill without "paid" counts as fully paid). */
fun billPaid(b: BillE): Double = if (b.amountPaid < 0) b.total else b.amountPaid

/** Cash or Online. Everything that is not cash (UPI, PhonePe, card ...) is Online. */
fun isCash(method: String): Boolean = method.isBlank() || method.equals("Cash", true)

/** A round step for the price lines (1,000 / 2,000 / 5,000 / 10,000 ...) so about 4 to 6 lines fit. */
private fun niceStep(max: Double): Double {
    val raw = (max / 5).coerceAtLeast(1.0)
    val p = Math.pow(10.0, Math.floor(Math.log10(raw)))
    return listOf(1.0, 2.0, 5.0, 10.0).map { it * p }.first { it >= raw }
}

@Composable
fun SalesTrendScreen(app: App, nav: Nav) {
    val ctx = LocalContext.current
    val bills by app.repo.bills.collectAsStateWithLifecycle(emptyList())
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    val sp = remember { ctx.getSharedPreferences("sales_trend", android.content.Context.MODE_PRIVATE) }
    var target by remember { mutableStateOf(sp.getFloat("day_target", 0f).toDouble()) }
    var editTarget by remember { mutableStateOf(false) }
    var range by remember { mutableStateOf(TrendRange.DAY) }
    var open by remember(range) { mutableStateOf(-1) }
    var openArticle by remember(range) { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis()
    // one older period too: the first candle starts from it
    val all = remember(bills, range, now / 60_000L) { trendBuckets(bills, range, now, extra = 3) }
    val buckets = all.drop(3)
    val closes = all.map { it.total }
    fun prevOf(i: Int) = closes[i + 2]          // close of the period before buckets[i]
    fun avgOf(i: Int) = (closes[i + 1] + closes[i + 2] + closes[i + 3]) / 3   // 3-period average ending at buckets[i]
    val total = buckets.sumOf { it.total }
    val billCount = buckets.sumOf { it.bills.size }
    val avg = if (billCount == 0) 0.0 else total / billCount
    val best = buckets.maxByOrNull { it.total }
    val last = buckets.lastOrNull()?.total ?: 0.0
    val prev = if (buckets.isNotEmpty()) prevOf(buckets.lastIndex) else 0.0
    val change = if (prev <= 0.0) null else ((last - prev) / prev * 100).toInt()
    val billFmt = remember { SimpleDateFormat("hh:mm a", Locale.ENGLISH) }
    val word = range.word
    fun pct(cur: Double, before: Double): String? = if (before <= 0.0) null else ((cur - before) / before * 100).toInt().let { if (it >= 0) "▲$it%" else "▼${-it}%" }

    Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("POS sales. Tap a candle or a row to see its bills. Tap a bill to open it.", fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)

        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TrendRange.values().forEach { r ->
                FilterChip(selected = range == r, onClick = { range = r }, label = { Text(r.label) })
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            KpiMini("Total", moneyG(app, total), Modifier.weight(1f))
            KpiMini("Bills", billCount.toString(), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            KpiMini("Average bill", moneyG(app, avg), Modifier.weight(1f))
            KpiMini("Best $word", best?.let { it.label + " · " + moneyG(app, it.total) } ?: "-", Modifier.weight(1f))
        }
        Text(
            when {
                change == null -> "Latest $word compared with the one before: no earlier sales."
                change >= 0 -> "Latest $word is up $change% compared with the one before."
                else -> "Latest $word is down ${-change}% compared with the one before."
            }, fontSize = 12.sp, color = if (change != null && change < 0) DOWN else if (change != null) UP else MaterialTheme.colorScheme.onSurfaceVariant)

        // ---- 1 + 2: candles (green = more than the period before, red = less), price lines, average line, day target
        if (open in buckets.indices) {
            val b = buckets[open]
            val pc = pct(b.total, prevOf(open))
            Text("${b.label} · ${moneyG(app, b.total)} · ${b.bills.size} bills" + (pc?.let { " · $it vs before" } ?: ""),
                fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (b.total >= prevOf(open)) UP else DOWN)
        }
        val showTarget = range == TrendRange.DAY && target > 0
        val top = (listOf(buckets.maxOfOrNull { it.total } ?: 0.0, if (buckets.isNotEmpty()) prevOf(0) else 0.0, if (showTarget) target else 0.0).max()).coerceAtLeast(100.0)
        val step = niceStep(top)
        val yMax = Math.ceil(top / step) * step
        val cur = app.prefs.currency.ifBlank { "₹" }
        Card(Modifier.fillMaxWidth()) {
            Canvas(Modifier.fillMaxWidth().height(220.dp).padding(start = 6.dp, top = 10.dp, bottom = 8.dp).pointerInput(buckets) {
                detectTapGestures { p ->
                    val plotW = size.width - 58.dp.toPx()
                    val slot = plotW / buckets.size.coerceAtLeast(1)
                    val i = (p.x / slot).toInt()
                    if (i in buckets.indices) open = if (open == i) -1 else i
                }
            }) {
                val axisW = 58.dp.toPx()
                val plotW = size.width - axisW
                val h = size.height
                fun y(v: Double) = (h * (1 - v / yMax)).toFloat()
                val paint = android.graphics.Paint().apply { isAntiAlias = true; textSize = 10.sp.toPx(); color = android.graphics.Color.GRAY }
                var g = step
                while (g <= yMax + 0.5) {
                    val yy = y(g)
                    drawLine(Color(0xFFE3E3E3), Offset(0f, yy), Offset(plotW, yy), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                    drawContext.canvas.nativeCanvas.drawText(Fmt.moneyG(cur, g), plotW + 6.dp.toPx(), yy + 4.dp.toPx(), paint)
                    g += step
                }
                val n = buckets.size.coerceAtLeast(1)
                val slot = plotW / n
                val bw = slot * 0.55f
                buckets.forEachIndexed { i, b ->
                    val o = prevOf(i); val c = b.total
                    val col = if (c >= o) UP else DOWN
                    val cx = i * slot + slot / 2
                    val t = y(maxOf(o, c)); val bt = y(minOf(o, c))
                    drawLine(col, Offset(cx, t - 5.dp.toPx()), Offset(cx, bt + 5.dp.toPx()), 1.5.dp.toPx())
                    drawRect(col, Offset(cx - bw / 2, t), Size(bw, (bt - t).coerceAtLeast(2f)))
                    if (i == open) drawRect(Color.Black, Offset(cx - bw / 2 - 3, t - 3), Size(bw + 6, (bt - t).coerceAtLeast(2f) + 6), style = Stroke(1.5f))
                }
                // average line
                for (i in 1 until buckets.size) {
                    drawLine(AVG, Offset((i - 1) * slot + slot / 2, y(avgOf(i - 1))), Offset(i * slot + slot / 2, y(avgOf(i))), 2.dp.toPx())
                }
                if (showTarget) drawLine(TARGET, Offset(0f, y(target)), Offset(plotW, y(target)), 1.6.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 10f)))
                // latest sale tag on the price side
                if (buckets.isNotEmpty()) {
                    val lc = if (last >= prev) UP else DOWN
                    val ly = y(last)
                    drawRect(lc, Offset(plotW + 2.dp.toPx(), ly - 8.dp.toPx()), Size(axisW - 2.dp.toPx(), 16.dp.toPx()))
                    val wp = android.graphics.Paint(paint).apply { color = android.graphics.Color.WHITE; isFakeBoldText = true }
                    drawContext.canvas.nativeCanvas.drawText(Fmt.moneyG(cur, last), plotW + 5.dp.toPx(), ly + 4.dp.toPx(), wp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 64.dp, bottom = 8.dp)) {
                buckets.forEach { b ->
                    Text(b.label, fontSize = 9.sp, maxLines = 1, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(UP, "More than before"); Legend(DOWN, "Less"); Legend(AVG, "Average")
            if (range == TrendRange.DAY) Legend(TARGET, if (target > 0) "Target" else "No target")
        }
        if (range == TrendRange.DAY) Row(verticalAlignment = Alignment.CenterVertically) {
            val hit = buckets.count { it.total >= target }
            Text(if (target > 0) "Daily target ${moneyG(app, target)} · hit $hit of ${buckets.size} days" else "Set a daily sale target to see the yellow line.",
                fontSize = 12.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { editTarget = true }) { Text(if (target > 0) "Change target" else "Set target") }
        }

        // every period, newest first; a tapped one shows its bills
        buckets.indices.reversed().forEach { i ->
            val b = buckets[i]
            val pc = pct(b.total, prevOf(i))
            Card(Modifier.fillMaxWidth().clickable { open = if (open == i) -1 else i }) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(b.label, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${moneyG(app, b.total)} · ${b.bills.size} bills" + (pc?.let { " $it" } ?: ""),
                            fontWeight = FontWeight.Bold, color = if (b.total >= prevOf(i)) UP else DOWN)
                    }
                    if (open == i) {
                        if (b.bills.isEmpty()) Text("No POS bills in this period.", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                        b.bills.sortedByDescending { it.createdAt }.forEach { bill ->
                            Row(Modifier.fillMaxWidth().clickable { nav.go(Route.Receipt(bill.id)) }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(bill.billNo.ifBlank { "Bill" }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Text(billFmt.format(java.util.Date(bill.createdAt)) +
                                        (if (bill.customerName.isNotBlank()) " · " + bill.customerName else ""),
                                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(moneyG(app, bill.total), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        val inRange = buckets.flatMap { it.bills }

        // ---- 3: this period vs the one before
        if (buckets.isNotEmpty()) {
            val a = buckets.last(); val bPrev = all[all.size - 2]
            val aAvg = if (a.bills.isEmpty()) 0.0 else a.total / a.bills.size
            val pAvg = if (bPrev.bills.isEmpty()) 0.0 else bPrev.total / bPrev.bills.size
            Section("This $word vs last $word") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    KpiMini("This $word", moneyG(app, a.total), Modifier.weight(1f))
                    KpiMini("Last $word", moneyG(app, bPrev.total) + (pct(a.total, bPrev.total)?.let { "  $it" } ?: ""), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    KpiMini("Bills", "${a.bills.size}  (last ${bPrev.bills.size})", Modifier.weight(1f))
                    KpiMini("Average bill", "${moneyG(app, aAvg)}  (last ${moneyG(app, pAvg)})", Modifier.weight(1f))
                }
            }
        }

        // ---- 4: cash / online (money received on the bills)
        val cash = inRange.filter { isCash(it.method) }.sumOf { billPaid(it) }
        val online = inRange.filter { !isCash(it.method) }.sumOf { billPaid(it) }
        Section("Cash / Online") {
            val mx = maxOf(cash, online, 1.0)
            HBar("Cash", cash / mx, UP, moneyG(app, cash))
            HBar("Online", online / mx, AVG, moneyG(app, online))
            Text("Money received on these bills. Udhaar not yet paid is not counted.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // ---- 5: best time of day
        val bands = listOf("Before 10" to (0 until 10), "10 - 12" to (10 until 12), "12 - 3" to (12 until 15),
            "3 - 6" to (15 until 18), "6 - 9" to (18 until 21), "After 9" to (21 until 24))
        val byBand = bands.map { (l, hrs) ->
            l to inRange.filter { Calendar.getInstance().apply { timeInMillis = it.createdAt }.get(Calendar.HOUR_OF_DAY) in hrs }.sumOf { it.total }
        }.filter { it.second > 0 }
        if (byBand.isNotEmpty()) Section("Best time of day") {
            val mx = byBand.maxOf { it.second }
            byBand.forEach { (l, v) -> HBar(l, v / mx, BrandRed, moneyG(app, v)) }
            Text("Most sales: ${byBand.maxBy { it.second }.first}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // ---- 6: top selling articles
        data class Sold(val pid: String, val name: String, var pcs: Int = 0, var amount: Double = 0.0, val sizes: MutableMap<String, Int> = mutableMapOf())
        val sold = remember(inRange) {
            val m = linkedMapOf<String, Sold>()
            inRange.forEach { b ->
                parseBillItems(b.itemsJson).forEach { it2 ->
                    val key = it2.productId.ifBlank { it2.article }
                    val s = m.getOrPut(key) { Sold(it2.productId, it2.article.ifBlank { it2.name }) }
                    s.pcs += it2.qty; s.amount += it2.price * it2.qty
                    s.sizes[it2.size] = (s.sizes[it2.size] ?: 0) + it2.qty
                }
            }
            m.values.sortedByDescending { it.pcs }.take(5)
        }
        if (sold.isNotEmpty()) Section("Top selling articles") {
            val mx = sold.maxOf { it.pcs }.toDouble()
            sold.forEach { s ->
                Column(Modifier.fillMaxWidth().clickable { openArticle = if (openArticle == s.name) null else s.name }) {
                    HBar(s.name, s.pcs / mx, Color(0xFF7B4A2A), "${s.pcs} pcs · ${moneyG(app, s.amount)}")
                    if (openArticle == s.name) {
                        val left = products.firstOrNull { it.id == s.pid }?.totalStock
                        Text("Sizes sold: " + s.sizes.entries.joinToString(", ") { "${it.key}: ${it.value}" } +
                            (left?.let { "  ·  Stock left: $it pcs" } ?: ""), fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
                    }
                }
            }
            Text("Tap an article: sizes sold and stock left.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // ---- 7: best weekday
        val dayNames = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        val byDay = dayNames.mapIndexed { i, d ->
            d to inRange.filter { Calendar.getInstance().apply { timeInMillis = it.createdAt }.get(Calendar.DAY_OF_WEEK) == i + 1 }.sumOf { it.total }
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (byDay.isNotEmpty()) Section("Best weekday") {
            val mx = byDay.first().second
            byDay.forEach { (d, v) -> HBar(d, v / mx, AVG, moneyG(app, v)) }
        }

        // ---- 8: sales person and discount
        if (inRange.isNotEmpty()) Section("Sales person and discount") {
            inRange.groupBy { it.salesPerson.ifBlank { "No sales person" } }.entries.sortedByDescending { e -> e.value.sumOf { it.total } }.forEach { (n, l) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(n, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("${moneyG(app, l.sumOf { it.total })} · ${l.size} bills", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Row(Modifier.fillMaxWidth()) { Text("Discount given", fontSize = 13.sp, modifier = Modifier.weight(1f)); Text(moneyG(app, inRange.sumOf { it.totalDiscount }), color = DOWN, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            Row(Modifier.fillMaxWidth()) { Text("MRP of goods sold", fontSize = 13.sp, modifier = Modifier.weight(1f)); Text(moneyG(app, inRange.sumOf { it.totalMrp }), fontWeight = FontWeight.Bold, fontSize = 13.sp) }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (editTarget) {
        var t by remember { mutableStateOf(if (target > 0) target.toLong().toString() else "") }
        AlertDialog(
            onDismissRequest = { editTarget = false },
            title = { Text("Daily sale target") },
            text = { OutlinedTextField(t, { v -> t = v.filter { it.isDigit() }.take(9) }, singleLine = true, label = { Text("Amount (0 = no target)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton(onClick = {
                target = t.toDoubleOrNull() ?: 0.0
                sp.edit().putFloat("day_target", target.toFloat()).apply()
                editTarget = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editTarget = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Legend(c: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(c))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.sp)
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
            content()
        }
    }
}

@Composable
private fun HBar(label: String, frac: Double, color: Color, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(84.dp))
        Box(Modifier.weight(1f).height(12.dp).background(Color(0xFFF0F0F0))) {
            Box(Modifier.fillMaxWidth(frac.toFloat().coerceIn(0.02f, 1f)).fillMaxHeight().background(color))
        }
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun KpiMini(title: String, value: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
