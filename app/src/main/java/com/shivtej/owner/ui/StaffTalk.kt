package com.shivtej.owner.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import com.shivtej.owner.App
import com.shivtej.owner.data.StaffE
import com.shivtej.owner.util.Walkie

private val TkRed = Color(0xFFC62828)
private val TkRedDark = Color(0xFFA31C1C)
private val TkPurple = Color(0xFF4A3FC7)
private val TkPurpleSoft = Color(0xFFEEECFF)
private val TkBg = Color(0xFFF5F6FA)
private val TkGrey = Color(0xFF6B7280)
private val TkInk = Color(0xFF1C1F26)

/** The target for one staff phone: its last 10 mobile digits. */
fun staffTarget(mobile: String): String = "m:" + mobile.filter { it.isDigit() }.takeLast(10)

/** A small button that talks while it is held down. */
@Composable
private fun HoldPill(label: String, modifier: Modifier, onStart: () -> Unit, onEnd: () -> Unit) {
    val startNow = rememberUpdatedState(onStart)
    val endNow = rememberUpdatedState(onEnd)
    Box(
        modifier
            .background(TkRed, RoundedCornerShape(16.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    startNow.value()
                    try { tryAwaitRelease() } finally { endNow.value() }
                })
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
    }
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
        Triple(Walkie.VOICE_MY, "My voice", ""),
        Triple(Walkie.VOICE_MALE, "Male", ""),
        Triple(Walkie.VOICE_FEMALE, "Female", "")
    )

    Column(Modifier.fillMaxSize().background(TkBg).verticalScroll(rememberScrollState()).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (online) "● Connected" else "● Connecting…", fontSize = 11.sp, fontWeight = FontWeight.Bold,
                color = if (online) Color(0xFF2F7D55) else TkGrey)
            Spacer(Modifier.weight(1f))
            if (heardFrom.isNotBlank()) Text("$heardFrom is talking…", fontSize = 11.sp, color = TkPurple, fontWeight = FontWeight.Bold)
        }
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

        SmallCard("Staff on duty") {
            val active = staff.filter { it.active }
            if (active.isEmpty()) Text("No active staff.", color = TkGrey, fontSize = 12.sp)
            active.forEachIndexed { i, s: StaffE ->
                if (i > 0) HorizontalDivider(color = Color(0xFFF0F2F6))
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).background(TkPurpleSoft, CircleShape), contentAlignment = Alignment.Center) {
                        Text(s.name.ifBlank { "?" }.take(2).uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = TkPurple)
                    }
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(s.name.ifBlank { s.mobile }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TkInk)
                        Text(s.mobile, fontSize = 10.sp, color = TkGrey)
                    }
                    HoldPill("HOLD", Modifier.width(64.dp).height(28.dp),
                        onStart = { press(staffTarget(s.mobile)) }, onEnd = release)
                }
            }
        }

        SmallCard("Voice for your talk") {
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

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { Walkie.sendAlert(Walkie.ALL) }, modifier = Modifier.weight(1f).height(34.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Alert all", fontSize = 11.sp) }
            OutlinedButton(onClick = { Walkie.replay() }, modifier = Modifier.weight(1f).height(34.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Replay", fontSize = 11.sp) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mute incoming", fontSize = 12.sp, color = TkInk, modifier = Modifier.weight(1f))
            Switch(checked = muted, onCheckedChange = { Walkie.setMuted(it) }, modifier = Modifier.height(24.dp))
        }
        if (lastText.isNotBlank()) Text("Last: $lastText", fontSize = 11.sp, color = TkGrey)

        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().height(60.dp)
                .background(Brush.linearGradient(listOf(TkRed, TkRedDark)), RoundedCornerShape(30.dp))
                .pointerInput(micOk) {
                    detectTapGestures(onPress = {
                        press(Walkie.ALL)
                        try { tryAwaitRelease() } finally { release() }
                    })
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (talking) "TALKING…" else "HOLD TO TALK ALL", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("Hold and speak · release to stop", color = Color.White.copy(alpha = 0.85f), fontSize = 9.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Name ka HOLD sirf us staff se baat karta hai.", fontSize = 10.sp, color = TkGrey,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}
