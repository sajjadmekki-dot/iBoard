package com.iboard.keyboard

import android.content.Context
import java.io.File
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** Typing-error model: keyboard neighbours, Arabic letter families, weighted Damerau-Levenshtein. */
object Typo {
    private val neighbors = HashMap<Char, HashSet<Char>>()

    init {
        addGrid(listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"), floatArrayOf(0f, 0.5f, 1.5f))
        addGrid(listOf("ضصثقفغعهخحج", "شسيبلاتنمكة", "ءظطذدزروى"), floatArrayOf(0f, 0f, 0f))
    }

    private fun addGrid(rows: List<String>, off: FloatArray) {
        val pos = HashMap<Char, Pair<Float, Int>>()
        rows.forEachIndexed { r, s -> s.forEachIndexed { i, ch -> pos[ch] = Pair(i + off[r], r) } }
        for ((a, pa) in pos) for ((b, pb) in pos) {
            if (a != b && abs(pa.second - pb.second) <= 1 && abs(pa.first - pb.first) <= 1.01f) {
                neighbors.getOrPut(a) { HashSet() }.add(b)
            }
        }
    }

    fun isHarakah(c: Char) = c.code in 0x64B..0x652 || c.code == 0x670 || c.code == 0x640

    /** Arabic letter families that people mix up (hamza forms, taa marbuta, alef maqsura). */
    fun family(c: Char): Char = when (c) {
        'أ', 'إ', 'آ', 'ٱ' -> 'ا'
        'ى', 'ئ' -> 'ي'
        'ة' -> 'ه'
        'ؤ' -> 'و'
        else -> c
    }

    /** Lower-case, no diacritics, no apostrophes, letter families folded. */
    fun key(w: String): String {
        val sb = StringBuilder(w.length)
        for (ch in w) {
            if (isHarakah(ch) || ch == '\'' || ch == '’') continue
            sb.append(family(ch.lowercaseChar()))
        }
        return sb.toString()
    }

    private fun sub(a: Char, b: Char): Float = when {
        a == b -> 0f
        neighbors[a]?.contains(b) == true -> 0.6f
        else -> 1f
    }

    fun distance(a: String, b: String, max: Float): Float {
        val n = a.length
        val m = b.length
        if (abs(n - m) > max) return Float.MAX_VALUE
        var prev2 = FloatArray(m + 1)
        var prev = FloatArray(m + 1) { it.toFloat() }
        var cur = FloatArray(m + 1)
        for (i in 1..n) {
            cur[0] = i.toFloat()
            var rowMin = cur[0]
            val ca = a[i - 1]
            for (j in 1..m) {
                val cb = b[j - 1]
                var v = min(prev[j] + 1f, cur[j - 1] + 1f)
                v = min(v, prev[j - 1] + sub(ca, cb))
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) v = min(v, prev2[j - 2] + 0.7f)
                if (i > 1 && ca == a[i - 2]) v = min(v, prev[j] + 0.5f)      // extra doubled letter
                if (j > 1 && cb == b[j - 2]) v = min(v, cur[j - 1] + 0.5f)   // missing doubled letter
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > max) return Float.MAX_VALUE
            val t = prev2; prev2 = prev; prev = cur; cur = t
        }
        return prev[m]
    }
}

/** Frequency dictionary (one language). */
class WordDict {
    var words: Array<String> = emptyArray(); private set
    var score = FloatArray(0); private set
    private val index = HashMap<String, Int>()
    private var keys: Array<String> = emptyArray()
    private var freq = DoubleArray(0)
    private var firstLetters: HashMap<Char, Double>? = null
    private var sorted = IntArray(0)
    private var byLen: Array<IntArray> = Array(32) { IntArray(0) }

    val size get() = words.size

    fun load(stream: InputStream, arabic: Boolean, limit: Int = 60000) {
        val w = ArrayList<String>()
        val f = ArrayList<Double>()
        stream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (w.size >= limit) break
                val sp = line.lastIndexOf(' ')
                if (sp <= 0) continue
                val word = line.substring(0, sp).trim().lowercase()
                val c = line.substring(sp + 1).trim().toDoubleOrNull() ?: continue
                if (!acceptable(word, arabic) || index.containsKey(word)) continue
                index[word] = w.size
                w.add(word)
                f.add(c)
            }
        }
        words = w.toTypedArray()
        val maxL = ln((f.maxOrNull() ?: 2.0).coerceAtLeast(2.0))
        score = FloatArray(words.size) { (ln(f[it].coerceAtLeast(1.0)) / maxL).toFloat() }
        freq = DoubleArray(words.size) { f[it] }
        firstLetters = null
        keys = Array(words.size) { Typo.key(words[it]) }
        sorted = words.indices.sortedBy { keys[it] }.toIntArray()
        val lists = Array(32) { ArrayList<Int>() }
        for (i in words.indices) {
            val l = keys[i].length
            if (l in 1..31) lists[l].add(i)
        }
        byLen = Array(32) { lists[it].toIntArray() }
    }

    private fun acceptable(w: String, arabic: Boolean): Boolean {
        if (w.isEmpty() || w.length > 30) return false
        return if (arabic) w.all { it.code in 0x621..0x64A || it.code in 0x671..0x6D3 }
        else w.all { it in 'a'..'z' || it == '\'' } && w.any { it != '\'' }
    }

    fun contains(w: String) = index.containsKey(w)

    /** How often each letter comes next after this prefix (weighted by word frequency). */
    fun nextLetters(prefixKey: String, arabic: Boolean): HashMap<Char, Double> {
        if (prefixKey.isEmpty()) firstLetters?.let { return it }
        val out = HashMap<Char, Double>()
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[sorted[mid]] < prefixKey) lo = mid + 1 else hi = mid
        }
        val n = prefixKey.length
        var i = lo
        var scanned = 0
        while (i < sorted.size && scanned < 60000) {
            val idx = sorted[i]
            val k = keys[idx]
            if (!k.startsWith(prefixKey)) break
            if (k.length > n) {
                // Arabic: real letter (ة vs ه) – same length as key; English: key letter
                val raw = words[idx]
                val ch = if (arabic && raw.length == k.length) raw[n] else k[n]
                out[ch] = (out[ch] ?: 0.0) + freq[idx]
            }
            i++; scanned++
        }
        if (prefixKey.isEmpty()) firstLetters = out
        return out
    }

    fun completions(prefixKey: String, limit: Int): List<Int> {
        if (prefixKey.isEmpty()) return emptyList()
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[sorted[mid]] < prefixKey) lo = mid + 1 else hi = mid
        }
        val res = ArrayList<Int>()
        var i = lo
        var scanned = 0
        while (i < sorted.size && scanned < 30000) {
            val idx = sorted[i]
            if (!keys[idx].startsWith(prefixKey)) break
            if (keys[idx].length > prefixKey.length) res.add(idx)
            i++; scanned++
        }
        return res.sortedByDescending { score[it] }.take(limit)
    }

    /** Candidates sorted by (frequency − distance). */
    fun corrections(typedKey: String, maxD: Float, limit: Int): List<Pair<Int, Float>> {
        val l = typedKey.length
        val out = ArrayList<Pair<Int, Float>>()
        val dl = if (maxD >= 1.5f) 2 else 1
        for (len in max(1, l - dl)..min(31, l + dl)) {
            for (idx in byLen[len]) {
                val d = Typo.distance(typedKey, keys[idx], maxD)
                if (d <= maxD) out.add(idx to d)
            }
        }
        return out.sortedByDescending { score[it.first] - it.second * 0.9f }.take(limit)
    }
}

/** What the user types – learned over time and saved to a file. */
class UserModel(private val file: File) {
    private val uni = HashMap<String, Int>()
    private val bi = HashMap<String, HashMap<String, Int>>()
    private val forced = HashSet<String>()
    private var dirty = 0

    fun load() {
        if (!file.exists()) return
        try {
            file.forEachLine { l ->
                val p = l.split('\t')
                when (p[0]) {
                    "u" -> if (p.size == 3) uni[p[1]] = p[2].toIntOrNull() ?: 0
                    "b" -> if (p.size == 4) bi.getOrPut(p[1]) { HashMap() }[p[2]] = p[3].toIntOrNull() ?: 0
                    "f" -> if (p.size == 2) forced.add(p[1])
                }
            }
        } catch (_: Exception) {
        }
    }

    fun learn(prev: String?, w: String) {
        uni[w] = (uni[w] ?: 0) + 1
        if (prev != null) {
            val m = bi.getOrPut(prev) { HashMap() }
            m[w] = (m[w] ?: 0) + 1
        }
        dirty++
    }

    fun force(w: String) {
        forced.add(w); dirty++
    }

    fun count(w: String) = uni[w] ?: 0
    fun isValid(w: String) = forced.contains(w) || count(w) >= 3

    fun next(prev: String, limit: Int): List<String> =
        bi[prev]?.entries?.sortedByDescending { it.value }?.take(limit)?.map { it.key } ?: emptyList()

    fun nextLetters(prefixKey: String): Map<Char, Int> {
        val out = HashMap<Char, Int>()
        for ((w, c) in uni) {
            if (c < 2) continue
            val k = Typo.key(w)
            if (k.length > prefixKey.length && k.startsWith(prefixKey)) {
                val ch = if (w.length == k.length) w[prefixKey.length] else k[prefixKey.length]
                out[ch] = (out[ch] ?: 0) + c
            }
        }
        return out
    }

    fun withPrefix(prefixKey: String, limit: Int): List<String> =
        uni.entries.filter { it.value >= 2 && it.key.length > prefixKey.length && Typo.key(it.key).startsWith(prefixKey) }
            .sortedByDescending { it.value }.take(limit).map { it.key }

    fun clear() {
        uni.clear(); bi.clear(); forced.clear(); file.delete(); dirty = 0
    }

    fun saveIfNeeded(force: Boolean = false) {
        if (dirty == 0 || (!force && dirty < 15)) return
        dirty = 0
        try {
            // keep the file small: most used words + their bigrams
            val top = uni.entries.sortedByDescending { it.value }.take(8000)
            val keep = top.map { it.key }.toHashSet()
            val sb = StringBuilder()
            for (e in top) sb.append("u\t").append(e.key).append('\t').append(e.value).append('\n')
            for ((p, m) in bi) {
                if (p !in keep) continue
                for ((w, c) in m.entries.sortedByDescending { it.value }.take(12)) {
                    sb.append("b\t").append(p).append('\t').append(w).append('\t').append(c).append('\n')
                }
            }
            for (f in forced) sb.append("f\t").append(f).append('\n')
            file.writeText(sb.toString())
        } catch (_: Exception) {
        }
    }
}

class Slot(val text: String, val value: String, val kind: Int) {
    companion object {
        const val KEEP = 0      // keep what was typed
        const val REPLACE = 1   // replace current word
        const val PREDICT = 2   // insert next word
        const val EMOJI = 3
        const val PASTE = 4     // paste copied text
    }
}

class Suggestions(val word: String, val slots: List<Slot?>, val autocorrect: String?)

/**
 * The "smart" part: predictive bar, autocorrect, learning, next-word prediction, emoji suggestions.
 * All public methods are synchronized; call them from a background thread when possible.
 */
class SmartEngine(context: Context) {
    private val assets = context.assets
    private val en = WordDict()
    private val ar = WordDict()
    private val user = UserModel(File(context.filesDir, "learned_words.txt"))
    @Volatile var ready = false
        private set

    private val shortcuts = mapOf(
        "i" to "I", "im" to "I'm", "ive" to "I've", "id" to "I'd", "dont" to "don't", "cant" to "can't",
        "wont" to "won't", "isnt" to "isn't", "doesnt" to "doesn't", "didnt" to "didn't", "wasnt" to "wasn't",
        "arent" to "aren't", "couldnt" to "couldn't", "shouldnt" to "shouldn't", "wouldnt" to "wouldn't",
        "youre" to "you're", "theyre" to "they're", "thats" to "that's", "whats" to "what's",
        "hes" to "he's", "shes" to "she's", "lets" to "let's", "omw" to "On my way!", "teh" to "the"
    )

    private val emojiMap: Map<String, String> = listOf(
        "love" to "❤️", "heart" to "❤️", "happy" to "😊", "smile" to "😊", "lol" to "😂", "haha" to "😂",
        "laugh" to "😂", "sad" to "😢", "cry" to "😭", "ok" to "👌", "okay" to "👌", "yes" to "👍", "good" to "👍",
        "fire" to "🔥", "cool" to "😎", "thanks" to "🙏", "thank" to "🙏", "please" to "🙏", "kiss" to "😘",
        "sorry" to "😔", "party" to "🎉", "birthday" to "🎂", "coffee" to "☕", "sun" to "☀️", "moon" to "🌙",
        "car" to "🚗", "money" to "💰", "angry" to "😡", "sleep" to "😴", "food" to "🍔", "pizza" to "🍕",
        "phone" to "📱", "home" to "🏠", "music" to "🎵", "football" to "⚽", "dog" to "🐶", "cat" to "🐱",
        "rose" to "🌹", "flower" to "🌸", "star" to "⭐", "wow" to "😮", "hello" to "👋", "hi" to "👋",
        "حب" to "❤️", "احبك" to "❤️", "حبيبي" to "❤️", "حبيبتي" to "❤️", "قلبي" to "❤️", "قلب" to "❤️",
        "ههه" to "😂", "هههه" to "😂", "ههههه" to "😂", "ضحك" to "😂", "حزين" to "😢", "زعلان" to "😔",
        "تمام" to "👌", "اوكي" to "👌", "زين" to "👍", "شكرا" to "🙏", "مشكور" to "🙏", "عيد" to "🎉",
        "ميلاد" to "🎂", "قهوه" to "☕", "شمس" to "☀️", "قمر" to "🌙", "سياره" to "🚗", "فلوس" to "💰",
        "نوم" to "😴", "نعسان" to "😴", "اكل" to "🍔", "بيت" to "🏠", "ورد" to "🌹", "ورده" to "🌹",
        "نار" to "🔥", "حلو" to "😍", "جميل" to "😍", "هلا" to "👋", "مرحبا" to "👋", "صباح" to "☀️",
        "مساء" to "🌙", "عراق" to "🇮🇶", "العراق" to "🇮🇶", "بغداد" to "🇮🇶", "الله" to "🤲", "دعاء" to "🤲",
        "كوره" to "⚽", "واو" to "😮", "بكاء" to "😭", "غاضب" to "😡", "معصب" to "😡", "مبروك" to "🎉"
    ).associate { Typo.key(it.first) to it.second }

    @Synchronized
    fun load() {
        try { assets.open("dict/en.txt").use { en.load(it, false) } } catch (_: Exception) {}
        try { assets.open("dict/ar.txt").use { ar.load(it, true) } } catch (_: Exception) {}
        user.load()
        ready = true
    }

    private fun isArabic(w: String) = w.any { it.code in 0x600..0x6FF }

    private fun clean(w: String) = w.filter { !Typo.isHarakah(it) }.lowercase()

    private fun matchCase(typed: String, s: String): String {
        if (typed.isEmpty() || isArabic(typed)) return s
        return when {
            typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> s.uppercase()
            typed[0].isUpperCase() -> s.replaceFirstChar { it.uppercaseChar() }
            else -> s
        }
    }

    private fun capFirst(s: String) = s.replaceFirstChar { it.uppercaseChar() }

    private fun dictFor(w: String) = if (isArabic(w)) ar else en

    private fun maxDist(len: Int) = when {
        len <= 2 -> 0.6f
        len <= 4 -> 1.0f
        len <= 7 -> 1.6f
        else -> 2.1f
    }

    /** Best automatic correction for a finished word, or null. */
    @Synchronized
    fun autocorrect(word: String): String? {
        if (!ready || word.isEmpty()) return null
        val lw = clean(word)
        if (!isArabic(word)) shortcuts[lw]?.let { if (it != word) return it }
        return correctionFor(word, lw)?.let { matchCase(word, it) }
    }

    private fun correctionFor(word: String, lw: String): String? {
        val d = dictFor(word)
        if (d.size == 0 || d.contains(lw) || user.isValid(lw) || lw.length < 2) return null
        if (lw.any { it.isDigit() }) return null
        val key = Typo.key(lw)
        val best = d.corrections(key, maxDist(key.length), 1).firstOrNull() ?: return null
        val cand = d.words[best.first]
        return if (cand == lw) null else cand
    }

    @Synchronized
    fun suggest(word: String, prev: String?, lang: Lang, capStart: Boolean): Suggestions {
        if (!ready) return Suggestions(word, listOf(null, null, null), null)
        if (word.isEmpty()) return predict(prev, lang, capStart)

        val lw = clean(word)
        val arabic = isArabic(word)
        val d = dictFor(word)
        val key = Typo.key(lw)
        val ac = (if (!arabic) shortcuts[lw]?.takeIf { it != word } else null)
            ?: correctionFor(word, lw)?.let { matchCase(word, it) }

        val cands = LinkedHashSet<String>()
        ac?.let { cands.add(it) }
        user.withPrefix(key, 2).forEach { cands.add(matchCase(word, it)) }
        d.completions(key, 4).forEach { cands.add(matchCase(word, d.words[it])) }
        val valid = d.contains(lw) || user.isValid(lw)
        if (!valid && cands.size < 3 && key.length >= 2) {
            d.corrections(key, maxDist(key.length), 3).forEach { cands.add(matchCase(word, d.words[it.first])) }
        }
        // same letters, different hamza / taa marbuta (انا → أنا)
        if (arabic) d.corrections(key, 0f, 2).forEach { cands.add(d.words[it.first]) }
        val seen = HashSet<String>()
        val list = cands.filter { it != word && seen.add(it.lowercase()) }
        val emoji = emojiMap[key] ?: emojiMap[Typo.key(list.firstOrNull() ?: "")]

        val left = Slot("“$word”", word, Slot.KEEP)
        val mid = list.getOrNull(0)?.let { Slot(it, it, Slot.REPLACE) }
        val right = if (emoji != null) Slot(emoji, emoji, Slot.EMOJI)
        else list.getOrNull(1)?.let { Slot(it, it, Slot.REPLACE) }
        return Suggestions(word, listOf(left, mid, right), ac)
    }

    private fun predict(prev: String?, lang: Lang, capStart: Boolean): Suggestions {
        val out = LinkedHashSet<String>()
        if (prev != null) user.next(clean(prev), 3).forEach { out.add(it) }
        val d = if (lang == Lang.AR) ar else en
        var i = 0
        while (out.size < 3 && i < min(d.size, 20)) {
            out.add(d.words[i]); i++
        }
        val l = out.map { if (capStart && lang == Lang.EN) capFirst(it) else if (it == "i") "I" else it }.take(3)
        // best guess in the middle, like iOS
        val order = listOf(l.getOrNull(1), l.getOrNull(0), l.getOrNull(2))
        return Suggestions("", order.map { s -> s?.let { Slot(it, it, Slot.PREDICT) } }, null)
    }

    @Synchronized
    fun learn(prev: String?, word: String) {
        if (word.isEmpty() || word.length > 30) return
        val w = clean(word)
        if (w.isEmpty() || w.any { it.isDigit() }) return
        user.learn(prev?.let { clean(it) }, w)
        user.saveIfNeeded()
    }

    /** User insisted on this spelling (undid autocorrect / tapped the typed word). */
    @Synchronized
    fun keep(word: String) {
        user.force(clean(word)); user.saveIfNeeded(true)
    }

    @Synchronized
    fun save() = user.saveIfNeeded(true)

    @Synchronized
    fun clearLearned() = user.clear()

    /**
     * Probability of each next letter for the word being typed – used to make likely keys
     * "bigger" (invisible), like the iPhone keyboard does.
     */
    @Synchronized
    fun letterPrior(word: String, lang: Lang): Map<Char, Float>? {
        if (!ready) return null
        val arabic = if (word.isEmpty()) lang == Lang.AR else isArabic(word)
        if (word.isNotEmpty() && arabic != (lang == Lang.AR)) return null
        val d = if (arabic) ar else en
        if (d.size == 0) return null
        val key = Typo.key(clean(word))
        val m = d.nextLetters(key, arabic)
        val total0 = m.values.sum()
        // the user's own words count strongly (names, slang, dialect)
        val u = user.nextLetters(key)
        val uTotal = u.values.sum().toDouble()
        val merged = HashMap<Char, Double>()
        if (total0 > 0) for ((c, v) in m) merged[c] = v / total0
        if (uTotal > 0) for ((c, v) in u) merged[c] = (merged[c] ?: 0.0) + 0.6 * v / uTotal
        if (merged.isEmpty()) return null
        val max = merged.values.maxOrNull() ?: return null
        return merged.mapValues { (it.value / max).toFloat() }   // 1.0 = most likely letter
    }
}
