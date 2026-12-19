package com.shivtej.owner.util

import com.shivtej.owner.data.Product

/**
 * The stock brain of the offline assistant. It answers only from this phone's data and needs no internet or API.
 *
 * It reads a question in the owner's own words - English, Hinglish (Roman Hindi), Hindi (also voice typing in
 * Devanagari) and common Marathi words - in any word order, with spelling mistakes:
 *   "men me chapple ka 7 number ka mal kitna hai"        -> MEN · CHAPPAL · Size 7
 *   "मेन में चप्पल में पैरवन कंपनी का 7 नंबर का माल कितना है" -> MEN · CHAPPAL · PARAGON · Size 7
 *   "ladies me paragon ka maal kitna hai"                -> LADIES · PARAGON
 *   "aur ekken me?" / "aur 8 number?" / "black?"         -> the last question with that one thing changed
 *   "paragon black 6 se 9 number"                        -> sizes 6 to 9 in BLACK
 *   "men chappal me kya khatam hai" / "kam hai" / "jyada hai" -> out of stock / low / overstock in that part
 *   "men chappal size wise" / "paragon kaunse size hai" / "kis company ka" -> totals by size, colour, company, type
 *   "sabse jyada maal kis company ka"                    -> companies with most stock first
 *   "500 ke niche chappal" / "1000 se upar shoes"        -> price filters
 *   "4008 me 8 number" / "cw306" / "078"                 -> one article
 * Words it does not know can be taught: "pairvan = PARAGON" (or "pairvan matlab paragon"). When it is not sure,
 * it asks "Did you mean ...?" and a "yes" teaches it. Taught words are saved and sent to the server with the shop
 * settings, so every phone of the owner knows them.
 *
 * Every stock answer uses the approved box layout (article header with photo, then each colour with size boxes).
 * Returns null when the question is about something else (sales, dues, tasks, orders ...), so the other answers handle it.
 */
internal object StockQuery {

    /**
     * A colour block is sent as one line the chat screen draws as real boxes (not text art):
     * BOX_MARK + colour + BOX_SEP + "N pcs" + BOX_SEP + "size:qty;size:qty;..."
     */
    internal const val BOX_MARK = "\u0001"
    internal const val BOX_SEP = "\u0002"

    /**
     * An article header line, drawn by the chat as: title and brand on the left, price and total under it,
     * and the article photo on the right. Parts after HEAD_MARK are split by BOX_SEP: title, price, total, photo path (or https url).
     */
    internal const val HEAD_MARK = "\u0003"

    /** One stock cell for the box answers of the other screens (reorder, out of stock, low stock). */
    class Cell(val p: Product, val colour: String, val size: String, val qty: Int)

    /** What was asked last, so a follow-up ("aur 8 number", "aur ekken me") continues it, and a "Did you mean" waiting for yes. */
    class Ctx {
        var kind: String? = null
        var value: String? = null
        internal var last: Ask? = null
        internal var pending: Pending? = null
    }

    /** Everything one question asks for. Values are kept as they are in the data (for example "PARAGON", "CHAPPAL"). */
    internal class Ask(
        val catKey: String? = null,          // men, women, boy, girl, kids, or "any" (senior only)
        val senior: Boolean = false,
        val cats: Set<String> = emptySet(),  // the category names of the data that match (e.g. MEN, SENIOR MEN)
        val types: Set<String> = emptySet(),
        val subs: Set<String> = emptySet(),
        val brands: Set<String> = emptySet(),
        val ids: Set<String> = emptySet(),   // articles named by number or name
        val idLabel: String = "",
        val colours: Set<String> = emptySet(),
        val sizes: Set<String> = emptySet(), // size keys ("7", "37")
        val priceMin: Double? = null,
        val priceMax: Double? = null
    ) {
        val section: Boolean get() = catKey != null || types.isNotEmpty() || subs.isNotEmpty()
        val company: Boolean get() = brands.isNotEmpty() || ids.isNotEmpty()
        val any: Boolean get() = section || company || colours.isNotEmpty() || sizes.isNotEmpty() || priceMin != null || priceMax != null
    }

    /** "Did you mean pairvan = PARAGON?" waiting for a yes. target = field letter + ":" + value (B company, T type, S category, C colour, G section). */
    internal class Pending(val word: String, val key: String, val target: String, val question: String)

    /** How many articles one answer shows at once. */
    private const val MAX_ARTICLES = 80

    /** More than this many pairs in one size = overstock (same rule as the Stock screen). */
    private const val OVER_LIMIT = 2

    // ------------------------------------------------------------------ Hindi letters -> Roman letters
    // (declared first: the word lists below are built with norm(), which needs these maps)

    private val DEV_CONS: Map<Char, String> = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh",
        'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n", 'त' to "t", 'थ' to "th", 'द' to "d",
        'ध' to "dh", 'न' to "n", 'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r",
        'ल' to "l", 'ळ' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        '\u0958' to "k", '\u0959' to "kh", '\u095A' to "g", '\u095B' to "z", '\u095C' to "r", '\u095D' to "rh",
        '\u095E' to "f", '\u095F' to "y"
    )

    private val DEV_VOWEL: Map<Char, String> = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri", 'ए' to "e", 'ऐ' to "ai",
        'ओ' to "o", 'औ' to "au", '\u0911' to "o", '\u090D' to "e"
    )

    private val DEV_SIGN: Map<Char, String> = mapOf(
        '\u093E' to "aa", '\u093F' to "i", '\u0940' to "ee", '\u0941' to "u", '\u0942' to "oo", '\u0943' to "ri",
        '\u0945' to "e", '\u0947' to "e", '\u0948' to "ai", '\u0949' to "o", '\u094B' to "o", '\u094C' to "au"
    )

    /** "पैरागॉन" -> "pairaagon", "चप्पल" -> "chappal". Roman text comes back unchanged. */
    private fun translit(w: String): String {
        if (w.none { it in '\u0900'..'\u097F' }) return w
        val sb = StringBuilder()
        var pendingA = false
        for (c in w) {
            val cons = DEV_CONS[c]
            val sign = DEV_SIGN[c]
            val vowel = DEV_VOWEL[c]
            when {
                cons != null -> { if (pendingA) sb.append('a'); sb.append(cons); pendingA = true }
                c == '\u093C' -> { // nukta: ड़ -> r, ज़ -> z, ढ़ -> rh
                    val s = sb.toString()
                    when {
                        s.endsWith("dh") -> { sb.setLength(sb.length - 2); sb.append("rh") }
                        s.endsWith("d") -> { sb.setLength(sb.length - 1); sb.append("r") }
                        s.endsWith("j") -> { sb.setLength(sb.length - 1); sb.append("z") }
                    }
                }
                sign != null -> { sb.append(sign); pendingA = false }
                c == '\u094D' -> pendingA = false                       // halant: no vowel after the letter
                vowel != null -> { if (pendingA) sb.append('a'); sb.append(vowel); pendingA = false }
                c == '\u0902' || c == '\u0901' -> { if (pendingA) { sb.append('a'); pendingA = false }; sb.append('n') }
                c == '\u0903' -> { if (pendingA) { sb.append('a'); pendingA = false }; sb.append('h') }
                else -> { if (pendingA) { sb.append('a'); pendingA = false }; sb.append(c) }
            }
        }
        return sb.toString()   // the last "a" is not spoken in Hindi, so it is not added
    }

    /** One spelling for a word: Hindi letters in Roman, long and short vowels the same, double letters single. */
    private fun norm(w0: String): String {
        var w = translit(w0.lowercase())
        w = w.replace("ph", "f").replace("ck", "k").replace("x", "ks").replace('w', 'v').replace('z', 'j').replace('q', 'k')
        w = w.replace("aa", "a").replace("ee", "i").replace("ii", "i").replace("oo", "u").replace("uu", "u")
        val sb = StringBuilder()
        for (c in w) if (sb.isEmpty() || sb[sb.length - 1] != c || c.isDigit()) sb.append(c)
        return sb.toString()
    }

    /** The sound of a word without vowels: "chapple" and "chappal" -> C p l, "ikan" and "ekken" -> V k n. */
    private fun skel(n: String): String {
        if (n.isEmpty()) return n
        val s = n.replace("chh", "C").replace("ch", "C").replace("sh", "S").replace("kh", "k").replace("gh", "g")
            .replace("th", "t").replace("dh", "d").replace("bh", "b").replace("jh", "j").replace('c', 'k')
        val vowels = "aeiouy"
        val sb = StringBuilder()
        if (s[0] in vowels) sb.append('V')
        for (c in s) {
            if (c in vowels || c == 'h') continue
            if (sb.isNotEmpty() && sb[sb.length - 1] == c) continue
            sb.append(c)
        }
        return sb.toString()
    }

    /** How close a question word is to a word of the data: 3 same, 2 surely the same (typo, sound), 1 maybe, 0 no. */
    private fun strength(t: String, w: String): Int {
        if (t.isEmpty() || w.isEmpty()) return 0
        if (t == w) return 3
        if (t.any { it.isDigit() } || w.any { it.isDigit() }) return 0
        if (t.length >= 3 && (t + "s" == w || t == w + "s")) return 3
        if (t.length >= 4 && w.length >= 4) {
            if (w.startsWith(t) || (t.startsWith(w) && w.length >= 5)) return 2
            if (distance(t, w) <= (if (minOf(t.length, w.length) >= 7) 2 else 1)) return 2
        }
        val st = skel(t)
        val sw = skel(w)
        if (st.length >= 3 && st == sw) return 2
        if (t.length >= 4 && w.length >= 4 && st.length >= 3 && sw.length >= 3 && st[0] == sw[0] && distance(st, sw) <= 1) return 1
        return 0
    }

    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    /** Hindi digits (८५१) and long dashes become the normal ones, so "८५१-६०९६" is read as "851-6096". */
    private fun plainDigits(q: String): String = buildString {
        for (c in q) append(
            when (c) {
                in '०'..'९' -> '0' + (c - '०')
                '–', '—' -> '-'
                else -> c
            }
        )
    }

    // ------------------------------------------------------------------ words

    /** One word of the question: as typed, and in one spelling. */
    private class Tok(val raw: String) {
        val dev: Boolean = raw.any { it in '\u0900'..'\u097F' }
        val n: String = norm(raw)
        val digits: Boolean = raw.any { it.isDigit() }
        var used = false
    }

    /** A word list: Roman words are compared in one spelling, Hindi-letter words exactly as typed (so "में" is not "मेन"). */
    private class Words(latin: List<String>, dev: List<String> = emptyList()) {
        val n: Set<String> = latin.map { norm(it) }.toSet()
        val d: Set<String> = dev.toSet()
        fun has(t: Tok): Boolean = if (t.dev) t.raw in d else (t.n in n || t.raw in n)
    }

    /** A word list compared exactly as typed ("kaam" = work, which must not become "kam" = less). */
    private class RawWords(vararg w: String) {
        val s: Set<String> = w.toSet()
        fun has(t: Tok): Boolean = t.raw in s
    }

    /** Words that only join the question ("me", "ka", "kitna", "maal" ...). They are never read as a company or colour. */
    private val FILL = Words(
        listOf(
            "me", "mein", "mai", "main", "mi", "m", "ma", "ka", "ki", "ke", "ko", "kaa", "kee", "se", "say", "hai", "he", "h",
            "hain", "hei", "hy", "kitna", "kitne", "kitni", "kitnaa", "kitana", "kitane", "kitani", "ktna", "kya", "kyaa", "kia",
            "kiya", "maal", "mal", "maall", "mall", "saman", "samaan", "stock", "stok", "stoke", "number", "numbers", "no",
            "num", "nambar", "nmbr", "nbr", "numbar", "nanbar", "size", "saiz", "sizes", "pair", "pairs", "jodi", "jode",
            "joda", "jodey", "pcs", "pc", "piece", "pieces", "peace", "nag", "batao", "bataiye", "bataye", "btao", "bta",
            "bolo", "boliye", "dikhao", "dikha", "dikhaiye", "dikhado", "show", "tell", "please", "plz", "pls", "wala",
            "wale", "wali", "vala", "vale", "vali", "company", "kampani", "kampni", "compani", "companies", "brand", "brands",
            "andar", "aur", "or", "and", "ab", "fir", "phir", "bhi", "ye", "yeh", "wo", "woh", "vo", "jo", "kaun", "kon",
            "konsa", "kaunsa", "konse", "kaunse", "konsi", "kaunsi", "which", "what", "how", "many", "much", "in", "of",
            "the", "for", "is", "are", "there", "do", "does", "have", "has", "we", "our", "apne", "apna", "apni", "mere",
            "mera", "meri", "hamare", "hamara", "pas", "paas", "dukan", "dukaan", "shop", "available", "avl", "avail",
            "milega", "milegi", "milenge", "mil", "chahiye", "chaiye", "chahie", "hona", "hoga", "hogi", "honge", "raha",
            "rahe", "rahi", "rakha", "rakhe", "rakhi", "bacha", "bache", "bachi", "baki", "baaki", "detail", "details",
            "list", "info", "jankari", "article", "artical", "articles", "item", "items", "model", "design", "type", "types",
            "variety", "prakar", "colour", "color", "colours", "colors", "rang", "kalar", "clr", "bhai", "yaar", "yar",
            "zara", "jara", "abhi", "ji", "sir", "boss", "hello", "hi", "ok", "okay", "acha", "accha", "thik", "theek",
            "bas", "sirf", "only", "just", "ek", "baar", "bar", "dekho", "dekh", "check", "karo", "kar", "karke", "de",
            "dena", "dijiye", "dijie", "na", "ne", "to", "toh", "tha", "the", "thi", "gaya", "gayi", "gaye", "hua", "hue",
            "huye", "le", "lo", "liye", "lia", "wise", "har", "hisab", "hisaab", "sab", "sabhi", "all", "saare", "sare",
            "sara", "saara", "pura", "poora", "puri", "pure", "overall", "kul", "sabse", "cha", "chi", "che", "chya",
            "madhe", "madhye", "la", "kiti", "ahe", "aahe", "ahet", "aahet", "sanga", "dakhva", "kay", "konta", "konte",
            "konti", "aani", "ani", "mag", "kahan", "kidhar", "koi", "kuch", "total", "qty", "quantity", "kitnai", "bolna",
            "batana", "dikhana", "chal", "chalo", "kab", "kaise", "kyu", "kyun", "matlab", "matlb", "mtlb", "yani", "unka",
            "uska", "iska", "inka", "wahi", "vahi", "same"
        ),
        listOf(
            "में", "मे", "मैं", "मै", "का", "की", "के", "को", "से", "है", "हैं", "हे", "कितना", "कितने", "कितनी", "क्या", "माल",
            "स्टॉक", "नंबर", "साइज", "साइज़", "जोड़ी", "जोड़े", "जोडी", "पीस", "बताओ", "बताइए", "बताना", "बता", "दिखाओ",
            "दिखाइए", "सब", "सभी", "सारे", "सारा", "पूरा", "पूरे", "वाला", "वाले", "वाली", "कंपनी", "ब्रांड", "और", "अब", "फिर",
            "भी", "ये", "यह", "वो", "वह", "जो", "कौन", "कौनसा", "कौनसी", "कौनसे", "पास", "दुकान", "चाहिए", "बचा", "बचे",
            "बाकी", "टोटल", "कुल", "आर्टिकल", "आइटम", "कलर", "रंग", "टाइप", "डिटेल", "लिस्ट", "हर", "चा", "ची", "चे", "च्या",
            "मध्ये", "ला", "किती", "आहे", "आहेत", "सांगा", "दाखवा", "काय", "कोणता", "कोणते", "कोणती", "आणि", "मग", "एकूण",
            "सगळे", "सगळा", "उपलब्ध", "मिलेगा", "मिलेगी", "भाई", "जी", "ठीक", "बस", "सिर्फ", "एक", "बार", "देखो", "करो",
            "दो", "दे", "ना", "तो", "था", "थे", "थी", "हुआ", "लो", "लिए", "वाइज", "हिसाब", "कोई", "कुछ", "मतलब", "यानी"
        )
    )

    private val OUT = Words(
        listOf("out", "khatam", "khatm", "khtm", "khatham", "nahi", "nhi", "nahin", "nai", "zero", "missing", "finish",
            "finished", "khali", "empty", "nil", "soldout"),
        listOf("खत्म", "ख़त्म", "नहीं", "नही", "नाही", "शून्य", "खाली", "संपला", "संपले", "संपली", "ज़ीरो", "जीरो")
    )
    private val LOW = Words(listOf("low", "kam", "kami", "thoda", "thode", "thodi", "less", "short"), listOf("कम", "कमी", "थोड़ा", "थोड़े"))
    private val OVER = Words(
        listOf("overstock", "over", "jyada", "jiyada", "zyada", "jada", "jaada", "bahut", "bohot", "bahot", "extra", "jast",
            "jasta", "jaast", "adhik", "excess"),
        listOf("ज्यादा", "ज़्यादा", "जास्त", "बहुत", "अधिक", "ओवरस्टॉक", "ओवर")
    )
    private val TOTALW = Words(listOf("total", "kul", "overall", "sum", "ekun"), listOf("टोटल", "कुल", "एकूण"))
    private val DETAILW = Words(listOf("detail", "details", "list", "dikhao", "dikha", "dikhaiye", "show", "breakup"), listOf("डिटेल", "लिस्ट", "दिखाओ", "दाखवा", "विस्तार"))
    private val GROUPW = Words(listOf("wise", "vise", "har", "hisab", "hisaab", "alag", "breakdown", "according", "each", "every"), listOf("वाइज", "हर", "हिसाब", "अलग", "प्रत्येक"))
    private val WHICH = Words(
        listOf("kaunsa", "konsa", "kaunse", "konse", "kaunsi", "konsi", "kis", "kise", "kisme", "kiske", "which", "konta", "konte", "konti"),
        listOf("कौनसा", "कौन", "कौनसी", "कौनसे", "किस", "किसमें", "कोणता", "कोणते", "कोणती")
    )
    private val F_BRAND = Words(listOf("brand", "brands", "company", "companies", "kampani", "kampni", "compani"), listOf("कंपनी", "ब्रांड", "कंपन्या"))
    private val F_SIZE = Words(listOf("size", "sizes", "saiz", "number", "numbers", "nambar"), listOf("नंबर", "साइज", "साइज़"))
    private val F_COLOUR = Words(listOf("colour", "color", "colours", "colors", "rang", "kalar"), listOf("रंग", "कलर"))
    private val F_TYPE = Words(listOf("type", "types", "variety", "prakar", "category", "categories", "catagory", "katagari"), listOf("प्रकार", "कैटेगरी", "टाइप"))
    private val UNIT = Words(listOf("number", "no", "num", "nambar", "nmbr", "nbr", "numbar", "size", "saiz"), listOf("नंबर", "साइज", "साइज़", "नंबरचा", "नंबरची", "नंबरचे"))
    private val RANGE = Words(listOf("se", "to", "till", "tak", "upto"), listOf("से", "ते", "तक"))
    private val PRICE = Words(
        listOf("rs", "rupaye", "rupay", "rupees", "rupee", "rupya", "price", "rate", "mrp", "kimat", "kimmat", "keemat", "daam", "dam", "budget"),
        listOf("रुपये", "रुपए", "रुपया", "कीमत", "किंमत", "दाम", "रेट", "प्राइस")
    )
    private val BELOW = Words(listOf("niche", "neeche", "nichay", "kam", "under", "below", "less", "andar", "tak", "upto", "within"), listOf("नीचे", "कम", "अंदर", "तक", "खाली"))
    private val ABOVE = Words(listOf("upar", "uper", "above", "jyada", "zyada", "jada", "more", "over", "plus"), listOf("ऊपर", "उपर", "ज्यादा", "ज़्यादा", "वर", "जास्त"))
    private val ALLW = Words(
        listOf("sab", "sabhi", "all", "saare", "sare", "sara", "saara", "pura", "poora", "puri", "pure", "overall", "everything", "sagla", "sagle"),
        listOf("सब", "सभी", "सारे", "सारा", "पूरा", "पूरे", "पूरी", "सगळे", "सगळा", "सगळ्या")
    )
    private val FOLLOW = Words(listOf("aur", "or", "and", "ab", "phir", "fir", "also", "ani", "aani", "mag", "then"), listOf("और", "फिर", "अब", "आणि", "मग"))
    private val STOCKW = Words(
        listOf("maal", "mal", "stock", "stok", "pair", "pairs", "jodi", "jode", "pcs", "piece", "pieces", "available", "kitna",
            "kitne", "kitni", "size", "number", "colour", "color", "article", "bacha", "bache"),
        listOf("माल", "स्टॉक", "जोड़ी", "जोड़े", "पीस", "उपलब्ध", "कितना", "कितने", "कितनी", "साइज", "नंबर", "कलर", "बचा", "बचे", "किती")
    )
    private val SENIOR = Words(listOf("senior", "seniour", "sinior", "sr", "buzurg", "budhe", "budha"), listOf("सीनियर", "बुजुर्ग", "बूढ़े", "वृद्ध", "ज्येष्ठ"))

    /** Questions about sales, bills, tasks, orders, suppliers, customers: the other answers handle them. */
    private val OTHER = RawWords(
        "bika", "bike", "biki", "bikri", "bikree", "sale", "sales", "sold", "becha", "bechi", "beche", "bill", "bills",
        "aaj", "today", "kal", "yesterday", "kamai", "income", "revenue", "galla", "बिका", "बिकी", "बिके", "बिक्री", "बेचा",
        "बिल", "आज", "कल", "विक्री", "गल्ला", "task", "tasks", "reminder", "yaad", "kaam", "काम", "याद", "help", "madad",
        "मदद", "compare", "tulna", "तुलना", "hafta", "hafte", "week", "weekly", "mahina", "month", "monthly", "हफ्ते",
        "महीना", "reorder", "restock", "mangwa", "mangwana", "mangana", "मंगवा", "मंगवाना", "purchase", "kharid",
        "kharidna", "kharido", "खरीद", "order", "orders", "ऑर्डर", "parcel", "courier", "shipping", "supplier", "suplier",
        "vendor", "सप्लायर", "payment", "payments", "paisa", "paise", "पैसा", "पैसे", "customer", "customers", "grahak",
        "ग्राहक", "staff", "salary", "expense", "kharcha", "खर्चा", "transport"
    )

    /** Dues words. "baki" can also mean "stock left", so they count as dues only when nothing else points to stock. */
    private val DUES = RawWords("udhaar", "udhar", "udhari", "उधार", "due", "dues", "outstanding", "ledger", "credit", "baaki", "baki", "बाकी", "jama", "जमा")

    private val YES = setOf("yes", "y", "haan", "han", "ha", "haa", "haanji", "hanji", "ho", "hoy", "ok", "okay", "sahi", "correct",
        "right", "theek", "thik", "ji", "हाँ", "हां", "हा", "हो", "सही", "ठीक", "जी", "ओके")
    private val NO = setOf("no", "n", "nahi", "nhi", "nahin", "na", "galat", "wrong", "नहीं", "नही", "नाही", "ना", "गलत")

    /** Words never reported as "not understood". */
    private val SOFT = setOf("bata")

    /** Words that say a category name or type must NOT have: "LACE" is not "WITHOUT LACE". */
    private val NEG: Set<String> = listOf("without", "bina", "binaa", "non", "no").map { norm(it) }.toSet()

    /** Sections of the shop. The first matching group wins, so "KIDS BOY" is a BOY section. */
    private val CAT_GROUPS: List<Pair<String, Words>> = listOf(
        "boy" to Words(listOf("boy", "boys", "ladka", "ladke", "ladko", "mulga", "mulge"), listOf("लड़का", "लड़के", "लड़कों", "मुलगा", "मुलगे", "बॉय", "बॉयज")),
        "girl" to Words(listOf("girl", "girls", "ladki", "ladkiyan", "ladkiyon", "mulgi", "mulgya"), listOf("लड़की", "लड़कियां", "लड़कियों", "मुलगी", "मुली", "गर्ल", "गर्ल्स")),
        "kids" to Words(listOf("kids", "kid", "child", "children", "baccha", "bacche", "bachche", "bachcha", "bacho", "bachon", "chote", "chhote"),
            listOf("बच्चे", "बच्चा", "बच्चों", "किड्स", "मुलं", "मुले", "लहान")),
        "women" to Words(listOf("women", "womens", "woman", "ladies", "lady", "ladis", "ledis", "ladys", "female", "females", "mahila", "aurat", "aurton", "bayka", "stri"),
            listOf("लेडीज", "लेडीज़", "लेडिज", "महिला", "महिलाओं", "औरत", "औरतों", "बायका", "स्त्री", "स्त्रिया", "वूमेन", "वुमन")),
        "men" to Words(listOf("men", "mens", "man", "gents", "gent", "jents", "male", "males", "purush", "mard", "gens"),
            listOf("मेन", "मेंस", "मेन्स", "पुरुष", "पुरुषों", "पुरूष", "जेंट्स", "जेन्ट्स", "मर्द", "मर्दों"))
    )
    private val CAT_LABEL = mapOf("boy" to "BOYS", "girl" to "GIRLS", "kids" to "KIDS", "women" to "LADIES", "men" to "MEN")

    /** Ways of saying a product type -> the word the type name holds. */
    private val TYPE_SYN: Map<String, String> = buildMap {
        fun add(to: String, vararg from: String) { from.forEach { put(norm(it), norm(to)) } }
        add("chappal", "chappal", "chappals", "chapple", "chaple", "chapal", "chapals", "chappl", "chapel", "chpl", "chappel", "चप्पल", "चप्पलें", "चपल")
        add("sandal", "sandal", "sandals", "sandle", "sandel", "sendal", "sendle", "सैंडल", "सेंडल", "सँडल")
        add("shoes", "shoe", "shoes", "shooz", "shoos", "juta", "joota", "jute", "joote", "jutey", "jutta", "boot", "boots", "जूते", "जूता", "शूज", "शूज़", "बूट")
        add("sports", "sport", "sports", "sporty", "स्पोर्ट्स", "स्पोर्ट")
        add("formal", "formal", "formals", "फॉर्मल", "फार्मल")
        add("slipper", "slipper", "slippers", "sliper", "hawai", "hawaai", "स्लीपर", "हवाई")
        add("school", "school", "schol", "स्कूल")
        add("belly", "belly", "bellies", "bally", "बेली")
        add("loafer", "loafer", "loafers", "lofar", "लोफर")
    }

    /** Colour names in Hindi, Marathi and common spellings -> the English colour word. */
    private val COLOUR_SYN: Map<String, String> = buildMap {
        fun add(to: String, vararg from: String) { from.forEach { put(norm(it), norm(to)) } }
        add("black", "black", "blak", "blck", "blk", "kala", "kaala", "kali", "kaali", "kale", "kaale", "काला", "काली", "काले", "काळा", "काळी", "ब्लैक", "ब्लॅक")
        add("white", "white", "wite", "safed", "safeda", "sufed", "pandhra", "pandhara", "सफेद", "सफ़ेद", "पांढरा", "पांढरी", "व्हाइट", "वाइट")
        add("red", "red", "lal", "laal", "लाल", "रेड")
        add("blue", "blue", "blu", "nila", "neela", "nile", "neele", "नीला", "नीले", "निळा", "ब्लू")
        add("brown", "brown", "brawn", "broun", "bhura", "bhoora", "bhure", "tapkiri", "भूरा", "भूरे", "तपकिरी", "ब्राउन")
        add("green", "green", "grean", "hara", "hare", "hirva", "हरा", "हरे", "हिरवा", "ग्रीन")
        add("yellow", "yellow", "yelow", "pila", "peela", "pile", "पीला", "पीले", "पिवळा", "येलो")
        add("pink", "pink", "gulabi", "गुलाबी", "पिंक")
        add("grey", "grey", "gray", "slati", "slate", "ग्रे", "स्लेटी", "राखाडी")
        add("orange", "orange", "narangi", "keshri", "नारंगी", "केशरी", "ऑरेंज")
        add("purple", "purple", "jamuni", "baingani", "जामुनी", "बैंगनी", "जांभळा")
        add("golden", "golden", "gold", "sunehra", "सुनहरा", "गोल्डन")
        add("silver", "silver", "chandi", "सिल्वर", "चांदी")
        add("maroon", "maroon", "maron", "mehroon", "mahroon", "मेहरून", "मरून")
        add("navy", "navy", "nevi", "नेवी")
        add("tan", "tan", "टैन", "टॅन")
        add("camel", "camel", "camal", "kemal", "कैमल")
        add("cream", "cream", "krim", "क्रीम")
        add("beige", "beige", "beej", "बेज")
        add("olive", "olive", "oliv", "ऑलिव")
        add("khaki", "khaki", "खाकी")
    }

    /** How company names are often spoken or voice-typed -> a word of the company name (used only if that company is in the data). */
    private val BRAND_SEED: Map<String, String> = buildMap {
        fun add(to: String, vararg from: String) { from.forEach { put(norm(it), norm(to)) } }
        add("paragon", "pairvan", "pairavan", "pairagon", "paragan", "parigon", "peragon", "paragone", "perigon", "पैरागॉन", "पैरागन", "पैरवन", "पेरागॉन", "पॅरागॉन", "पैरगन", "पेरागन")
        add("ekken", "ikan", "ekan", "ikken", "eken", "ekkan", "ikkan", "ekkin", "इकन", "एकन", "एक्कन", "इक्कन", "एकेन")
        add("lakhani", "lakhni", "lakani", "lakhaani", "लखानी", "लाखानी")
        add("bata", "बाटा")
        add("relaxo", "rilaxo", "relakso", "रिलैक्सो", "रिलॅक्सो")
        add("sparx", "sparks", "spark", "स्पार्क्स", "स्पार्क")
        add("campus", "kampus", "कैंपस", "कॅम्पस")
        add("liberty", "libarty", "लिबर्टी")
        add("walkaroo", "walkaro", "वॉकारू", "वाकारू")
        add("himalaya", "himalay", "हिमालय", "हिमालया")
    }

    /** Hindi / Marathi number words for sizes. */
    private val NUMBER_WORDS: Map<String, String> = buildMap {
        fun add(n: String, vararg w: String) { w.forEach { put(norm(it), n) } }
        add("1", "ek", "एक"); add("2", "do", "don", "दो", "दोन"); add("3", "teen", "tin", "तीन"); add("4", "char", "chaar", "चार")
        add("5", "panch", "paanch", "pach", "paach", "पांच", "पाँच", "पाच"); add("6", "chhe", "chhah", "che", "chah", "saha", "छह", "छः", "छे", "सहा")
        add("7", "saat", "sat", "सात"); add("8", "aath", "aat", "आठ"); add("9", "nau", "नौ", "नऊ"); add("10", "das", "daha", "दस", "दहा")
        add("11", "gyarah", "gyara", "akra", "akara", "ग्यारह", "अकरा"); add("12", "barah", "bara", "baara", "बारह", "बारा")
        add("13", "terah", "tera", "तेरह", "तेरा"); add("14", "chaudah", "chauda", "चौदह", "चौदा")
    }

    /** Number words that also mean something else ("do" = give, "che" = of): a size only next to "number" / "size". */
    private val NEED_UNIT: Set<String> = listOf("ek", "do", "don", "tin", "tera", "che", "sat", "bara", "das", "char").map { norm(it) }.toSet()

    private val SPLIT = Regex("""[^a-z0-9\-\u0900-\u0963\u0966-\u097F]+""")
    private val NUM_UNIT = Regex("""^(\d{1,2})(no|num|number|nambar|nmbr|nbr|nu)$""")
    private val UNIT_NUM = Regex("""^(size|saiz|no|number)(\d{1,2})$""")
    private val TEACH = Regex("""^(\S+)\s*(?:=|\s(?:matlab|matlb|mtlb|means|mean|yani|yaani|mhanje|म्हणजे|मतलब|यानी|यानि)\s)\s*(.+)$""")
    private val FORGET = Regex("""^(?:forget|bhool jao|bhul jao|bhulo)\s+(\S+)$|^(\S+)\s+(?:bhool jao|bhul jao|bhulo|forget)$""")
    private val RANK = Regex("""sab ?se (jyada|zyada|jada|adhik)|\bmost\b|maximum|सबसे""")

    private fun isWord(t: Tok): Boolean =
        FILL.has(t) || OUT.has(t) || LOW.has(t) || OVER.has(t) || TOTALW.has(t) || DETAILW.has(t) || GROUPW.has(t) ||
            WHICH.has(t) || F_BRAND.has(t) || F_SIZE.has(t) || F_COLOUR.has(t) || F_TYPE.has(t) || UNIT.has(t) ||
            RANGE.has(t) || PRICE.has(t) || BELOW.has(t) || ABOVE.has(t) || ALLW.has(t) || FOLLOW.has(t) || STOCKW.has(t)

    private fun tokens(text: String): List<Tok> {
        val out = ArrayList<Tok>()
        for (w0 in plainDigits(text.lowercase()).split(SPLIT)) {
            val w = w0.trim('-')
            if (w.isEmpty()) continue
            val a = NUM_UNIT.matchEntire(w)
            val b = UNIT_NUM.matchEntire(w)
            when {
                a != null -> { out.add(Tok(a.groupValues[1])); out.add(Tok("number")) }
                b != null -> { out.add(Tok("size")); out.add(Tok(b.groupValues[2])) }
                w.contains('-') && w.none { it.isDigit() } -> w.split('-').filter { it.isNotEmpty() }.forEach { out.add(Tok(it)) }
                else -> out.add(Tok(w))
            }
        }
        return out
    }

    private fun splitWords(s: String): List<String> =
        plainDigits(s).lowercase().split(Regex("""[^a-z0-9\u0900-\u0963\u0966-\u097F]+""")).filter { it.isNotEmpty() }.map { norm(it) }

    private fun brandAlias(t: Tok): String = BRAND_SEED[t.n] ?: t.n
    private fun typeAlias(t: Tok): String = TYPE_SYN[t.n] ?: t.n
    private fun colourAlias(t: Tok): String = COLOUR_SYN[t.n] ?: t.n

    // ------------------------------------------------------------------ the data's names

    private class Term(val value: String, val words: List<String>)

    private class Vocab(products: List<Product>) {
        val brands: List<Term> = terms(products.map { it.brand })
        val types: List<Term> = terms(products.map { it.productType })
        val subs: List<Term> = terms(products.map { it.subCategory })
        val colours: List<Term> = terms(products.flatMap { p -> p.variants.map { it.colour } })
        val catParts: List<String> = products.flatMap { partsOf(it) }.distinctBy { it.uppercase() }
        val sizes: Set<String> = products.flatMap { p -> p.variants.flatMap { v -> v.sizes.map { sizeKey(it.size) } } }.toSet()
        val colourWords: Set<String> = colours.flatMap { it.words }.toSet() + COLOUR_SYN.keys + COLOUR_SYN.values
    }

    private fun terms(values: List<String>): List<Term> = values.map { it.trim() }.filter { it.isNotEmpty() }
        .distinctBy { it.uppercase() }.map { Term(it, splitWords(it)) }.filter { it.words.isNotEmpty() }

    /** "MEN, SENIOR MEN" -> [MEN, SENIOR MEN]. */
    private fun partsOf(p: Product): List<String> =
        p.category.split(',', '/', '&', '|').map { it.trim() }.filter { it.isNotEmpty() }

    private fun sizeKey(s: String): String = s.trim().lowercase().trimStart('0').ifEmpty { s.trim().lowercase() }

    private fun partMatches(part: String, key: String, senior: Boolean): Boolean {
        val ws = tokens(part)
        val isSenior = ws.any { SENIOR.has(it) }
        if (isSenior != senior) return false
        if (key == "any") return true
        val g = CAT_GROUPS.firstOrNull { grp -> ws.any { grp.second.has(it) } }?.first ?: return false
        return g == key || (key == "kids" && (g == "boy" || g == "girl"))
    }

    /**
     * The values of one field that the question names. The value with the most of its words in the question wins:
     * "lakhani" -> LAKHANI and LAKHANI TOUCH, "lakhani touch" -> only LAKHANI TOUCH, "shoes" -> SPORTS SHOES and FORMAL SHOES.
     * [weak] words (a colour, a section) never pick a longer name alone: "red" is the colour, not RED CHIEF.
     */
    private fun pick(terms: List<Term>, toks: List<Tok>, weak: (Tok) -> Boolean = { false }, map: (Tok) -> String): List<Term> {
        val free = toks.filter { !it.used && !isWord(it) }
        if (free.isEmpty() || terms.isEmpty()) return emptyList()
        var best = 0
        val found = ArrayList<Pair<Term, List<Tok>>>()
        for (term in terms) {
            val used = ArrayList<Tok>()
            val joined = term.words.joinToString("")
            val whole = if (term.words.size > 1 && joined.length >= 5) free.firstOrNull { map(it) == joined } else null
            if (whole != null) used.add(whole)
            else for (w in term.words) {
                val tk = free.firstOrNull { it !in used && strength(map(it), w) >= 2 }
                if (tk != null) used.add(tk)
            }
            if (used.isEmpty()) continue
            val count = if (whole != null) term.words.size else used.size
            if (count < term.words.size) {
                val missing = term.words.filter { w -> used.none { strength(map(it), w) >= 2 } }
                if (missing.any { it in NEG }) continue
                if (used.all { weak(it) }) continue
            }
            if (count > best) { best = count; found.clear() }
            if (count == best) found.add(term to used)
        }
        found.forEach { (_, u) -> u.forEach { it.used = true } }
        return found.map { it.first }
    }

    /** The closest name for a word that matched nothing, to ask "Did you mean ...?". */
    private fun guess(t: Tok, v: Vocab): String? {
        var best = 0
        var target: String? = null
        fun check(prefix: String, terms: List<Term>, mapped: String) {
            for (term in terms) for (w in term.words) {
                val s = strength(mapped, w)
                if (s > best) { best = s; target = prefix + term.value }
            }
        }
        check("B:", v.brands, brandAlias(t))
        check("T:", v.types, typeAlias(t))
        check("S:", v.subs, t.n)
        check("C:", v.colours, colourAlias(t))
        return if (best >= 1) target else null
    }

    private fun findArticles(products: List<Product>, w: String): List<Product> {
        val compact = w.replace("-", "")
        val exact = products.filter { p ->
            val a = p.article.trim().lowercase()
            a == w || a.replace(Regex("[^a-z0-9]"), "") == compact
        }
        if (exact.isNotEmpty()) return exact
        val digits = w.filter { it.isDigit() }.trimStart('0')
        if (digits.isEmpty()) return emptyList()
        val letters = w.filter { it.isLetter() }
        return products.filter { p ->
            val a = p.article.lowercase()
            val partHit = a.split(Regex("[^a-z0-9]+")).any { part ->
                part.any { it.isDigit() } && part.filter { it.isDigit() }.trimStart('0') == digits &&
                    (letters.isEmpty() || part.filter { it.isLetter() } == letters || a.contains(letters))
            }
            partHit || (letters.isEmpty() && digits.length >= 4 && a.filter { it.isDigit() }.trimStart('0') == digits)
        }
    }

    private fun sizeOf(t: Tok, i: Int, toks: List<Tok>, sizes: Set<String>): String? {
        if (t.used) return null
        if (t.raw.all { it.isDigit() }) {
            if (t.raw.length > 2 || t.raw.startsWith("0")) return null
            val k = sizeKey(t.raw)
            return if (k in sizes) k else null
        }
        val k = NUMBER_WORDS[t.n] ?: return null
        if (k !in sizes) return null
        if (t.n in NEED_UNIT) {
            val near = (i > 0 && UNIT.has(toks[i - 1])) || (i < toks.lastIndex && UNIT.has(toks[i + 1]))
            if (!near) return null
        }
        return k
    }

    /** "6 se 9" -> 6, 7, 8, 9. Kids sizes run 12, 13, 1, 2, so "12 se 2" goes round. */
    private fun sizeRange(a: String, b: String, sizes: Set<String>): List<String> {
        val x = a.toDoubleOrNull() ?: return listOf(a, b)
        val y = b.toDoubleOrNull() ?: return listOf(a, b)
        return sizes.filter { s ->
            val n = s.toDoubleOrNull() ?: return@filter false
            if (x <= y) n in x..y else (n >= x || n <= y) && n <= 14.0
        }.sortedBy { it.toDoubleOrNull() ?: 0.0 }
    }

    // ------------------------------------------------------------------ taught words

    private fun parseWords(s: String): MutableMap<String, String> {
        val m = LinkedHashMap<String, String>()
        s.lines().forEach { l ->
            val i = l.indexOf('\t')
            if (i > 0 && i < l.length - 1) m[l.substring(0, i)] = l.substring(i + 1)
        }
        return m
    }

    private fun wordsText(m: Map<String, String>): String = m.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    private fun saveWord(d: AssistantData, taught: MutableMap<String, String>, key: String, target: String) {
        taught[key] = target
        d.saveWords(wordsText(taught))
    }

    private fun targetLabel(t: String): String {
        val v = t.substringAfter(':')
        return when (t.substringBefore(':')) {
            "B" -> "$v (company)"
            "T" -> "$v (type)"
            "S" -> "$v (category)"
            "C" -> "$v (colour)"
            "G" -> {
                val senior = v.startsWith("senior ")
                val key = v.removePrefix("senior ")
                ((if (senior) "SENIOR " else "") + (if (key == "any") "" else (CAT_LABEL[key] ?: key.uppercase()))).trim() + " (section)"
            }
            else -> v
        }
    }

    /** What a taught word points to: a company, type, category, colour or section of this phone's data. */
    private fun resolveTarget(right: String, products: List<Product>): String? {
        val toks = tokens(right)
        if (toks.isEmpty()) return null
        val senior = toks.any { SENIOR.has(it) }
        val cat = CAT_GROUPS.firstOrNull { g -> toks.any { g.second.has(it) } }?.first
        if (cat != null || senior) return "G:" + (if (senior) "senior " else "") + (cat ?: "any")
        val v = Vocab(products)
        pick(v.brands, toks) { brandAlias(it) }.firstOrNull()?.let { return "B:" + it.value }
        pick(v.types, toks) { typeAlias(it) }.firstOrNull()?.let { return "T:" + it.value }
        pick(v.subs, toks) { it.n }.firstOrNull()?.let { return "S:" + it.value }
        pick(v.colours, toks) { colourAlias(it) }.firstOrNull()?.let { return "C:" + it.value }
        return null
    }

    /** "pairvan = paragon", "pairvan matlab paragon", "forget pairvan". Null when the text is not a teaching. */
    private fun teach(text: String, products: List<Product>, taught: MutableMap<String, String>, d: AssistantData): String? {
        FORGET.find(text)?.let { m ->
            val w = m.groupValues[1].ifEmpty { m.groupValues[2] }.trim()
            val key = norm(w)
            return if (taught.remove(key) != null) {
                d.saveWords(wordsText(taught))
                "Forgot the word \"$w\"."
            } else "I had not learned the word \"$w\"."
        }
        val m = TEACH.find(text) ?: return null
        val isEq = text.contains('=')
        val left = m.groupValues[1].trim('"', '\'')
        val right = m.groupValues[2].trim().trim('"', '\'', '.', '?')
        if (left.any { it.isDigit() } || left.length < 2) return if (isEq) "Teach one word at a time, like this: pairvan = PARAGON" else null
        val target = resolveTarget(right, products)
            ?: return if (isEq) "I could not find \"$right\" in this phone's companies, types, categories, colours or sections." else null
        saveWord(d, taught, norm(left), target)
        return "Learned: \"$left\" = ${targetLabel(target)}. I will remember it on every phone.\nNow ask, for example: $left 7 number kitna hai"
    }

    // ------------------------------------------------------------------ the answer

    fun answer(question: String, d: AssistantData, ctx: Ctx): String? {
        val text = plainDigits(question).lowercase().trim()
        if (text.isEmpty()) return null
        val products = d.products
        val taught = parseWords(d.words())
        val bare = text.trim(' ', '.', '!', '?', ',')

        // 1) the reply to "Did you mean ...?"
        val pend = ctx.pending
        if (pend != null) {
            ctx.pending = null
            if (bare in YES) {
                saveWord(d, taught, pend.key, pend.target)
                val again = answer(pend.question, d, ctx) ?: ""
                return "Learned: \"${pend.word}\" = ${targetLabel(pend.target)}. I will remember it.\n\n$again".trim()
            }
            if (bare in NO) return "OK. To teach me a word, type it like this: ${pend.word} = COMPANY NAME"
        }

        // 2) teaching a word
        teach(text, products, taught, d)?.let { return it }

        val toks = tokens(text)
        if (toks.isEmpty()) return null
        if (toks.any { OTHER.has(it) }) return null
        val v = Vocab(products)

        // 3) price: "500 ke niche", "1000 se upar", "500 se 800 rs", "₹500"
        var priceMin: Double? = null
        var priceMax: Double? = null
        val rupee = question.contains('₹')
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used) continue
            val num = t.raw.toIntOrNull() ?: continue
            if (num < 50) continue
            val priceCtx = rupee || (maxOf(0, i - 2)..minOf(toks.lastIndex, i + 3)).any { PRICE.has(toks[it]) }
            val j = i + 2
            val num2 = if (j <= toks.lastIndex && RANGE.has(toks[i + 1])) toks[j].raw.toIntOrNull() else null
            if (num2 != null && num2 >= 50 && (priceCtx || (num % 50 == 0 && num2 % 50 == 0))) {
                priceMin = minOf(num, num2).toDouble(); priceMax = maxOf(num, num2).toDouble()
                t.used = true; toks[i + 1].used = true; toks[j].used = true
                continue
            }
            val dir = ((i + 1)..minOf(toks.lastIndex, i + 3)).firstOrNull { BELOW.has(toks[it]) || ABOVE.has(toks[it]) }
            if (dir != null && (priceCtx || num % 50 == 0)) {
                if (BELOW.has(toks[dir])) priceMax = num.toDouble() else priceMin = num.toDouble()
                t.used = true; toks[dir].used = true
                continue
            }
            if (priceCtx) { priceMin = num * 0.9; priceMax = num * 1.1; t.used = true }
        }

        // 4) sizes: "7", "7 number", "saat number", "6 se 9", "7-8", "7 aur 8". "3 se jyada" is a limit, not a size.
        var overLimit = OVER_LIMIT
        val sizes = LinkedHashSet<String>()
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used) continue
            if (i + 2 <= toks.lastIndex && t.raw.length <= 2 && t.raw.all { it.isDigit() } && RANGE.has(toks[i + 1]) && OVER.has(toks[i + 2])) {
                overLimit = t.raw.toInt(); t.used = true; toks[i + 1].used = true
                continue
            }
            val k = sizeOf(t, i, toks, v.sizes) ?: continue
            if (i + 2 <= toks.lastIndex && RANGE.has(toks[i + 1])) {
                val k2 = sizeOf(toks[i + 2], i + 2, toks, v.sizes)
                if (k2 != null) {
                    sizes.addAll(sizeRange(k, k2, v.sizes)); t.used = true; toks[i + 1].used = true; toks[i + 2].used = true
                    continue
                }
            }
            sizes.add(k); t.used = true
        }
        for (t in toks) {
            if (t.used || !t.raw.contains('-')) continue
            val parts = t.raw.split('-')
            if (parts.size == 2 && parts.all { p -> p.length in 1..2 && p.all { it.isDigit() } && sizeKey(p) in v.sizes }) {
                sizes.addAll(sizeRange(sizeKey(parts[0]), sizeKey(parts[1]), v.sizes)); t.used = true
            }
        }

        // 5) article numbers: "4008", "cw306", "078", "851-6096"
        val codeIds = LinkedHashSet<String>()
        val idLabels = ArrayList<String>()
        var badCode: String? = null
        var badIsSize = false
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used || !t.digits) continue
            t.used = true
            val found = findArticles(products, t.raw)
            if (found.isEmpty()) {
                if (badCode == null) {
                    badCode = t.raw
                    badIsSize = t.raw.length <= 2 && ((i > 0 && UNIT.has(toks[i - 1])) || (i < toks.lastIndex && UNIT.has(toks[i + 1])))
                }
                continue
            }
            codeIds.addAll(found.map { it.id }); idLabels.add(t.raw.uppercase())
        }

        // 6) words the owner taught ("pairvan = PARAGON")
        var catKey: String? = null
        var senior = false
        val types = LinkedHashSet<String>()
        val subs = LinkedHashSet<String>()
        val brands = LinkedHashSet<String>()
        val colours = LinkedHashSet<String>()
        var taughtHit = false
        for (t in toks) {
            if (t.used) continue
            val target = taught[t.n] ?: continue
            t.used = true; taughtHit = true
            val value = target.substringAfter(':')
            when (target.substringBefore(':')) {
                "B" -> v.brands.firstOrNull { it.value.equals(value, true) }?.let { brands.add(it.value) }
                "T" -> v.types.firstOrNull { it.value.equals(value, true) }?.let { types.add(it.value) }
                "S" -> v.subs.firstOrNull { it.value.equals(value, true) }?.let { subs.add(it.value) }
                "C" -> v.colours.firstOrNull { it.value.equals(value, true) }?.let { colours.add(it.value) }
                "G" -> { if (catKey == null) catKey = value.removePrefix("senior "); if (value.startsWith("senior ")) senior = true }
            }
        }

        // 7) section: men, ladies, boys, girls, kids, senior
        for (t in toks) {
            if (t.used) continue
            if (SENIOR.has(t)) { senior = true; t.used = true; continue }
            val g = CAT_GROUPS.firstOrNull { it.second.has(t) }?.first ?: continue
            if (catKey == null) catKey = g
            t.used = true
        }
        if (senior && catKey == null) catKey = "any"
        val ck = catKey
        val cats: Set<String> = if (ck == null) emptySet() else v.catParts.filter { partMatches(it, ck, senior) }.toSet()

        // 8) type, category, company, colour (in this order; each word is used once)
        types.addAll(pick(v.types, toks) { typeAlias(it) }.map { it.value })
        subs.addAll(pick(v.subs, toks) { it.n }.map { it.value })
        val askedType = toks.firstOrNull { !it.used && TYPE_SYN.containsKey(it.n) }
        for (i in toks.indices) {   // "bata do" = "tell me", not the company BATA
            if (toks[i].raw == "bata" && i < toks.lastIndex && toks[i + 1].raw in setOf("do", "de", "dena", "dijiye", "na")) toks[i].used = true
        }
        val softForBrand: (Tok) -> Boolean = { t ->
            colourAlias(t) in v.colourWords || CAT_GROUPS.any { it.second.has(t) } || TYPE_SYN.containsKey(t.n)
        }
        brands.addAll(pick(v.brands, toks, softForBrand) { brandAlias(it) }.map { it.value })
        colours.addAll(pick(v.colours, toks) { colourAlias(it) }.map { it.value })
        val askedColour = toks.firstOrNull { !it.used && COLOUR_SYN.containsKey(it.n) }

        // 9) other words: an article or model name ("jalsa", "typ"), else a guess to confirm, else not understood
        val nameSets = ArrayList<Set<String>>()
        val unknown = ArrayList<String>()
        var pending: Pending? = null
        for (t in toks) {
            if (t.used || isWord(t) || t.digits || t.raw.length < 3) continue
            val hit = products.filter { p -> splitWords(p.article + " " + p.name).any { it == t.n } }.map { it.id }.toSet()
            if (hit.isNotEmpty()) { nameSets.add(hit); idLabels.add(t.raw.uppercase()); t.used = true; continue }
            if (pending == null && t.raw.length >= 4) {
                val g = guess(t, v)
                if (g != null) { pending = Pending(t.raw, t.n, g, question); t.used = true; continue }
            }
            if (t.raw.length >= 4 && t.raw !in SOFT) unknown.add(t.raw)
        }
        var ids: Set<String> = codeIds
        if (nameSets.isNotEmpty()) {
            val names: Set<String> = nameSets.reduce { a, b -> a intersect b }.ifEmpty { nameSets.flatten().toSet() }
            ids = if (ids.isEmpty()) names else (ids intersect names).ifEmpty { ids }
        }

        // 10) what is asked
        fun free(w: Words) = toks.any { !it.used && w.has(it) }
        val out = free(OUT)
        val low = free(LOW)
        val rank = RANK.containsMatchIn(text)
        val over = free(OVER) && !rank
        val total = free(TOTALW) && !free(DETAILW)
        val explicitAll = free(ALLW)
        val stockWord = toks.any { STOCKW.has(it) }
        val dues = toks.any { DUES.has(it) }

        val fresh = Ask(
            catKey = ck, senior = senior, cats = cats, types = types, subs = subs, brands = brands, ids = ids,
            idLabel = idLabels.joinToString(" "), colours = colours, sizes = sizes, priceMin = priceMin, priceMax = priceMax
        )
        val anyIntent = out || low || over || rank || total || toks.any { GROUPW.has(it) || WHICH.has(it) }
        if (badCode != null && codeIds.isEmpty() && !fresh.any) {
            return if (badIsSize) "No item in this phone has size $badCode."
            else "Article $badCode is not in this phone's data. Check the number and try again."
        }
        if (dues && !fresh.any && !stockWord) return null
        // a word that is probably a company / type / colour, and nothing else names a part of the shop: ask first
        if (pending != null && !fresh.section && !fresh.company) {
            ctx.pending = pending
            return "Did you mean \"${pending.word}\" = ${targetLabel(pending.target)}? Reply yes and I will remember it."
        }
        if (!fresh.any && !anyIntent && !stockWord && !taughtHit) {
            if (pending != null) {
                ctx.pending = pending
                return "Did you mean \"${pending.word}\" = ${targetLabel(pending.target)}? Reply yes and I will remember it."
            }
            return null
        }
        if (askedType != null && fresh.types.isEmpty() && fresh.subs.isEmpty()) {
            return "No product in this phone has the type ${askedType.raw.uppercase()}. Types here: " +
                v.types.joinToString(", ") { it.value.uppercase() }.ifEmpty { "none" }
        }
        if (askedColour != null && fresh.colours.isEmpty()) {
            return "No item in this phone has the colour ${askedColour.raw.uppercase()}."
        }

        // 11) a follow-up keeps what was asked before ("aur 8 number", "aur ekken me", "black?")
        val last = ctx.last
        val first = toks.first()
        // a question about totals ("kis company ka", "size wise", "sabse jyada") starts fresh unless it begins with "aur"
        val wide = rank || toks.any { GROUPW.has(it) || WHICH.has(it) }
        val follow = last != null && !explicitAll && (FOLLOW.has(first) || (!fresh.section && !fresh.company && !wide))
        val merged = if (follow && last != null) merge(fresh, last, d.money) else (fresh to emptyList<String>())
        val ask = merged.first
        val kept = merged.second
        if ((out || low) && !ask.any) return null   // the general out-of-stock / low-stock answers
        ctx.last = ask
        ctx.pending = pending

        if (ask.catKey != null && ask.cats.isEmpty()) {
            return "No product in this phone has the section ${catLabel(ask)}. Sections here: " +
                v.catParts.joinToString(", ") { it.uppercase() }.ifEmpty { "none" }
        }

        val t = title(ask, d.money)
        val group = groupField(toks, ask)
        val named = ask.ids.isNotEmpty() && ask.ids.size <= 3
        val list = products.filter { matches(it, ask) && cellsOf(it, ask).isNotEmpty() }
        val body = when {
            out -> {
                val z = list.flatMap { cellsOf(it, ask) }.filter { it.qty <= 0 }
                if (z.isEmpty()) "$t - nothing is out of stock."
                else boxes("$t - ${z.size} size(s) out of stock in ${z.map { it.p.id }.distinct().size} article(s)", z, d.money)
            }
            low -> {
                val l = list.flatMap { cellsOf(it, ask) }.filter { it.qty in 1..d.lowThreshold }
                if (l.isEmpty()) "$t - nothing is low (${d.lowThreshold} or fewer)."
                else boxes("$t - ${l.size} size(s) low (${d.lowThreshold} or fewer)", l, d.money)
            }
            rank -> if (group != null) grouped(list, ask, t, group, true) else topArticles(list, ask, t, d.money)
            over -> {
                val o = list.flatMap { cellsOf(it, ask) }.filter { it.qty > overLimit }
                if (o.isEmpty()) "$t - no size has more than $overLimit pairs."
                else boxes("$t - overstock: ${o.size} size(s) with more than $overLimit pairs", o, d.money)
            }
            named -> {
                val ps = products.filter { it.id in ask.ids }
                val byBrand = if (ask.brands.isEmpty()) ps else ps.filter { p -> ask.brands.any { it.equals(p.brand.trim(), true) } }.ifEmpty { ps }
                articles(byBrand, ask, d.money)
            }
            group != null -> grouped(list, ask, t, group, false)
            total -> totalText(list, ask, t)
            else -> detail(list, ask, t, d.money, ask.ids.isNotEmpty())
        }

        val notes = StringBuilder()
        if (pending != null) notes.append("\n\nDid you mean \"${pending.word}\" = ${targetLabel(pending.target)}? Reply yes and I will remember it.")
        if (unknown.isNotEmpty()) {
            val example = v.brands.firstOrNull()?.value?.uppercase() ?: "PARAGON"
            notes.append("\n\nI did not understand: ${unknown.take(3).joinToString(", ")}. Teach me like this: ${unknown.first()} = $example")
        }
        val keptNote = if (kept.isEmpty()) "" else "(Same as last question: ${kept.joinToString(" · ")})\n"
        return keptNote + body + notes
    }

    /** A follow-up: what the new question does not say is taken from the last one. Also returns what was taken. */
    private fun merge(n: Ask, last: Ask, money: (Double) -> String): Pair<Ask, List<String>> {
        val newIds = n.ids.isNotEmpty()
        val takeCat = n.catKey == null && !newIds && last.catKey != null
        val takeTypes = n.types.isEmpty() && !newIds && last.types.isNotEmpty()
        val takeSubs = n.subs.isEmpty() && !newIds && last.subs.isNotEmpty()
        val takeBrands = n.brands.isEmpty() && !newIds && last.brands.isNotEmpty()
        val takeIds = !newIds && n.brands.isEmpty() && !n.section && last.ids.isNotEmpty()
        val takeCol = n.colours.isEmpty() && last.colours.isNotEmpty()
        val takeSize = n.sizes.isEmpty() && last.sizes.isNotEmpty()
        val takePrice = n.priceMin == null && n.priceMax == null && (last.priceMin != null || last.priceMax != null)
        val keptAsk = Ask(
            catKey = if (takeCat) last.catKey else null, senior = takeCat && last.senior, cats = if (takeCat) last.cats else emptySet(),
            types = if (takeTypes) last.types else emptySet(), subs = if (takeSubs) last.subs else emptySet(),
            brands = if (takeBrands) last.brands else emptySet(), ids = if (takeIds) last.ids else emptySet(),
            idLabel = if (takeIds) last.idLabel else "", colours = if (takeCol) last.colours else emptySet(),
            sizes = if (takeSize) last.sizes else emptySet(),
            priceMin = if (takePrice) last.priceMin else null, priceMax = if (takePrice) last.priceMax else null
        )
        val ask = Ask(
            catKey = if (takeCat) last.catKey else n.catKey, senior = if (takeCat) last.senior else n.senior,
            cats = if (takeCat) last.cats else n.cats,
            types = if (takeTypes) last.types else n.types, subs = if (takeSubs) last.subs else n.subs,
            brands = if (takeBrands) last.brands else n.brands, ids = if (takeIds) last.ids else n.ids,
            idLabel = if (takeIds) last.idLabel else n.idLabel, colours = if (takeCol) last.colours else n.colours,
            sizes = if (takeSize) last.sizes else n.sizes,
            priceMin = if (takePrice) last.priceMin else n.priceMin, priceMax = if (takePrice) last.priceMax else n.priceMax
        )
        return ask to labels(keptAsk, money)
    }

    /** Totals by company, size, colour or type: "men chappal size wise", "paragon kaunse size hai", "kis company ka". */
    private fun groupField(toks: List<Tok>, a: Ask): Char? {
        if (toks.none { GROUPW.has(it) || WHICH.has(it) }) return null
        return when {
            toks.any { F_BRAND.has(it) } && a.brands.isEmpty() && a.ids.isEmpty() -> 'B'
            toks.any { F_COLOUR.has(it) } && a.colours.isEmpty() -> 'C'
            toks.any { F_SIZE.has(it) } && a.sizes.isEmpty() -> 'S'
            toks.any { F_TYPE.has(it) } && a.types.isEmpty() -> 'T'
            else -> null
        }
    }

    private fun matches(p: Product, a: Ask): Boolean {
        if (a.ids.isNotEmpty() && p.id !in a.ids) return false
        if (a.brands.isNotEmpty() && a.brands.none { it.equals(p.brand.trim(), true) }) return false
        if (a.types.isNotEmpty() && a.types.none { it.equals(p.productType.trim(), true) }) return false
        if (a.subs.isNotEmpty() && a.subs.none { it.equals(p.subCategory.trim(), true) }) return false
        if (a.catKey != null && partsOf(p).none { part -> a.cats.any { it.equals(part, true) } }) return false
        val lo = a.priceMin
        val hi = a.priceMax
        if (lo != null && p.price < lo) return false
        if (hi != null && p.price > hi) return false
        return true
    }

    private fun cellsOf(p: Product, a: Ask): List<Cell> = p.variants
        .filter { v -> a.colours.isEmpty() || a.colours.any { it.equals(v.colour.trim(), true) } }
        .flatMap { v -> v.sizes.filter { a.sizes.isEmpty() || sizeKey(it.size) in a.sizes }.map { Cell(p, v.colour, it.size, it.qty) } }

    private fun catLabel(a: Ask): String {
        val k = a.catKey ?: return ""
        val base = if (k == "any") "" else (CAT_LABEL[k] ?: k.uppercase())
        return ((if (a.senior) "SENIOR " else "") + base).trim()
    }

    private fun sizeText(sizes: Set<String>): String = sizes.sortedBy { it.toDoubleOrNull() ?: 999.0 }.joinToString(", ")

    private fun labels(a: Ask, money: (Double) -> String): List<String> {
        val l = ArrayList<String>()
        if (a.catKey != null) l.add(catLabel(a))
        if (a.types.isNotEmpty()) l.add(a.types.joinToString("/") { it.uppercase() })
        if (a.subs.isNotEmpty()) l.add(a.subs.joinToString("/") { it.uppercase() })
        if (a.brands.isNotEmpty()) l.add(a.brands.joinToString(" + ") { it.uppercase() })
        if (a.ids.isNotEmpty()) l.add(a.idLabel.ifBlank { "${a.ids.size} article(s)" })
        if (a.colours.isNotEmpty()) l.add(a.colours.joinToString("/") { it.uppercase() })
        if (a.sizes.isNotEmpty()) l.add("Size " + sizeText(a.sizes))
        val lo = a.priceMin
        val hi = a.priceMax
        when {
            lo != null && hi != null -> l.add("${money(lo)} - ${money(hi)}")
            hi != null -> l.add("Under ${money(hi)}")
            lo != null -> l.add("Above ${money(lo)}")
        }
        return l
    }

    private fun title(a: Ask, money: (Double) -> String): String = labels(a, money).ifEmpty { listOf("All items") }.joinToString(" · ")

    private fun titleText(p: Product): String {
        val name = p.name.trim()
        val article = p.article.trim()
        val title = if (name.contains(article, true)) name else "$article $name".trim()
        val brandTxt = p.brand.trim().takeIf { it.isNotBlank() && !title.contains(it, true) }?.let { " ($it)" } ?: ""
        return title + brandTxt
    }

    /** One article in the box layout: header with photo, then each colour with the asked sizes (0 shown too). */
    private fun articleBlock(p: Product, a: Ask, money: (Double) -> String): String? {
        val blocks = ArrayList<String>()
        var total = 0
        for (v in p.variants) {
            if (a.colours.isNotEmpty() && a.colours.none { it.equals(v.colour.trim(), true) }) continue
            val cells = v.sizes.filter { a.sizes.isEmpty() || sizeKey(it.size) in a.sizes }
            if (cells.isEmpty()) continue
            val sum = cells.sumOf { it.qty.coerceAtLeast(0) }
            total += sum
            blocks.add(boxLine(v.colour.uppercase(), sum, cells.map { it.size.trim() to it.qty }))
        }
        if (blocks.isEmpty()) return null
        // one size asked: that size's own price (MRP is kept per size)
        val sizePrice = if (a.sizes.size == 1) p.variants.flatMap { it.sizes }
            .firstOrNull { sizeKey(it.size) in a.sizes && it.price > 0.0 }?.price else null
        return headLine(p, total, money, sizePrice) + "\n" + blocks.joinToString("\n")
    }

    /** Articles named by number or name: every colour, 0 shown too. */
    private fun articles(ps: List<Product>, a: Ask, money: (Double) -> String): String =
        ps.take(MAX_ARTICLES).joinToString("\n\n") { p ->
            articleBlock(p, a, money) ?: run {
                val name = titleText(p)
                when {
                    a.colours.isNotEmpty() && p.variants.none { v -> a.colours.any { it.equals(v.colour.trim(), true) } } ->
                        "$name\n${a.colours.joinToString("/") { it.uppercase() }} colour is not in this article."
                    a.sizes.isNotEmpty() -> "$name\nThis article has no size ${sizeText(a.sizes)}."
                    else -> "$name\nNo stock entry in this article."
                }
            }
        }

    /** The usual answer: total on top, then only the articles that have stock, in the box layout. */
    private fun detail(list: List<Product>, a: Ask, t: String, money: (Double) -> String, showZero: Boolean): String {
        val rows = list.map { p -> p to cellsOf(p, a).sumOf { it.qty.coerceAtLeast(0) } }
        val shown = if (showZero) rows else rows.filter { it.second > 0 }
        val zero = rows.count { it.second <= 0 }
        val total = rows.sumOf { it.second }
        if (shown.isEmpty()) {
            return "$t - no piece in stock." + (if (zero > 0) "\n$zero article(s) have it at 0 pcs. Add 'khatam' to the question to see them." else "")
        }
        val sorted = if (a.sizes.isNotEmpty() || a.colours.isNotEmpty()) shown.sortedByDescending { it.second } else shown.sortedBy { it.first.article }
        val body = sorted.take(MAX_ARTICLES).mapNotNull { articleBlock(it.first, a, money) }.joinToString("\n\n")
        val more = if (sorted.size > MAX_ARTICLES) "\n\n...and ${sorted.size - MAX_ARTICLES} more article(s). Add a company, size or colour to the question to see fewer." else ""
        val zeroTxt = if (!showZero && zero > 0) "\n\nAlso $zero article(s) with 0 pcs here. Add 'khatam' to the question to see them." else ""
        return "$t - ${shown.size} article(s), $total pcs in stock\n\n$body$more$zeroTxt"
    }

    /** "sabse jyada maal": the articles with the most pairs first. */
    private fun topArticles(list: List<Product>, a: Ask, t: String, money: (Double) -> String): String {
        val rows = list.map { p -> p to cellsOf(p, a).sumOf { it.qty.coerceAtLeast(0) } }.filter { it.second > 0 }.sortedByDescending { it.second }
        if (rows.isEmpty()) return "$t - no piece in stock."
        val body = rows.take(15).mapNotNull { articleBlock(it.first, a, money) }.joinToString("\n\n")
        return "$t - most stock first (top ${minOf(15, rows.size)} of ${rows.size} article(s))\n\n$body"
    }

    private fun grouped(list: List<Product>, a: Ask, t: String, field: Char, rank: Boolean): String {
        val cells = list.flatMap { cellsOf(it, a) }.filter { it.qty > 0 }
        if (cells.isEmpty()) return "$t - no piece in stock."
        val total = cells.sumOf { it.qty }
        val map: Map<String, List<Cell>> = when (field) {
            'B' -> cells.groupBy { it.p.brand.trim().uppercase().ifEmpty { "NO COMPANY" } }
            'S' -> cells.groupBy { it.size.trim() }
            'C' -> cells.groupBy { it.colour.trim().uppercase() }
            else -> cells.groupBy { it.p.productType.trim().uppercase().ifEmpty { "NO TYPE" } }
        }
        val groups = map.toList()
        val sorted = if (field == 'S' && !rank) groups.sortedBy { it.first.toDoubleOrNull() ?: 999.0 }
            else groups.sortedByDescending { g -> g.second.sumOf { it.qty } }
        val name = when (field) { 'B' -> "company"; 'S' -> "size"; 'C' -> "colour"; else -> "type" }
        val lines = sorted.take(40).joinToString("\n") { g ->
            val arts = g.second.map { it.p.id }.distinct().size
            val label = if (field == 'S') "Size ${g.first}" else g.first
            "• $label: ${g.second.sumOf { it.qty }} pcs ($arts article(s))"
        }
        val more = if (sorted.size > 40) "\n...and ${sorted.size - 40} more." else ""
        return "$t - $total pcs, $name-wise" + (if (rank) " (most first)" else "") + "\n" + lines + more
    }

    private fun totalText(list: List<Product>, a: Ask, t: String): String {
        val cells = list.flatMap { cellsOf(it, a) }.filter { it.qty > 0 }
        val total = cells.sumOf { it.qty }
        if (total == 0) return "$t - no piece in stock."
        val arts = cells.map { it.p.id }.distinct().size
        val bySize = cells.groupBy { it.size.trim() }.toList().sortedBy { it.first.toDoubleOrNull() ?: 999.0 }
            .joinToString(" · ") { g -> "${g.first}: ${g.second.sumOf { it.qty }}" }
        return "$t - $total pcs in stock in $arts article(s)\nBy size: $bySize"
    }

    // ------------------------------------------------------------------ box layout

    /** The header line of an article: title, brand, price, total, and its first photo. */
    private fun headLine(p: Product, total: Int, money: (Double) -> String, price: Double? = null): String {
        val photo = p.images.firstOrNull() ?: p.variants.firstNotNullOfOrNull { it.images.firstOrNull() } ?: ""
        return HEAD_MARK + titleText(p) + BOX_SEP + "Price: ${money(price ?: p.price)}" + BOX_SEP + "Total in stock: $total pcs" + BOX_SEP + photo
    }

    /**
     * Stock cells of many articles (reorder, out of stock, low stock) in the same box layout as an article answer:
     * each article with its photo and header, then each colour with its boxes.
     */
    fun boxes(title: String, cells: List<Cell>, money: (Double) -> String): String {
        if (cells.isEmpty()) return title
        val groups = cells.groupBy { it.p.id }.values.toList()
        val shown = groups.take(MAX_ARTICLES).joinToString("\n\n") { g ->
            val total = g.sumOf { it.qty.coerceAtLeast(0) }
            val blocks = g.groupBy { it.colour }.map { (colour, list) ->
                boxLine(colour.uppercase(), list.sumOf { it.qty.coerceAtLeast(0) }, list.map { it.size.trim() to it.qty })
            }
            headLine(g[0].p, total, money) + "\n" + blocks.joinToString("\n")
        }
        val more = if (groups.size > MAX_ARTICLES) "\n\n...and ${groups.size - MAX_ARTICLES} more article(s)." else ""
        return "$title\n\n" + shown + more
    }

    /** One colour as a box line: colour name, its total, then every size with its quantity (0 included). */
    private fun boxLine(colour: String, sum: Int, cells: List<Pair<String, Int>>): String {
        fun clean(s: String) = s.replace(BOX_MARK, " ").replace(BOX_SEP, " ").replace(';', ' ').replace(':', ' ').trim()
        val body = cells.joinToString(";") { "${clean(it.first)}:${it.second.coerceAtLeast(0)}" }
        return BOX_MARK + clean(colour) + BOX_SEP + "$sum pcs" + BOX_SEP + body
    }
}
