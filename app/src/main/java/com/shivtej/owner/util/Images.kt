package com.shivtej.owner.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object Images {
    private const val MAX_SIDE = 1280

    /** Copies a picked/captured image into app storage as a compressed JPEG. Returns the absolute path. */
    fun importUri(ctx: Context, uri: Uri): String? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > MAX_SIDE * 2 || bounds.outHeight / sample > MAX_SIDE * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalStateException("decode failed")
        val rotation = try {
            ctx.contentResolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (e: Exception) { 0f }
        val scale = MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        if (rotation != 0f || scale < 1f) {
            val m = Matrix()
            if (rotation != 0f) m.postRotate(rotation)
            if (scale < 1f) m.postScale(scale, scale)
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }
        val dir = File(ctx.filesDir, "images").apply { mkdirs() }
        val f = File(dir, UUID.randomUUID().toString() + ".jpg")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        f.absolutePath
    } catch (e: Exception) { null }

    /** Turns a photo 90 degrees clockwise. Writes a new JPEG in app storage and returns its path (null if it fails). */
    fun rotate90(ctx: Context, path: String): String? = try {
        val src = BitmapFactory.decodeFile(path) ?: throw IllegalStateException("decode failed")
        val bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(90f) }, true)
        val dir = File(ctx.filesDir, "images").apply { mkdirs() }
        val f = File(dir, UUID.randomUUID().toString() + ".jpg")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        f.absolutePath
    } catch (e: Exception) { null }

    fun newCameraTarget(ctx: Context): Pair<File, Uri> {
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "cap_" + UUID.randomUUID() + ".jpg")
        return f to FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }

    /**
     * Deletes ONLY the temporary camera captures in the cache folder (a photo is copied to the images folder at once,
     * so these are leftovers of interrupted captures). Products, photos, stock, bills, returns and the database are not touched.
     */
    fun clearTempCache(ctx: Context): Int {
        val dir = File(ctx.cacheDir, "camera")
        val files = dir.listFiles()?.filter { it.isFile } ?: return 0
        return files.count { it.delete() }
    }
}
