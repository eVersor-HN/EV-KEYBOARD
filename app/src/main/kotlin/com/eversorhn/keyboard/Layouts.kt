package com.eversorhn.keyboard

/** Key codes for keys that don't type a character. Characters use their own code point. */
object Code {
    const val SHIFT = -1
    const val SYMBOLS = -2
    const val LETTERS = -3
    const val ENTER = -4
    const val DELETE = -5
    const val LANGUAGE = -6
    const val SYMBOLS2 = -7
    const val SPACE = ' '.code
}

/**
 * One key. [text] is what it types (a character or a short string like ".com"); special keys
 * have a negative [code] instead. [width] is relative to a standard letter key (1.0).
 * [popup] lists the alternatives offered on long press; [hint] is drawn small in the corner.
 */
data class Key(
    val label: String,
    val code: Int,
    val text: String = if (code > 0) String(Character.toChars(code)) else "",
    val width: Float = 1f,
    val popup: List<String> = emptyList(),
    val hint: String = popup.firstOrNull { it.length == 1 && it[0].isDigit() } ?: "",
) {
    val isLetter get() = code > 0 && Character.isLetter(code)
    val isSpecial get() = code < 0
}

/** Rows of keys; the view stretches them to its width. */
data class Layout(val rows: List<List<Key>>, val isLetters: Boolean)

object Layouts {
    /** Long-press alternatives per base letter. Digits on the top row come first. */
    private val POPUPS = mapOf(
        'a' to "äàáâãåæā", 'c' to "çćč", 'e' to "€éèêëė", 'i' to "íìîïī", 'n' to "ñń",
        'o' to "öóòôõøœō", 's' to "ß§śš$", 'u' to "üúùûū", 'y' to "ýÿ", 'z' to "žźż", 'l' to "ł",
        'd' to "ð", 'g' to "ğ", 'r' to "ř", 't' to "þ",
    )
    private val TOP_DIGITS = "1234567890"

    private fun letter(ch: Char, row: Int, index: Int, digits: Boolean): Key {
        val digit = if (digits && row == 0 && index < 10) listOf(TOP_DIGITS[index].toString()) else emptyList()
        val alt = POPUPS[ch]?.map { it.toString() } ?: emptyList()
        return Key(ch.toString(), ch.code, popup = digit + alt)
    }

    private fun letterRows(spec: List<String>, digits: Boolean) = spec.mapIndexed { r, s -> s.mapIndexed { i, c -> letter(c, r, i, digits) } }

    /** [field]: 0 text, 1 e-mail (the comma key types @), 2 web address (it types /). */
    fun letters(language: String, umlautKeys: Boolean, numberRow: Boolean, showLanguageKey: Boolean, field: Int = 0): Layout {
        val spec = when {
            language == "de" && umlautKeys -> listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm")
            language == "de" -> listOf("qwertzuiop", "asdfghjkl", "yxcvbnm")
            else -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        }
        // With the number row on, the top row needs no digit hints or digit long-presses.
        val rows = letterRows(spec, digits = !numberRow).toMutableList()
        // The third row carries SHIFT and DELETE; with 11-key rows they are a little narrower.
        val side = if (spec[0].length > 10) 1.25f else 1.5f
        rows[2] = listOf(Key("SHIFT", Code.SHIFT, width = side)) + rows[2] + Key("DEL", Code.DELETE, width = side)
        val bottom = buildList {
            add(Key("?123", Code.SYMBOLS, width = 1.5f))
            if (showLanguageKey) add(Key("LANG", Code.LANGUAGE, width = 1f))
            when (field) {
                1 -> add(Key("@", '@'.code, popup = listOf(",", "_", "-", "+")))
                2 -> add(Key("/", '/'.code, popup = listOf(",", ":", "-", "_", "?", "=")))
                else -> add(Key(",", ','.code, popup = listOf("'", "\"", "„", "“", ";", ":", "!", "?")))
            }
            add(Key("SPACE", Code.SPACE, width = if (showLanguageKey) 4f else 5f))
            add(Key(".", '.'.code, popup = listOf("…", "-", "@", "#", "/", "&", "%")))
            add(Key("ENTER", Code.ENTER, width = 1.5f))
        }
        val all = buildList {
            if (numberRow) add(TOP_DIGITS.map { Key(it.toString(), it.code) })
            addAll(rows)
            add(bottom)
        }
        return Layout(all, isLetters = true)
    }

    fun symbols(page: Int, showLanguageKey: Boolean): Layout {
        val rows = if (page == 1) listOf(
            "1234567890".map { Key(it.toString(), it.code) },
            "@#€_&-+()/".map { Key(it.toString(), it.code, popup = SYMBOL_POPUPS[it]?.map { c -> c.toString() } ?: emptyList()) },
            listOf(Key("=\\<", Code.SYMBOLS2, width = 1.5f)) + "*\"':;!?".map { Key(it.toString(), it.code, popup = SYMBOL_POPUPS[it]?.map { c -> c.toString() } ?: emptyList()) } + Key("DEL", Code.DELETE, width = 1.5f),
        ) else listOf(
            "~`|•√π÷×¶∆".map { Key(it.toString(), it.code) },
            "£¥$¢^°={}\\".map { Key(it.toString(), it.code) },
            listOf(Key("?123", Code.SYMBOLS, width = 1.5f)) + "%©®™✓[]".map { Key(it.toString(), it.code) } + Key("DEL", Code.DELETE, width = 1.5f),
        )
        val bottom = buildList {
            add(Key("ABC", Code.LETTERS, width = 1.5f))
            if (showLanguageKey) add(Key("LANG", Code.LANGUAGE))
            add(Key(if (page == 1) "," else "<", if (page == 1) ','.code else '<'.code))
            add(Key("SPACE", Code.SPACE, width = if (showLanguageKey) 4f else 5f))
            add(Key(if (page == 1) "." else ">", if (page == 1) '.'.code else '>'.code))
            add(Key("ENTER", Code.ENTER, width = 1.5f))
        }
        return Layout(rows + listOf(bottom), isLetters = false)
    }

    /** Number and phone fields. */
    fun numbers(phone: Boolean): Layout {
        val extra = if (phone) listOf("+", "*", "#") else listOf("-", ",", ".")
        return Layout(
            listOf(
                listOf(Key("1", '1'.code), Key("2", '2'.code), Key("3", '3'.code), Key(extra[0], extra[0][0].code)),
                listOf(Key("4", '4'.code), Key("5", '5'.code), Key("6", '6'.code), Key(extra[1], extra[1][0].code)),
                listOf(Key("7", '7'.code), Key("8", '8'.code), Key("9", '9'.code), Key("DEL", Code.DELETE)),
                listOf(Key("?123", Code.SYMBOLS), Key("0", '0'.code), Key(extra[2], extra[2][0].code), Key("ENTER", Code.ENTER)),
            ),
            isLetters = false,
        )
    }

    private val SYMBOL_POPUPS = mapOf(
        '€' to "$£¥¢₿", '-' to "–—·", '"' to "„“”«»", '\'' to "‚‘’‹›", '!' to "¡", '?' to "¿", '(' to "[{<", ')' to "]}>", '&' to "§", '#' to "№", '/' to "\\|",
    )
}
