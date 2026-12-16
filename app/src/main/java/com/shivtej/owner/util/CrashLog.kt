package com.shivtej.owner.util

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves app crashes on this phone only (a plain text file in the app's private folder). Nothing is sent anywhere.
 * Only the crash text is trimmed when the file gets big (the oldest part); shop data is never touched.
 */
object CrashLog {
    private const val FILE = "crash_log.txt"
    private const val MAX_CHARS = 200_000

    /** Call once at app start: any crash is written here, then the normal crash handling runs as before. */
    fun install(ctx: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { record(ctx, "CRASH in ${t.name}", e.stackTraceToString()) }
            previous?.uncaughtException(t, e)
        }
    }

    fun record(ctx: Context, title: String, text: String) {
        runCatching {
            val stamp = SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", Locale.ENGLISH).format(Date())
            val entry = "=== $stamp · $title · Android ${Build.VERSION.SDK_INT} · ${Build.MODEL}\n$text\n\n"
            val f = File(ctx.filesDir, FILE)
            val old = if (f.exists()) f.readText() else ""
            val all = old + entry
            f.writeText(if (all.length > MAX_CHARS) all.takeLast(MAX_CHARS / 2) else all)
        }
    }

    fun read(ctx: Context): String = runCatching {
        File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText() ?: ""
    }.getOrDefault("")
}
