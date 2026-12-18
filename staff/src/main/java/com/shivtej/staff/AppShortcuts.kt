package com.shivtej.staff

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/** Long-press on the app icon: Make bill (scan), Catalog, Staff Talk. */
object AppShortcuts {
    const val EXTRA = "shortcut"

    fun publish(ctx: Context) {
        fun sc(id: String, label: String, icon: Int) = ShortcutInfoCompat.Builder(ctx, id)
            .setShortLabel(label).setLongLabel(label)
            .setIcon(IconCompat.createWithResource(ctx, icon))
            .setIntent(Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA, id))
            .build()
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(ctx, listOf(
                sc("makebill", "Make bill (scan)", R.drawable.sc_scan),
                sc("catalog", "Catalog", R.drawable.sc_catalog),
                sc("talk", "Staff Talk", R.drawable.sc_talk)
            ))
        }
    }
}

/** The screen a shortcut asked for (read once when the app opens). */
object StartScreen { @Volatile var value: String = "catalog" }
