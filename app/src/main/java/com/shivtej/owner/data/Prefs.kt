package com.shivtej.owner.data

import android.content.Context
import com.shivtej.owner.util.SecretStore
import org.json.JSONObject

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("owner_prefs", Context.MODE_PRIVATE)

    companion object {
        /** The Quick actions shown on the dashboard when the owner has not changed them (ids: see ui/QuickActions.kt). */
        const val DEFAULT_QUICK_ACTIONS = "bill,add_customer,add_product,staff,customers,reports,returns,printer,catalog,staff_bills,check_items"
        /** The product categories shown in the Category dropdown when the owner has not changed their order. */
        const val DEFAULT_CATEGORIES = "MEN,LADIES,KIDS,BOY,GIRL"
        const val DEFAULT_NOTES = "Thank you for shopping with Shivtej Footwear.\n" +
            "No return or exchange on used footwear.\n" +
            "For any issues, please contact within 7 days with original bill.\n" +
            "Keep this bill for warranty / exchange reference."
    }

    // The owner code lives in the encrypted store (SecretStore). Older phones kept it in plain text: it is moved once, silently.
    private val appCtx = ctx.applicationContext
    @Volatile private var codeCache: String? = null

    var ownerCode: String
        get() {
            codeCache?.let { return it }
            val v = loadOwnerCode()
            codeCache = v
            return v
        }
        set(v) {
            codeCache = v
            if (SecretStore.setOwnerCode(appCtx, v)) sp.edit().remove("owner_code").apply()
            else sp.edit().putString("owner_code", v).apply()   // secure store not available: keep it working as before
        }

    private fun loadOwnerCode(): String {
        val secure = SecretStore.ownerCode(appCtx)
        if (secure.isNotBlank()) return secure
        val legacy = sp.getString("owner_code", "") ?: ""
        if (legacy.isNotBlank() && SecretStore.setOwnerCode(appCtx, legacy)) sp.edit().remove("owner_code").apply()
        return legacy
    }

    var appPin: String   // optional local lock PIN
        get() = sp.getString("app_pin", "") ?: ""
        set(v) = sp.edit().putString("app_pin", v).apply()
    var lastBackgroundAt: Long   // when the app last went to the background (for the one-day auto lock)
        get() = sp.getLong("last_background_at", 0L)
        set(v) = sp.edit().putLong("last_background_at", v).apply()

    var storeName: String
        get() = sp.getString("store_name", "Shivtej Footwear") ?: "Shivtej Footwear"
        set(v) = sp.edit().putString("store_name", v).apply()
    var storeAddress: String
        get() = sp.getString("store_address", "") ?: ""
        set(v) = sp.edit().putString("store_address", v).apply()
    var storePhone: String
        get() = sp.getString("store_phone", "") ?: ""
        set(v) = sp.edit().putString("store_phone", v).apply()
    var currency: String
        get() = sp.getString("currency", "₹") ?: "₹"
        set(v) = sp.edit().putString("currency", v).apply()
    var lowThreshold: Int
        get() = sp.getInt("low_threshold", 2)
        set(v) = sp.edit().putInt("low_threshold", v).apply()
    var barcodePrefix: String
        get() = sp.getString("barcode_prefix", "SW") ?: "SW"
        set(v) = sp.edit().putString("barcode_prefix", v).apply()
    var printerNote: String
        get() = sp.getString("printer_note", "") ?: ""
        set(v) = sp.edit().putString("printer_note", v).apply()
    var lastSync: Long
        get() = sp.getLong("last_sync", 0L)
        set(v) = sp.edit().putLong("last_sync", v).apply()
    /** Newest product change the server has shown this phone (server time), minus a 10-minute overlap. Blank = full list next time.
     *  Key is _2 so the first sync after this update downloads the full list once and puts right any drift from before. */
    var productWatermark: String
        get() = sp.getString("product_watermark_2", "") ?: ""
        set(v) = sp.edit().putString("product_watermark_2", v).apply()
    /** When the full product list was last downloaded (checked at 9:00 and 18:00). */
    var lastFullProductPull: Long
        get() = sp.getLong("last_full_product_pull", 0L)
        set(v) = sp.edit().putLong("last_full_product_pull", v).apply()
    /** Newest bill change the server has shown this phone, minus a 10-minute overlap. Blank = all bills next time. */
    var billWatermark: String
        get() = sp.getString("bill_watermark", "") ?: ""
        set(v) = sp.edit().putString("bill_watermark", v).apply()
    /** Newest change of one owner list (orders, customers, staff, suppliers, purchases, payments) the server has shown this phone,
     *  minus a 10-minute overlap. Blank = the whole list next time. */
    fun listWatermark(name: String): String = sp.getString("list_wm_$name", "") ?: ""
    fun setListWatermark(name: String, v: String) { sp.edit().putString("list_wm_$name", v).apply() }
    /** When the whole owner lists were last downloaded (checked at 9:00 and 18:00). */
    var lastFullListPull: Long
        get() = sp.getLong("last_full_list_pull", 0L)
        set(v) = sp.edit().putLong("last_full_list_pull", v).apply()
    /** When the shop settings, size groups, categories and the bin were last read (at most every 10 minutes). */
    var lastSlowPull: Long
        get() = sp.getLong("last_slow_pull", 0L)
        set(v) = sp.edit().putLong("last_slow_pull", v).apply()
    /** The change marks the server showed at the last sync that finished (see SyncManager.checkMarks). */
    var lastMarks: String
        get() = sp.getString("last_marks", "") ?: ""
        set(v) = sp.edit().putString("last_marks", v).apply()
    /** Newest product delete the server has shown this phone, minus a 10-minute overlap. Blank = all deletes next time. */
    var productDeleteWatermark: String
        get() = sp.getString("product_delete_watermark", "") ?: ""
        set(v) = sp.edit().putString("product_delete_watermark", v).apply()
    var lastLogId: Long
        get() = sp.getLong("last_log_id", 0L)
        set(v) = sp.edit().putLong("last_log_id", v).apply()
    var draftCart: String
        get() = sp.getString("draft_cart", "[]") ?: "[]"
        set(v) = sp.edit().putString("draft_cart", v).apply()
    var billCounter: Int
        get() = sp.getInt("bill_counter", 0)
        set(v) = sp.edit().putInt("bill_counter", v).apply()
    /** This phone's own id for bill numbers. Made once and kept. */
    var billDeviceId: String
        get() = sp.getString("bill_device_id", null) ?: java.util.UUID.randomUUID().toString().also { sp.edit().putString("bill_device_id", it).apply() }
        set(v) = sp.edit().putString("bill_device_id", v).apply()
    /** The block of bill numbers the server gave this phone: the next number to use, and the last number of the block. */
    var billBlockNext: Int
        get() = sp.getInt("bill_block_next", 0)
        set(v) = sp.edit().putInt("bill_block_next", v).apply()
    var billBlockEnd: Int
        get() = sp.getInt("bill_block_end", -1)
        set(v) = sp.edit().putInt("bill_block_end", v).apply()
    /** The next block, fetched early, used as soon as the current block is used up (no number is thrown away). */
    var billQueuedNext: Int
        get() = sp.getInt("bill_queued_next", 0)
        set(v) = sp.edit().putInt("bill_queued_next", v).apply()
    var billQueuedEnd: Int
        get() = sp.getInt("bill_queued_end", -1)
        set(v) = sp.edit().putInt("bill_queued_end", v).apply()
    /** The name of this phone on its bills: the phone make at first (OnePlus, Samsung), changed in Shop & Bill Settings. */
    var billDeviceName: String
        get() = sp.getString("bill_device_name", null)?.takeIf { it.isNotBlank() } ?: defaultDeviceName()
        set(v) = sp.edit().putString("bill_device_name", v).apply()
    /** The phone name was asked at login (once). Phones that update the app are asked again once. */
    var billNameSaved: Boolean
        get() = sp.getBoolean("bill_name_saved", false)
        set(v) = sp.edit().putBoolean("bill_name_saved", v).apply()
    /** When this phone last told the server that it is online (millis). Done about once an hour, not on every sync. */
    var billLastSeenPing: Long
        get() = sp.getLong("bill_last_seen_ping", 0L)
        set(v) = sp.edit().putLong("bill_last_seen_ping", v).apply()
    private fun defaultDeviceName(): String =
        android.os.Build.MANUFACTURER.orEmpty().trim().replaceFirstChar { it.uppercaseChar() }.ifBlank { "Phone" }
    /** Bill settings: the letters before the bill number (B261221-0169) */
    /** Google account (email) where customer numbers are saved as contacts. "" = not chosen yet. */
    var gContactsAccount: String
        get() = sp.getString("g_contacts_account", "") ?: ""
        set(v) = sp.edit().putString("g_contacts_account", v).apply()
    /** Save every new customer number to Google Contacts by itself. */
    var gContactsAuto: Boolean
        get() = sp.getBoolean("g_contacts_auto", true)
        set(v) = sp.edit().putBoolean("g_contacts_auto", v).apply()
    var billPrefix: String
        get() = sp.getString("bill_prefix", "B") ?: "B"
        set(v) = sp.edit().putString("bill_prefix", v).apply()
    /** Bill settings: UPI ID printed as a "Scan to pay" QR on the bill ("" = no QR) */
    var upiId: String
        get() = sp.getString("upi_id", "") ?: ""
        set(v) = sp.edit().putString("upi_id", v).apply()

    // ---- shop / bill settings (update 2) --------------------------------------------------------
    // storeName / storeAddress / storePhone above are the shop name, address and mobile number.
    var shopTagline: String
        get() = sp.getString("shop_tagline", "FOOTWEAR FOR EVERY STEP") ?: ""
        set(v) = sp.edit().putString("shop_tagline", v).apply()
    var shopEmail: String
        get() = sp.getString("shop_email", "") ?: ""
        set(v) = sp.edit().putString("shop_email", v).apply()
    var shopWebsite: String
        get() = sp.getString("shop_website", "") ?: ""
        set(v) = sp.edit().putString("shop_website", v).apply()
    var shopInstagram: String
        get() = sp.getString("shop_instagram", "") ?: ""
        set(v) = sp.edit().putString("shop_instagram", v).apply()
    var shopWhatsapp: String
        get() = sp.getString("shop_whatsapp", "") ?: ""
        set(v) = sp.edit().putString("shop_whatsapp", v).apply()
    var shopGstin: String
        get() = sp.getString("shop_gstin", "") ?: ""
        set(v) = sp.edit().putString("shop_gstin", v).apply()
    var shopLogoPath: String            // empty = the Shivtej Footwear logo that is built into the app
        get() = sp.getString("shop_logo_path", "") ?: ""
        set(v) = sp.edit().putString("shop_logo_path", v).apply()
    var billThanks: String
        get() = sp.getString("bill_thanks", "Thank you!") ?: ""
        set(v) = sp.edit().putString("bill_thanks", v).apply()
    var billFooter: String
        get() = sp.getString("bill_footer", "") ?: ""
        set(v) = sp.edit().putString("bill_footer", v).apply()
    var billNotes: String               // one note per line
        get() = sp.getString("bill_notes", DEFAULT_NOTES) ?: ""
        set(v) = sp.edit().putString("bill_notes", v).apply()
    var taxPercent: Double              // GST % added on the bill (0 = no tax line)
        get() = (sp.getString("tax_percent", "0") ?: "0").toDoubleOrNull() ?: 0.0
        set(v) = sp.edit().putString("tax_percent", v.toString()).apply()
    var billThemeJson: String           // the default bill design (empty = built-in Shivtej Red)
        get() = sp.getString("bill_theme", "") ?: ""
        set(v) = sp.edit().putString("bill_theme", v).apply()
    /** Shop details of bills made BEFORE update 2 (they were saved without any); taken once, so they never change afterwards. */
    var legacyShopJson: String
        get() = sp.getString("legacy_shop", "") ?: ""
        set(v) = sp.edit().putString("legacy_shop", v).apply()
    // update 8: the shop details are also kept on the server. shopEditedAt = when they were last changed (or taken from the server);
    // the backup fields remember the last day and app version the details were sent to the server.
    var shopEditedAt: Long
        get() = sp.getLong("shop_edited_at", 0L)
        set(v) = sp.edit().putLong("shop_edited_at", v).apply()
    var shopBackupDay: String
        get() = sp.getString("shop_backup_day", "") ?: ""
        set(v) = sp.edit().putString("shop_backup_day", v).apply()
    var shopBackupVersion: Int
        get() = sp.getInt("shop_backup_version", 0)
        set(v) = sp.edit().putInt("shop_backup_version", v).apply()

    // ---- billing screen memory
    var lastSalesPersonId: String
        get() = sp.getString("last_sales_person", "") ?: ""
        set(v) = sp.edit().putString("last_sales_person", v).apply()
    var draftMeta: String               // customer / sales person / payment typed on the bill in progress
        get() = sp.getString("draft_meta", "") ?: ""
        set(v) = sp.edit().putString("draft_meta", v).apply()
    // When set, the bill in progress is an EDIT of this saved bill (same id and number); "" = a new bill.
    var editingBillId: String
        get() = sp.getString("editing_bill_id", "") ?: ""
        set(v) = sp.edit().putString("editing_bill_id", v).apply()
    var editingBillNo: String
        get() = sp.getString("editing_bill_no", "") ?: ""
        set(v) = sp.edit().putString("editing_bill_no", v).apply()
    // When set, the bill in progress came from a manager's "Staff Bill"; completing it marks that pending bill done.
    var fromPendingId: String
        get() = sp.getString("from_pending_id", "") ?: ""
        set(v) = sp.edit().putString("from_pending_id", v).apply()

    // ---- Bluetooth receipt printer
    var printerAddress: String
        get() = sp.getString("printer_address", "") ?: ""
        set(v) = sp.edit().putString("printer_address", v).apply()
    var printerName: String
        get() = sp.getString("printer_name", "") ?: ""
        set(v) = sp.edit().putString("printer_name", v).apply()
    var printMode: String               // "graphic" = full bill picture (logo, QR, any language) / "text" = plain text
        get() = sp.getString("print_mode", "graphic") ?: "graphic"
        set(v) = sp.edit().putString("print_mode", v).apply()

    // ---- appearance (update 4): theme, accent colour, wallpaper
    var themeMode: String               // "system" (default, as before) / "light" / "dark" / "redwhite" / "custom"
        get() = sp.getString("theme_mode", "system") ?: "system"
        set(v) = sp.edit().putString("theme_mode", v).apply()
    var accentArgb: Int                 // 0 = the default Shivtej red
        get() = sp.getInt("accent_argb", 0)
        set(v) = sp.edit().putInt("accent_argb", v).apply()
    var wallKind: String                // "none" / "builtin" / "gallery"
        get() = sp.getString("wall_kind", "none") ?: "none"
        set(v) = sp.edit().putString("wall_kind", v).apply()
    var wallBuiltin: String             // id of a built-in wallpaper (see ui/Theme.kt)
        get() = sp.getString("wall_builtin", "sunset") ?: "sunset"
        set(v) = sp.edit().putString("wall_builtin", v).apply()
    var wallPath: String                // a wallpaper picked from the gallery (copied into app storage)
        get() = sp.getString("wall_path", "") ?: ""
        set(v) = sp.edit().putString("wall_path", v).apply()
    var wallFit: String                 // "crop" = fill the screen (cut the edges) / "fit" = the whole picture, no cut
        get() = sp.getString("wall_fit", "crop") ?: "crop"
        set(v) = sp.edit().putString("wall_fit", v).apply()
    var customBgArgb: Int               // background colour of the "custom" theme (white by default)
        get() = sp.getInt("custom_bg", -1)
        set(v) = sp.edit().putInt("custom_bg", v).apply()
    var qtyFromBarcodesFixed: Boolean   // one-time repair done: sizes with barcodes but qty 0 got qty from their barcodes
        get() = sp.getBoolean("qty_barcode_fix_v1", false)
        set(v) = sp.edit().putBoolean("qty_barcode_fix_v1", v).apply()
    var stockCheckJson: String          // the running stock check (scanned barcodes, hand counts, category); "" = none
        get() = sp.getString("stock_check_v1", "") ?: ""
        set(v) = sp.edit().putString("stock_check_v1", v).apply()
    /** Sold barcodes on this phone: JSON {barcode: {bill, billId, at, pid, colour, size, article, price}}. */
    var soldJson: String
        get() = sp.getString("sold_barcodes_v2", "") ?: ""
        set(v) = sp.edit().putString("sold_barcodes_v2", v).apply()
    /** Boxes used again on this phone: JSON {barcode: [ids of its old bills]}. Those bills no longer say "sold" for that barcode. */
    var oldBillsJson: String
        get() = sp.getString("box_old_bills_v1", "") ?: ""
        set(v) = sp.edit().putString("box_old_bills_v1", v).apply()
    /** Once: boxes that were already used again before update 46 are not "sold" any more. */
    var usedBoxesFreed: Boolean
        get() = sp.getBoolean("used_boxes_freed_v1", false)
        set(v) = sp.edit().putBoolean("used_boxes_freed_v1", v).apply()
    var soldBackfillDone: Boolean
        get() = sp.getBoolean("sold_backfill_v2", false)
        set(v) = sp.edit().putBoolean("sold_backfill_v2", v).apply()
    /** Once: the "sold" list of this phone is rebuilt from the bills the server sends (so every phone ends up the same). */
    var soldResetV1: Boolean
        get() = sp.getBoolean("sold_reset_v1", false)
        set(v) = sp.edit().putBoolean("sold_reset_v1", v).apply()
    /** Once: the full product list was read in pages from the server (the first full read after this version restores products the old read had dropped). */
    var productsPagedV1: Boolean
        get() = sp.getBoolean("products_paged_v1", false)
        set(v) = sp.edit().putBoolean("products_paged_v1", v).apply()
    /** Once: a full product read dropped the products this phone had that the server no longer has (stale stock counts). */
    var productsReconciledV1: Boolean
        get() = sp.getBoolean("products_reconciled_v1", false)
        set(v) = sp.edit().putBoolean("products_reconciled_v1", v).apply()
    var stockCheckSound: Boolean        // sounds during the stock check (on by default)
        get() = sp.getBoolean("stock_check_sound", true)
        set(v) = sp.edit().putBoolean("stock_check_sound", v).apply()
    var barcodeCheck: Boolean           // Add Item: only a valid 13-digit barcode is added (on by default); off = any scan
        get() = sp.getBoolean("barcode_check", true)
        set(v) = sp.edit().putBoolean("barcode_check", v).apply()
    var notOrderKeys: Set<String>       // supplier order list: pieces the owner chose NOT to order (supplier|article|colour|size)
        get() = sp.getStringSet("supplier_not_order", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("supplier_not_order", v).apply()
    var orderPad: String                // supplier order pad: lines of key, brand, category, article, colour, size, qty (separated by \u001F)
        get() = sp.getString("supplier_order_pad", "") ?: ""
        set(v) = sp.edit().putString("supplier_order_pad", v).apply()
    var categoryList: String            // product categories in the dropdown order, as comma separated names (permanent)
        // Senior categories are removed from the list (their stock and products stay as they are)
        get() = (sp.getString("category_list", DEFAULT_CATEGORIES) ?: DEFAULT_CATEGORIES)
            .split(",").filter { it.isNotBlank() && !it.trim().uppercase().startsWith("SENIOR ") }.joinToString(",")
        set(v) = sp.edit().putString("category_list", v).apply()
    var quickActions: String            // the dashboard Quick actions, in order, as comma separated ids
        get() {
            val v = sp.getString("quick_actions", DEFAULT_QUICK_ACTIONS) ?: DEFAULT_QUICK_ACTIONS
            // Catalog is new: put it once on a dashboard that was arranged before (it can be removed after that).
            var v2 = v
            // Recycle Bin and Excel shortcuts: added once (they can be removed after that)
            if (!sp.getBoolean("qa_bin_excel_added", false)) {
                for (id in listOf("recycle_bin", "excel_export"))
                    if (v2.split(",").none { it.trim() == id }) v2 = if (v2.isBlank()) id else "$v2,$id"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_bin_excel_added", true).apply()
            }
            // Customers shortcut: put it once on a dashboard where it is missing (it can be removed after that)
            if (!sp.getBoolean("qa_customers_added2", false)) {
                v2 = if (v2.split(",").any { it.trim() == "customers" }) v2 else if (v2.isBlank()) "customers" else "customers,$v2"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_customers_added2", true).apply()
            }
            if (!sp.getBoolean("qa_catalog_added", false)) {
                v2 = if (v2.split(",").any { it.trim() == "catalog" }) v2 else if (v2.isBlank()) "catalog" else "$v2,catalog"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_catalog_added", true).apply()
            }
            if (!sp.getBoolean("qa_staffbills_added", false)) {
                v2 = if (v2.split(",").any { it.trim() == "staff_bills" }) v2 else if (v2.isBlank()) "staff_bills" else "$v2,staff_bills"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_staffbills_added", true).apply()
            }
            if (!sp.getBoolean("qa_discount_added", false)) {
                v2 = if (v2.split(",").any { it.trim() == "discount" }) v2 else if (v2.isBlank()) "discount" else "$v2,discount"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_discount_added", true).apply()
            }
            if (!sp.getBoolean("qa_website_added", false)) {
                v2 = if (v2.split(",").any { it.trim() == "website" }) v2 else if (v2.isBlank()) "website" else "$v2,website"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_website_added", true).apply()
            }
            if (!sp.getBoolean("qa_stockcheck_added", false)) {
                v2 = if (v2.split(",").any { it.trim() == "stock_check" }) v2 else if (v2.isBlank()) "stock_check" else "$v2,stock_check"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_stockcheck_added", true).apply()
            }
            if (!sp.getBoolean("qa_nobarcode_added", false)) {
                v2 = if (v2.split(",").any { it.trim() == "no_barcode" }) v2 else if (v2.isBlank()) "no_barcode" else "$v2,no_barcode"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_nobarcode_added", true).apply()
            }
            // Check items (28 Dec): once on the dashboard the owner has arranged (it can be moved or removed after that)
            if (!sp.getBoolean("qa_checkitems_added", false)) {
                v2 = if (v2.split(",").any { it.trim() == "check_items" }) v2 else if (v2.isBlank()) "check_items" else "$v2,check_items"
                sp.edit().putString("quick_actions", v2).putBoolean("qa_checkitems_added", true).apply()
            }
            return v2
        }
        set(v) = sp.edit().putString("quick_actions", v).apply()
    var wallScope: String               // "dashboard" = only the dashboard / "app" = every main screen
        get() = sp.getString("wall_scope", "dashboard") ?: "dashboard"
        set(v) = sp.edit().putString("wall_scope", v).apply()
    var wallOverlay: Int                // 0..90 % cover over the wallpaper so text stays readable
        get() = sp.getInt("wall_overlay", 60)
        set(v) = sp.edit().putInt("wall_overlay", v).apply()

    // words taught to the assistant ("pairvan = PARAGON"): one per line, word TAB target. Also sent to the server with the shop settings.
    var assistantWords: String
        get() = sp.getString("assistant_words", "") ?: ""
        set(v) = sp.edit().putString("assistant_words", v).apply()

    // ---- AI assistant (update 4): optional online mode. The API key is NOT stored here (see util/SecretStore.kt).
    var aiOnline: Boolean               // true = use the API when the phone is online (falls back to offline answers)
        get() = sp.getBoolean("ai_online", false)
        set(v) = sp.edit().putBoolean("ai_online", v).apply()
    var aiModel: String
        get() = sp.getString("ai_model", "claude-haiku-5-5") ?: "claude-haiku-5-5"
        set(v) = sp.edit().putString("ai_model", v).apply()

    // last known size of the private B2 bucket (set by the storage card). New files go to B2 only while it is below the switch limit.
    var b2UsedBytes: Long
        get() = sp.getLong("b2_used_bytes", 0L)
        set(v) = sp.edit().putLong("b2_used_bytes", v).apply()

    // ---- size groups (update 21): the "+ Custom" and "+ Extra size" groups, as JSON. "" = never changed (the built-in groups are listed).
    var sizePresetsJson: String
        get() = sp.getString("size_presets", "") ?: ""
        set(v) = sp.edit().putString("size_presets", v).apply()
    var sizePresetsEditedAt: Long       // when the groups were last changed here (or taken from the server)
        get() = sp.getLong("size_presets_edited_at", 0L)
        set(v) = sp.edit().putLong("size_presets_edited_at", v).apply()

    // ---- custom materials (update 51): the "+ Add custom" materials of Add Item, as JSON. "" = none added on this phone yet.
    var customMaterialsJson: String
        get() = sp.getString("custom_materials", "") ?: ""
        set(v) = sp.edit().putString("custom_materials", v).apply()

    // ---- categories under product types (update 24): the product types with their categories, as JSON. "" = never changed (built-in list).
    var categoryTreeJson: String
        get() = sp.getString("category_tree", "") ?: ""
        set(v) = sp.edit().putString("category_tree", v).apply()
    var categoryMergedV1: Boolean
        get() = sp.getBoolean("category_merged_v1", false)
        set(v) = sp.edit().putBoolean("category_merged_v1", v).apply()
    var categoryTreeEditedAt: Long
        get() = sp.getLong("category_tree_edited_at", 0L)
        set(v) = sp.edit().putLong("category_tree_edited_at", v).apply()

    /** Managers' requests finished on this phone that the server may still list for a moment. */
    var closedStaffRequests: Set<String>
        get() = sp.getStringSet("closed_staff_requests", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("closed_staff_requests", v.toSet()).apply()

    /** Pieces (by position) of a manager's return request that are already returned, while other pieces are still waiting. */
    fun returnedPieces(request: String): Set<Int> = sp.getString("ret_done_$request", "").orEmpty()
        .split(",").mapNotNull { it.toIntOrNull() }.toSet()
    fun setReturnedPieces(request: String, done: Set<Int>) {
        if (done.isEmpty()) sp.edit().remove("ret_done_$request").apply()
        else sp.edit().putString("ret_done_$request", done.joinToString(",")).apply()
    }

    /** The one-time link of the ALEXA 16 box to bill B261221-0166 is done on this phone. */
    var boxTied0166: Boolean
        get() = sp.getBoolean("box_tied_0166", false)
        set(v) = sp.edit().putBoolean("box_tied_0166", v).apply()

    // local image path -> uploaded public URL
    /** Where NEW product photos go: "BOTH" (Supabase shown + B2 backup, until Supabase is 900 MB) or "B2" (B2 only). */
    /** Recycle Bin entries (update 44), last copy from the server plus changes made on this phone. */
    var binJson: String
        get() = sp.getString("bin_json", "[]") ?: "[]"
        set(v) = sp.edit().putString("bin_json", v).apply()
    /** Size of everything on screen: 1.0 = big, 0.95 = medium (default), 0.9 = compact, 0.82 = small. */
    var uiScale: Float
        get() {
            // the first compact size was too small: a phone still on it moves to medium once (it can be changed in Theme)
            if (!sp.getBoolean("ui_scale_medium", false)) {
                val e = sp.edit().putBoolean("ui_scale_medium", true)
                if (sp.getFloat("ui_scale", 0.9f) in 0.89f..0.91f) e.remove("ui_scale")
                e.apply()
            }
            return sp.getFloat("ui_scale", 0.95f)
        }
        set(v) = sp.edit().putFloat("ui_scale", v).apply()
    var mediaTarget: String
        get() = (sp.getString("media_target", "BOTH") ?: "BOTH").let { if (it == "B2") "B2" else "BOTH" }
        set(v) = sp.edit().putString("media_target", v).apply()
    /** Last known size of Supabase file storage (bytes), read by the storage card. -1 = not read yet. */
    var supaFilesBytes: Long
        get() = sp.getLong("supa_files_bytes", -1L)
        set(v) = sp.edit().putLong("supa_files_bytes", v).apply()

    /** A photo moved to another storage: uploads on this phone that pointed to the old link now point to the new one. */
    fun replaceUploaded(old: String, new: String) {
        val o = try { JSONObject(sp.getString("uploaded", "{}") ?: "{}") } catch (e: Exception) { return }
        var changed = false
        o.keys().asSequence().toList().forEach { k -> if (o.optString(k) == old) { o.put(k, new); changed = true } }
        if (changed) sp.edit().putString("uploaded", o.toString()).apply()
    }

    fun uploadedUrl(path: String): String? =
        try { JSONObject(sp.getString("uploaded", "{}") ?: "{}").optString(path).ifBlank { null } }
        catch (e: Exception) { null }

    fun setUploaded(path: String, url: String) {
        val o = try { JSONObject(sp.getString("uploaded", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        o.put(path, url)
        sp.edit().putString("uploaded", o.toString()).apply()
    }

    /** Orders marked as test on this phone. The "Include test orders" switch hides them when it is off. */
    fun testOrderIds(): Set<String> = sp.getStringSet("test_orders", emptySet())?.toSet() ?: emptySet()

    fun setTestOrder(id: String, on: Boolean) {
        val s = testOrderIds().toMutableSet()
        if (on) s.add(id) else s.remove(id)
        sp.edit().putStringSet("test_orders", s).apply()
    }

    fun resetSyncState() {
        sp.edit().remove("last_log_id").remove("last_sync").remove("uploaded").apply()
    }
}
