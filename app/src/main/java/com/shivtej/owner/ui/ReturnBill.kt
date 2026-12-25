@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.App
import com.shivtej.owner.data.Repo
import com.shivtej.owner.util.BillMath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reasons the owner can pick for a return. */
val RETURN_REASONS = listOf("Size small", "Size big", "Damaged item", "Did not like it", "Wants another colour")

private fun amountText(v: Double): String =
    if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.ENGLISH, "%.2f", v)

/** "Stock 0 → 1": the stock really read before and after the return was saved. */
fun stockMove(r: Repo.Returned): String {
    val a = r.before; val b = r.after
    return if (a == null || b == null) "This item is no longer in the app, so no stock was added"
    else if (b != a) "Stock $a → $b" else "Stock stays $b"
}

/**
 * The ONE bill a piece comes back from: number, date and this piece's rate. Two bills are never shown together. Only when the
 * barcode was not scanned on any bill, "Next bill" goes to the next bill with the same article, colour and size.
 */
@Composable
fun SaleBillCard(app: App, sales: List<Repo.SaleMatch>, index: Int, onNext: () -> Unit) {
    val m = sales[index]
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Bill ${m.sale.bill}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("${SimpleDateFormat("dd MMM, h:mm a", Locale.ENGLISH).format(Date(m.sale.at))} · " +
                        "${m.billPieces} pcs · Total ${money(app, m.billTotal)}",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(money(app, m.sale.price), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = BrandRed)
            }
            if (!m.sure) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("This barcode was not scanned on the bill. Check the bill.", fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (sales.size > 1) TextButton(onClick = onNext, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Text("Next bill", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * The return of one sold piece: its one bill, the reason, the refund and the stock (now → after). "Return" saves everything
 * at once; if it can not be saved the reason is shown here and nothing changes. [onReturned] is called only for a saved return.
 */
@Composable
fun ReturnBillDialog(
    app: App, sales: List<Repo.SaleMatch>, onClose: () -> Unit, step: String = "",
    onExchange: ((Repo.SoldInfo) -> Unit)? = null, onReturned: (Repo.Returned, Repo.SoldInfo) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var index by remember(sales) { mutableStateOf(0) }
    val s = sales[index].sale
    var reason by remember { mutableStateOf(RETURN_REASONS[0]) }
    var refundText by remember(s) { mutableStateOf(amountText(s.price)) }
    var method by remember { mutableStateOf("Cash") }
    var busy by remember { mutableStateOf(false) }
    var error by remember(s) { mutableStateOf<String?>(null) }
    var plan by remember(s) { mutableStateOf<Repo.ReturnPlan?>(null) }
    var addStock by remember(s) { mutableStateOf(true) }
    LaunchedEffect(s) {
        try { val p = app.repo.returnPlan(s); addStock = p.addStock; plan = p }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "Could not read the stock: " + (e.message ?: "try again") }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (step.isBlank()) "Return" else "Return · $step", fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${s.article} · ${s.colour} · Size ${s.size}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                SaleBillCard(app, sales, index) { index = (index + 1) % sales.size }
                Text("Reason", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RETURN_REASONS.forEach { r -> SmallChip(r, reason == r) { reason = r } }
                }
                Text("Refund", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Cash", "UPI").forEach { m -> SmallChip(payLabel(m), method == m) { method = m } }
                    OutlinedTextField(value = refundText,
                        onValueChange = { t -> refundText = t.filter { it.isDigit() || it == '.' }.take(9) },
                        label = { Text("Amount ₹", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                plan?.let { p ->
                    val now = p.stock
                    if (now == null) Text("This item is no longer in the app. The refund is saved, no stock is added.", fontSize = 12.sp)
                    else Row(Modifier.fillMaxWidth().clickable { addStock = !addStock }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = addStock, onCheckedChange = null)
                        Text("Add to stock", fontSize = 14.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
                        Text(if (addStock) "Stock $now → ${now + 1}" else "Stock stays $now", fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            color = if (addStock) GreenOk else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (now != null && p.counted) Text(
                        if (addStock) "This box is already counted in stock. Untick if it was put back before."
                        else "This box is already counted in stock, so it is not added again.",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") }
                if (onExchange != null) TextButton(enabled = !busy, onClick = { onExchange(s) }) { Text("Exchange") }
                Button(enabled = !busy && plan != null, colors = ButtonDefaults.buttonColors(containerColor = BrandRed), onClick = {
                    val amount = BillMath.parseAmount(refundText) ?: 0.0
                    busy = true; error = null
                    scope.launch {
                        try {
                            val r = withContext(NonCancellable) { app.repo.returnFromBill(s, "$reason · $method", amount, addStock) }
                            Beeps.ok(ctx)
                            onReturned(r, s)
                        } catch (e: Exception) {
                            Beeps.fail(ctx)
                            error = "Not saved: " + (e.message ?: "try again")
                        } finally { busy = false }
                    }
                }) { Text(if (busy) "Saving..." else "Return") }
            }
        }
    )
}
