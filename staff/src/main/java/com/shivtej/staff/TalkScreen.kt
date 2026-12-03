package com.shivtej.staff

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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

/** Staff Talk: talk to the owner, hear the owner, send and receive alerts. Works while the app is logged in. */
@Composable
fun TalkScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    // The voice engine also starts here. Before, it started only when the location service was created,
    // so a phone whose mobile was not saved at that moment stayed on "Connecting..." forever.
    LaunchedEffect(Unit) {
        val store = Store(ctx)
        if (store.token != null && store.mobile.length == 10) Walkie.start(ctx, "m:" + store.mobile, store.name)
    }
    val talking by Walkie.talkingNow.collectAsStateWithLifecycle(false)
    val heardFrom by Walkie.talkingFrom.collectAsStateWithLifecycle("")
    val lastText by Walkie.lastTalkText.collectAsStateWithLifecycle("")
    val online by Walkie.connected.collectAsStateWithLifecycle(false)
    val voice by Walkie.voice.collectAsStateWithLifecycle(Walkie.VOICE_MY)
    val muted by Walkie.muted.collectAsStateWithLifecycle(false)

    var micOk by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> micOk = granted }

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
                color = if (online) Color(0xFF2F7D55) else TkGrey)
        }
        Text("Staff Talk", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Spacer(Modifier.height(8.dp))

        if (!micOk) {
            Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(10.dp)) {
                    Text("Talking needs the microphone.", color = TkGrey, fontSize = 12.sp)
                    OutlinedButton(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
                        modifier = Modifier.padding(top = 6.dp).height(34.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Text("Allow microphone", fontSize = 12.sp)
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(10.dp)) {
                Text("VOICE FOR YOUR TALK", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TkGrey)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                    voices.forEach { (id, label, _) ->
                        val selected = voice == id
                        Box(
                            Modifier.weight(1f).height(30.dp)
                                .background(if (selected) TkPurple else Color.White, RoundedCornerShape(15.dp))
                                .pointerInput(id) { detectTapGestures(onTap = { Walkie.setVoice(id) }) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                color = if (selected) Color.White else TkPurple)
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { Walkie.sendAlert(Walkie.OWNER) }, modifier = Modifier.weight(1f).height(34.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Alert owner", fontSize = 11.sp) }
            OutlinedButton(onClick = { Walkie.replay() }, modifier = Modifier.weight(1f).height(34.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Replay", fontSize = 11.sp) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mute incoming", fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(checked = muted, onCheckedChange = { Walkie.setMuted(it) }, modifier = Modifier.height(24.dp))
        }
        if (lastText.isNotBlank()) Text("Last: $lastText", fontSize = 11.sp, color = TkGrey)
        if (heardFrom.isNotBlank()) Text("$heardFrom is talking…", fontSize = 11.sp, color = TkPurple, fontWeight = FontWeight.Bold)

        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().height(60.dp)
                .background(Brush.linearGradient(listOf(TkRed, TkRedDark)), RoundedCornerShape(30.dp))
                .pointerInput(micOk) {
                    detectTapGestures(onPress = {
                        if (micOk) {
                            Walkie.startTalk(Walkie.OWNER)
                            try { tryAwaitRelease() } finally { Walkie.stopTalk() }
                        } else {
                            askMic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    })
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (talking) "TALKING…" else "HOLD TO TALK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("To owner · release to stop", color = Color.White.copy(alpha = 0.85f), fontSize = 9.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Hold the button and speak. Let go to stop.", fontSize = 10.sp, color = TkGrey,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
