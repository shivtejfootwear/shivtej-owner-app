package com.shivtej.staff

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/*
 * The catalog is kept on the phone, with every product photo downloaded once.
 *  - The app opens straight to the saved catalog and saved photos (no waiting, works without internet).
 *  - New products and new photos come in by themselves: every minute while the app is open,
 *    and about every 15 minutes in the background (Android's shortest background interval).
 *  - A photo is downloaded only once. A photo name never changes (each upload gets a new name),
 *    so a saved photo is never stale. Photos no longer in the catalog are removed from the phone.
 *  - On logout (or when the owner closes the access) the saved catalog and photos are deleted.
 */
object Offline {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val lock = Mutex()
    private val failedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val RETRY_AFTER = 6 * 60 * 60_000L
    private val _photos = MutableStateFlow(0)
    /** Goes up each time a new photo is saved, so the screen shows it without a refresh. */
    val photosVersion: StateFlow<Int> = _photos

    private fun catalogFile(ctx: Context) = File(ctx.applicationContext.filesDir, "catalog.json")
    private fun photoDir(ctx: Context) = File(ctx.applicationContext.filesDir, "photos").apply { mkdirs() }
    private fun localName(name: String) = name.replace(Regex("[^A-Za-z0-9._-]"), "_")

    /** The saved photo for a "products/..." name, or null when it is not downloaded yet. */
    fun photoFile(ctx: Context, name: String): File? =
        File(photoDir(ctx), localName(name)).takeIf { it.isFile && it.length() > 0 }

    private fun loadCatalogJson(ctx: Context): JSONArray? = runCatching {
        val f = catalogFile(ctx)
        if (!f.isFile) null else JSONArray(f.readText())
    }.getOrNull()

    fun loadCatalog(ctx: Context): List<SProduct>? = loadCatalogJson(ctx)?.let { runCatching { parseCatalog(it) }.getOrNull() }

    private fun saveCatalog(ctx: Context, a: JSONArray) {
        val f = catalogFile(ctx)
        val tmp = File(f.parentFile, "catalog.json.tmp")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Gets the catalog changes from the server and saves them on the phone. Throws NotAllowed when the access is closed.
     *  The first time (nothing saved yet) the whole catalog comes. After that only the products that changed since
     *  the last update come, and the products that left the catalog are removed (by id). Nothing else is downloaded. */
    // One refresh at a time: the catalog screen (every minute), Make Bill and the background job can ask together.
    // The saved catalog and the saved time must be written as one step, or a change could be skipped.
    private val refreshLock = Mutex()

    suspend fun refresh(ctx: Context, token: String, device: String): List<SProduct> = withContext(Dispatchers.IO) { refreshLock.withLock {
        val prefs = ctx.getSharedPreferences("catalog_sync", Context.MODE_PRIVATE)
        val since = prefs.getString("since", null)
        val saved = loadCatalogJson(ctx)
        val res = Api.catalogChanges(token, device, if (saved != null) since else null)
        val now = res.getString("now")
        val changed = res.optJSONArray("products") ?: JSONArray()
        val merged: JSONArray = if (saved == null || since == null) changed else {
            val byId = LinkedHashMap<String, JSONObject>()
            for (i in 0 until saved.length()) saved.optJSONObject(i)?.let { byId[it.optString("id")] = it }
            for (i in 0 until changed.length()) changed.optJSONObject(i)?.let { byId[it.optString("id")] = it }
            val removed = res.optJSONArray("removed") ?: JSONArray()
            for (i in 0 until removed.length()) byId.remove(removed.optString(i))
            JSONArray(byId.values.toList())
        }
        saveCatalog(ctx, merged)
        prefs.edit().putString("since", now).apply()
        parseCatalog(merged)
    } }

    // A photo moved to Supabase is a public link ".../product-images/products/<id>/<file>". It keeps its
    // "products/<id>/<file>" name on the phone, so the copy already saved here is still used.
    private val SUPA_PHOTO = Regex("^https?://[^/]+/storage/v1/object/public/product-images/(products/[A-Za-z0-9_-]+/[^/?#]+)$")
    private val direct = java.util.concurrent.ConcurrentHashMap<String, String>()   // name -> public link
    /** The "products/..." name of a photo moved to Supabase; any other value is returned as it is. */
    fun keyOf(src: String): String = SUPA_PHOTO.find(src)?.groupValues?.get(1)?.also { direct[it] = src } ?: src
    fun isMovedPhoto(src: String): Boolean = SUPA_PHOTO.containsMatchIn(src)

    private fun photoNames(products: List<SProduct>): List<Pair<String, String>> =
        products.flatMap { p -> (p.images + p.colours.flatMap { it.images }).map { p.id to keyOf(it) } }
            .filter { it.second.startsWith("products/") }
            .distinctBy { it.second }

    /** Downloads the photos that are not on the phone yet, and removes photos no longer in the catalog. */
    suspend fun syncPhotos(ctx: Context, products: List<SProduct>) = withContext(Dispatchers.IO) {
        if (!lock.tryLock()) return@withContext // a sync is already running
        try {
            val wanted = photoNames(products)
            val keep = wanted.map { localName(it.second) }.toSet()
            photoDir(ctx).listFiles()?.forEach { if (it.name !in keep) it.delete() }
            val now = System.currentTimeMillis()
            for ((pid, name) in wanted) {
                if (photoFile(ctx, name) != null) continue
                // a photo that failed is asked for again only after 6 hours: every try is a Backblaze download,
                // and this runs every minute, which used up the free daily download cap on broken photos
                val last = failedAt[name]
                if (last != null && now - last < RETRY_AFTER) continue
                if (download(ctx, pid, name)) { failedAt.remove(name); _photos.value = _photos.value + 1 }
                else failedAt[name] = System.currentTimeMillis()
            }
        } finally {
            lock.unlock()
        }
    }

    // Free copy of each product's main photo and first photo of each colour on the website (refreshed every morning).
    private const val WEBSITE_PHOTOS = "https://shivtejfootwear.com/p/img/"

    /** Saves a photo from the website copy; Backblaze is used only when the website does not have it. */
    private fun download(ctx: Context, pid: String, name: String): Boolean {
        if (save(ctx, name, WEBSITE_PHOTOS + android.net.Uri.encode(name.substringAfterLast('/')))) return true
        direct[name]?.let { return save(ctx, name, it) }   // moved to Supabase: a public link, no signed link needed
        val url = Api.photoUrl(pid, name) ?: return false
        return save(ctx, name, url)
    }

    private fun save(ctx: Context, name: String, url: String): Boolean = runCatching {
        http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
            if (!r.isSuccessful) return false
            val body = r.body ?: return false
            val out = File(photoDir(ctx), localName(name))
            val tmp = File(out.parentFile, out.name + ".part")
            tmp.outputStream().use { body.byteStream().copyTo(it) }
            if (tmp.length() == 0L) { tmp.delete(); return false }
            tmp.renameTo(out)
        }
    }.getOrDefault(false)

    /** Deletes the saved catalog and photos and stops the background update (logout). */
    fun clear(ctx: Context) {
        runCatching { WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork(WORK) }
        runCatching { catalogFile(ctx).delete() }
        runCatching { File(ctx.applicationContext.filesDir, "photos").deleteRecursively() }
    }

    private const val WORK = "catalog-sync"

    /** Downloads the full catalog and all photos now, in the background (after login, install update or phone restart). */
    fun syncNow(ctx: Context) {
        schedule(ctx)
        runCatching {
            val req = OneTimeWorkRequestBuilder<CatalogSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniqueWork("$WORK-now", ExistingWorkPolicy.REPLACE, req)
        }
    }

    /** Starts the background update (about every 15 minutes, only with internet). Safe to call many times. */
    fun schedule(ctx: Context) {
        runCatching {
            val req = PeriodicWorkRequestBuilder<CatalogSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/** Background update: new catalog + new photos, while the app is closed. */
class CatalogSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val store = Store(applicationContext)
        val token = store.token ?: return Result.success()
        return try {
            val list = Offline.refresh(applicationContext, token, store.deviceId)
            Offline.syncPhotos(applicationContext, list)
            Result.success()
        } catch (e: NotAllowed) {
            store.logout(closedByOwner = true)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
