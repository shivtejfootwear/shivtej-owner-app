@file:OptIn(ExperimentalMaterial3Api::class)

package com.shivtej.owner.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shivtej.owner.App
import com.shivtej.owner.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ================================================================== CHATBOT (Instagram and WhatsApp)
// The bot runs on the server (see supabase/functions/bot-*). These screens only read and change its settings
// and show its log. Every change goes through the owner code check on the server.

private val BotGreen = Color(0xFF2E7D32)
private val BotAmber = Color(0xFFB26A00)
private val BotRed = Color(0xFFC62828)
private val BotGrey = Color(0xFF616161)

private suspend fun botCall(app: App, fn: String, extra: JSONObject = JSONObject()): Any? =
    withContext(Dispatchers.IO) { Api.rpc(fn, extra.put("p_code", app.prefs.ownerCode)) }

private fun botErr(e: Exception): String {
    val m = e.message.orEmpty()
    return when {
        m.contains("INVALID_OWNER_CODE") -> "Owner code is wrong. Check it in Settings."
        m.contains("BAD_SETTINGS") -> "This setting could not be saved."
        else -> m.ifBlank { "Could not connect. Check internet and try again." }
    }
}

/** Settings and status from the server: JSON {settings, status}. */
private suspend fun loadBot(app: App): JSONObject = (botCall(app, "owner_bot_get") as? JSONObject) ?: JSONObject()

/** Saves one top-level part of the settings ("ig", "wa" or "ai_on"). Returns an error text, or "" when saved. */
private suspend fun saveBot(app: App, key: String, value: Any): String = try {
    botCall(app, "owner_bot_set", JSONObject().put("p", JSONObject().put(key, value)))
    ""
} catch (e: Exception) {
    botErr(e)
}

/** Shows an ISO time from the server in the phone's time zone. */
private fun fmtIso(iso: String): String {
    if (iso.length < 19) return ""
    return try {
        val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ENGLISH).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val d: Date = utc.parse(iso.substring(0, 19)) ?: return ""
        SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH).format(d)
    } catch (_: Exception) {
        ""
    }
}

@Composable
private fun BotCard(content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(14.dp), content = content)
    }
}

@Composable
private fun BotSectionTitle(text: String) {
    Text(
        text.uppercase(),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp)
    )
}

@Composable
private fun BotStatus(text: String, color: Color) {
    Surface(color = color.copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
private fun BotSwitch(title: String, sub: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun <T> BotChoice(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onPick: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = { onPick(value) },
                enabled = enabled,
                label = { Text(label, fontSize = 12.sp) }
            )
        }
    }
}

@Composable
private fun MenuTile(icon: ImageVector, title: String, sub: String, badge: String, badgeColor: Color, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (badge.isNotBlank()) BotStatus(badge, badgeColor)
            Icon(Icons.Filled.ChevronRight, contentDescription = null)
        }
    }
}

private val TIMES = listOf("09:00", "10:00", "12:00", "18:00", "20:00")

// ------------------------------------------------------------------ menu
/** Chatbot: the menu with one tile for Instagram, one for WhatsApp, and the activity log. */
@Composable
fun ChatbotMenuScreen(app: App, nav: Nav) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(JSONObject()) }
    var ai by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            val b = loadBot(app)
            status = b.optJSONObject("status") ?: JSONObject()
            ai = b.optJSONObject("settings")?.optBoolean("ai_on") == true
        } catch (e: Exception) {
            error = botErr(e)
        }
        loaded = true
    }

    val ig = status.optJSONObject("ig") ?: JSONObject()
    val wa = status.optJSONObject("wa") ?: JSONObject()
    val igBadge = when {
        ig.has("token_ok") && !ig.optBoolean("token_ok") -> "Token problem" to BotRed
        ig.optBoolean("connected") -> "Connected" to BotGreen
        else -> "Not connected" to BotGrey
    }
    val waBadge = if (wa.optBoolean("connected")) "Connected" to BotGreen else "Not connected" to BotGrey

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text("Chatbot", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "Instagram and WhatsApp each have their own settings and their own log. Prices and stock always come from the shop data.",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
        )
        if (error.isNotBlank()) Text(error, color = BotRed, fontSize = 12.sp)

        MenuTile(
            icon = Icons.Filled.PhotoCamera,
            title = "Instagram",
            sub = "Daily product post, story and DM replies",
            badge = if (loaded) igBadge.first else "",
            badgeColor = igBadge.second,
            onClick = { nav.go(Route.BotInstagram) }
        )
        MenuTile(
            icon = Icons.AutoMirrored.Filled.Chat,
            title = "WhatsApp",
            sub = "Customer replies, after the business number is connected",
            badge = if (loaded) waBadge.first else "",
            badgeColor = waBadge.second,
            onClick = { nav.go(Route.BotWhatsApp) }
        )
        MenuTile(
            icon = Icons.Filled.History,
            title = "Bot activity",
            sub = "Every action with time and result. Nothing is deleted.",
            badge = "",
            badgeColor = BotGrey,
            onClick = { nav.go(Route.BotActivity) }
        )

        BotSectionTitle("Smart replies")
        BotCard {
            BotSwitch(
                title = "AI for questions the rules do not know",
                sub = "Uses a free AI key you add on the server. Prices and stock never come from AI.",
                checked = ai,
                enabled = loaded
            ) { on ->
                ai = on
                scope.launch {
                    val err = saveBot(app, "ai_on", on)
                    if (err.isNotBlank()) { error = err; ai = !on }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Instagram
@Composable
fun InstagramBotScreen(app: App) {
    val scope = rememberCoroutineScope()
    var ig by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf(JSONObject()) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            val b = loadBot(app)
            ig = b.optJSONObject("settings")?.optJSONObject("ig") ?: JSONObject()
            status = b.optJSONObject("status") ?: JSONObject()
        } catch (e: Exception) {
            error = botErr(e)
        }
    }

    // Changes the value on screen at once, then saves the whole Instagram block on the server.
    fun change(key: String, value: Any) {
        val cur = ig ?: return
        val next = JSONObject(cur.toString()).put(key, value)
        ig = next
        scope.launch {
            val err = saveBot(app, "ig", JSONObject(next.toString()))
            error = err
        }
    }

    val cfg = ig
    val st = status.optJSONObject("ig") ?: JSONObject()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (error.isNotBlank()) Text(error, color = BotRed, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        if (cfg == null) {
            Text("Loading...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        BotCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PhotoCamera, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text("Instagram account", fontWeight = FontWeight.Bold)
                    Text("Shivtej Footwear (Business)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val tokenBad = st.has("token_ok") && !st.optBoolean("token_ok")
                when {
                    tokenBad -> BotStatus("Token problem", BotRed)
                    st.optBoolean("connected") -> BotStatus("Connected", BotGreen)
                    else -> BotStatus("Not connected", BotGrey)
                }
            }
            if (st.has("token_ok") && !st.optBoolean("token_ok")) {
                Text(
                    "The Instagram token has expired or was revoked. Posts and replies stop until a new token is saved on the server (IG_ACCESS_TOKEN).",
                    fontSize = 12.sp,
                    color = BotRed,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            val lastPost = fmtIso(st.optString("last_post_at"))
            val lastReply = fmtIso(st.optString("last_reply_at"))
            Text(
                "Last post: ${lastPost.ifBlank { "none yet" }}   ·   Last reply: ${lastReply.ifBlank { "none yet" }}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        BotSectionTitle("Posting")
        BotCard {
            BotSwitch(
                "Daily product post",
                "One photo a day from the website: a random product with stock",
                cfg.optBoolean("post_on")
            ) { change("post_on", it) }
            Text("Post time", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            BotChoice(TIMES.map { it to it }, cfg.optString("post_time", "10:00"), enabled = cfg.optBoolean("post_on")) {
                change("post_time", it)
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            BotSwitch(
                "Story post",
                "Same day, 3 hours after the post time. Photo only: Instagram stories cannot carry a clickable link here.",
                cfg.optBoolean("story_on")
            ) { change("story_on", it) }
        }

        BotSectionTitle("Replies to direct messages and story replies")
        BotCard {
            BotSwitch(
                "Auto reply",
                "Answers within 24 hours of the customer's last message. Turn this off to stop all replies.",
                cfg.optBoolean("dm_on")
            ) { change("dm_on", it) }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            BotSwitch(
                "Price and stock questions",
                "Article number in the message gives its price and sizes in stock",
                cfg.optBoolean("price_on")
            ) { change("price_on", it) }
            BotSwitch(
                "Website link questions",
                "Sends the shop website link",
                cfg.optBoolean("link_on")
            ) { change("link_on", it) }
            BotSwitch(
                "Unknown questions",
                "Sends a holding reply and puts the question in Bot activity as Needs you",
                cfg.optBoolean("unknown_on")
            ) { change("unknown_on", it) }
            Text("Reply language", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
            BotChoice(
                listOf("match" to "Match customer", "en" to "English", "hi" to "Hinglish"),
                cfg.optString("lang", "match")
            ) { change("lang", it) }
            Text(
                "Match customer: the bot answers in the same mix of Hindi and English the customer uses.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ WhatsApp
@Composable
fun WhatsAppBotScreen(app: App) {
    val scope = rememberCoroutineScope()
    var wa by remember { mutableStateOf<JSONObject?>(null) }
    var status by remember { mutableStateOf(JSONObject()) }
    var error by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            val b = loadBot(app)
            wa = b.optJSONObject("settings")?.optJSONObject("wa") ?: JSONObject()
            status = b.optJSONObject("status") ?: JSONObject()
        } catch (e: Exception) {
            error = botErr(e)
        }
    }

    fun change(key: String, value: Any) {
        val cur = wa ?: return
        val next = JSONObject(cur.toString()).put(key, value)
        wa = next
        scope.launch {
            error = saveBot(app, "wa", JSONObject(next.toString()))
        }
    }

    val cfg = wa
    val st = status.optJSONObject("wa") ?: JSONObject()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (error.isNotBlank()) Text(error, color = BotRed, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        if (cfg == null) {
            Text("Loading...", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        BotCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text("WhatsApp business number", fontWeight = FontWeight.Bold)
                    Text("Not connected until the number is set up on the server", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when {
                    st.has("token_ok") && !st.optBoolean("token_ok") -> BotStatus("Token problem", BotRed)
                    st.optBoolean("connected") -> BotStatus("Connected", BotGreen)
                    else -> BotStatus("Not connected", BotGrey)
                }
            }
            Text(
                "Needs a new business number that is not used in the WhatsApp app. Meta charges for customer messages after the first 1,000 a month (from 1 October 2026). WhatsApp Status posting is not available through the API.",
                fontSize = 12.sp,
                color = BotAmber,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        BotSectionTitle("Replies")
        BotCard {
            BotSwitch(
                "WhatsApp chatbot",
                "Turns WhatsApp replies on or off",
                cfg.optBoolean("enabled")
            ) { change("enabled", it) }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            BotSwitch("Auto reply", "Answers within 24 hours of the customer's message", cfg.optBoolean("dm_on")) { change("dm_on", it) }
            BotSwitch("Price and stock questions", "Article number in the message gives its price and sizes in stock", cfg.optBoolean("price_on")) { change("price_on", it) }
            BotSwitch("Website link questions", "Sends the shop website link", cfg.optBoolean("link_on")) { change("link_on", it) }
            BotSwitch("Unknown questions", "Sends a holding reply and puts the question in Bot activity as Needs you", cfg.optBoolean("unknown_on")) { change("unknown_on", it) }
            Text("Reply language", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
            BotChoice(
                listOf("match" to "Match customer", "en" to "English", "hi" to "Hinglish"),
                cfg.optString("lang", "match")
            ) { change("lang", it) }
        }
    }
}

// ------------------------------------------------------------------ activity log
private fun windowStartMs(): Long {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    c.add(Calendar.DAY_OF_YEAR, -6)   // the last 7 days, today included
    return c.timeInMillis
}

private fun isoUtc(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ENGLISH).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

/** Bot activity: every action of Instagram and WhatsApp, newest first, last 7 days. Read only. */
@Composable
fun BotActivityScreen(app: App) {
    var filter by remember { mutableStateOf("all") }
    var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        try {
            val arr = botCall(app, "owner_bot_log", JSONObject().put("p_since", isoUtc(windowStartMs()))) as? JSONArray
            val list = ArrayList<JSONObject>()
            if (arr != null) for (i in 0 until arr.length()) list.add(arr.getJSONObject(i))
            rows = list
            error = ""
        } catch (e: Exception) {
            error = botErr(e)
        }
        loaded = true
    }

    val needs = rows.count { it.optString("result") == "needs_you" }
    val shown = rows.filter {
        when (filter) {
            "instagram" -> it.optString("platform") == "instagram"
            "whatsapp" -> it.optString("platform") == "whatsapp"
            "needs" -> it.optString("result") == "needs_you"
            else -> true
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            listOf("all" to "All", "instagram" to "Instagram", "whatsapp" to "WhatsApp", "needs" to "Needs you ($needs)").forEach { (k, label) ->
                FilterChip(
                    selected = filter == k,
                    onClick = { filter = k },
                    label = { Text(label, fontSize = 12.sp) },
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
            IconButton(onClick = { reload++ }) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        }
        if (error.isNotBlank()) Text(error, color = BotRed, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))

        if (loaded && shown.isEmpty()) {
            Text(
                if (rows.isEmpty()) "No bot activity in the last 7 days yet." else "Nothing in this filter.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp)
            )
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(shown) { r -> BotActivityRow(r) }
        }
    }
}

@Composable
private fun BotActivityRow(r: JSONObject) {
    val (label, color) = when (r.optString("result")) {
        "ok" -> "Done" to BotGreen
        "needs_you" -> "Needs you" to BotAmber
        "failed" -> "Failed" to BotRed
        "throttled" -> "Paused" to BotGrey
        else -> r.optString("result") to BotGrey
    }
    val platform = when (r.optString("platform")) {
        "instagram" -> "Instagram"
        "whatsapp" -> "WhatsApp"
        else -> "System"
    }
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fmtIso(r.optString("at")), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text(platform, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
                BotStatus(label, color)
            }
            Text(r.optString("title"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            val detail = r.optString("detail")
            if (detail.isNotBlank()) {
                Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
