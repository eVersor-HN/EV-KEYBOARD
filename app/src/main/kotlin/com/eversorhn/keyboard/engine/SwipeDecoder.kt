package com.eversorhn.keyboard.engine

import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Swipe typing: turns a finger trace over the letter keys into words.
 *
 * For every candidate word the ideal path through its keys' centers is compared with the trace,
 * both resampled to [N] points: shape distance (mean point gap) plus a penalty for each letter
 * whose key the trace never came near. Frequency breaks ties. Candidates are pre-filtered by the
 * keys near the trace's start and end and by path length, so only a few thousand words are scored.
 */
class SwipeDecoder(private val dict: Dictionary, private val user: UserDictionary) {

    fun decode(xs: FloatArray, ys: FloatArray, count: Int, geo: KeyGeometry, limit: Int = 4, isCancelled: () -> Boolean = { false }): List<String> =
        decodeScored(xs, ys, count, geo, limit, isCancelled).map { it.first }

    /** Like [decode], with each word's score (lower is better) for merging two languages. */
    fun decodeScored(xs: FloatArray, ys: FloatArray, count: Int, geo: KeyGeometry, limit: Int = 4, isCancelled: () -> Boolean = { false }): List<Pair<String, Float>> {
        if (count < 2) return emptyList()
        val kw = geo.keyWidth
        val trace = resample(xs, ys, count, N)
        val traceLen = pathLength(xs, ys, count) / kw
        val startKeys = keysNear(geo, xs[0], ys[0], 1.1f * kw)
        val endKeys = keysNear(geo, xs[count - 1], ys[count - 1], 1.1f * kw)
        if (startKeys.isEmpty() || endKeys.isEmpty()) return emptyList()

        data class Hit(val word: String, val score: Float)
        val hits = ArrayList<Hit>()
        val px = FloatArray(MAX_LETTERS)
        val py = FloatArray(MAX_LETTERS)

        fun score(word: String, key: String, freq: Int) {
            if (key.length < 2 || key.length > MAX_LETTERS) return
            if (KeyGeometry.base(key[0]) !in startKeys || KeyGeometry.base(key[key.length - 1]) !in endKeys) return
            var n = 0
            for (c in key) {
                val p = geo.centers[KeyGeometry.base(c)] ?: return
                if (n > 0 && px[n - 1] == p[0] && py[n - 1] == p[1]) continue // double letters: one key
                px[n] = p[0]; py[n] = p[1]; n++
            }
            if (n < 2) return
            val idealLen = pathLength(px, py, n) / kw
            if (idealLen > traceLen * 1.8f + 1f || idealLen < traceLen * 0.45f - 1f) return
            val ideal = resample(px, py, n, N)
            var shape = 0f
            for (k in 0 until N) shape += hypot(ideal[2 * k] - trace[2 * k], ideal[2 * k + 1] - trace[2 * k + 1])
            shape /= N * kw
            if (shape > 1.6f) return
            // Every key of the word must be passed closely by the trace.
            var miss = 0f
            for (k in 0 until n) {
                var best = Float.MAX_VALUE
                for (t in 0 until N) best = min(best, hypot(px[k] - trace[2 * t], py[k] - trace[2 * t + 1]))
                miss += max(0f, best / kw - 0.55f)
            }
            val s = shape * 2.2f + miss * 1.6f - ln(1f + freq) * 0.18f
            hits += Hit(word, s)
        }

        val n = min(dict.size, 100000)
        for (i in 0 until n) {
            if ((i and 8191) == 0 && isCancelled()) return emptyList()
            val k = dict.keys[i]
            if (k.any { !it.isLetter() }) continue
            score(dict.words[i], k, dict.freqs[i])
        }
        for ((w, c) in user.withPrefix("")) score(w, w.lowercase(), 150 + c * 10)

        return hits.sortedBy { it.score }.distinctBy { it.word }.take(limit).map { it.word to it.score }
    }

    private fun keysNear(geo: KeyGeometry, x: Float, y: Float, radius: Float): Set<Char> =
        geo.centers.filter { (_, p) -> hypot(p[0] - x, p[1] - y) <= radius }.keys

    companion object {
        const val N = 40
        const val MAX_LETTERS = 24

        fun pathLength(xs: FloatArray, ys: FloatArray, n: Int): Float {
            var len = 0f
            for (i in 1 until n) len += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            return len
        }

        /** [n] points to [m] points evenly spaced along the polyline; result is x0,y0,x1,y1,… */
        fun resample(xs: FloatArray, ys: FloatArray, n: Int, m: Int): FloatArray {
            val out = FloatArray(2 * m)
            val total = pathLength(xs, ys, n)
            if (total <= 0f) { for (k in 0 until m) { out[2 * k] = xs[0]; out[2 * k + 1] = ys[0] }; return out }
            val step = total / (m - 1)
            out[0] = xs[0]; out[1] = ys[0]
            var k = 1
            var acc = 0f
            var i = 1
            var cx = xs[0]
            var cy = ys[0]
            while (i < n && k < m) {
                val dx = xs[i] - cx
                val dy = ys[i] - cy
                val d = sqrt(dx * dx + dy * dy)
                if (acc + d >= step && d > 0f) {
                    val t = (step - acc) / d
                    cx += dx * t; cy += dy * t
                    out[2 * k] = cx; out[2 * k + 1] = cy
                    k++
                    acc = 0f
                } else {
                    acc += d
                    cx = xs[i]; cy = ys[i]
                    i++
                }
            }
            while (k < m) { out[2 * k] = xs[n - 1]; out[2 * k + 1] = ys[n - 1]; k++ }
            return out
        }
    }
}
