package com.shivtej.owner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shivtej.owner.App
import com.shivtej.owner.sync.MediaMover

/** Move photos between Backblaze B2 and Supabase Storage. Each photo stays on its own article. */
@Composable
fun MoveMediaScreen(app: App) {
    val st by MediaMover.state.collectAsStateWithLifecycle()
    val products by app.repo.products.collectAsStateWithLifecycle(emptyList())
    var toSupabase by remember { mutableStateOf(true) }
    var videos by remember { mutableStateOf(false) }
    val list = remember(products, toSupabase, videos) { MediaMover.candidates(products, toSupabase, videos) }
    val supaUsed = app.prefs.supaFilesBytes
    fun mb(b: Long) = if (b < 0) "?" else "%.1f MB".format(b / (1024.0 * 1024))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!st.running) {
            Text("From → To", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(toSupabase, { toSupabase = true }, { Text("B2 → Supabase") }, Modifier.weight(1f))
                FilterChip(!toSupabase, { toSupabase = false }, { Text("Supabase → B2") }, Modifier.weight(1f))
            }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (toSupabase) "Backblaze B2" else "Supabase", fontWeight = FontWeight.Bold)
                        Text("${list.size} ${if (videos) "files" else "photos"} to move", fontSize = 12.sp)
                    }
                    Text("➜", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text(if (toSupabase) "Supabase" else "Backblaze B2", fontWeight = FontWeight.Bold)
                        Text(if (toSupabase) "Used ${mb(supaUsed)} of 1 GB" else "Free up to 10 GB", fontSize = 12.sp)
                    }
                }
            }
            Text("What to move", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!videos, { videos = false }, { Text("Photos only") }, Modifier.weight(1f))
                FilterChip(videos, { videos = true }, { Text("Photos + videos") }, Modifier.weight(1f))
            }
            Note("Website and apps keep showing every photo. Each photo link is changed only after its copy is saved and checked, and only on its own article. If a photo fails, its old link stays.", Color(0xFFFFF4E0), Color(0xFFF0A000))
            if (toSupabase) Note("Supabase free: 1 GB space and 5 GB data a month for app + website together. Moving stops by itself at 900 MB.", Color(0xFFFDE8E8), Color(0xFFC62828))
            if (supaUsed < 0 && toSupabase) Text("Open the storage card once (side menu) so the app knows how full Supabase is.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            Button(onClick = { MediaMover.start(app, toSupabase, videos) }, enabled = list.isNotEmpty() && (supaUsed >= 0 || !toSupabase),
                modifier = Modifier.fillMaxWidth().height(50.dp)) {
                Text(if (st.paused) "Continue moving ${list.size}" else "Start moving ${list.size}")
            }
        } else {
            Text("Moving ${st.direction}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            LinearProgressIndicator(progress = { if (st.total == 0) 0f else st.done.toFloat() / st.total }, modifier = Modifier.fillMaxWidth().height(10.dp))
            Text("${st.done} of ${st.total} · ${mb(st.bytes)} · keep the app open", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { MediaMover.pause() }, modifier = Modifier.fillMaxWidth()) { Text("Pause") }
        }
        if (st.message.isNotBlank()) Note(st.message, Color(0xFFFDE8E8), Color(0xFFC62828))
        if (st.finished) {
            Note("✓ Done: ${st.done} of ${st.total} moved ${st.direction}. ${st.check}", Color(0xFFE6F4EA), Color(0xFF2E7D32))
            Text("Old copies are kept where they were (nothing is deleted).", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (st.skipped.isNotEmpty()) {
            Text("Not moved (${st.skipped.size}) · these still show from the old storage", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            st.skipped.take(30).forEach { Text("• $it", fontSize = 12.sp) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Note(text: String, bg: Color, edge: Color) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(edge))
        Surface(color = bg, shape = RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp), modifier = Modifier.weight(1f)) {
            Text(text, fontSize = 12.sp, color = Color(0xFF222222), modifier = Modifier.padding(8.dp))
        }
    }
}
