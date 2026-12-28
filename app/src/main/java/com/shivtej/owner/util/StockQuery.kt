package com.shivtej.owner.util

import com.shivtej.owner.data.Product
import com.shivtej.owner.data.openCategories
import com.shivtej.owner.data.parseBillItems
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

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
        internal var lastSales = false          // the last question was about sales
        internal var lastPeriod: Period? = null  // and its time
        internal var lastAdded = false          // the last question was about stock that was added
        internal var picked = false             // the last answer was made from the part of the shop picked in the filter
        fun clear() { kind = null; value = null; last = null; pending = null; lastSales = false; lastPeriod = null; lastAdded = false; picked = false }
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
            "uska", "iska", "inka", "wahi", "vahi", "same", "aaya", "aayi", "aaye", "aya", "ayi", "aye", "hui", "jhala",
            "jhali", "jhale", "zala", "zali", "gayi", "raha", "rahi", "abtak", "tak", "kaisa", "kaisi", "kitni", "kya-kya"
        ),
        listOf(
            "में", "मे", "मैं", "मै", "का", "की", "के", "को", "से", "है", "हैं", "हे", "कितना", "कितने", "कितनी", "क्या", "माल",
            "स्टॉक", "नंबर", "साइज", "साइज़", "जोड़ी", "जोड़े", "जोडी", "पीस", "बताओ", "बताइए", "बताना", "बता", "दिखाओ",
            "दिखाइए", "सब", "सभी", "सारे", "सारा", "पूरा", "पूरे", "वाला", "वाले", "वाली", "कंपनी", "ब्रांड", "और", "अब", "फिर",
            "भी", "ये", "यह", "वो", "वह", "जो", "कौन", "कौनसा", "कौनसी", "कौनसे", "पास", "दुकान", "चाहिए", "बचा", "बचे",
            "बाकी", "टोटल", "कुल", "आर्टिकल", "आइटम", "कलर", "रंग", "टाइप", "डिटेल", "लिस्ट", "हर", "चा", "ची", "चे", "च्या",
            "मध्ये", "ला", "किती", "आहे", "आहेत", "सांगा", "दाखवा", "काय", "कोणता", "कोणते", "कोणती", "आणि", "मग", "एकूण",
            "सगळे", "सगळा", "उपलब्ध", "मिलेगा", "मिलेगी", "भाई", "जी", "ठीक", "बस", "सिर्फ", "एक", "बार", "देखो", "करो",
            "दो", "दे", "ना", "तो", "था", "थे", "थी", "हुआ", "लो", "लिए", "वाइज", "हिसाब", "कोई", "कुछ", "मतलब", "यानी",
            "झाली", "झाला", "झाले", "आया", "आयी", "आई", "आए", "आये", "हुई", "हुए", "गया", "गई", "गए", "रहा", "रही", "रहे", "कैसा", "कैसी"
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
        listOf("kaunsa", "konsa", "kaunse", "konse", "kaun", "kounse", "kounsa", "kaunsi", "konsi", "kis", "kise", "kisme", "kiske", "which", "konta", "konte", "konti", "kisne", "kisko"),
        listOf("कौनसा", "कौन", "कौनसी", "कौनसे", "किस", "किसमें", "कोणता", "कोणते", "कोणती", "किसने", "किसको", "कोणी")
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

    /** Questions about tasks, website orders, suppliers, transport, expenses: the other answers handle them. */
    private val HARD_OTHER = RawWords(
        "task", "tasks", "reminder", "yaad", "kaam", "काम", "याद", "help", "madad", "मदद", "order", "orders", "ऑर्डर",
        "parcel", "courier", "shipping", "supplier", "suplier", "vendor", "सप्लायर", "transport", "salary", "expense",
        "kharcha", "kharche", "खर्चा", "खर्च"
    )
    private val ORDER_RAW = setOf("order", "ऑर्डर")
    private val ORDER_VERB = setOf("karna", "karne", "karni", "dena", "dene", "deni", "banana", "banao", "करना", "देना", "करायचा", "द्यायचा")

    /** Sales words: "kitna bika", "aaj ka sale", "kitne bill", "ramesh ne kya liya". */
    private val SALESW = Words(
        listOf("bika", "bike", "biki", "bikta", "bikte", "bikti", "bik", "bikri", "bikree", "sale", "sales", "sold", "sell",
            "selling", "becha", "bechi", "beche", "bechna", "bill", "bills", "kamai", "income", "revenue", "galla", "dhanda",
            "dhandha", "collection", "vikri", "vikla", "vikle", "vikli", "paisa", "paise", "kharida", "kharidi", "kharide", "liya", "seller", "sellers", "bestseller", "bestsellers", "topseller", "topsellers"),
        listOf("बिका", "बिकी", "बिके", "बिकता", "बिकते", "बिक्री", "बेचा", "बेची", "बेचे", "बिल", "कमाई", "गल्ला", "धंधा",
            "विक्री", "विकला", "विकले", "विकली", "पैसा", "पैसे", "खरीदा", "खरीदी", "खरीदे", "लिया")
    )
    private val BILLW = Words(listOf("bill", "bills", "invoice"), listOf("बिल"))
    private val REORDERW = Words(
        listOf("reorder", "restock", "mangwa", "mangwana", "mangwao", "mangana", "mangao", "mangvana", "magva", "magvaycha",
            "kharidna", "kharidne", "purchase"),
        listOf("मंगवा", "मंगवाना", "मंगाना", "मागवा", "मागवायचा", "मागवायचे", "खरीदना")
    )
    private val PROFITW = Words(listOf("profit", "munafa", "munafaa", "fayda", "faida", "labh"), listOf("मुनाफा", "फायदा", "नफा", "लाभ"))
    private val DEADW = Words(listOf("dead", "slow", "pada", "pade", "padi", "purana", "purane"), listOf("पड़ा", "पड़े", "पडा", "पडून", "पुराना", "पुराने"))
    private val COMPAREW = Words(listOf("compare", "tulna", "vs", "versus", "mukabla", "fark", "difference"), listOf("तुलना", "फर्क", "मुकाबला"))
    private val CASHW = Words(listOf("cash", "nakad", "nakdi", "kash"), listOf("कॅश", "कैश", "नकद", "रोख"))
    private val WEBSITEW = Words(listOf("website", "site", "web", "websit"), listOf("वेबसाइट", "वेबसाईट", "साइट"))
    private val ONLINEW = Words(listOf("online", "upi", "gpay", "googlepay", "phonepe", "paytm"), listOf("ऑनलाइन", "यूपीआई", "फोनपे"))
    private val RANKW = Words(listOf("best", "top", "topseller", "most", "maximum"), listOf("बेस्ट", "टॉप", "सबसे"))
    private val STOCK_STRICT = Words(
        listOf("maal", "mal", "stock", "stok", "size", "number", "pair", "pairs", "jodi", "jode", "pcs", "available", "bacha", "bache"),
        listOf("माल", "स्टॉक", "साइज", "नंबर", "जोड़ी", "जोड़े", "उपलब्ध", "बचा", "बचे")
    )
    private val F_ARTICLE = Words(listOf("article", "articles", "artical", "item", "items", "model", "design", "maal", "mal", "product", "products"), listOf("माल", "आइटम", "आर्टिकल", "प्रोडक्ट"))
    private val F_STAFF = Words(listOf("staff", "salesman", "salesmen", "salesperson", "manager", "managers", "kisne", "karmchari"), listOf("स्टाफ", "किसने", "कोणी", "सेल्समैन", "मैनेजर"))
    private val F_CUSTOMER = Words(listOf("customer", "customers", "grahak", "kisko"), listOf("ग्राहक", "कस्टमर", "किसको"))
    private val F_METHOD = Words(listOf("payment", "payments", "mode", "method"), listOf("पेमेंट"))
    private val F_DAY = Words(listOf("din", "day", "days", "date", "tarikh"), listOf("दिन", "तारीख"))
    private val DAILY = Words(listOf("roz", "rozana", "daily", "dinwise", "daywise", "datewise"), listOf("रोज", "रोजाना", "रोजचा"))

    /** "add hua", "add kiya", "dala": pieces put into stock. Compared exactly ("add" is not the article series AD). */
    private val ADDW = RawWords("add", "added", "adding", "aad", "ऐड", "एड", "ऍड", "अॅड", "ॲड", "dala", "dale", "dali", "daala", "daale", "daali",
        "chadhaya", "chadaya", "chadhaye", "chadaye", "डाला", "डाले", "डाली", "चढ़ाया", "चढ़ाये", "चढ़ाए", "टाकला", "टाकले", "टाकली", "चढवला", "चढवले")
    /** "maal aaya": the same, but only together with a stock word ("cash kitna aaya" is money). */
    private val CAMEW = RawWords("aaya", "aya", "aaye", "aye", "aayi", "ayi", "aala", "ala", "aale", "ale", "aali", "आया", "आये", "आए", "आई", "आयी", "आला", "आले", "आली")

    // time
    private val TODAY = Words(listOf("aaj", "today", "aj"), listOf("आज"))
    private val YESTERDAY = Words(listOf("kal", "yesterday", "kaal"), listOf("कल", "काल"))
    private val DAYBEFORE = Words(listOf("parso", "parson", "parsho", "parva"), listOf("परसों", "परसो", "परवा"))
    private val TARIKH = Words(listOf("tarikh", "tareekh", "tarik", "date", "tarakh"), listOf("तारीख", "तारिख", "तारखे", "तारखेला", "तारीखपासून"))
    private val LASTW = Words(listOf("pichle", "pichla", "pichli", "pichhle", "pichhla", "last", "previous", "prev", "gaye", "gaya", "gele", "magil", "magchya"),
        listOf("पिछले", "पिछला", "पिछली", "गेल्या", "मागच्या", "मागील", "गये", "गए"))
    private val THISW = Words(listOf("is", "iss", "this", "current", "chalu", "ya", "ye", "yeh"), listOf("इस", "ये", "यह", "या", "चालू"))
    private val DAYW = Words(listOf("din", "days", "day", "divas", "dino", "dinon"), listOf("दिन", "दिनों", "दिवस", "दिवसात", "दिवसांत"))
    private val WEEKW = Words(listOf("week", "weeks", "hafta", "hafte", "haftey", "hafton", "saptah"), listOf("हफ्ता", "हफ्ते", "हफ़्ते", "हफ्तों", "सप्ताह", "आठवडा", "आठवड्यात", "आठवड्याचा"))
    private val MONTHW = Words(listOf("month", "months", "mahina", "mahine", "mahino", "mahinon", "mahinya"), listOf("महीना", "महीने", "महीनों", "महिना", "महिन्यात", "महिन्याचा", "महिन्यांत"))
    private val YEARW = Words(listOf("year", "years", "saal", "sal", "varsh", "varsha"), listOf("साल", "वर्ष", "वर्षी", "वर्षात"))
    private val MONTHS: Map<String, Int> = buildMap {
        fun add(m: Int, vararg w: String) { w.forEach { put(norm(it), m) } }
        add(1, "january", "jan", "janvari", "janwari", "जनवरी", "जानेवारी"); add(2, "february", "feb", "farvari", "फरवरी", "फेब्रुवारी")
        add(3, "march", "मार्च"); add(4, "april", "apr", "aprail", "अप्रैल", "एप्रिल"); add(5, "may", "mai", "मई")
        add(6, "june", "jun", "जून"); add(7, "july", "jul", "julai", "जुलाई", "जुलै"); add(8, "august", "aug", "agast", "अगस्त", "ऑगस्ट")
        add(9, "september", "sep", "sept", "sitambar", "सितंबर", "सितम्बर", "सप्टेंबर")
        add(10, "october", "oct", "aktubar", "अक्टूबर", "अक्तूबर", "ऑक्टोबर")
        add(11, "november", "nov", "navambar", "नवंबर", "नवम्बर", "नोव्हेंबर"); add(12, "december", "dec", "disambar", "दिसंबर", "दिसम्बर", "डिसेंबर")
    }

    private val GREET = setOf("hi", "hello", "hey", "hii", "helo", "namaste", "namaskar", "ram ram", "नमस्ते", "नमस्कार", "हाय", "हेलो",
        "राम राम", "good morning", "gm", "good evening", "good afternoon")
    private val THANKS = setOf("thanks", "thank you", "thank u", "thx", "ty", "dhanyavad", "dhanyawad", "shukriya", "धन्यवाद", "शुक्रिया",
        "थैंक्स", "thank you so much", "ok thanks", "thanks a lot")
    private val WHO = setOf("who are you", "kaun ho", "tum kaun ho", "aap kaun ho", "तुम कौन हो", "आप कौन हो", "what can you do",
        "kya kar sakte ho", "tum kya kar sakte ho")
    private const val PROFIT_REPLY = "Profit needs the purchase price of every piece, which the app does not keep per piece yet. " +
        "Ask for sales instead, for example: is mahine ka sale, or paragon ka is mahine kitna bika."
    private val VALUE = Regex("""(?:maal|mal|stock|saman)\s*(?:kitne|kitna)\s*(?:rs|rupaye|rupay|rupees|₹)?\s*(?:ka|ki|ke)\b|kitne\s*(?:rs|rupaye|rupay|rupees|₹)?\s*(?:ka|ki|ke)\s*(?:maal|mal|stock|saman)|\bvalue\b|\bworth\b|maal ki (?:kimat|keemat|kimmat)|कितने का माल|कितने रुपये का|किती रुपयांचा|मालाची किंमत""")

    /** Dues words. "baki" can also mean "stock left", so they count as dues only when nothing else points to stock. */
    private val DUES = RawWords("udhaar", "udhar", "udhari", "उधार", "due", "dues", "outstanding", "ledger", "credit", "baaki", "baki", "बाकी", "jama", "जमा")

    private val YES = setOf("yes", "y", "haan", "han", "ha", "haa", "haanji", "hanji", "ho", "hoy", "ok", "okay", "sahi", "correct",
        "right", "theek", "thik", "ji", "हाँ", "हां", "हा", "हो", "सही", "ठीक", "जी", "ओके")
    private val NO = setOf("no", "n", "nahi", "nhi", "nahin", "na", "galat", "wrong", "नहीं", "नही", "नाही", "ना", "गलत")

    /** Words never reported as "not understood". */
    private val SOFT = setOf("bata", "value", "valuation", "kaun", "kaha", "kahan", "kahaa", "kidhar", "kuthe", "kothe", "mujhe", "muje", "mujhko", "hame", "humko", "mala", "amhala", "chahiye", "chaiye", "chahie", "pahije", "hava", "havi", "have", "bhai", "bhau", "dada", "sir", "boss")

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

    /** "sabse mehenga" / "sabse sasta": articles by price, costliest or cheapest first. */
    private val COSTLYW = Words(listOf("mehenga", "mahenga", "mehnga", "mahnga", "mehngi", "mehenge", "mahag", "mahaag", "mahagda", "costly", "expensive", "highest", "premium"),
        listOf("महंगा", "महँगा", "महंगी", "महंगे", "महाग", "महागडा", "महागडे"))
    private val CHEAPW = Words(listOf("sasta", "saste", "sasti", "susta", "cheap", "cheapest", "lowest", "swast", "swasta"),
        listOf("सस्ता", "सस्ते", "सस्ती", "स्वस्त", "स्वस्तात"))
    /** "naya maal kaunsa aaya": items added in the last 30 days, newest first. */
    private val NEWW = Words(listOf("naya", "naye", "nayi", "nya", "new", "latest", "navin", "nava", "navi", "nave", "fresh", "aaya", "aya", "aaye", "aayi"),
        listOf("नया", "नए", "नये", "नई", "नवीन", "नवा", "नवे", "आया", "आए", "आये", "आली", "आला"))

    /** "IG series", "PU range", "सीरीज": the word next to it is the start of article numbers (IG-1003, IG-1005 ...). */
    private val SERIESW = Words(
        listOf("series", "serie", "seri", "seris", "serise", "siries", "sirij", "seriz", "serij", "sereez", "seriez", "siris", "range", "rang", "renj", "collection", "lot"),
        listOf("सीरीज", "सिरीज", "सीरिज", "सिरिज", "सीरीज़", "सिरीज़", "सीरीस", "सिरीस", "सिरीझ", "रेंज", "रेन्ज", "कलेक्शन")
    )

    /** English letters as said in Hindi / Marathi voice typing: "आईजी" -> "ig", "पीयू" -> "pu", "सीएलएस" -> "cls". */
    private val DEV_LETTERS: List<Pair<String, Char>> = listOf(
        "डब्ल्यू" to 'w', "डबल्यू" to 'w', "डब्लू" to 'w', "क्यू" to 'q', "एक्स" to 'x', "ज़ेड" to 'z', "जेड" to 'z', "झेड" to 'z',
        "एफ" to 'f', "एच" to 'h', "एल" to 'l', "एम" to 'm', "एन" to 'n', "आर" to 'r', "एस" to 's', "आई" to 'i', "आइ" to 'i',
        "वाई" to 'y', "वाय" to 'y', "बी" to 'b', "सी" to 'c', "डी" to 'd', "जी" to 'g', "जे" to 'j', "के" to 'k', "पी" to 'p',
        "टी" to 't', "यू" to 'u', "वी" to 'v', "व्ही" to 'v', "ओ" to 'o', "ए" to 'a', "ई" to 'e'
    ).sortedByDescending { it.first.length }

    private fun devLetters(raw: String): String? {
        val sb = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val hit = DEV_LETTERS.firstOrNull { raw.startsWith(it.first, i) } ?: return null
            sb.append(hit.second); i += hit.first.length
        }
        return sb.toString().takeIf { it.length >= 2 }
    }

    /** The letters an article number starts with: "IG-1003" -> "ig", "CLS 04" -> "cls", "ELITE-02" -> "elite", "1003" -> "". */
    private fun articleLead(article: String): String =
        article.lowercase().filter { it.isLetterOrDigit() }.takeWhile { it.isLetter() && it in 'a'..'z' }

    /** Articles whose number starts with these letters ("ig" -> IG-1003, IG-1005, IG 1010). With "series" a shorter start is enough. */
    private fun seriesHits(products: List<Product>, w: String, series: Boolean): Set<String> {
        if (w.isEmpty() || !w.all { it in 'a'..'z' }) return emptySet()
        if (w.length < 2 && !series) return emptySet()
        val exact = products.filter { articleLead(it.article) == w }
        val list = if (exact.isNotEmpty()) exact
            else if (series && w.length >= 2) products.filter { articleLead(it.article).startsWith(w) } else emptyList()
        return list.map { it.id }.toSet()
    }

    private fun seriesKey(w: String): String = skel(w.lowercase().replace("tch", "ch").replace('w', 'v').replace("ph", "f"))

    /** The series (article start of 4+ letters) closest to a mistyped or Hindi-letter word, or null. [strict]: only a 1-letter mistake on 5+ letters. */
    private fun fuzzyLead(products: List<Product>, w: String, strict: Boolean): String? {
        if (w.length < 4 || !w.all { it in 'a'..'z' }) return null
        val leads = products.map { articleLead(it.article) }.filter { it.length >= 4 }.distinct()
        return leads.firstOrNull { lead ->
            if (strict) w.length >= 5 && distance(w, lead) <= 1
            else strength(w, lead) >= 2 || seriesKey(w).let { k -> k.length >= 3 && k == seriesKey(lead) }
        }
    }

    private fun isWord(t: Tok): Boolean =
        SERIESW.has(t) || COSTLYW.has(t) || CHEAPW.has(t) || NEWW.has(t) || FILL.has(t) || OUT.has(t) || LOW.has(t) || OVER.has(t) || TOTALW.has(t) || DETAILW.has(t) || GROUPW.has(t) ||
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

    /** "MEN, KIDS" -> [MEN, KIDS]; the closed Senior categories count as MEN / LADIES. */
    private fun partsOf(p: Product): List<String> = openCategories(p.category)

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
        val free = toks.filter { !it.used && !isWord(it) && !RANKW.has(it) }      // "best sellers" is not the V BELT category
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
        // "xk804" is that one article; a bare "804" is also XK804 or WL-804: the same number with a series in front of it
        if (exact.isNotEmpty() && w.any { it.isLetter() }) return exact
        val digits = w.filter { it.isDigit() }.trimStart('0')
        if (digits.isEmpty()) return exact
        val letters = w.filter { it.isLetter() }
        return exact + products.filter { p ->
            if (p in exact) return@filter false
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
            .replace(Regex("""(?<![a-z])((?:[a-z][. ] ?){1,3}[a-z])(?![a-z])\.?(?= ?-?(series|serie|seris|siries|सीरीज|सिरीज))""")) { m -> m.groupValues[1].filter { it.isLetter() } + " " }
            .replace(Regex(" +"), " ")
        ctx.picked = false
        if (text.isEmpty()) return null
        val products = d.known      // words are understood from the whole shop; the answer below is made from d.products (the picked part)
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

        // 2) teaching a word, greetings
        teach(text, products, taught, d)?.let { return it }
        smallTalk(bare)?.let { return it }

        val toks = tokens(text)
        if (toks.isEmpty()) return null

        // 3) what kind of question: stock, sales, reorder, stock value, dead stock - or another part of the app
        val reorderAsk = toks.any { REORDERW.has(it) } ||
            toks.indices.any { i -> toks[i].raw in ORDER_RAW && i < toks.lastIndex && toks[i + 1].raw in ORDER_VERB }
        if (!reorderAsk && toks.any { HARD_OTHER.has(it) }) return null
        if (toks.any { PROFITW.has(it) }) return PROFIT_REPLY
        val salesWord = toks.any { SALESW.has(it) }
        val compareAsk = toks.any { COMPAREW.has(it) }
        if (compareAsk && !salesWord) return null   // "compare" alone: the 7-day comparison of the other answers
        val strictStock = toks.any { STOCK_STRICT.has(it) }
        val period = parsePeriod(toks, d.now)
        val methodAsk: String? = when {
            toks.any { WEBSITEW.has(it) } -> "web"
            toks.any { CASHW.has(it) } -> "cash"
            toks.any { ONLINEW.has(it) } -> "online"
            else -> null
        }
        toks.forEach { if (CASHW.has(it) || ONLINEW.has(it) || WEBSITEW.has(it)) it.used = true }
        val period2 = if (period != null) parsePeriod(toks, d.now) else null   // "is mahine aur pichle mahine": two times to compare
        val deadAsk = (salesWord && toks.any { OUT.has(it) }) || toks.any { DEADW.has(it) }
        val valueAsk = VALUE.containsMatchIn(text)
        // "shiken ka maal kitna add hua kal aur aaj": stock that was added; "aur paragon ka?" / "aur aaj?" right after it is the same question
        val addWord = toks.any { ADDW.has(it) }
        val addedMore = !addWord && ctx.lastAdded && !salesWord && !reorderAsk && !valueAsk && methodAsk == null && toks.size <= 5 && FOLLOW.has(toks[0])
        val added = !reorderAsk && !valueAsk && (addedMore || (addWord && !salesWord) || (strictStock && !salesWord && methodAsk == null &&
            toks.any { CAMEW.has(it) } && toks.none { it.raw in NEW_STRICT || PRICE.has(it) }))
        if (added) toks.forEach { if (ADDW.has(it) || CAMEW.has(it)) it.used = true }
        val salesPre = !added && !deadAsk && !reorderAsk && !valueAsk && (salesWord || methodAsk != null || (period != null && !strictStock))
        val v = Vocab(products)

        // a bill by its number: "bill 2612-0005"
        if (salesWord && toks.any { BILLW.has(it) }) billByNumber(toks, d)?.let { return it }

        // mobile numbers: the sales of one customer
        val mobiles = LinkedHashSet<String>()
        if (salesPre) for (t in toks) {
            if (t.used || !t.raw.all { it.isDigit() }) continue
            if (t.raw.length == 10 || (t.raw.length == 12 && t.raw.startsWith("91"))) { mobiles.add(t.raw.takeLast(10)); t.used = true }
        }

        // "ad 1", "sl 101", "k 6007": two words that together are exactly one article number of this shop (not size 1 of the AD series)
        val codeIds = LinkedHashSet<String>()
        val idLabels = ArrayList<String>()
        for (i in 0 until toks.lastIndex) {
            val a = toks[i]
            val b = toks[i + 1]
            if (a.used || b.used || a.dev || a.raw.length > 6 || !a.raw.all { it.isLetter() } || !b.raw.all { it.isDigit() } || isWord(a)) continue
            if (i + 2 <= toks.lastIndex && UNIT.has(toks[i + 2])) continue      // "ig 10 number" = size 10 of the IG series
            val hit = products.filter { p -> p.article.lowercase().filter { it.isLetterOrDigit() } == a.raw + b.raw }
            if (hit.isEmpty()) continue
            codeIds.addAll(hit.map { it.id }); idLabels.add(hit[0].article.uppercase()); a.used = true; b.used = true
        }

        // 4) price: "500 ke niche", "1000 se upar", "500 se 800 rs", "₹500"
        var priceMin: Double? = null
        var priceMax: Double? = null
        val rupee = question.contains('₹')
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used) continue
            val num = t.raw.toIntOrNull() ?: continue
            if (num < 50) continue
            // "ig 1003 ki price" / "1003 ka rate": 1003 is the article, not ₹1003
            val prev = if (i > 0) toks[i - 1].raw.filter { it.isLetterOrDigit() } else ""
            if (prev.isNotEmpty() && prev.all { it.isLetter() } &&
                products.any { p -> p.article.lowercase().filter { it.isLetterOrDigit() } == prev + t.raw }) continue
            if (!rupee && t.raw.length >= 4 && num % 50 != 0 && findArticles(products, t.raw).isNotEmpty()) continue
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

        // 5) sizes: "7", "7 number", "saat number", "6 se 9", "7-8", "7 aur 8". "3 se jyada" is a limit, not a size.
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

        // 6) article numbers: "4008", "cw306", "078", "851-6096"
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

        // 7) words the owner taught ("pairvan = PARAGON")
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

        // 8) section: men, ladies, boys, girls, kids, senior
        for (t in toks) {
            if (t.used) continue
            if (t.raw in LEFT_RAW) continue   // "bacha hai" = left in stock, not "baccha" (kids)
            if (SENIOR.has(t)) { senior = true; t.used = true; continue }
            val g = CAT_GROUPS.firstOrNull { it.second.has(t) }?.first ?: continue
            if (catKey == null) catKey = g
            t.used = true
        }
        if (senior && catKey != null) senior = false      // the Senior categories are closed: "senior men" is asked as "men"
        if (senior && catKey == null) catKey = "any"
        val ck = catKey
        val cats: Set<String> = if (ck == null) emptySet() else v.catParts.filter { partMatches(it, ck, senior) }.toSet()

        // 9) type, category, company, colour (in this order; each word is used once)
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

        // 10) customer and staff names (sales questions): "ramesh ne kya liya", "ganesh ne kitna becha"
        val people = if (salesPre) findPeople(toks, d, mobiles) else People(emptySet(), mobiles, emptySet())

        // 11) other words: an article or model name ("jalsa", "typ"), else a guess to confirm, else not understood
        val nameSets = ArrayList<Set<String>>()
        val unknown = ArrayList<String>()
        var pending: Pending? = null
        val seriesAsk = toks.any { SERIESW.has(it) }
        for ((i, t) in toks.withIndex()) {
            // a series: "IG series", "indus ig", "आईजी सीरीज" -> every article whose number starts with IG
            val nearSeries = (i < toks.lastIndex && SERIESW.has(toks[i + 1])) || (i > 0 && SERIESW.has(toks[i - 1]))
            if (!t.used && !t.digits && !SERIESW.has(t) && (!isWord(t) || (nearSeries && t.raw.length <= 3))) {
                val letters = if (t.dev) devLetters(t.raw) else t.raw.filter { it != '-' && it != '.' }
                val hit = if (letters == null) emptySet() else seriesHits(products, letters, nearSeries)
                if (hit.isNotEmpty() && codeIds.any { it in hit }) { t.used = true; continue }   // "ig 1003": just that article
                if (hit.isEmpty() && !isWord(t)) {
                    // a series name typed with a mistake or in Hindi letters: "swich series", "स्विच", "स्टिमुलस" -> SWITCH, STIMULUS
                    val w = t.n
                    val lead = fuzzyLead(products, w, strict = !(nearSeries || t.dev))
                    if (lead != null) {
                        nameSets.add(seriesHits(products, lead, true)); idLabels.add(lead.uppercase() + " series"); t.used = true; continue
                    }
                }
                if (hit.isNotEmpty() && (letters!!.length <= 3 || nearSeries || t.dev)) {
                    nameSets.add(hit); idLabels.add(letters.uppercase() + " series"); t.used = true; continue
                }
            }
            if (t.used || isWord(t) || t.digits || t.raw.length < 3) continue
            if (SALESW.has(t) || REORDERW.has(t) || DEADW.has(t) || COMPAREW.has(t) || RANKW.has(t) || isTimeWord(t) ||
                F_ARTICLE.has(t) || F_STAFF.has(t) || F_CUSTOMER.has(t) || F_METHOD.has(t) || DAILY.has(t)) continue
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

        // 12) what is asked
        // "7 number hai ya nahi" / "aahe ki nahi" / "available or not": a yes/no about stock, not "what is out of stock"
        for (i in 1 until toks.size) if (toks[i - 1].raw in setOf("ya", "ki", "or", "kay", "ka", "किंवा", "या", "की") && OUT.has(toks[i])) toks[i].used = true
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
            idLabel = idLabels.joinToString(" + "), colours = colours, sizes = sizes, priceMin = priceMin, priceMax = priceMax
        )
        val special = added || salesPre || reorderAsk || valueAsk || deadAsk || people.any
        val anyIntent = out || low || over || rank || total || toks.any { GROUPW.has(it) || WHICH.has(it) }
        // an article number that is not in the phone: say so, also when a size or price came with it ("4008 me 8 number")
        if (badCode != null && codeIds.isEmpty() && !fresh.section && !fresh.company && fresh.colours.isEmpty() && !special) {
            return if (badIsSize) "No item in this phone has size $badCode."
            else "Article $badCode is not in this phone's data. Check the number and try again."
        }
        if (dues && !fresh.any && !strictStock && !salesPre) return null   // "udhaar kitna hai" is about dues, not stock
        // a word that is probably a company / type / colour, and nothing else names a part of the shop: ask first
        if (pending != null && !fresh.section && !fresh.company && !people.any) {
            ctx.pending = pending
            return "Did you mean \"${pending.word}\" = ${targetLabel(pending.target)}? Reply yes and I will remember it."
        }
        if (!fresh.any && !anyIntent && !stockWord && !taughtHit && !special) return null
        if (askedType != null && fresh.types.isEmpty() && fresh.subs.isEmpty()) {
            return "No product in this phone has the type ${askedType.raw.uppercase()}. Types here: " +
                v.types.joinToString(", ") { it.value.uppercase() }.ifEmpty { "none" }
        }
        if (askedColour != null && fresh.colours.isEmpty()) {
            return "No item in this phone has the colour ${askedColour.raw.uppercase()}."
        }

        // 13) a follow-up keeps what was asked before ("aur 8 number", "aur ekken me", "aur kal?")
        val last = ctx.last
        val first = toks.first()
        val wide = rank || toks.any { GROUPW.has(it) || WHICH.has(it) || DAILY.has(it) }
        val quiet = !fresh.section && !fresh.company && !wide && !people.any && period == null && methodAsk == null &&
            !reorderAsk && !valueAsk && !deadAsk && !added   // nothing new: "8 number", "kitna bika", "black?"
        val follow = last != null && !explicitAll && (FOLLOW.has(first) || quiet)
        val merged = if (follow && last != null) merge(fresh, last, d.money) else (fresh to emptyList<String>())
        val ask = merged.first
        val kept = merged.second
        val salesDomain = salesPre || (follow && ctx.lastSales && !strictStock && !reorderAsk && !valueAsk && !deadAsk && !added)
        val said = if (added && period != null && period2 != null)      // "kal aur aaj": both days together
            Period(minOf(period.from, period2.from), maxOf(period.to, period2.to), period.label + " + " + period2.label) else period
        val per = said ?: (if (follow && (salesDomain || added)) ctx.lastPeriod else null)
        if (!added && !salesDomain && !reorderAsk && !valueAsk && !deadAsk && (out || low) && !ask.any) return null   // the general out / low answers
        ctx.last = ask
        ctx.pending = pending
        ctx.lastSales = salesDomain
        ctx.lastAdded = added
        ctx.lastPeriod = per

        if (ask.catKey != null && ask.cats.isEmpty()) {
            return "No product in this phone has the section ${catLabel(ask)}. Sections here: " +
                v.catParts.joinToString(", ") { it.uppercase() }.ifEmpty { "none" }
        }

        ctx.picked = true
        val filtered = d.filterLabel.isNotEmpty()
        val t = if (filtered) (listOf(d.filterLabel) + labels(ask, d.money)).joinToString(" › ") else title(ask, d.money)
        val list = d.products.filter { matches(it, ask) && cellsOf(it, ask).isNotEmpty() }
        val body = when {
            // the picked part of the shop has none of it: say so, and what the whole shop has
            added -> addedAnswer(d, ask, per ?: Period(dayStart(d.now, -29), Long.MAX_VALUE, "Last 30 days"), t)
            filtered && list.isEmpty() && !salesDomain && !deadAsk -> {
                val all = products.filter { matches(it, ask) }.sumOf { p -> cellsOf(p, ask).sumOf { it.qty.coerceAtLeast(0) } }
                "$t - nothing here." + (if (all > 0) "\nThe whole shop has $all pcs of it. Remove the filter (✕) to see them." else "")
            }
            deadAsk -> deadStock(d, ask, per, t)
            reorderAsk -> reorderAnswer(d, list, ask, t)
            valueAsk -> stockValue(list, ask, t, d.money)
            salesDomain -> {
                val sRank = rank || free(OVER) || toks.any { RANKW.has(it) }
                val sGroup = salesGroup(toks, ask, sRank)
                val p = per ?: when {
                    people.any -> Period(0L, Long.MAX_VALUE, "All time")
                    ask.any || sGroup != null -> Period(dayStart(d.now, -29), Long.MAX_VALUE, "Last 30 days")
                    else -> Period(dayStart(d.now, 0), Long.MAX_VALUE, "Today")
                }
                salesAnswer(d, ask, people, methodAsk, p, sGroup, compareAsk || period2 != null, period2)
            }
            !out && !low && toks.any { COSTLYW.has(it) || CHEAPW.has(it) } ->
                priceList(list, ask, t, toks.any { COSTLYW.has(it) }, d.money)
            !out && !low && toks.any { NEWW.has(it) } && toks.any { it.raw in NEW_STRICT } -> newList(list, ask, t, d)
            else -> stockBody(d.products, list, ask, t, toks, d, out, low, rank, over, total, overLimit)
        }

        val notes = StringBuilder()
        if (pending != null) notes.append("\n\nDid you mean \"${pending.word}\" = ${targetLabel(pending.target)}? Reply yes and I will remember it.")
        if (unknown.isNotEmpty()) {
            val example = v.brands.firstOrNull()?.value?.uppercase() ?: "PARAGON"
            notes.append("\n\nI did not understand: ${unknown.take(3).joinToString(", ")}. Teach me like this: ${unknown.first()} = $example")
        }
        val keptAll = if (period == null && per != null && follow && salesDomain) kept + per.label else kept
        val keptNote = if (keptAll.isEmpty() || filtered) "" else "(Same as last question: ${keptAll.joinToString(" · ")})\n"
        return keptNote + body + notes
    }

    private val COUNT_RAW = setOf("kitne", "kitni", "kitna", "ktne", "kitane", "किती", "कितने", "कितनी")

    /** One-c spellings mean "left in stock" (bacha hai), the double-c ones mean a child (baccha). */
    private val LEFT_RAW = setOf("bacha", "bache", "bachi", "bachaa", "bachey", "bachta", "bachte", "bachat", "bacho")

    /** "naya" alone is enough; "aaya" only counts together with naya / new ("kaunsa maal aaya" is not a question about new items alone). */
    private val NEW_STRICT = setOf("naya", "naye", "nayi", "nya", "new", "latest", "navin", "nava", "navi", "nave", "fresh",
        "नया", "नए", "नये", "नई", "नवीन", "नवा", "नवे")

    /** Articles by price: costliest (or cheapest) first, the first 10. */
    private fun priceList(list: List<Product>, ask: Ask, t: String, costly: Boolean, money: (Double) -> String): String {
        if (list.isEmpty()) return "$t - no article in stock."
        val sorted = list.filter { cellsOf(it, ask).any { c -> c.qty > 0 } }.ifEmpty { list }.sortedBy { it.price }
        val top = (if (costly) sorted.reversed() else sorted).take(10)
        return "$t - ${if (costly) "costliest" else "cheapest"} first (${top.size} of ${sorted.size} article(s))\n\n" + articles(top, ask, money)
    }

    /** Items added in the last 30 days, newest first (items without an added date are left out). */
    private fun newList(list: List<Product>, ask: Ask, t: String, d: AssistantData): String {
        val from = d.now - 30L * 86_400_000L
        val fresh = list.filter { it.createdAt in from..d.now }.sortedByDescending { it.createdAt }
        if (fresh.isEmpty()) return "$t - no new item added in the last 30 days."
        val pcs = fresh.sumOf { p -> cellsOf(p, ask).sumOf { it.qty.coerceAtLeast(0) } }
        return "$t - new items (last 30 days): ${fresh.size} article(s), $pcs pcs in stock\n\n" + articles(fresh, ask, d.money)
    }

    /** The stock answers: out of stock, low, overstock, most stock, named articles, totals, or the usual list. */
    private fun stockBody(
        products: List<Product>, list: List<Product>, ask: Ask, t: String, toks: List<Tok>, d: AssistantData,
        out: Boolean, low: Boolean, rank: Boolean, over: Boolean, total: Boolean, overLimit: Int
    ): String {
        val group = groupField(toks, ask)
        val named = ask.ids.isNotEmpty() && ask.ids.size <= 3 && !ask.idLabel.contains("series")   // a series gets the summary line too
        return when {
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
                // the other words still count: "1003 ladies" / "4008 paragon" keep only the matching ones (all of them if none match)
                val hit = ps.filter { matches(it, ask) }
                // "paragon 804" when only other companies have that number: say so first, never as if it were PARAGON's
                val note = if (hit.isEmpty() && ask.brands.isNotEmpty() && ps.none { p -> ask.brands.any { it.equals(p.brand.trim(), true) } })
                    "${ask.brands.joinToString(" / ") { it.uppercase() }} has no article ${ask.idLabel}. Other companies have it:\n" else ""
                note + articles(hit.ifEmpty { ps }, ask, d.money)
            }
            group != null -> grouped(list, ask, t, group, false)
            total -> totalText(list, ask, t)
            else -> detail(list, ask, t, d.money, ask.ids.isNotEmpty())
        }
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
        // "indus ki sabhi series" / "series wise": stock by the letters the article numbers start with (IG, CLS, ELITE)
        if (toks.any { SERIESW.has(it) } && !a.idLabel.contains("series")) return 'R'
        val countAsk = toks.any { it.raw in COUNT_RAW }   // "kitne colour hai" = which colours, "kitne size" = which sizes
        if (countAsk) {
            if (toks.any { F_COLOUR.has(it) } && a.colours.isEmpty()) return 'C'
            if (toks.any { F_SIZE.has(it) } && a.sizes.isEmpty() && toks.none { it.raw in setOf("bacha", "bache", "bachi") }) return 'S'
            if (toks.any { F_BRAND.has(it) } && a.brands.isEmpty() && a.ids.isEmpty()) return 'B'
        }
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
            'R' -> cells.groupBy { articleLead(it.p.article).uppercase().ifEmpty { "NUMBER ONLY" } }
            else -> cells.groupBy { it.p.productType.trim().uppercase().ifEmpty { "NO TYPE" } }
        }
        val groups = map.toList()
        val sorted = if (field == 'S' && !rank) groups.sortedBy { it.first.toDoubleOrNull() ?: 999.0 }
            else groups.sortedByDescending { g -> g.second.sumOf { it.qty } }
        val name = when (field) { 'B' -> "company"; 'S' -> "size"; 'C' -> "colour"; 'R' -> "series"; else -> "type" }
        val lines = sorted.take(40).joinToString("\n") { g ->
            val arts = g.second.map { it.p.id }.distinct().size
            val label = if (field == 'S') "Size ${g.first}" else if (field == 'R') "${g.first} series" else g.first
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

    // ------------------------------------------------------------------ small talk

    private fun smallTalk(bare: String): String? = when (bare) {
        in GREET -> "Hi! Ask me anything about the shop, in your own words. For example:\n" +
            "• men chappal 7 number kitna hai\n• paragon ka is mahine kitna bika\n• kya mangwana hai\n• kaunsa maal nahi bik raha\n• aaj ka sale"
        in THANKS -> "You're welcome! Ask anything about stock, sales, dues or orders."
        in WHO -> "I am the Shivtej shop assistant. I read this phone's data (stock, sales, bills, dues, orders) and answer at once, also without internet."
        else -> null
    }

    private fun isTimeWord(t: Tok): Boolean =
        TODAY.has(t) || YESTERDAY.has(t) || DAYBEFORE.has(t) || TARIKH.has(t) || LASTW.has(t) || DAYW.has(t) ||
            WEEKW.has(t) || MONTHW.has(t) || YEARW.has(t) || MONTHS.containsKey(t.n)

    // ------------------------------------------------------------------ time

    /** A time span: from (inclusive) until to (exclusive; Long.MAX_VALUE = until now). */
    internal class Period(val from: Long, val to: Long, val label: String)

    private fun cal(now: Long): Calendar = Calendar.getInstance().apply { timeInMillis = now }

    private fun midnight(c: Calendar): Calendar {
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c
    }

    private fun dayStart(now: Long, offset: Int): Long = midnight(cal(now).apply { add(Calendar.DAY_OF_YEAR, offset) }).timeInMillis

    /**
     * "aaj", "kal", "parso", "is hafte", "pichle mahine", "is saal", "7 din", "3 mahine", "december", "15 december se",
     * "1 tarikh se". The words it uses are marked, so "7 din" is not read as size 7.
     */
    private fun parsePeriod(toks: List<Tok>, now: Long): Period? {
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)
        val end = Long.MAX_VALUE
        fun num(t: Tok?): Int? = if (t == null || t.used) null else (t.raw.toIntOrNull() ?: NUMBER_WORDS[t.n]?.toIntOrNull())
        fun finish(p: Period): Period { toks.forEach { if (!it.used && TODAY.has(it)) it.used = true }; return p }
        fun dayOrSince(c: Calendar, nextIdx: Int): Period {
            val f = c.timeInMillis
            val nx = toks.getOrNull(nextIdx)
            if (nx != null && !nx.used && RANGE.has(nx)) { nx.used = true; return finish(Period(f, end, "Since " + fmt.format(Date(f)))) }
            c.add(Calendar.DAY_OF_MONTH, 1)
            return finish(Period(f, c.timeInMillis, fmt.format(Date(f))))
        }
        // "15 tarikh (se)", "tarikh 15"
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used || !TARIKH.has(t)) continue
            val ni = if (num(toks.getOrNull(i - 1)) != null) i - 1 else if (num(toks.getOrNull(i + 1)) != null) i + 1 else continue
            val day = num(toks[ni]) ?: continue
            if (day !in 1..31) continue
            val c = midnight(cal(now))
            if (day > c.get(Calendar.DAY_OF_MONTH)) { c.set(Calendar.DAY_OF_MONTH, 1); c.add(Calendar.MONTH, -1) }
            c.set(Calendar.DAY_OF_MONTH, minOf(day, c.getActualMaximum(Calendar.DAY_OF_MONTH)))
            t.used = true; toks[ni].used = true
            return dayOrSince(c, maxOf(i, ni) + 1)
        }
        // month names: "december", "15 december", "15 december se"
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used) continue
            val m = MONTHS[t.n] ?: continue
            val dayN = num(toks.getOrNull(i - 1))?.takeIf { it in 1..31 }
            if (m == 5 && t.n == norm("mai") && dayN == null) continue   // "mai" is usually "I" / "in", not May
            val c = midnight(cal(now))
            c.set(Calendar.DAY_OF_MONTH, 1); c.set(Calendar.MONTH, m - 1)
            if (c.timeInMillis > now) c.add(Calendar.YEAR, -1)
            t.used = true
            if (dayN != null) {
                toks[i - 1].used = true
                c.set(Calendar.DAY_OF_MONTH, minOf(dayN, c.getActualMaximum(Calendar.DAY_OF_MONTH)))
                return dayOrSince(c, i + 1)
            }
            val f = c.timeInMillis
            c.add(Calendar.MONTH, 1)
            return finish(Period(f, c.timeInMillis, SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(Date(f))))
        }
        // "7 din", "pichle 3 mahine", "is hafte", "pichle mahine", "is saal"
        for (i in toks.indices) {
            val t = toks[i]
            if (t.used) continue
            val unit = when {
                DAYW.has(t) -> 'D'
                WEEKW.has(t) -> 'W'
                MONTHW.has(t) -> 'M'
                YEARW.has(t) -> 'Y'
                else -> continue
            }
            val prev = toks.getOrNull(i - 1)?.takeIf { !it.used }
            val n = num(prev)
            if (n != null && n in 1..400) {
                prev?.used = true; t.used = true
                toks.getOrNull(i - 2)?.let { if (LASTW.has(it)) it.used = true }
                val c = midnight(cal(now))
                when (unit) {
                    'D' -> c.add(Calendar.DAY_OF_YEAR, -(n - 1))
                    'W' -> c.add(Calendar.DAY_OF_YEAR, -(7 * n - 1))
                    'M' -> c.add(Calendar.MONTH, -n)
                    else -> c.add(Calendar.YEAR, -n)
                }
                val word = when (unit) { 'D' -> "day"; 'W' -> "week"; 'M' -> "month"; else -> "year" }
                return finish(Period(c.timeInMillis, end, "Last $n $word" + (if (n > 1) "s" else "")))
            }
            val last = prev != null && LASTW.has(prev)
            val thisW = prev != null && THISW.has(prev)
            if (unit == 'D' && !last && !thisW) continue      // "har din" = day by day, not a time
            if (last || thisW) prev?.used = true
            t.used = true
            val c = midnight(cal(now))
            when (unit) {
                'D' -> return finish(if (last) Period(dayStart(now, -1), dayStart(now, 0), "Yesterday") else Period(dayStart(now, 0), end, "Today"))
                'W' -> {
                    c.add(Calendar.DAY_OF_YEAR, -((c.get(Calendar.DAY_OF_WEEK) + 5) % 7))
                    val monday = c.timeInMillis
                    if (!last) return finish(Period(monday, end, "This week"))
                    c.add(Calendar.DAY_OF_YEAR, -7)
                    return finish(Period(c.timeInMillis, monday, "Last week"))
                }
                'M' -> {
                    c.set(Calendar.DAY_OF_MONTH, 1)
                    val first = c.timeInMillis
                    if (!last) return finish(Period(first, end, "This month"))
                    c.add(Calendar.MONTH, -1)
                    return finish(Period(c.timeInMillis, first, "Last month (" + SimpleDateFormat("MMMM", Locale.ENGLISH).format(Date(c.timeInMillis)) + ")"))
                }
                else -> {
                    c.set(Calendar.DAY_OF_YEAR, 1)
                    val first = c.timeInMillis
                    if (!last) return finish(Period(first, end, "This year"))
                    c.add(Calendar.YEAR, -1)
                    return finish(Period(c.timeInMillis, first, "Last year"))
                }
            }
        }
        // "aaj", "kal", "parso"
        for (t in toks) {
            if (t.used) continue
            when {
                TODAY.has(t) -> { t.used = true; return Period(dayStart(now, 0), end, "Today") }
                YESTERDAY.has(t) -> { t.used = true; return Period(dayStart(now, -1), dayStart(now, 0), "Yesterday") }
                DAYBEFORE.has(t) -> { t.used = true; return Period(dayStart(now, -2), dayStart(now, -1), "Day before yesterday") }
            }
        }
        return null
    }

    // ------------------------------------------------------------------ sales

    /** One sold line: from a shop bill or a website order. */
    internal class SaleLine(
        val at: Long, val productId: String, val article: String, val name: String, val colour: String, val size: String,
        val qty: Int, val amount: Double, val billNo: String, val customer: String, val mobile: String, val staff: String,
        val method: String, val online: Boolean
    )

    private fun saleLines(d: AssistantData, from: Long, to: Long): List<SaleLine> {
        val out = ArrayList<SaleLine>()
        for (b in d.bills) {
            if (b.deleted || b.createdAt < from || b.createdAt >= to) continue
            for (i in parseBillItems(b.itemsJson)) {
                out.add(SaleLine(b.createdAt, i.productId, i.article, i.name, i.colour, i.size, i.qty, i.price * i.qty, b.billNo,
                    b.customerName, b.customerMobile, b.salesPerson, b.method, false))
            }
        }
        for (o in d.orders) {
            if (o.createdAt < from || o.createdAt >= to || o.orderStatus == "Cancelled" || o.orderStatus == "Returned") continue
            for (i in orderBillItems(o.itemsJson)) {
                out.add(SaleLine(o.createdAt, i.productId, i.article, i.name, i.colour, i.size, i.qty, i.price * i.qty, o.id,
                    "", "", "", "Website", true))
            }
        }
        return out
    }

    /** Customers (by name or mobile) and staff named in a sales question. */
    internal class People(val names: Set<String>, val mobiles: Set<String>, val staff: Set<String>) {
        val any: Boolean get() = names.isNotEmpty() || mobiles.isNotEmpty() || staff.isNotEmpty()
        val labels: List<String> get() = (if (names.isNotEmpty()) listOf(names.joinToString("/") { it.uppercase() }) else
            (if (mobiles.isNotEmpty()) listOf(mobiles.joinToString("/")) else emptyList())) +
            (if (staff.isNotEmpty()) listOf("Staff " + staff.joinToString("/") { it.uppercase() }) else emptyList())
        fun ok(l: SaleLine): Boolean {
            val cust = (names.isEmpty() && mobiles.isEmpty()) ||
                (l.mobile.isNotBlank() && mobiles.any { l.mobile.filter { c -> c.isDigit() }.endsWith(it) }) ||
                names.any { l.customer.trim().equals(it, true) }
            val st = staff.isEmpty() || staff.any { it.equals(l.staff.trim(), true) }
            return cust && st
        }
    }

    private fun findPeople(toks: List<Tok>, d: AssistantData, mobiles: Set<String>): People {
        val staffNames = d.allBills.map { it.salesPerson.trim() }.filter { it.isNotEmpty() }.distinctBy { it.uppercase() }
        val custNames = (d.customerNames.values + d.allBills.map { it.customerName }).map { it.trim() }
            .filter { it.length >= 3 }.distinctBy { it.uppercase() }
        val staff = LinkedHashSet<String>()
        var names: Set<String>? = null
        for (t in toks) {
            if (t.used || isWord(t) || t.digits || t.raw.length < 3 || SALESW.has(t) || isTimeWord(t)) continue
            val st = staffNames.filter { n -> splitWords(n).any { it == t.n } }
            if (st.isNotEmpty()) { staff.addAll(st); t.used = true; continue }
            val cs = custNames.filter { n -> splitWords(n).any { it == t.n } }.toSet()
            if (cs.isNotEmpty()) {
                val before = names
                names = if (before == null) cs else (before intersect cs).ifEmpty { before }
                t.used = true
            }
        }
        val found = names ?: emptySet()
        val allMobiles = LinkedHashSet<String>(mobiles)
        d.customerNames.forEach { (mobile, name) -> if (found.any { it.equals(name.trim(), true) }) allMobiles.add(mobile.filter { it.isDigit() }.takeLast(10)) }
        return People(found, allMobiles.filter { it.isNotEmpty() }.toSet(), staff)
    }

    private fun lineOk(l: SaleLine, a: Ask, byId: Map<String, Product>, people: People, method: String?): Boolean {
        val productLevel = a.ids.isNotEmpty() || a.brands.isNotEmpty() || a.types.isNotEmpty() || a.subs.isNotEmpty() ||
            a.catKey != null || a.priceMin != null || a.priceMax != null
        if (productLevel) {
            val p = byId[l.productId] ?: return false
            if (!matches(p, a)) return false
        }
        if (a.colours.isNotEmpty() && a.colours.none { it.equals(l.colour.trim(), true) }) return false
        if (a.sizes.isNotEmpty() && sizeKey(l.size) !in a.sizes) return false
        if (method == "cash" && (l.online || !l.method.contains("cash", true))) return false
        if (method == "online" && !(l.online || l.method.contains("online", true) || l.method.contains("upi", true))) return false
        if (method == "web" && !l.online) return false
        return people.ok(l)
    }

    /** By what a sales answer is split: company, size, colour, type, article, staff, customer, payment, day. */
    private fun salesGroup(toks: List<Tok>, a: Ask, rank: Boolean): Char? {
        val free = toks.filter { !it.used }
        if (free.any { DAILY.has(it) }) return 'D'
        val marker = rank || free.any { GROUPW.has(it) || WHICH.has(it) }
        if (!marker) return null
        return when {
            free.any { F_STAFF.has(it) } -> 'P'
            free.any { F_CUSTOMER.has(it) } -> 'U'
            free.any { F_BRAND.has(it) } && a.brands.isEmpty() && a.ids.isEmpty() -> 'B'
            free.any { F_COLOUR.has(it) } && a.colours.isEmpty() -> 'C'
            free.any { F_SIZE.has(it) } && a.sizes.isEmpty() -> 'S'
            free.any { F_TYPE.has(it) } && a.types.isEmpty() -> 'T'
            free.any { F_METHOD.has(it) } -> 'M'
            free.any { F_DAY.has(it) } -> 'D'
            rank || free.any { F_ARTICLE.has(it) } -> 'A'
            else -> null
        }
    }

    private fun salesAnswer(d: AssistantData, a: Ask, people: People, method: String?, period: Period, group: Char?, compare: Boolean, vs: Period?): String {
        val byId = d.products.associateBy { it.id }
        fun linesIn(from: Long, to: Long) = saleLines(d, from, to).filter { lineOk(it, a, byId, people, method) }
        val lines = linesIn(period.from, period.to)
        val filtered = d.filterLabel.isNotEmpty()
        val itemFilter = a.any || people.any || method != null || filtered
        val methodLabel = when (method) { "cash" -> "Cash"; "online" -> "Online"; "web" -> "Website"; else -> null }
        val head = (listOf(d.filterLabel).filter { it.isNotEmpty() } + labels(a, d.money) + people.labels + listOfNotNull(methodLabel) + period.label).joinToString(" · ")
        val sb = StringBuilder()
        if (!itemFilter) sb.append(shopSummary(d, period, head))
        else {
            if (lines.isEmpty()) return "$head: nothing sold."
            sb.append("$head: ${lines.sumOf { it.qty }} pcs sold, ${d.money(lines.sumOf { it.amount })}, ${lines.map { it.billNo }.distinct().size} bill(s)")
        }
        if (compare) {
            val endMs = if (period.to == Long.MAX_VALUE) d.now else period.to
            val len = (endMs - period.from).coerceAtLeast(86_400_000L)
            val prev = if (vs != null) linesIn(vs.from, vs.to) else linesIn(period.from - len, period.from)
            val prevLabel = vs?.label ?: "The same length of time before"
            val nowAmt = lines.sumOf { it.amount }
            val prevAmt = prev.sumOf { it.amount }
            val change = if (prevAmt > 0.0) {
                val pct = (nowAmt - prevAmt) / prevAmt * 100.0
                "Change: " + (if (pct >= 0) "+" else "") + String.format(Locale.ENGLISH, "%.0f", pct) + "%"
            } else "No sales in the time before, so no change to compare."
            sb.append("\n${period.label}: ${lines.sumOf { it.qty }} pcs, ${d.money(nowAmt)}\n$prevLabel: ${prev.sumOf { it.qty }} pcs, ${d.money(prevAmt)}\n$change")
        }
        if (lines.isEmpty()) return sb.toString()
        when {
            group != null -> sb.append("\n\nBy ${groupName(group)}:\n").append(saleGroups(lines, group, byId, d.money, if (group == 'D') 40 else 15))
            a.ids.isNotEmpty() || people.any -> sb.append("\n\n").append(recentSales(lines, byId, d.money, a.ids.size != 1))
            else -> {
                sb.append("\n\nTop sold:\n").append(saleGroups(lines, 'A', byId, d.money, 10))
                if (a.any || filtered) sb.append("\n").append(sizeLine(lines))
            }
        }
        return sb.toString()
    }

    private fun groupName(g: Char): String = when (g) {
        'B' -> "company"; 'S' -> "size"; 'C' -> "colour"; 'T' -> "type"; 'P' -> "staff"; 'U' -> "customer"
        'M' -> "payment"; 'D' -> "day"; else -> "article"
    }

    /** The whole shop: bills, money by payment mode, udhaar given, pieces, website orders. */
    private fun shopSummary(d: AssistantData, period: Period, head: String): String {
        val bills = d.bills.filter { !it.deleted && it.createdAt >= period.from && it.createdAt < period.to }
        val orders = d.orders.filter { it.createdAt >= period.from && it.createdAt < period.to && it.orderStatus != "Cancelled" && it.orderStatus != "Returned" }
        val total = bills.sumOf { it.total }
        val byMethod = bills.groupBy { it.method.trim().ifEmpty { "Cash" } }.entries.sortedByDescending { e -> e.value.sumOf { it.total } }
            .joinToString(" · ") { e -> "${e.key} ${d.money(e.value.sumOf { it.total })}" }
        val pcs = bills.sumOf { b -> parseBillItems(b.itemsJson).sumOf { it.qty } }
        val due = bills.sumOf { it.balance.coerceAtLeast(0.0) }
        val out = ArrayList<String>()
        out.add("$head: ${bills.size} shop bill(s) = ${d.money(total)}" + (if (byMethod.isNotEmpty()) " ($byMethod)" else ""))
        if (due > 0.0) out.add("Given on udhaar: ${d.money(due)}")
        if (bills.isNotEmpty()) out.add("Pieces sold in the shop: $pcs · Average bill ${d.money(total / bills.size)}")
        out.add("Website orders: ${orders.size} = ${d.money(orders.sumOf { it.total })}")
        return out.joinToString("\n")
    }

    private fun saleGroups(lines: List<SaleLine>, field: Char, byId: Map<String, Product>, money: (Double) -> String, limit: Int): String {
        val fmt = SimpleDateFormat("dd MMM", Locale.ENGLISH)
        val groups = lines.groupBy { l ->
            val p = byId[l.productId]
            when (field) {
                'B' -> p?.brand?.trim()?.uppercase()?.ifEmpty { null } ?: "OTHER"
                'S' -> "Size " + l.size.trim()
                'C' -> l.colour.trim().uppercase().ifEmpty { "NO COLOUR" }
                'T' -> p?.productType?.trim()?.uppercase()?.ifEmpty { null } ?: "NO TYPE"
                'P' -> l.staff.trim().ifEmpty { if (l.online) "Website" else "No staff name" }
                'U' -> l.customer.trim().ifEmpty { l.mobile.trim().ifEmpty { if (l.online) "Website customer" else "Walk-in" } }
                'M' -> if (l.online) "Website" else l.method.trim().ifEmpty { "Cash" }
                'D' -> fmt.format(Date(l.at))
                else -> if (p != null) titleText(p) else "${l.article} ${l.name}".trim()
            }
        }.toList()
        val sorted = if (field == 'D') groups.sortedBy { g -> g.second.minOf { it.at } } else groups.sortedByDescending { g -> g.second.sumOf { it.qty } }
        val body = sorted.take(limit).joinToString("\n") { g -> "• ${g.first}: ${g.second.sumOf { it.qty }} pcs (${money(g.second.sumOf { it.amount })})" }
        return body + (if (sorted.size > limit) "\n...and ${sorted.size - limit} more." else "")
    }

    private fun recentSales(lines: List<SaleLine>, byId: Map<String, Product>, money: (Double) -> String, showArticle: Boolean): String {
        val fmt = SimpleDateFormat("dd MMM", Locale.ENGLISH)
        val recent = lines.sortedByDescending { it.at }.take(15)
        return "Latest sales:\n" + recent.joinToString("\n") { l ->
            val p = byId[l.productId]
            val art = if (showArticle) (if (p != null) titleText(p) else "${l.article} ${l.name}".trim()) + " " else ""
            val where = if (l.online) " (website)" else " (bill ${l.billNo})"
            val who = l.customer.trim()
            "• ${fmt.format(Date(l.at))}: $art${l.colour.uppercase()} ${l.size} x${l.qty}, ${money(l.amount)}$where" + (if (who.isNotEmpty()) " - $who" else "")
        } + (if (lines.size > 15) "\n...and ${lines.size - 15} more." else "")
    }

    private fun sizeLine(lines: List<SaleLine>): String =
        "By size: " + lines.groupBy { it.size.trim() }.toList().sortedBy { it.first.toDoubleOrNull() ?: 999.0 }
            .joinToString(" · ") { g -> "${g.first}: ${g.second.sumOf { it.qty }}" }

    /** "bill 2612-0005": the bill with its items. */
    private fun billByNumber(toks: List<Tok>, d: AssistantData): String? {
        val nums = toks.filter { it.digits && it.raw.length >= 3 }.map { it.raw }
        if (nums.isEmpty()) return null
        val b = d.allBills.filter { bill ->
            !bill.deleted && nums.any { n ->
                bill.billNo.equals(n, true) || bill.billNo.endsWith(n, true) || bill.billNo.replace("-", "").endsWith(n.replace("-", ""), true)
            }
        }.maxByOrNull { it.createdAt } ?: return null
        val fmt = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.ENGLISH)
        val byId = d.known.associateBy { it.id }
        val who = listOf(b.customerName.trim(), b.customerMobile.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        val items = parseBillItems(b.itemsJson).joinToString("\n") { i ->
            val p = byId[i.productId]
            "• ${p?.let { titleText(it) } ?: "${i.article} ${i.name}".trim()} ${i.colour.uppercase()} ${i.size} x${i.qty}: ${d.money(i.price * i.qty)}"
        }
        return "Bill ${b.billNo} · ${fmt.format(Date(b.createdAt))}" +
            (if (who.isNotEmpty()) "\nCustomer: $who" else "") +
            (if (b.salesPerson.isNotBlank()) "\nStaff: ${b.salesPerson.trim()}" else "") +
            "\n$items\nTotal ${d.money(b.total)} · Paid ${d.money(b.paid)} · ${b.method.trim().ifEmpty { "Cash" }}" +
            (if (b.balance > 0.0) " · Due ${d.money(b.balance)}" else "")
    }

    // ------------------------------------------------------------------ stock that was added

    /**
     * "paragon ka maal kitna add hua kal aur aaj": pieces put into stock by hand in that time, article by article with its photo.
     * Returns and deleted bills are not "added", and pieces that were scanned out again are taken off.
     */
    private fun addedAnswer(d: AssistantData, a: Ask, per: Period, t: String): String {
        val byId = d.products.associateBy { it.id }
        val named = a.section || a.company || a.priceMin != null || a.priceMax != null || d.filterLabel.isNotEmpty()
        val moves = d.moves.filter { m ->
            m.at >= per.from && m.at < per.to && (byId[m.pid]?.let { matches(it, a) } ?: !named) &&
                (a.colours.isEmpty() || a.colours.any { it.equals(m.colour.trim(), true) }) && (a.sizes.isEmpty() || sizeKey(m.size) in a.sizes)
        }
        class In(val pid: String, val article: String, val colour: String, val size: String, val pcs: Int, val at: Long)
        fun net(l: List<StockMove>): List<In> = l.groupBy { Triple(it.pid, it.colour, it.size) }.mapNotNull { (k, x) ->
            val n = x.sumOf { it.pcs }
            if (n <= 0) null else In(k.first, x[0].article, k.second, k.third, n, x.filter { it.pcs > 0 }.maxOf { it.at })
        }
        val cells = net(moves)
        val head = if (a.any || d.filterLabel.isNotEmpty()) "$t · ${per.label}" else per.label
        if (cells.isEmpty()) return "$head: no stock was added."
        val day = SimpleDateFormat("d MMM", Locale.ENGLISH)
        val time = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        val items = cells.groupBy { it.pid.ifEmpty { it.article } }.values.sortedByDescending { g -> g.maxOf { it.at } }
        val sb = StringBuilder("$head: ${cells.sumOf { it.pcs }} pcs added, ${items.size} article(s)")
        val days = moves.groupBy { dayStart(it.at, 0) }.toSortedMap(compareByDescending { it })
        if (days.size in 2..10) sb.append("\n").append(days.entries.map { (k, l) ->
            (when (k) { dayStart(d.now, 0) -> "Today"; dayStart(d.now, -1) -> "Yesterday"; else -> day.format(Date(k)) }) to net(l).sumOf { it.pcs }
        }.filter { it.second > 0 }.joinToString(" · ") { "${it.first}: ${it.second}" })
        for (g in items.take(40)) {
            val p = byId[g[0].pid]
            val photo = p?.let { x -> x.images.firstOrNull() ?: x.variants.firstNotNullOfOrNull { it.images.firstOrNull() } } ?: ""
            sb.append("\n\n").append(HEAD_MARK).append(p?.let { titleText(it) } ?: g[0].article).append(BOX_SEP)
                .append("Added: ${g.sumOf { it.pcs }} pcs · ${time.format(Date(g.maxOf { it.at }))}").append(BOX_SEP)
                .append(if (p != null) "In stock now: ${p.totalStock} pcs" else "No longer in the app").append(BOX_SEP).append(photo)
            for ((colour, z) in g.groupBy { it.colour }) {
                val sum = z.sumOf { it.pcs }
                val same = z.map { it.pcs }.distinct().size == 1
                val sizes = z.sortedBy { it.size.toDoubleOrNull() ?: 999.0 }
                sb.append("\n").append(colour.uppercase()).append(" · ").append(when {
                    z.size == 1 -> "Size ${z[0].size} = $sum pcs"
                    same -> "Size ${DayGroups.sizesText(z.map { it.size })} · ${z[0].pcs} each = $sum pcs"
                    else -> sizes.joinToString(", ") { "${it.size}: ${it.pcs}" } + " = $sum pcs"
                })
            }
        }
        if (items.size > 40) sb.append("\n\n...and ${items.size - 40} more article(s).")
        return sb.toString()
    }

    // ------------------------------------------------------------------ dead stock, stock value, reorder

    /** "kaunsa maal nahi bik raha", "90 din se nahi bika": articles with stock and no sale in that time. */
    private fun deadStock(d: AssistantData, a: Ask, per: Period?, t: String): String {
        val days = per?.let { ((d.now - it.from + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(1) } ?: 60
        val since = d.now - days * 86_400_000L
        val sold = saleLines(d, since, Long.MAX_VALUE).map { it.productId }.toSet()
        val list = d.products.filter { p -> matches(p, a) && p.id !in sold && (p.createdAt <= 0L || p.createdAt < since) }
            .map { p -> p to cellsOf(p, a).filter { it.qty > 0 } }.filter { it.second.isNotEmpty() }
            .sortedByDescending { r -> r.second.sumOf { it.qty } }
        if (list.isEmpty()) return "$t - every article with stock sold at least once in the last $days days."
        val pcs = list.sumOf { r -> r.second.sumOf { it.qty } }
        return boxes("$t - not sold in the last $days days: ${list.size} article(s), $pcs pcs (most pieces first)",
            list.take(30).flatMap { it.second }, d.money)
    }

    /** "kitne ka maal hai": pieces x selling price (the size's own price when it has one). */
    private fun stockValue(list: List<Product>, a: Ask, t: String, money: (Double) -> String): String {
        class Row(val p: Product, val pcs: Int, val value: Double)
        val rows = list.map { p ->
            var pcs = 0
            var value = 0.0
            for (v in p.variants) {
                if (a.colours.isNotEmpty() && a.colours.none { it.equals(v.colour.trim(), true) }) continue
                for (s in v.sizes) {
                    if (s.qty <= 0 || (a.sizes.isNotEmpty() && sizeKey(s.size) !in a.sizes)) continue
                    pcs += s.qty
                    value += s.qty * (if (s.price > 0.0) s.price else p.price)
                }
            }
            Row(p, pcs, value)
        }.filter { it.pcs > 0 }
        if (rows.isEmpty()) return "$t - no piece in stock."
        val head = "$t - stock value ${money(rows.sumOf { it.value })} for ${rows.sumOf { it.pcs }} pcs (at selling price)"
        val byBrand = rows.groupBy { it.p.brand.trim().uppercase().ifEmpty { "NO COMPANY" } }
        val lines = if (byBrand.size > 1 && a.brands.size != 1)
            byBrand.entries.sortedByDescending { e -> e.value.sumOf { it.value } }.take(15)
                .joinToString("\n") { e -> "• ${e.key}: ${e.value.sumOf { it.pcs }} pcs, ${money(e.value.sumOf { it.value })}" }
        else rows.sortedByDescending { it.value }.take(15).joinToString("\n") { r -> "• ${titleText(r.p)}: ${r.pcs} pcs, ${money(r.value)}" }
        return "$head\n$lines"
    }

    /** "paragon ka kya mangwana hai": sizes at the low limit or below, the ones that sold most in 30 days first. */
    private fun reorderAnswer(d: AssistantData, list: List<Product>, a: Ask, t: String): String {
        fun key(pid: String, colour: String, size: String) = pid + "|" + colour.trim().lowercase() + "|" + sizeKey(size)
        val sold = saleLines(d, dayStart(d.now, -29), Long.MAX_VALUE).groupBy { key(it.productId, it.colour, it.size) }
            .mapValues { e -> e.value.sumOf { it.qty } }
        val cells = list.flatMap { cellsOf(it, a) }.filter { it.qty <= d.lowThreshold }
            .sortedByDescending { sold[key(it.p.id, it.colour, it.size)] ?: 0 }
        if (cells.isEmpty()) return "$t - nothing to order: every size has more than ${d.lowThreshold}."
        return boxes("$t - order these first (${d.lowThreshold} or fewer left, fast sellers of the last 30 days first)", cells.take(60), d.money)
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
