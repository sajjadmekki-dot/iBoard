package com.iboard.keyboard

import android.graphics.RectF

enum class Lang { EN, AR }
enum class PageType { LETTERS, NUM, SYM, NUMPAD, PHONE }
enum class Field { TEXT, EMAIL, URL, NUMBER, PHONE, DATETIME }
enum class Shift { OFF, ON, LOCK }
enum class KT { CHAR, SHIFT, DELETE, TO_NUM, TO_SYM, TO_LETTERS, EMOJI, SPACE, RETURN, GLOBE, MIC, NONE }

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

class Row(val keys: List<Key>, val anchorEnds: Boolean = false)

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
        "ا" to "أ إ آ ٱ",
        "ي" to "ئ ى",
        "و" to "ؤ",
        "ه" to "ة",
        "ء" to "ئ ؤ أ إ",
        "ل" to "لا لأ لإ لآ",
        "ك" to "گ",
        "ف" to "ڤ",
        "ج" to "چ",
        "ب" to "پ",
        "ز" to "ژ",
        // التشكيل: ضغطة مطولة على ذ
        "ذ" to "َ ُ ِ ّ ْ ً ٌ ٍ"
    )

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
            bottom(Lang.EN, true, field, 1f)
        ), 10f
    )

    private fun arLetters(field: Field) = Page(
        listOf(
            Row(chars("ض ص ث ق ف غ ع ه خ ح ج", arAlts)),
            Row(chars("ش س ي ب ل ا ت ن م ك ط", arAlts)),
            Row(chars("ذ ء ؤ ر ى ة و ز ظ د", arAlts) + Key(KT.DELETE, weight = 1.5f)),
            bottom(Lang.AR, true, field, 1.15f)
        ), 11.5f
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
                bottom(lang, false, field, 1f)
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
                bottom(lang, false, field, 1f)
            ), 10f
        )
    }

    private fun bottom(lang: Lang, letters: Boolean, field: Field, s: Float): Row {
        val ar = lang == Lang.AR
        val mode = if (letters) Key(KT.TO_NUM, if (ar) "١٢٣" else "123", weight = 1.35f * s)
        else Key(KT.TO_LETTERS, if (ar) "أبج" else "ABC", weight = 1.35f * s)
        val emoji = Key(KT.EMOJI, weight = 1.35f * s)
        val ret = Key(KT.RETURN, weight = 2.6f * s)
        val keys = when (field) {
            Field.EMAIL -> listOf(mode, emoji, Key(KT.SPACE, weight = 0f), ch("@", w = s), ch(".", w = s), ret)
            Field.URL -> listOf(
                mode, emoji, ch(".", w = 1.1f * s), ch("/", w = 1.1f * s),
                Key(KT.CHAR, ".com", listOf(".com", ".net", ".org", ".edu", ".io", ".iq"), weight = 0f),
                ret
            )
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
