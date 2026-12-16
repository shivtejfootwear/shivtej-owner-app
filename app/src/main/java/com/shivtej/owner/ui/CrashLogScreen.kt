package com.shivtej.owner.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.App
import com.shivtej.owner.util.CrashLog

/** Crashes saved on this phone. Read only: nothing is sent anywhere and nothing is deleted from here. */
@Composable
fun CrashLogScreen(app: App) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(CrashLog.read(ctx)) }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Errors saved on this phone only. Nothing is sent anywhere.", fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { text = CrashLog.read(ctx) }) { Text("Refresh") }
            if (text.isNotBlank()) Button(onClick = {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("crash log", text))
                toast(ctx, "Copied")
            }) { Text("Copy all") }
        }
        if (text.isBlank()) EmptyState("No crash recorded on this phone.")
        else Card(Modifier.fillMaxWidth()) {
            Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                modifier = Modifier.padding(10.dp).verticalScroll(rememberScrollState()))
        }
    }
}
