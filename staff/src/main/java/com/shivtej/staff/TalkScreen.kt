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
private val TkPurple = Color(0xFF4A3FC7)
private val TkBg = Color(0xFFF5F6FA)
private val TkGrey = Color(0xFF6B7280)

/** Staff Talk: talk to the owner, hear the owner, send and receive alerts. Works while the app is logged in. */
@Composable
fun TalkScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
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
        Triple(Walkie.VOICE_MY, "My voice", "Your own voice"),
        Triple(Walkie.VOICE_MALE, "Male", "Deeper man's voice"),
        Triple(Walkie.VOICE_FEMALE, "Female", "Woman's voice")
    )

    Column(Modifier.fillMaxSize().background(TkBg).verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back") }
            Spacer(Modifier.weight(1f))
            Text(if (online) "Connected" else "Connecting…", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                color = if (online) Color(0xFF2F7D55) else TkGrey)
        }
        Text("Staff Talk", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
        Spacer(Modifier.height(10.dp))

        if (!micOk) {
            Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Talking needs the microphone. Tap below and allow it.", color = TkGrey, fontSize = 13.sp)
                    Button(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Allow microphone")
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(12.dp)) {
                Text("VOICE FOR YOUR TALK", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TkGrey)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    voices.forEach { (id, label, sub) ->
                        val selected = voice == id
                        Card(
                            modifier = Modifier.weight(1f).pointerInput(id) {
                                detectTapGestures(onTap = { Walkie.setVoice(id) })
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(containerColor = if (selected) TkPurple else Color.White)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                    color = if (selected) Color.White else TkPurple)
                                Text(sub, fontSize = 9.sp, textAlign = TextAlign.Center,
                                    color = if (selected) Color.White.copy(alpha = 0.9f) else TkGrey)
                            }
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { Walkie.sendAlert(Walkie.OWNER) }, modifier = Modifier.weight(1f)) { Text("Alert owner") }
            OutlinedButton(onClick = { Walkie.replay() }, modifier = Modifier.weight(1f)) { Text("Replay") }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mute incoming", modifier = Modifier.weight(1f))
            Switch(checked = muted, onCheckedChange = { Walkie.setMuted(it) })
        }
        if (lastText.isNotBlank()) Text("Last: $lastText", fontSize = 12.sp, color = TkGrey)
        if (heardFrom.isNotBlank()) Text("$heardFrom is talking…", fontSize = 12.sp, color = TkPurple, fontWeight = FontWeight.Bold)

        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.fillMaxWidth().height(96.dp).background(TkRed, RoundedCornerShape(50))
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
                Text(if (talking) "TALKING…" else "HOLD TO TALK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("To owner", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("Hold the button and speak. Let go to stop.", fontSize = 11.sp, color = TkGrey,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
