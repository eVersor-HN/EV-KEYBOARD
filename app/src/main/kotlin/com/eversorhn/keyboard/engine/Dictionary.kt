package com.eversorhn.keyboard.engine

import java.io.InputStream

/**
 * A word list with frequencies (0..255), most frequent first.
 *
 * Lookups: [prefixRange] by lowercase key (binary search over [sorted]), exact lookup via [find].
 * Everything is plain arrays — 200 000 words take about 12 MB.
 */
class Dictionary(val words: Array<String>, val freqs: IntArray) {
    /** Lowercase form of each word (shared instance when the word is already lowercase). */
    val keys: Array<String> = Array(words.size) { i -> words[i].lowercase().let { if (it == words[i]) words[i] else it } }
    /** Word indices sorted by key. */
    private val sorted: IntArray = (0 until words.size).sortedWith { a, b -> keys[a].compareTo(keys[b]) }.toIntArray()

    val size get() = words.size

    /** Indices (in frequency order positions) whose key starts with [prefix]; as a range into [sorted]. */
    fun prefixRange(prefix: String): IntRange {
        val p = prefix.lowercase()
        var lo = 0
        var hi = sorted.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (keys[sorted[m]] < p) lo = m + 1 else hi = m }
        val start = lo
        hi = sorted.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (keys[sorted[m]].startsWith(p)) lo = m + 1 else hi = m }
        return start until lo
    }

    fun at(sortedPos: Int) = sorted[sortedPos]

    /** Index of the most frequent word with this exact key (case-insensitive), or -1. */
    fun find(word: String): Int {
        val k = word.lowercase()
        var best = -1
        for (pos in prefixRange(k)) {
            val i = sorted[pos]
            if (keys[i].length == k.length && (best == -1 || i < best)) best = i
        }
        return best
    }

    companion object {
        /** Reads "word<TAB>freq" lines; at most [limit] words (the file is frequency-sorted). */
        fun load(input: InputStream, limit: Int): Dictionary {
            val words = ArrayList<String>(minOf(limit, 1 shl 18))
            val freqs = ArrayList<Int>(minOf(limit, 1 shl 18))
            input.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (words.size >= limit) break
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    words += line.substring(0, tab)
                    freqs += line.substring(tab + 1).toIntOrNull() ?: 0
                }
            }
            return Dictionary(words.toTypedArray(), freqs.toIntArray())
        }
    }
}
