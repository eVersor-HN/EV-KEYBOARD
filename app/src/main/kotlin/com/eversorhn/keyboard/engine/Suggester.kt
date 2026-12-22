package com.eversorhn.keyboard.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Key centers of the current letter layout, in px, and the width of one letter key. */
class KeyGeometry(val centers: Map<Char, FloatArray>, val keyWidth: Float) {
    /** Distance between two letters' keys in key widths; letters without a key count as far apart. */
    fun distance(a: Char, b: Char): Float {
        val pa = centers[base(a)] ?: return 9f
        val pb = centers[base(b)] ?: return 9f
        return hypot(pa[0] - pb[0], pa[1] - pb[1]) / keyWidth
    }

    companion object {
        /** Letter whose key types [c]: accented letters map to their base key. */
        fun base(c: Char): Char = when (c.lowercaseChar()) {
            'ä', 'à', 'á', 'â', 'ã', 'å', 'æ', 'ā' -> 'a'
            'ö', 'ó', 'ò', 'ô', 'õ', 'ø', 'œ', 'ō' -> 'o'
            'ü', 'ú', 'ù', 'û', 'ū' -> 'u'
            'é', 'è', 'ê', 'ë', 'ė' -> 'e'
            'í', 'ì', 'î', 'ï', 'ī' -> 'i'
            'ß', 'ś', 'š' -> 's'
            'ç', 'ć', 'č' -> 'c'
            'ñ', 'ń' -> 'n'
            'ý', 'ÿ' -> 'y'
            'ž', 'ź', 'ż' -> 'z'
            'ł' -> 'l'
            else -> c.lowercaseChar()
        }
    }
}

data class Candidate(val word: String, val score: Float, val kind: Kind, val cost: Float = 0f) {
    enum class Kind { TYPED, EXACT, COMPLETION, CORRECTION, USER }
}

/**
 * Offline suggestions for the word being typed: completions (prefix), corrections (keyboard-aware
 * edit distance) and words the user has typed before. Runs on a background thread.
 */
class Suggester(private val dict: Dictionary, private val user: UserDictionary) {
    @Volatile var geometry: KeyGeometry? = null

    /** True if [word] exists as typed (exact case) in the dictionary or the user's words. */
    fun isKnown(word: String): Boolean {
        if (user.contains(word)) return true
        for (pos in dict.prefixRange(word)) {
            val i = dict.at(pos)
            if (dict.words[i] == word) return true
        }
        // Sentence-start capitalisation of a known lowercase word ("Und" for "und").
        if (word.isNotEmpty() && word[0].isUpperCase() && word.drop(1).none { it.isUpperCase() }) {
            val lower = word.lowercase()
            for (pos in dict.prefixRange(lower)) if (dict.words[dict.at(pos)] == lower) return true
        }
        return false
    }

    /**
     * Candidates for [typed], best first. The first entry is the one autocorrect would pick;
     * [Candidate.Kind.TYPED] marks the typed text itself when it is no known word.
     */
    fun suggest(typed: String, limit: Int = 3, isCancelled: () -> Boolean = { false }): List<Candidate> {
        val many = maxOf(8, limit)
        if (typed.isEmpty()) return emptyList()
        val lower = typed.lowercase()
        val out = LinkedHashMap<String, Candidate>()
        fun offer(word: String, score: Float, kind: Candidate.Kind, cost: Float = 0f) {
            val shaped = matchCase(word, typed)
            val old = out[shaped.lowercase()]
            if (old == null || old.score < score) out[shaped.lowercase()] = Candidate(shaped, score, kind, cost)
        }

        // Exact (case-insensitive) hit: strongest candidate; German nouns get their capital here.
        val exactIdx = dict.find(lower)
        if (exactIdx >= 0) offer(dict.words[exactIdx], 1000f + dict.freqs[exactIdx], Candidate.Kind.EXACT)
        user.find(lower)?.let { (w, n) -> offer(w, 1000f + 120f + n * 10f, Candidate.Kind.USER) }

        // Completions.
        val range = dict.prefixRange(lower)
        val completions = ArrayList<Int>()
        if (range.count() <= 4000) {
            for (pos in range) { val i = dict.at(pos); if (dict.keys[i].length > lower.length) completions += i }
            completions.sortBy { it } // index order = frequency order
        } else {
            var i = 0
            while (i < dict.size && completions.size < many && i < 120000) {
                if (dict.keys[i].length > lower.length && dict.keys[i].startsWith(lower)) completions += i
                i++
            }
        }
        for (i in completions.take(many)) {
            // Longer completions of a short prefix are less likely to be meant.
            val extra = dict.keys[i].length - lower.length
            offer(dict.words[i], dict.freqs[i] - extra * 8f + if (lower.length <= 3) 30f else 10f, Candidate.Kind.COMPLETION)
        }
        // Learned words that merely start with the typed text are completions, never autocorrect picks.
        for ((w, n) in user.withPrefix(lower)) if (w.length > lower.length) offer(w, 180f + n * 10f, Candidate.Kind.COMPLETION)

        // Corrections (only for 2+ letters), over the whole word list.
        if (lower.length >= 2 && !isCancelled()) {
            val maxCost = when { lower.length <= 3 -> 1.0f; lower.length <= 6 -> 1.6f; else -> 2.2f }
            val geo = geometry
            val n = dict.size
            for (i in 0 until n) {
                if ((i and 4095) == 0 && isCancelled()) return emptyList()
                val k = dict.keys[i]
                if (abs(k.length - lower.length) > 2 || k == lower) continue
                if (KeyGeometry.base(k[0]) != KeyGeometry.base(lower[0]) && (geo == null || geo.distance(k[0], lower[0]) > 1.3f)) continue
                val cost = weightedDistance(lower, k, geo, maxCost)
                if (cost <= maxCost) offer(dict.words[i], dict.freqs[i] - cost * 90f, Candidate.Kind.CORRECTION, cost)
            }
        }

        val sorted = out.values.sortedByDescending { it.score }.toMutableList()
        if (exactIdx < 0 && !isKnown(typed)) {
            // Unknown word: offer the typed text itself (so it can be kept), not as top choice.
            sorted.removeAll { it.word == typed }
            sorted.add(0, Candidate(typed, -1f, Candidate.Kind.TYPED))
        }
        return sorted.take(limit + 1)
    }

    /**
     * Next-word suggestions after [prev] (empty at the start of a sentence): what the user wrote
     * after it before, then the most frequent words. [sentenceStart] capitalises them.
     */
    fun predict(prev: String, sentenceStart: Boolean, limit: Int): List<String> {
        val out = LinkedHashSet<String>()
        if (prev.isNotEmpty()) out += user.followers(prev, limit)
        var i = 0
        while (out.size < limit && i < dict.size && i < 400) {
            val w = dict.words[i++]
            if (w.length > 1 && w.all { it.isLetter() } && out.none { it.equals(w, ignoreCase = true) }) out += w
        }
        return out.take(limit).map { if (sentenceStart) it.replaceFirstChar { c -> c.uppercaseChar() } else it }
    }

    /** Copies the case pattern of [typed] onto [word]: ALL CAPS, Capitalised or as in the dictionary. */
    private fun matchCase(word: String, typed: String): String = when {
        typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase()
        typed.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.uppercaseChar() }
        else -> word
    }

    companion object {
        /**
         * Edit distance where neighbouring keys and accent variants are cheap mistakes:
         * same base letter 0.2, adjacent key 0.5, other 1.0; insert/delete 1.0 (0.3 for a double
         * letter); swap 0.7.
         * Returns early once every path exceeds [maxCost].
         */
        fun weightedDistance(a: String, b: String, geo: KeyGeometry?, maxCost: Float): Float {
            val n = a.length
            val m = b.length
            var prev2 = FloatArray(m + 1)
            var prev = FloatArray(m + 1) { it.toFloat() }
            var cur = FloatArray(m + 1)
            for (i in 1..n) {
                cur[0] = i.toFloat()
                var rowMin = cur[0]
                for (j in 1..m) {
                    val ca = a[i - 1]
                    val cb = b[j - 1]
                    val sub = when {
                        ca == cb -> 0f
                        KeyGeometry.base(ca) == KeyGeometry.base(cb) -> 0.2f
                        geo != null && geo.distance(ca, cb) <= 1.3f -> 0.5f
                        else -> 1f
                    }
                    // A missed or doubled double letter ("helo"/"hello") is a cheap slip.
                    val ins = if (j > 1 && cb == b[j - 2]) 0.3f else 1f
                    val del = if (i > 1 && ca == a[i - 2]) 0.3f else 1f
                    var v = minOf(prev[j - 1] + sub, prev[j] + del, cur[j - 1] + ins)
                    if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) v = minOf(v, prev2[j - 2] + 0.7f)
                    cur[j] = v
                    if (v < rowMin) rowMin = v
                }
                if (rowMin > maxCost) return Float.MAX_VALUE
                val t = prev2; prev2 = prev; prev = cur; cur = t
            }
            return prev[m]
        }
    }
}
