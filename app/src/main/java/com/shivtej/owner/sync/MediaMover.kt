package com.shivtej.owner.sync

import com.shivtej.owner.App
import com.shivtej.owner.data.Product
import com.shivtej.owner.net.Api
import com.shivtej.owner.ui.PhotoCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Moves product photos (and, if chosen, videos) between Backblaze B2 and Supabase Storage.
 * For each file: copy it to the new storage, check the copy, then change the link on THAT product only
 * (server first, then this phone). If any step fails, the old link stays and the photo keeps showing.
 * The file keeps its name, so the website's own fast copy (/p/img/) is still used.
 * Old copies are not deleted.
 */
object MediaMover {
    data class State(
        val running: Boolean = false,
        val paused: Boolean = false,
        val finished: Boolean = false,
        val direction: String = "",
        val total: Int = 0,
        val done: Int = 0,
        val bytes: Long = 0,
        val skipped: List<String> = emptyList(),
        val message: String = "",
        val check: String = ""
    )

    data class Item(val pid: String, val ref: String)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    @Volatile private var pauseAsked = false

    private val B2_NAME = Regex("^products/([A-Za-z0-9_-]{1,64})/[a-f0-9-]{36}\\.(jpg|png|webp|mp4|mov|webm)$")
    private val SUPA_LINK = Regex("^https?://[^/]+/storage/v1/object/public/(product-images|product-videos)/.+")
    private val VIDEO = Regex("\\.(mp4|mov|webm)$", RegexOption.IGNORE_CASE)
    /** Moving to Supabase stops here, so the free 1 GB is never filled. */
    private const val SUPA_STOP_BYTES = 900L * 1024 * 1024

    fun isVideo(ref: String) = VIDEO.containsMatchIn(ref)

    /** Files that can be moved in this direction. */
    fun candidates(products: List<Product>, toSupabase: Boolean, videos: Boolean): List<Item> =
        products.flatMap { p -> (p.allImages + p.videos).map { Item(p.id, it) } }
            .filter { if (toSupabase) B2_NAME.matchEntire(it.ref)?.groupValues?.get(1) == it.pid else SUPA_LINK.containsMatchIn(it.ref) }
            .filter { videos || !isVideo(it.ref) }
            .distinctBy { it.pid + "|" + it.ref }

    fun pause() { pauseAsked = true }

    fun start(app: App, toSupabase: Boolean, videos: Boolean) {
        if (_state.value.running) return
        pauseAsked = false
        _state.value = State(running = true, direction = if (toSupabase) "B2 → Supabase" else "Supabase → B2")
        app.scope.launch(Dispatchers.IO) {
            try { run(app, toSupabase, videos) }
            catch (e: Exception) { _state.value = _state.value.copy(running = false, message = "Stopped: ${e.message}") }
        }
    }

    private class StopAll(msg: String) : Exception(msg)
    private class NoInternet : Exception("no internet")

    private suspend fun run(app: App, toSupabase: Boolean, videos: Boolean) {
        val code = app.prefs.ownerCode
        if (code.isBlank()) { _state.value = State(message = "Owner code is not set on this phone."); return }
        val waiting = app.repo.pendingCount()
        if (waiting > 0) {
            _state.value = State(message = "$waiting changes are still waiting to sync. Let them sync first (internet on), then start again.")
            return
        }
        val products = app.repo.productsNow()
        val names = products.associate { it.id to listOf(it.brand, it.article.ifBlank { it.name }).filter { s -> s.isNotBlank() }.joinToString(" ") }
        val before = products.associate { it.id to (it.allImages.size + it.videos.size) }
        val list = candidates(products, toSupabase, videos)
        var st = State(running = true, direction = if (toSupabase) "B2 → Supabase" else "Supabase → B2", total = list.size)
        _state.value = st
        val skipped = ArrayList<String>()
        var supaUsed = app.prefs.supaFilesBytes.coerceAtLeast(0)
        for (item in list) {
            if (pauseAsked) {
                _state.value = st.copy(running = false, paused = true, skipped = skipped.toList(),
                    message = "Paused. Tap Start to continue. Moved photos are not moved again.")
                return
            }
            try {
                // internet dropped: wait and try the SAME photo again (5 s, 10 s, 20 s, 40 s, 60 s, 60 s)
                // instead of skipping it; still no internet after that -> pause, nothing is skipped
                var b = -1L
                var waitMs = 5_000L
                for (attempt in 0..6) {
                    try { b = moveOne(app, code, item, toSupabase, supaUsed); break }
                    catch (e: java.io.IOException) {
                        if (attempt == 6 || pauseAsked) throw NoInternet()
                        _state.value = st.copy(skipped = skipped.toList(), message = "Internet is off. Waiting to try again…")
                        kotlinx.coroutines.delay(waitMs); waitMs = (waitMs * 2).coerceAtMost(60_000L)
                    }
                }
                if (toSupabase) supaUsed += b
                st = st.copy(done = st.done + 1, bytes = st.bytes + b, message = "")
            } catch (e: NoInternet) {
                if (toSupabase) app.prefs.supaFilesBytes = supaUsed
                _state.value = st.copy(running = false, paused = true, skipped = skipped.toList(),
                    message = "No internet. Paused; tap Continue when the internet is back. Nothing was skipped.")
                return
            } catch (e: StopAll) {
                st = st.copy(message = e.message.orEmpty())
                break
            } catch (e: Exception) {
                skipped += "${names[item.pid] ?: item.pid}: ${e.message ?: "failed"} (old link kept)"
            }
            _state.value = st.copy(skipped = skipped.toList())
        }
        if (toSupabase) app.prefs.supaFilesBytes = supaUsed
        val after = app.repo.productsNow().associate { it.id to (it.allImages.size + it.videos.size) }
        val changed = before.count { (k, v) -> after[k] != null && after[k] != v }
        st = st.copy(running = false, finished = true, skipped = skipped.toList(),
            check = if (changed == 0) "All articles checked: every article has the same photos as before."
                    else "$changed articles show a different number of photos. Open them and check.")
        _state.value = st
    }

    private fun mimeOf(ref: String): String = when (ref.substringAfterLast('.').lowercase()) {
        "png" -> "image/png"; "webp" -> "image/webp"; "mp4" -> "video/mp4"; "mov" -> "video/quicktime"; "webm" -> "video/webm"
        else -> "image/jpeg"
    }

    private fun get(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 60_000
            if (c.responseCode != 200) throw Exception("download failed (code ${c.responseCode})")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    /** True when the file at [url] has exactly [size] bytes. */
    private fun sameSize(url: String, size: Int): Boolean {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "HEAD"; c.connectTimeout = 15_000; c.readTimeout = 30_000
            if (c.responseCode == 200 && c.contentLengthLong >= 0) return c.contentLengthLong == size.toLong()
        } catch (e: Exception) { } finally { c.disconnect() }
        return runCatching { get(url).size == size }.getOrDefault(false)
    }

    private suspend fun moveOne(app: App, code: String, item: Item, toSupabase: Boolean, supaUsed: Long): Long {
        val video = isVideo(item.ref)
        val mime = mimeOf(item.ref)
        // the copy already on this phone is used first (no download); otherwise it is downloaded once
        val bytes = (if (!video) PhotoCache.local(app, item.ref)?.readBytes() else null)
            ?: if (toSupabase) get(Api.productPhotoUrl(item.pid, item.ref)) else get(item.ref)
        if (bytes.isEmpty()) throw Exception("file is empty")
        val newRef = if (toSupabase) {
            if (supaUsed + bytes.size > SUPA_STOP_BYTES) throw StopAll("Supabase is nearly full (900 MB). Stopped here; the rest stay on B2.")
            val bucket = if (video) "product-videos" else "product-images"
            val path = if (video) item.ref.removePrefix("products/") else item.ref   // same file name as on B2
            val url = try {
                Api.uploadFile(bucket, path, bytes, mime)
            } catch (e: Exception) {
                if (e is java.io.IOException) throw e   // internet dropped: the caller waits and tries again
                // a copy saved on an earlier try (then paused) is used if it is complete
                val earlier = Api.publicUrl(bucket, path)
                if (sameSize(earlier, bytes.size)) earlier else throw Exception("copy not accepted by Supabase (${e.message?.take(60)})")
            }
            if (!sameSize(url, bytes.size)) throw Exception("copy check failed")
            url
        } else {
            Api.uploadProductPhoto(code, item.pid, bytes, mime, if (video) "video" else "image")
        }
        val n = try {
            (Api.rpc("owner_replace_media", JSONObject().put("p_code", code).put("p_id", item.pid)
                .put("p_old", item.ref).put("p_new", newRef)) as? Number)?.toInt() ?: 0
        } catch (e: Exception) {
            if (e is java.io.IOException) throw e
            val m = e.message.orEmpty()
            if (m.contains("Could not find the function") || m.contains("schema cache"))
                throw StopAll("SQL update 43 is not run in Supabase yet (owner_update_43_move_media.sql). Nothing was changed.")
            throw e
        }
        if (n == 0) throw Exception("this photo is not on the server copy of the item")
        app.repo.replaceMediaRef(item.pid, item.ref, newRef)
        app.prefs.replaceUploaded(item.ref, newRef)
        if (!video) PhotoCache.put(app, newRef, bytes)
        return bytes.size.toLong()
    }
}
