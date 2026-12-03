package com.iboard.keyboard

import android.graphics.RectF

enum class Lang { EN, AR }
enum class PageType { LETTERS, NUM, SYM, NUMPAD, PHONE }
enum class Field { TEXT, EMAIL, URL, NUMBER, PHONE, DATETIME }
enum class Shift { OFF, ON, LOCK }
enum class KT { CHAR, SHIFT, DELETE, TO_NUM, TO_SYM, TO_LETTERS, EMOJI, SPACE, RETURN, GLOBE, MIC, SUGGEST, AI, NONE }

/** weight <= 0 means "fill the remaining space" (like the space bar). */
class Key(
    val type: KT,
    val label: String = "",
    val alts: List<String> = emptyList(),
    val weight: Float = 1f,
    val sub: String = "",
    val output: String? = null
) {
    val rect = RectF()
}

class Row(val keys: List<Key>, val anchorEnds: Boolean = false, val leftAlign: Boolean = false)

class Page(val rows: List<Row>, val columns: Float, val numpad: Boolean = false)

object Layouts {

    private val enAlts = mapOf(
        "e" to "è é ê ë ē ė ę",
        "y" to "ÿ",
        "u" to "û ü ù ú ū",
        "i" to "î ï í ī į ì",
        "o" to "ô ö ò ó œ ø ō õ",
        "a" to "à á â ä æ ã å ā",
        "s" to "ß ś š",
        "l" to "ł",
        "z" to "ž ź ż",
        "c" to "ç ć č",
        "n" to "ñ ń"
    )

    private val arAlts = mapOf(
        "ا" to "أ إ آ ٱ ء",
        "ي" to "ئ ى",
        "ى" to "ي ئ",
        "و" to "ؤ",
        "ه" to "ة",
        "ة" to "ه",
        "ء" to "ئ ؤ أ إ آ",
        "ل" to "لا لأ لإ لآ",
        "ك" to "گ",
        "ف" to "ڤ",
        "ج" to "چ",
        "ب" to "پ",
        "ز" to "ژ"
    )

    /** زر التشكيل بجانب المسافة (مثل الآيفون) */
    private val HARAKAT = listOf(0x64E, 0x64F, 0x650, 0x651, 0x652, 0x64C, 0x64D, 0x670).joinToString(" ") { it.toChar().toString() }

    private val symAlts = mapOf(
        "0" to "°",
        "-" to "– — •",
        "/" to "\\",
        "$" to "€ £ ¥ ₩ ¢ ₽",
        "&" to "§",
        "\"" to "“ ” „ « »",
        "." to "…",
        "?" to "¿",
        "!" to "¡",
        "'" to "’ ‘ `",
        "%" to "‰",
        "؟" to "?",
        "،" to ","
    )

    /** Character key. alts (if any) always start with the key itself. */
    private fun ch(s: String, alts: String = "", w: Float = 1f): Key {
        val a = if (alts.isBlank()) emptyList() else listOf(s) + alts.trim().split(Regex("\\s+"))
        return Key(KT.CHAR, s, a, w)
    }

    private fun chars(list: List<String>, altMap: Map<String, String>, w: Float = 1f): List<Key> =
        list.map { ch(it, altMap[it] ?: "", w) }

    private fun chars(s: String, altMap: Map<String, String>, w: Float = 1f): List<Key> =
        chars(s.split(" "), altMap, w)

    fun build(type: PageType, lang: Lang, field: Field, decimal: Boolean, signed: Boolean): Page = when (type) {
        PageType.NUMPAD -> numpad(decimal, signed)
        PageType.PHONE -> phonePad()
        PageType.LETTERS -> if (lang == Lang.AR) arLetters(field) else enLetters(field)
        PageType.NUM -> numbers(lang, field)
        PageType.SYM -> symbols(lang, field)
    }

    private fun enLetters(field: Field) = Page(
        listOf(
            Row(chars("q w e r t y u i o p", enAlts)),
            Row(chars("a s d f g h j k l", enAlts)),
            Row(
                listOf(Key(KT.SHIFT, weight = 1.3f)) + chars("z x c v b n m", enAlts) + Key(KT.DELETE, weight = 1.3f),
                anchorEnds = true
            ),
            bottom(Lang.EN, true, field)
        ), 10f
    )

    private fun arLetters(field: Field) = Page(
        listOf(
            Row(chars("ض ص ث ق ف غ ع ه خ ح ج", arAlts)),
            Row(chars("ش س ي ب ل ا ت ن م ك ة", arAlts)),
            Row(chars("ء ظ ط ذ د ز ر و ى", arAlts) + Key(KT.DELETE, weight = 1.45f), leftAlign = true),
            bottom(Lang.AR, true, field)
        ), 11f
    )

    private fun punctRow(lang: Lang, first: Key): Row {
        val p = if (lang == Lang.AR) listOf(".", "،", "؟", "!", "'") else listOf(".", ",", "?", "!", "'")
        return Row(listOf(first) + chars(p, symAlts, 1.42f) + Key(KT.DELETE, weight = 1.3f), anchorEnds = true)
    }

    private fun numbers(lang: Lang, field: Field): Page {
        val ar = lang == Lang.AR
        val digits = if (ar) {
            val western = "1 2 3 4 5 6 7 8 9 0".split(" ")
            "١ ٢ ٣ ٤ ٥ ٦ ٧ ٨ ٩ ٠".split(" ").mapIndexed { i, d -> ch(d, western[i]) }
        } else chars("1 2 3 4 5 6 7 8 9 0", symAlts)
        val row2 = listOf("-", "/", ":", if (ar) "؛" else ";", "(", ")", "$", "&", "@", "\"")
        return Page(
            listOf(
                Row(digits),
                Row(chars(row2, symAlts)),
                punctRow(lang, Key(KT.TO_SYM, "#+=", weight = 1.3f)),
                bottom(lang, false, field)
            ), 10f
        )
    }

    private fun symbols(lang: Lang, field: Field): Page {
        val ar = lang == Lang.AR
        return Page(
            listOf(
                Row(chars(listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "="), symAlts)),
                Row(chars(listOf("_", "\\", "|", "~", "<", ">", "€", "£", "¥", "•"), symAlts)),
                punctRow(lang, Key(KT.TO_NUM, if (ar) "١٢٣" else "123", weight = 1.3f)),
                bottom(lang, false, field)
            ), 10f
        )
    }

    private fun bottom(lang: Lang, letters: Boolean, field: Field): Row {
        val ar = lang == Lang.AR
        val arLetters = ar && letters
        val fw = if (arLetters) 1.45f else 1.25f
        val rw = if (arLetters) 3.1f else 2.55f
        val mode = if (letters) Key(KT.TO_NUM, if (ar) "١٢٣" else "123", weight = fw)
        else Key(KT.TO_LETTERS, if (ar) "أبج" else "ABC", weight = fw)
        val emoji = Key(KT.EMOJI, weight = fw)
        val ret = Key(KT.RETURN, weight = rw)
        val keys = when {
            field == Field.EMAIL -> listOf(mode, emoji, Key(KT.SPACE, weight = 0f), ch("@"), ch("."), ret)
            field == Field.URL -> listOf(
                mode, emoji, ch(".", w = 1.1f), ch("/", w = 1.1f),
                Key(KT.CHAR, ".com", listOf(".com", ".net", ".org", ".edu", ".io", ".iq"), weight = 0f),
                ret
            )
            arLetters -> listOf(mode, emoji, Key(KT.SPACE, weight = 0f), ch(0x64B.toChar().toString(), HARAKAT, fw), ret)
            else -> listOf(mode, emoji, Key(KT.SPACE, weight = 0f), ret)
        }
        return Row(keys)
    }

    private fun np(d: String, sub: String = "", alts: List<String> = emptyList()) =
        Key(KT.CHAR, d, alts, 1f, sub)

    private fun numpad(decimal: Boolean, signed: Boolean): Page {
        val left = when {
            decimal -> ch(".", if (signed) "-" else "")
            signed -> ch("-")
            else -> Key(KT.RETURN)
        }
        return Page(
            listOf(
                Row(listOf(np("1"), np("2"), np("3"))),
                Row(listOf(np("4"), np("5"), np("6"))),
                Row(listOf(np("7"), np("8"), np("9"))),
                Row(listOf(left, np("0"), Key(KT.DELETE)))
            ), 3f, numpad = true
        )
    }

    private fun phonePad() = Page(
        listOf(
            Row(listOf(np("1"), np("2", "ABC"), np("3", "DEF"))),
            Row(listOf(np("4", "GHI"), np("5", "JKL"), np("6", "MNO"))),
            Row(listOf(np("7", "PQRS"), np("8", "TUV"), np("9", "WXYZ"))),
            Row(
                listOf(
                    Key(KT.CHAR, "+*#", listOf("+", "*", "#", ",", ";", "(", ")", "-"), 1f, "", "+"),
                    np("0", "+", listOf("0", "+")),
                    Key(KT.DELETE)
                )
            )
        ), 3f, numpad = true
    )
}
