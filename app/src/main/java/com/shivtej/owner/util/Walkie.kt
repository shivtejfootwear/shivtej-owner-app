package com.shivtej.owner.util

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Base64
import com.shivtej.owner.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Staff Talk (walkie-talkie). Same engine in the owner app and the Managers app (keep both copies identical).
 * Voice goes through Supabase Realtime broadcast (free). Each 200 ms of voice is one message.
 * Identity: "owner" for the owner phone, "m:" + last 10 digits of the mobile for a staff phone.
 * Targets: "all" (every staff phone), "owner", or "m:<mobile>" (one staff phone).
 * The voice mode is applied on the SENDING phone, so listeners hear the chosen voice.
 */
object Walkie {
    const val CHANNEL = "shivtej-walkie"
    const val ALL = "all"
    const val OWNER = "owner"
    const val RATE = 16000
    const val FRAME_BYTES = 6400          // 200 ms of 16-bit mono audio
    const val VOICE_MY = "me"
    const val VOICE_MALE = "male2"        // sample B
    const val VOICE_FEMALE = "female"     // sample C

    val connected = MutableStateFlow(false)
    val talkingNow = MutableStateFlow(false)     // this phone is sending
    val talkingFrom = MutableStateFlow("")       // name of the person talking to this phone ("" = nobody)
    val lastTalkText = MutableStateFlow("")      // "Ganesh · 10:42" for the last talk heard
    val voice = MutableStateFlow(VOICE_MY)
    val muted = MutableStateFlow(false)

    /** One received talk, kept for the last-10 list. */
    class Clip(val id: String, val from: String, val name: String, val time: String, val pcm: ByteArray) {
        val seconds: Double get() = pcm.size / (RATE * 2.0)
    }
    val recent = MutableStateFlow<List<Clip>>(emptyList())
    /** Playback from the list: clip id ("" = nothing), position in seconds, paused. */
    data class PlayState(val id: String = "", val pos: Double = 0.0, val paused: Boolean = false)
    val play = MutableStateFlow(PlayState())
    /** Staff phones seen in the last minute: identity -> name (the owner phone sees the staff and the staff see each other). */
    val seen = MutableStateFlow<Map<String, String>>(emptyMap())
    private val seenAt = HashMap<String, Pair<Long, String>>()
    private var presenceJob: Job? = null
    @Volatile private var clipGen = 0
    @Volatile private var clipOffset = 0
    @Volatile private var clipPaused = false
    @Volatile private var clipSeekReq = false
    @Volatile private var clipCurrent: Clip? = null

    @Volatile private var me = ""
    @Volatile private var myName = ""
    @Volatile private var appCtx: Context? = null
    private var sp: SharedPreferences? = null
    @Volatile private var ws: WebSocket? = null
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refNo = AtomicInteger(1)
    private val connGen = AtomicInteger(0)     // each connection has its own number; old ones are ignored
    private var heartbeat: Job? = null
    private var talkJob: Job? = null
    private val stopFlag = AtomicBoolean(false)
    private val playQueue = LinkedBlockingQueue<ByteArray>()
    private var playerThread: Thread? = null
    @Volatile private var player: AudioTrack? = null
    private var incomingSid = ""
    private var incomingSeq = -1
    private var lastFrom = ""
    private var lastName = ""
    private var incomingBuf = ByteArrayOutputStream()
    private var replayLast = ByteArray(0)
    @Volatile private var lastChunkAt = 0L

    /** Starts (or keeps) the connection. identity: "owner" or "m:<10 digits>". */
    fun start(ctx: Context, identity: String, name: String) {
        val app = ctx.applicationContext
        appCtx = app
        if (sp == null) {
            sp = app.getSharedPreferences("walkie", Context.MODE_PRIVATE)
            voice.value = sp?.getString("voice", VOICE_MY) ?: VOICE_MY
            muted.value = sp?.getBoolean("muted", false) ?: false
        }
        me = identity
        myName = name
        startPlayer()
        if (ws == null) connect()
        presenceJob?.cancel()
        presenceJob = scope.launch {
            while (true) {
                if (me.isNotEmpty()) send(JSONObject().put("kind", "here").put("from", me).put("name", myName).put("to", ALL))
                delay(20_000)
            }
        }
    }

    fun setVoice(v: String) {
        voice.value = v
        sp?.edit()?.putString("voice", v)?.apply()
    }

    fun setMuted(m: Boolean) {
        muted.value = m
        sp?.edit()?.putBoolean("muted", m)?.apply()
    }

    /** Hold to talk: starts sending the mic. Caller checks the RECORD_AUDIO permission first. */
    fun startTalk(to: String) {
        if (talkingNow.value || talkJob?.isActive == true || appCtx == null) return
        stopFlag.set(false)
        talkingNow.value = true
        playQueue.clear()                                  // half duplex: nothing of the old talk plays while this phone talks
        stopClip()
        val sid = "${System.currentTimeMillis()}-$me"
        val mode = voice.value
        talkJob = scope.launch {
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME_BYTES * 2))
                val shifter = if (mode == VOICE_MY) null else PitchShifter(factorOf(mode))
                rec.startRecording()
                val buf = ByteArray(FRAME_BYTES)
                var seq = 0
                while (!stopFlag.get()) {
                    val n = rec.read(buf, 0, FRAME_BYTES)
                    if (n <= 0) break
                    val out = ByteArray(n)
                    for (i in 0 until n / 2) {
                        val lo = buf[2 * i].toInt() and 0xff
                        val hi = buf[2 * i + 1].toInt()
                        var v = ((hi shl 8) or lo).toShort().toInt()
                        if (shifter != null) {
                            val y = shifter.process(v / 32768f)
                            v = (y * 32767f).toInt().coerceIn(-32768, 32767)
                        }
                        out[2 * i] = (v and 0xff).toByte()
                        out[2 * i + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    sendTalk(to, sid, seq++, Base64.encodeToString(out, Base64.NO_WRAP), false)
                }
                sendTalk(to, sid, seq, null, true)
            } catch (e: Exception) {
                // microphone busy or no permission: nothing is sent
            } finally {
                try { rec?.stop() } catch (_: Exception) { }
                try { rec?.release() } catch (_: Exception) { }
                talkingNow.value = false
                talkJob = null
            }
        }
    }

    fun stopTalk() {
        stopFlag.set(true)
    }

    fun sendAlert(to: String) {
        send(JSONObject().put("kind", "alert").put("from", me).put("name", myName).put("to", to))
    }

    /** Plays the last talk heard on this phone again. Only one copy, and never while this phone talks. */
    fun replay() {
        if (replayLast.isNotEmpty() && !talkingNow.value) {
            playQueue.clear()
            playQueue.offer(replayLast)
        }
    }

    fun stop() {
        me = ""                      // a stopped engine does not reconnect
        presenceJob?.cancel()
        stopClip()
        connGen.incrementAndGet()    // the old socket is ignored from now on
        heartbeat?.cancel()
        try { ws?.close(1000, "bye") } catch (_: Exception) { }
        ws = null
        connected.value = false
    }

    // ------------------------------------------------------------ connection

    private fun topic() = "realtime:$CHANNEL"

    private fun connect() {
        val gen = connGen.incrementAndGet()
        val base = BuildConfig.SUPABASE_URL.replace("https://", "wss://")
        val url = "$base/realtime/v1/websocket?apikey=${BuildConfig.SUPABASE_KEY}&vsn=1.0.0"
        val req = Request.Builder().url(url).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (connGen.get() != gen) return
                connected.value = true
                val join = JSONObject()
                    .put("topic", topic())
                    .put("event", "phx_join")
                    .put("payload", JSONObject()
                        .put("config", JSONObject()
                            .put("broadcast", JSONObject().put("self", false).put("ack", false))
                            .put("presence", JSONObject().put("key", "")))
                        .put("access_token", BuildConfig.SUPABASE_KEY))
                    .put("ref", refNo.getAndIncrement().toString())
                webSocket.send(join.toString())
                heartbeat?.cancel()
                heartbeat = scope.launch {
                    while (true) {
                        delay(25_000)
                        try {
                            webSocket.send(JSONObject().put("topic", "phoenix").put("event", "heartbeat")
                                .put("payload", JSONObject()).put("ref", refNo.getAndIncrement().toString()).toString())
                        } catch (_: Exception) { }
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (connGen.get() != gen) return
                onText(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (connGen.get() != gen) return
                dropped()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (connGen.get() != gen) return
                dropped()
            }
        })
    }

    private fun dropped() {
        connected.value = false
        heartbeat?.cancel()
        ws = null
        scope.launch {
            delay(3_000)
            if (ws == null && me.isNotEmpty()) connect()
        }
    }

    private fun send(m: JSONObject) {
        val w = ws ?: return
        val msg = JSONObject()
            .put("topic", topic())
            .put("event", "broadcast")
            .put("payload", JSONObject().put("type", "broadcast").put("event", "walkie").put("payload", m))
            .put("ref", refNo.getAndIncrement().toString())
        w.send(msg.toString())
    }

    private fun sendTalk(to: String, sid: String, seq: Int, data: String?, end: Boolean) {
        val m = JSONObject().put("kind", "talk").put("from", me).put("name", myName)
            .put("to", to).put("sid", sid).put("seq", seq).put("end", end)
        if (data != null) m.put("data", data)
        send(m)
    }

    // ------------------------------------------------------------ receiving

    private fun onText(text: String) {
        val o = try { JSONObject(text) } catch (e: Exception) { return }
        if (o.optString("event") != "broadcast") return
        val p = o.optJSONObject("payload") ?: return
        if (p.optString("event") != "walkie") return
        val m = p.optJSONObject("payload") ?: return
        val from = m.optString("from")
        if (from == me) return
        val to = m.optString("to")
        if (to != ALL && to != me) return
        when (m.optString("kind")) {
            "alert" -> Unit   // alerts are only for managers: the owner's phone never rings for one
            "talk" -> onTalk(m)
            "here" -> onHere(from, m.optString("name"))
        }
    }

    private fun onTalk(m: JSONObject) {
        val sid = m.optString("sid")
        val name = m.optString("name")
        val end = m.optBoolean("end")
        val seq = m.optInt("seq", 0)
        if (sid != incomingSid) {
            // a new talk: keep the previous one for Replay, even if its end message got lost
            if (incomingBuf.size() > 0) { replayLast = incomingBuf.toByteArray(); keepClip(lastFrom, lastName, replayLast) }
            incomingSid = sid
            incomingBuf = ByteArrayOutputStream()
            incomingSeq = -1
        } else if (!end && seq <= incomingSeq) {
            return                                           // the same piece came twice: play it only once
        }
        if (!end) incomingSeq = seq
        lastChunkAt = System.currentTimeMillis()
        talkingFrom.value = name
        lastFrom = m.optString("from")
        lastName = name
        if (end) {
            replayLast = incomingBuf.toByteArray()
            keepClip(lastFrom, name, replayLast)
            incomingBuf = ByteArrayOutputStream()
            incomingSid = ""
            talkingFrom.value = ""
            val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
            lastTalkText.value = "$name · $t"
            return
        }
        val data = m.optString("data")
        if (data.isEmpty()) return
        val pcm = try { Base64.decode(data, Base64.NO_WRAP) } catch (e: Exception) { return }
        incomingBuf.write(pcm)
        if (!muted.value && !talkingNow.value) {
            while (playQueue.size > 25) playQueue.poll()     // keep the delay short if the phone falls behind
            playQueue.offer(pcm)
        }
        scope.launch {
            delay(3_000)
            if (System.currentTimeMillis() - lastChunkAt >= 3_000) talkingFrom.value = ""
        }
    }

    private fun ringAndBuzz(name: String) {
        val ctx = appCtx ?: return
        try {
            RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play()
        } catch (_: Exception) { }
        try {
            val pattern = longArrayOf(0, 400, 200, 400)
            val vib: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vib?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Exception) { }
        lastTalkText.value = "Alert from $name"
    }

    private fun onHere(from: String, name: String) {
        if (!from.startsWith("m:")) return
        val now = System.currentTimeMillis()
        seenAt[from] = now to name
        seenAt.entries.removeAll { now - it.value.first > 60_000 }
        seen.value = seenAt.mapValues { it.value.second }
    }

    private fun keepClip(from: String, name: String, pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val c = Clip(System.nanoTime().toString(), from, name, t, pcm)
        recent.value = (listOf(c) + recent.value).take(10)
    }

    // ------------------------------------------------------------ list player (play, pause, 5 s back and forward)

    /** Plays one clip from the last-10 list, from a position in seconds. Starts a new player; the old one stops. */
    fun playClip(c: Clip, fromSec: Double = 0.0) {
        if (talkingNow.value) return
        val gen = ++clipGen
        clipCurrent = c
        clipPaused = false
        clipSeekReq = false
        clipOffset = (fromSec * RATE * 2).toInt().coerceIn(0, c.pcm.size) and 1.inv()
        play.value = PlayState(c.id, clipOffset / (RATE * 2.0), false)
        Thread {
            try {
                val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(min, FRAME_BYTES * 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                try {
                    track.play()
                    val pcm = c.pcm
                    while (gen == clipGen) {
                        if (clipPaused) { Thread.sleep(100); continue }
                        if (clipSeekReq) {
                            clipSeekReq = false
                            track.pause(); track.flush(); track.play()
                        }
                        val off = clipOffset
                        if (off >= pcm.size) break
                        val n = minOf(FRAME_BYTES / 2, pcm.size - off)
                        track.write(pcm, off, n)
                        clipOffset = off + n
                        if (gen == clipGen) play.value = PlayState(c.id, clipOffset / (RATE * 2.0), false)
                    }
                } finally {
                    try { track.stop() } catch (_: Exception) { }
                    track.release()
                }
            } catch (_: Exception) {
                // the phone could not start the player: nothing to play
            } finally {
                if (gen == clipGen) play.value = PlayState()
            }
        }.apply { isDaemon = true; start() }
    }

    /** Pause or resume the clip that is playing. */
    fun togglePause() {
        if (play.value.id.isEmpty()) return
        clipPaused = !clipPaused
        play.value = play.value.copy(paused = clipPaused)
    }

    /** Moves the clip back (negative) or forward (positive) by some seconds. */
    fun seekClip(deltaSec: Double) {
        val c = clipCurrent ?: return
        if (play.value.id.isEmpty()) return
        clipOffset = (clipOffset + deltaSec * RATE * 2).toInt().coerceIn(0, c.pcm.size) and 1.inv()
        clipSeekReq = true
        play.value = play.value.copy(pos = clipOffset / (RATE * 2.0))
    }

    fun stopClip() {
        clipGen++
        clipCurrent = null
        play.value = PlayState()
    }

    // ------------------------------------------------------------ playback

    private fun startPlayer() {
        if (playerThread != null) return
        playerThread = Thread {
            while (true) {
                val chunk = playQueue.take()
                try {
                    val t = ensurePlayer()
                    t.write(chunk, 0, chunk.size)
                } catch (_: Exception) { }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun ensurePlayer(): AudioTrack {
        player?.let { return it }
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min, RATE))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        player = t
        return t
    }

    private fun factorOf(mode: String): Double = when (mode) {
        VOICE_FEMALE -> 1.15
        VOICE_MALE -> 0.90
        else -> 1.0
    }
}

/**
 * Changes the pitch of a stream without changing its speed (two read heads on a short delay line).
 * factor > 1 = higher voice, factor < 1 = deeper voice.
 */
class PitchShifter(private val factor: Double) {
    private val size = 8192
    private val span = 1536
    private val buf = FloatArray(size)
    private var w = 0
    private var phase = 0.0

    fun process(x: Float): Float {
        buf[w] = x
        val p2 = (phase + 0.5) % 1.0
        val i1 = ((w - (span * phase).toInt()) % size + size) % size
        val i2 = ((w - (span * p2).toInt()) % size + size) % size
        // Hann crossfade (the two gains add up to 1): smoother than the old triangle, less warble
        val g1 = (0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * phase)).toFloat()
        val g2 = (0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * p2)).toFloat()
        val out = buf[i1] * g1 + buf[i2] * g2
        phase = ((phase + (1.0 - factor) / span) % 1.0 + 1.0) % 1.0
        w = (w + 1) % size
        return out
    }
}
