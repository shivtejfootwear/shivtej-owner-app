package com.shivtej.owner.ui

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
import com.shivtej.owner.App
import com.shivtej.owner.data.StaffE
import com.shivtej.owner.util.Walkie

private val TalkRed = Color(0xFFC62828)
private val TalkRedDark = Color(0xFF8F1B1B)
private val TalkPurple = Color(0xFF4A3FC7)
private val TalkBg = Color(0xFFF5F6FA)
private val TalkGrey = Color(0xFF6B7280)

/** The target for one staff phone: its last 10 mobile digits. */
fun staffTarget(mobile: String): String = "m:" + mobile.filter { it.isDigit() }.takeLast(10)

@Composable
private fun TalkCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = TalkGrey)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

/** A button that talks while it is held down, and stops when it is let go. */
@Composable
private fun HoldButton(
    label: String,
    sub: String,
    color: Color,
    modifier: Modifier,
    onStart: () -> Unit,
    onEnd: () -> Unit
) {
    val startNow = rememberUpdatedState(onStart)
    val endNow = rememberUpdatedState(onEnd)
    Box(
        modifier
            .background(color, RoundedCornerShape(50))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    startNow.value()
                    try { tryAwaitRelease() } finally { endNow.value() }
                })
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(sub, color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
        }
    }
}

@Composable
fun StaffTalkScreen(app: App, nav: com.shivtej.owner.ui.Nav) {
    val ctx = LocalContext.current
    val staff by app.repo.staff.collectAsStateWithLifecycle(emptyList())
    val talking by Walkie.talkingNow.collectAsStateWithLifecycle(false)
    val heardFrom by Walkie.talkingFrom.collectAsStateWithLifecycle("")
    val lastText by Walkie.lastTalkText.collectAsStateWithLifecycle("")
    val online by Walkie.connected.collectAsStateWithLifecycle(false)
    val voice by Walkie.voice.collectAsStateWithLifecycle(Walkie.VOICE_MY)
    val muted by Walkie.muted.collectAsStateWithLifecycle(false)

    var micOk by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var pendingTo by remember { mutableStateOf<String?>(null) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micOk = granted
        val to = pendingTo
        pendingTo = null
        if (granted && to != null) Walkie.startTalk(to)
    }
    // hold a button: check the microphone first, then talk to the chosen target
    val press: (String) -> Unit = { to ->
        if (micOk) Walkie.startTalk(to)
        else { pendingTo = to; askMic.launch(Manifest.permission.RECORD_AUDIO) }
    }
    val release: () -> Unit = { Walkie.stopTalk() }

    val voices = listOf(
        Triple(Walkie.VOICE_MY, "My voice", "Your own voice"),
        Triple(Walkie.VOICE_MALE, "Male", "Deeper man's voice"),
        Triple(Walkie.VOICE_FEMALE, "Female", "Woman's voice")
    )

    Column(Modifier.fillMaxSize().background(TalkBg).verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text(if (online) "Connected" else "Connecting…", fontSize = 12.sp,
            color = if (online) Color(0xFF2F7D55) else TalkGrey, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))

        if (!micOk) {
            TalkCard("Microphone") {
                Text("Talking needs the microphone. Tap below and allow it.", color = TalkGrey, fontSize = 13.sp)
                Button(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Allow microphone")
                }
            }
        }

        TalkCard("Staff on duty") {
            val active = staff.filter { it.active }
            if (active.isEmpty()) Text("No active staff.", color = TalkGrey)
            active.forEach { s: StaffE ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name.ifBlank { s.mobile }, fontWeight = FontWeight.SemiBold)
                        Text(s.mobile, fontSize = 12.sp, color = TalkGrey)
                    }
                    HoldButton(
                        label = "HOLD", sub = "only ${s.name.ifBlank { "this person" }}",
                        color = TalkRed, modifier = Modifier.width(150.dp).height(52.dp),
                        onStart = { press(staffTarget(s.mobile)) }, onEnd = release
                    )
                }
                HorizontalDividerLine()
            }
        }

        TalkCard("Voice for your talk") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                voices.forEach { (id, label, sub) ->
                    val selected = voice == id
                    Card(
                        modifier = Modifier.weight(1f).pointerInput(id) {
                            detectTapGestures(onTap = { Walkie.setVoice(id) })
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = if (selected) TalkPurple else Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 0.dp else 1.dp)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(label, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                color = if (selected) Color.White else TalkPurple)
                            Text(sub, fontSize = 9.sp, textAlign = TextAlign.Center,
                                color = if (selected) Color.White.copy(alpha = 0.9f) else TalkGrey)
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { Walkie.sendAlert(Walkie.ALL) }, modifier = Modifier.weight(1f)) { Text("Alert all") }
            OutlinedButton(onClick = { Walkie.replay() }, modifier = Modifier.weight(1f)) { Text("Replay") }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mute incoming", modifier = Modifier.weight(1f))
            Switch(checked = muted, onCheckedChange = { Walkie.setMuted(it) })
        }
        if (lastText.isNotBlank()) Text("Last: $lastText", fontSize = 12.sp, color = TalkGrey)
        if (heardFrom.isNotBlank()) Text("$heardFrom is talking…", fontSize = 12.sp, color = TalkPurple, fontWeight = FontWeight.Bold)

        Spacer(Modifier.height(12.dp))
        HoldButton(
            label = if (talking) "TALKING…" else "HOLD TO TALK ALL",
            sub = "All staff phones",
            color = TalkRed, modifier = Modifier.fillMaxWidth().height(96.dp),
            onStart = { press(Walkie.ALL) }, onEnd = release
        )
        Spacer(Modifier.height(10.dp))
        Text("Hold a button and speak. Let go to stop.", fontSize = 11.sp, color = TalkGrey, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun HorizontalDividerLine() {
    HorizontalDivider(color = Color(0xFFEEF0F5))
}
