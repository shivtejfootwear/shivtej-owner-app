package com.shivtej.staff

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val TkRed = Color(0xFFC62828)
private val TkRedDark = Color(0xFFA31C1C)
private val TkPurple = Color(0xFF4A3FC7)
private val TkBg = Color(0xFFF5F6FA)
private val TkGrey = Color(0xFF6B7280)
private val TkInk = Color(0xFF1C1F26)
private val TkGreen = Color(0xFF2F7D55)

/** m:ss for a length or a position in seconds. */
private fun mmss(sec: Double): String {
    val t = sec.toInt().coerceAtLeast(0)
    return "%d:%02d".format(t / 60, t % 60)
}

@Composable
private fun SmallCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp)) {
            Text(title.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TkGrey, letterSpacing = 0.8.sp)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun ChipBtn(label: String, selected: Boolean, modifier: Modifier, onTap: () -> Unit) {
    Box(
        modifier.height(30.dp)
            .background(if (selected) TkPurple else Color.White, RoundedCornerShape(15.dp))
            .border(1.dp, TkPurple, RoundedCornerShape(15.dp))
            .pointerInput(label, selected) { detectTapGestures(onTap = { onTap() }) },
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else TkPurple)
    }
}

@Composable
private fun ControlBtn(label: String, modifier: Modifier, primary: Boolean = false, onTap: () -> Unit) {
    Box(
        modifier.height(30.dp)
            .background(if (primary) TkPurple else Color.White, RoundedCornerShape(15.dp))
            .border(1.dp, TkPurple, RoundedCornerShape(15.dp))
            .pointerInput(label) { detectTapGestures(onTap = { onTap() }) },
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (primary) Color.White else TkPurple)
    }
}

/** Staff Talk: pick your voice, talk to the owner, all staff or one staff, and play the last 10 talks. */
@Composable
fun TalkScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val myId = remember { "m:" + store.mobile.filter { it.isDigit() }.takeLast(10) }
    // The voice engine also starts here. Before, it started only when the location service was created,
    // so a phone whose mobile was not saved at that moment stayed on "Connecting..." forever.
    LaunchedEffect(Unit) {
        if (store.token != null && store.mobile.length == 10) Walkie.start(ctx, "m:" + store.mobile, store.name)
    }
    val talking by Walkie.talkingNow.collectAsStateWithLifecycle(false)
    val heardFrom by Walkie.talkingFrom.collectAsStateWithLifecycle("")
    val online by Walkie.connected.collectAsStateWithLifecycle(false)
    val voice by Walkie.voice.collectAsStateWithLifecycle(Walkie.VOICE_MY)
    val muted by Walkie.muted.collectAsStateWithLifecycle(false)
    val seen by Walkie.seen.collectAsStateWithLifecycle(emptyMap())
    val recent by Walkie.recent.collectAsStateWithLifecycle(emptyList())
    val play by Walkie.play.collectAsStateWithLifecycle(Walkie.PlayState())

    var micOk by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> micOk = granted }

    var pick by remember { mutableStateOf(Walkie.OWNER) }     // who the big button talks to
    var pickMenu by remember { mutableStateOf(false) }
    // other staff who are on the phone right now (the owner phone is always one choice)
    val others = seen.filterKeys { it != myId }
    val pickLabel = when {
        pick == Walkie.OWNER -> "OWNER"
        pick == Walkie.ALL -> "ALL STAFF"
        else -> (others[pick] ?: "STAFF").uppercase()
    }

    val voices = listOf(
        Triple(Walkie.VOICE_MY, "My voice", ""),
        Triple(Walkie.VOICE_MALE, "Male", ""),
        Triple(Walkie.VOICE_FEMALE, "Female", "")
    )

    Column(Modifier.fillMaxSize().background(TkBg).verticalScroll(rememberScrollState()).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("← Back", fontSize = 12.sp) }
            Spacer(Modifier.weight(1f))
            Text(if (online) "● Connected" else "● Connecting…", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                color = if (online) TkGreen else TkGrey)
        }
        Text("Staff Talk", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        if (heardFrom.isNotBlank()) Text("$heardFrom is talking…", fontSize = 11.sp, color = TkPurple, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))

        if (!micOk) {
            SmallCard("Microphone") {
                Text("Talking needs the microphone.", color = TkGrey, fontSize = 12.sp)
                OutlinedButton(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
                    modifier = Modifier.padding(top = 6.dp).height(34.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text("Allow microphone", fontSize = 12.sp)
                }
            }
        }

        SmallCard("Your voice") {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                voices.forEach { (id, label, _) ->
                    ChipBtn(label, voice == id, Modifier.weight(1f)) { Walkie.setVoice(id) }
                }
            }
            Text("Changes only how your voice sounds to the other side.", fontSize = 10.sp, color = TkGrey, modifier = Modifier.padding(top = 4.dp))
        }

        SmallCard("Talk to") {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                ChipBtn("Owner", pick == Walkie.OWNER, Modifier.weight(1f)) { pick = Walkie.OWNER }
                ChipBtn("All staff", pick == Walkie.ALL, Modifier.weight(1f)) { pick = Walkie.ALL }
                Box(Modifier.weight(1f)) {
                    ChipBtn("One person ▾", pick != Walkie.OWNER && pick != Walkie.ALL, Modifier.fillMaxWidth()) { pickMenu = true }
                    DropdownMenu(expanded = pickMenu, onDismissRequest = { pickMenu = false }) {
                        if (others.isEmpty()) {
                            DropdownMenuItem(text = { Text("No other staff online") }, onClick = { pickMenu = false })
                        }
                        others.forEach { (t, name) ->
                            DropdownMenuItem(text = { Text(name.ifBlank { t }) }, onClick = { pick = t; pickMenu = false })
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier.fillMaxWidth().height(60.dp)
                    .background(Brush.linearGradient(listOf(TkRed, TkRedDark)), RoundedCornerShape(30.dp))
                    .pointerInput(micOk, pick) {
                        detectTapGestures(onPress = {
                            if (micOk) {
                                Walkie.startTalk(pick)
                                try { tryAwaitRelease() } finally { Walkie.stopTalk() }
                            } else {
                                askMic.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        })
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (talking) "TALKING…" else "HOLD TO TALK · $pickLabel", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("Hold and speak · release to stop", color = Color.White.copy(alpha = 0.85f), fontSize = 9.sp)
                }
            }
            // alert: rings the other managers' phones (one person or all staff), never the owner
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = { Walkie.sendAlert(pick) },
                enabled = pick != Walkie.OWNER,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (pick == Walkie.OWNER) "Alert is only for staff (not Owner)" else "ALERT · $pickLabel", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }

        SmallCard("Last 10 talks") {
            if (recent.isEmpty()) Text("No talks yet.", color = TkGrey, fontSize = 12.sp)
            recent.forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider(color = Color(0xFFF0F2F6))
                val isNow = play.id == c.id
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name.ifBlank { c.from }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TkInk)
                            Text("${c.time} · ${mmss(c.seconds)}", fontSize = 10.sp, color = TkGrey)
                        }
                        Box(
                            Modifier.size(34.dp).background(TkPurple, CircleShape)
                                .pointerInput(c.id, isNow) {
                                    detectTapGestures(onTap = { if (isNow) Walkie.togglePause() else Walkie.playClip(c, 0.0) })
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (isNow && !play.paused) "❚❚" else "▶", color = Color.White, fontSize = 12.sp)
                        }
                    }
                    if (isNow) {
                        val frac = if (c.seconds > 0) (play.pos / c.seconds).toFloat().coerceIn(0f, 1f) else 0f
                        Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(5.dp).background(Color(0xFFDCD9F5), RoundedCornerShape(3.dp))) {
                            Box(Modifier.fillMaxWidth(frac).height(5.dp).background(TkPurple, RoundedCornerShape(3.dp)))
                        }
                        Text("${mmss(play.pos)} / ${mmss(c.seconds)}", fontSize = 10.sp, color = TkGrey)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            ControlBtn("- 5 s", Modifier.weight(1f)) { Walkie.seekClip(-5.0) }
                            ControlBtn(if (play.paused) "▶ Play" else "❚❚ Pause", Modifier.weight(1f), primary = true) { Walkie.togglePause() }
                            ControlBtn("+ 5 s", Modifier.weight(1f)) { Walkie.seekClip(5.0) }
                            ControlBtn("Stop", Modifier.weight(1f)) { Walkie.stopClip() }
                        }
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mute incoming", fontSize = 12.sp, color = TkInk, modifier = Modifier.weight(1f))
            Switch(checked = muted, onCheckedChange = { Walkie.setMuted(it) }, modifier = Modifier.height(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text("Hold and speak. Let go to stop.", fontSize = 10.sp, color = TkGrey,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
