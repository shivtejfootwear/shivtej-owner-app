package com.shivtej.owner.ui

import android.content.Context
import com.shivtej.owner.data.Product
import com.shivtej.owner.data.titleOf
import com.shivtej.owner.net.Api
import com.shivtej.owner.net.ApiError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Product photos kept on the phone. Each photo is downloaded once, as soon as it is in the product list
 * (on start, after every sync, and when a new photo is uploaded), so the screens show it at once.
 * A photo name never changes (each upload gets a new name), so a saved photo is never stale.
 * Photos are taken from the website copy first (free), and from Backblaze only when the website does not have them.
 * They stay on the phone across app updates, so the catalog and the AI assistant show them without internet.
 * A photo that cannot be downloaded is listed with the reason, and is tried again only with "Try again".
 */
object PhotoCache {
    /** A photo that is not on the phone: its file name, the item it belongs to, and why it failed. */
    data class PhotoFail(val name: String, val item: String, val reason: String)

    /** What the dashboard button and its dialog show. percent is 0..100. */
    data class PhotoState(val total: Int, val saved: Int, val downloading: Boolean, val percent: Int, val fails: List<PhotoFail>) {
        val missing: Int get() = (total - saved).coerceAtLeast(0)
    }

    private val _state = MutableStateFlow(PhotoState(0, 0, false, 100, emptyList()))
    val state: StateFlow<PhotoState> = _state

    // Only one photo is downloaded at a time. A second request for the same photo waits, then finds it saved.
    private val gate = Mutex()
    private val reasons = LinkedHashMap<String, String>()   // photos that failed in this run, with the reason
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>() // when each failed photo was last tried
    // A failed photo is asked for again only after 6 hours (or with "Try again"), because every try is a
    // Backblaze download and the free daily download cap is small. It was 10 minutes, which used the cap on broken photos.
    private const val RETRY_AFTER = 6 * 60 * 60_000L
    private val IMAGE_NAME = Regex("\\.(jpg|jpeg|png|webp)$", RegexOption.IGNORE_CASE)

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "photos").apply { mkdirs() }
    private fun fileOf(ctx: Context, name: String) = File(dir(ctx), keyOf(name).replace(Regex("[^A-Za-z0-9._-]"), "_"))

    // A photo moved to Supabase is a public link ".../product-images/products/<id>/<file>". It keeps its
    // "products/<id>/<file>" name here, so the copy already on the phone (and the website copy) is still used.
    private val SUPA_PHOTO = Regex("^https?://[^/]+/storage/v1/object/public/product-images/(products/[A-Za-z0-9_-]+/[^/?#]+)$")
    private val direct = java.util.concurrent.ConcurrentHashMap<String, String>()   // "products/..." name -> public link
    /** The "products/..." name of a photo moved to Supabase; any other value is returned as it is. */
    fun keyOf(src: String): String = SUPA_PHOTO.find(src)?.groupValues?.get(1)?.also { direct[it] = src } ?: src
    /** A product photo kept by this cache: a B2 name or a photo moved to Supabase. */
    fun isProductPhoto(src: String?): Boolean = src != null && (src.startsWith("products/") || SUPA_PHOTO.containsMatchIn(src))
    /** Saves bytes that are already in hand (a moved photo) under a name, so it is not downloaded again. */
    fun put(ctx: Context, name: String, bytes: ByteArray) {
        runCatching { val f = fileOf(ctx, name); if (!f.isFile) f.writeBytes(bytes) }
    }

    /** The saved photo for a "products/..." name, or null when it is not on the phone yet. */
    fun local(ctx: Context, name: String): File? = fileOf(ctx, name).takeIf { it.isFile && it.length() > 0 }

    /**
     * The saved photo; if it is not on the phone yet it is downloaded once now and then shown from the phone.
     * Screens use this instead of a second, separate download of the same photo (each download counts on the
     * free Backblaze daily cap). Returns null for a video name or a photo that failed in the last 6 hours.
     */
    suspend fun localOrFetch(ctx: Context, src: String): File? {
        val name = keyOf(src)
        local(ctx, name)?.let { return it }
        if (!IMAGE_NAME.containsMatchIn(name)) return null
        val last = failedAt[name]
        if (last != null && System.currentTimeMillis() - last < RETRY_AFTER) return null
        if (fetch(ctx, name) != null) failedAt[name] = System.currentTimeMillis()
        return local(ctx, name)
    }

    private class Try(val reason: String?, val temporary: Boolean, val waitMs: Long = 0)

    /**
     * Downloads one photo. Returns null when it is saved on the phone, otherwise the reason it could not be saved.
     * A temporary error (server busy 503, too many requests 429, network dropped) is tried again up to [retries] times,
     * waiting 2 s, then 4 s (or the Retry-After time the server gives, up to 30 s).
     */
    suspend fun fetch(ctx: Context, name: String, retries: Int = 0): String? = gate.withLock {
        if (local(ctx, name) != null) return@withLock null
        var wait = 2000L
        var left = retries
        var last = fetchOnce(ctx, name)
        while (last.reason != null && last.temporary && left > 0) {
            kotlinx.coroutines.delay(maxOf(wait, last.waitMs))
            wait *= 2
            left--
            last = fetchOnce(ctx, name)
        }
        last.reason
    }

    // The website keeps a free copy of each product's main photo and the first photo of each colour
    // (refreshed every morning). Those are taken from there, so they never count on the Backblaze download cap.
    private const val WEBSITE_PHOTOS = "https://shivtejfootwear.com/p/img/"

    /** Saves the photo from the website copy. Returns false when the website does not have it (then Backblaze is used, once). */
    private fun fromWebsite(ctx: Context, name: String): Boolean {
        if (!IMAGE_NAME.containsMatchIn(name)) return false
        val base = name.substringAfterLast('/')
        return try {
            val conn = URL(WEBSITE_PHOTOS + android.net.Uri.encode(base)).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                if (conn.responseCode != 200) return false
                val f = fileOf(ctx, name)
                val tmp = File(f.parentFile, f.name + ".web")
                tmp.outputStream().use { out -> conn.inputStream.use { it.copyTo(out) } }
                if (tmp.length() == 0L) { tmp.delete(); return false }
                tmp.renameTo(f)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun fetchOnce(ctx: Context, name: String): Try = withContext(Dispatchers.IO) {
        if (local(ctx, name) != null) return@withContext Try(null, false)
        if (fromWebsite(ctx, name)) return@withContext Try(null, false)
        val pid = name.split("/").getOrNull(1) ?: return@withContext Try("File name is wrong", false)
        try {
            val url = direct[name] ?: try {
                Api.productPhotoUrl(pid, name)
            } catch (e: Exception) {
                val st = (e as? ApiError)?.status ?: 0
                return@withContext when (st) {
                    404 -> Try("On the server this photo is not linked to this product", false)
                    400 -> Try("Server did not accept the file name", false)
                    0 -> Try("Internet or server problem", true)
                    else -> Try("Server gave no link (code $st)", st >= 500)
                }
            }
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                val f = fileOf(ctx, name)
                val tmp = File(f.parentFile, f.name + ".part")
                // Resume: a slow link keeps what was already received, the next try asks only for the rest.
                val have = if (tmp.isFile) tmp.length() else 0L
                if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
                val code = conn.responseCode
                if (code == 416) { tmp.delete(); return@withContext Try("Photos are starting again", true) }
                if (code != 200 && code != 206) {
                    val ra = (conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull() ?: 0L) * 1000L
                    return@withContext Try("Photo did not come from storage (code $code)", code == 429 || code >= 500, ra.coerceAtMost(30_000L))
                }
                val appendMode = code == 206          // server sent only the rest
                // A very slow link must not keep the whole queue waiting: after 60 s this try stops,
                // what arrived stays in the .part file, and the next try continues from there.
                val deadline = System.currentTimeMillis() + 60_000L
                java.io.FileOutputStream(tmp, appendMode).use { out ->
                    conn.inputStream.use { inp ->
                        val buf = ByteArray(8192)
                        while (true) {
                            if (System.currentTimeMillis() > deadline) return@withContext Try("Network is very slow, photo is half saved", false)
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (tmp.length() == 0L) { tmp.delete(); return@withContext Try("File came empty", true) }
                tmp.renameTo(f)
                Try(null, false)
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Try("Network broke (${e.javaClass.simpleName})", true)
        }
    }

    /**
     * Downloads every product photo that is not on the phone yet.
     * retry = true tries again the photos that failed before; otherwise they are not asked for again on every change.
     */
    suspend fun syncAll(ctx: Context, products: List<Product>, retry: Boolean = false) {
        if (retry) { reasons.clear(); failedAt.clear() }
        val item = LinkedHashMap<String, String>()
        products.forEach { p ->
            val t = titleOf(p.brand, p.article, p.name)
            p.allImages.forEach { if (isProductPhoto(it)) item.putIfAbsent(keyOf(it), t) }
        }
        val names = item.keys.toList()
        val total = names.size
        var saved = names.count { local(ctx, it) != null }

        fun publish(downloading: Boolean) {
            val pct = if (total == 0) 100 else saved * 100 / total
            val fails = reasons.entries
                .filter { item.containsKey(it.key) && local(ctx, it.key) == null }
                .map { PhotoFail(it.key, item[it.key].orEmpty(), it.value) }
            _state.value = PhotoState(total, saved, downloading, pct, fails)
        }

        publish(true)
        var lastPct = if (total == 0) 100 else saved * 100 / total
        val later = ArrayList<String>()
        fun done(n: String, r: String?) {
            if (r == null) { saved++; reasons.remove(n); failedAt.remove(n) }
            else { reasons[n] = r; failedAt[n] = System.currentTimeMillis() }
        }
        // Pass 1: every missing photo, once. Failed ones wait for pass 2.
        for (n in names) {
            if (local(ctx, n) != null) continue
            val last = failedAt[n]
            if (last != null && System.currentTimeMillis() - last < RETRY_AFTER) continue   // tried recently
            val r = fetch(ctx, n, retries = 0)
            if (r != null) later.add(n)
            done(n, r)
            val pct = saved * 100 / total
            if (pct != lastPct || r != null) { lastPct = pct; publish(true) }   // a few updates only, so the screen does not lag
        }
        // Pass 2: the failed ones, with a couple of quick retries each.
        for (n in later) {
            if (local(ctx, n) != null) continue
            done(n, fetch(ctx, n, retries = 4))
            publish(true)
        }
        publish(false)
    }
}
