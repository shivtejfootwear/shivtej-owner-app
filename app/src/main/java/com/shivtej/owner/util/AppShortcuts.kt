package com.shivtej.owner.util

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.shivtej.owner.MainActivity
import com.shivtej.owner.R

/** Long-press on the app icon: Scan & bill, Add transport, Catalog, Staff Talk. */
object AppShortcuts {
    const val EXTRA = "shortcut"
    /** Set when "Scan & bill" opened the app: POS opens with the scanner on. */
    @Volatile var openScanner = false

    fun publish(ctx: Context) {
        fun sc(id: String, label: String, icon: Int) = ShortcutInfoCompat.Builder(ctx, id)
            .setShortLabel(label).setLongLabel(label)
            .setIcon(IconCompat.createWithResource(ctx, icon))
            .setIntent(Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA, id))
            .build()
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(ctx, listOf(
                sc("scan", "Scan & bill", R.drawable.sc_scan),
                sc("transport", "Add transport", R.drawable.sc_transport),
                sc("catalog", "Catalog", R.drawable.sc_catalog),
                sc("talk", "Staff Talk", R.drawable.sc_talk)
            ))
        }
    }
}
