package com.shivtej.owner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.data.BillE
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The bill number as a number (the numbers are plain: 343). Anything else sorts last. */
private fun numOf(billNo: String): Int = billNo.trim().toIntOrNull() ?: Int.MAX_VALUE

/**
 * Every bill by its number, in number order, deleted bills too. A deleted bill keeps its number, so a gap in the list
 * is a deleted bill: it is dimmed and marked DELETED. Tap any bill to open it (the owner can restore a deleted one there).
 */
@Composable
fun AllBillsScreen(app: App, nav: Nav) {
    val active by app.repo.bills.collectAsStateWithLifecycle(emptyList())
    val deleted by app.repo.deletedBills.collectAsStateWithLifecycle(emptyList())
    val fmt = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }
    val rows = remember(active, deleted) {
        (active + deleted).sortedWith(compareBy<BillE>({ numOf(it.billNo) }, { it.createdAt }))
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Text(
                "All bills by number. A deleted bill keeps its number: it shows dimmed with DELETED. " +
                    "Tap a bill to open it.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (rows.isEmpty()) item { EmptyState("No bills yet.") }
        items(rows, key = { it.id }) { b ->
            Card(
                Modifier.fillMaxWidth().alpha(if (b.deleted) 0.55f else 1f).clickable { nav.go(Route.Receipt(b.id)) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.billNo.ifBlank { "-" }, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            fmt.format(Date(b.createdAt)) + " · " + b.customerName.ifBlank { "Walk-in Customer" },
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(moneyG(app, b.total), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        if (b.deleted) Text("DELETED", color = RedOut, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        else if (b.deviceNameOrNull().isNotBlank()) Text(b.deviceNameOrNull(), fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** The phone name stored on the bill ("" for bills made before phone names). */
private fun BillE.deviceNameOrNull(): String = com.shivtej.owner.data.BillMeta.deviceOf(metaJson)
