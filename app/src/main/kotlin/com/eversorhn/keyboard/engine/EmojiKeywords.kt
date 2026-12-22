package com.eversorhn.keyboard.engine

import java.io.InputStream

/** Word → emoji (best first), from Unicode CLDR annotations; e.g. "herz" → ❤️ ♥️ 💖. */
class EmojiKeywords(private val map: Map<String, List<String>>) {
    fun lookup(word: String): List<String> = if (word.length < 3) emptyList() else map[word.lowercase()] ?: emptyList()

    companion object {
        fun load(input: InputStream): EmojiKeywords {
            val m = HashMap<String, List<String>>(8192)
            input.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (l in lines) {
                    val tab = l.indexOf('\t')
                    if (tab > 0) m[l.substring(0, tab)] = l.substring(tab + 1).split(' ').filter { it.isNotEmpty() }
                }
            }
            return EmojiKeywords(m)
        }
    }
}
