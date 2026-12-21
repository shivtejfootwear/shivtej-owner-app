package com.shivtej.owner.ui

import android.content.Intent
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
import com.shivtej.owner.App
import com.shivtej.owner.data.Repo
import com.shivtej.owner.util.BillMath
import kotlinx.coroutines.launch

/** Reasons the owner can pick for a return. */
val RETURN_REASONS = listOf("Size small", "Size big", "Damaged item", "Did not like it", "Wants another colour")

private fun amountText(v: Double): String =
    if (v % 1.0 == 0.0) v.toLong().toString() else String.format(java.util.Locale.ENGLISH, "%.2f", v)

/**
 * A piece that was sold in a shop (POS) bill was scanned: the return bill.
 * Shows the bill and the price paid for this piece, asks the reason and the refund, then returns it:
 * the piece goes back to stock (+1) and the return is saved in the Returns list.
 * Only for barcodes sold at the counter. Online orders never reach this screen.
 */
@Composable
fun ReturnBillDialog(app: App, s: Repo.SoldInfo, onClose: () -> Unit, onReturned: ((String) -> Unit)? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf(RETURN_REASONS[0]) }
    var refundText by remember { mutableStateOf(amountText(s.price)) }
    var method by remember { mutableStateOf("Cash") }
    var busy by remember { mutableStateOf(false) }
    var slip by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (slip == null) "Return bill" else "Return done") },
        text = {
            val done = slip
            if (done == null) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${s.article} · ${s.colour} · Size ${s.size}", fontWeight = FontWeight.Bold)
                    Text("Original bill: ${s.bill} · Rate of this piece: ${money(app, s.price)}", fontSize = 13.sp)
                    Text("Choose reason", fontWeight = FontWeight.SemiBold)
                    RETURN_REASONS.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            pair.forEach { r ->
                                FilterChip(selected = reason == r, onClick = { reason = r }, label = { Text(r) })
                            }
                        }
                    }
                    Text("How was it paid", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Cash", "UPI").forEach { m -> FilterChip(selected = method == m, onClick = { method = m }, label = { Text(payLabel(m)) }) }
                    }
                    OutlinedTextField(value = refundText,
                        onValueChange = { t -> refundText = t.filter { it.isDigit() || it == '.' } },
                        label = { Text("Amount to refund (₹)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("The amount cannot be more than this piece's rate. What is not paid back in cash is taken off the customer's udhaar. On return the item goes +1 in stock.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Text(done)
            }
        },
        confirmButton = {
            val done = slip
            if (done == null) {
                TextButton(enabled = !busy, onClick = {
                    val amount = BillMath.parseAmount(refundText) ?: 0.0
                    busy = true
                    scope.launch {
                        val res = runCatching { app.repo.restockSoldId(s.code, "$reason · $method", amount) }
                        busy = false
                        res.onSuccess { id ->
                            if (id != null && id.isNotEmpty() && onReturned != null) {
                                Beeps.ok(ctx)
                                onReturned(id)
                            } else if (id != null) {
                                Beeps.ok(ctx)
                                slip = "Return bill · ${s.article} ${s.colour} Size ${s.size}\n" +
                                    "Original bill: ${s.bill}\n" +
                                    "Amount refunded: ${money(app, amount)}\n" +
                                    "Reason: $reason\n" +
                                    "Added to stock: +1"
                            } else {
                                toast(ctx, "Could not add to stock")
                            }
                        }.onFailure { toast(ctx, it.message ?: "Return failed") }
                    }
                }) { Text("Confirm return") }
            } else {
                TextButton(onClick = onClose) { Text("Close") }
            }
        },
        dismissButton = {
            val done = slip
            if (done == null) {
                TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") }
            } else {
                TextButton(onClick = {
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, done)
                    ctx.startActivity(Intent.createChooser(i, "Send receipt"))
                }) { Text("Share") }
            }
        }
    )
}
