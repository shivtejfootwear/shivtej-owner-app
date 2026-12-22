package com.shivtej.owner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import kotlinx.coroutines.launch

private data class BinRow(val kind: String, val ref: String, val title: String, val sub: String, val at: Long)

/**
 * Recycle Bin: everything that was deleted, in one place, with Restore.
 * Bills open their receipt (Restore there checks the stock first). Nothing is erased from here.
 */
@Composable
fun RecycleBinScreen(app: App, nav: Nav) {
    val bin by app.repo.bin.collectAsStateWithLifecycle()
    val bills by app.repo.deletedBills.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var kind by remember { mutableStateOf("ALL") }

    val all = remember(bin, bills) {
        (bin.map { BinRow(it.kind, it.refId, it.label, it.detail, it.deletedAt) } +
            bills.map { b -> BinRow("BILL", b.id, b.billNo, "${moneyG(app, b.total)} · ${b.customerName.ifBlank { "Walk-in" }}", b.deletedAt) })
            .sortedByDescending { it.at }
    }
    val kinds = listOf("ALL" to "All", "BILL" to "Bills", "PRODUCT" to "Items", "STAFF" to "Staff",
        "CUSTOMER" to "Customers", "SUPPLIER" to "Suppliers", "PAYMENT" to "Payments")
    val shown = if (kind == "ALL") all else all.filter { it.kind == kind }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text("Everything deleted is kept here. Restore puts it back as it was. Nothing is removed forever.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                kinds.forEach { (k, label) ->
                    val n = if (k == "ALL") all.size else all.count { it.kind == k }
                    FilterChip(kind == k, { kind = k }, { Text("$label ($n)") })
                }
            }
        }
        if (shown.isEmpty()) item { EmptyState("Nothing here.") }
        items(shown, key = { it.kind + "|" + it.ref }) { r ->
            Row(Modifier.fillMaxWidth().clickable(enabled = r.kind == "BILL") { nav.go(Route.Receipt(r.ref)) }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val name = kinds.firstOrNull { it.first == r.kind }?.second?.removeSuffix("s") ?: r.kind
                    Text("$name · ${r.title}", fontWeight = FontWeight.SemiBold)
                    Text(listOf(r.sub, "deleted " + (if (r.at > 0) binDate(r.at) else "-")).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (r.kind == "BILL") TextButton(onClick = { nav.go(Route.Receipt(r.ref)) }) { Text("Open to restore") }
                else TextButton(onClick = {
                    scope.launch {
                        app.repo.binRestore(r.kind, r.ref)
                        toast(ctx, if (r.kind == "PRODUCT") "Restored. The item comes back after the next sync (internet on)." else "Restored")
                    }
                }) { Text("Restore") }
            }
            HorizontalDivider()
        }
    }
}
