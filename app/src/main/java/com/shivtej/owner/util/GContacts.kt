package com.shivtej.owner.util

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/**
 * Saves shop customer numbers as contacts in the owner's Google account (his email),
 * so they sync to Google Contacts on every phone and computer with that email.
 * A number that is already in the phone's contacts is not added again.
 */
object GContacts {
    const val SUFFIX = " (Shivtej)"

    fun hasPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** true when [mobile] (10 digits) is already saved in the phone's contacts, in any form. */
    fun exists(ctx: Context, mobile: String): Boolean {
        for (n in listOf("+91$mobile", mobile)) {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n))
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use {
                if (it.count > 0) return true
            }
        }
        return false
    }

    /** Adds one contact to [account]. Returns true when it was added, false when it was already there. */
    fun save(ctx: Context, account: String, name: String, mobile: String): Boolean {
        val m = BillMath.normMobile(mobile)
        if (account.isBlank() || m.length != 10 || !hasPermission(ctx)) return false
        if (exists(ctx, m)) return false
        val shown = name.trim().ifBlank { "Customer" } + SUFFIX
        val ops = arrayListOf(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, "com.google")
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, account)
                .build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, shown)
                .build(),
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, "+91$m")
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                .build()
        )
        ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return true
    }

    /** Saves every (name, mobile). Returns (added, alreadyThere). */
    fun saveAll(ctx: Context, account: String, list: List<Pair<String, String>>): Pair<Int, Int> {
        var added = 0; var there = 0
        list.forEach { (n, m) ->
            val ok = runCatching { save(ctx, account, n, m) }.getOrDefault(false)
            if (ok) added++ else there++
        }
        return added to there
    }
}
