package com.shivtej.owner.util

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Saves one talk from the last-10 list as a WAV file in Downloads/ShivtejTalks. Returns the saved place, or null. */
object TalkSave {
    private fun wavHeader(dataLen: Int, rate: Int): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + dataLen); h.put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1)   // PCM, mono
        h.putInt(rate); h.putInt(rate * 2); h.putShort(2); h.putShort(16)          // 16-bit
        h.put("data".toByteArray()); h.putInt(dataLen)
        return h.array()
    }

    fun save(ctx: Context, c: Walkie.Clip): String? {
        return try {
            val who = c.name.ifBlank { "staff" }.filter { it.isLetterOrDigit() }.ifBlank { "staff" }
            val name = "${who}_${c.time.replace(':', '-')}_${c.id.takeLast(5)}.wav"
            val wav = ByteArray(44 + c.pcm.size)
            System.arraycopy(wavHeader(c.pcm.size, Walkie.RATE), 0, wav, 0, 44)
            System.arraycopy(c.pcm, 0, wav, 44, c.pcm.size)
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "audio/wav")
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/ShivtejTalks")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(wav) } ?: return null
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                ctx.contentResolver.update(uri, done, null, null)
                "Downloads/ShivtejTalks/$name"
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ShivtejTalks")
                dir.mkdirs()
                File(dir, name).writeBytes(wav)
                dir.absolutePath + "/" + name
            }
        } catch (_: Exception) {
            null
        }
    }
}
