package com.eversorhn.keyboard.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class EngineTest {
    companion object {
        lateinit var de: Dictionary
        lateinit var en: Dictionary
        lateinit var geoDe: KeyGeometry
        lateinit var geoEn: KeyGeometry

        private fun geometry(rows: List<String>): KeyGeometry {
            val kw = 100f
            val centers = HashMap<Char, FloatArray>()
            for ((r, row) in rows.withIndex()) {
                val offset = (11 - row.length) * kw / 2
                for ((i, ch) in row.withIndex()) centers[ch] = floatArrayOf(offset + i * kw + kw / 2, r * 150f + 75f)
            }
            return KeyGeometry(centers, kw)
        }

        @BeforeClass @JvmStatic fun load() {
            de = File("src/main/assets/dict_de.txt").inputStream().use { Dictionary.load(it, Int.MAX_VALUE) }
            en = File("src/main/assets/dict_en.txt").inputStream().use { Dictionary.load(it, Int.MAX_VALUE) }
            geoDe = geometry(listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm"))
            geoEn = geometry(listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"))
        }
    }

    private fun suggester(d: Dictionary, g: KeyGeometry) =
        Suggester(d, UserDictionary(File.createTempFile("user", ".txt").also { it.delete() })).also { it.geometry = g }

    private fun swipe(d: Dictionary, g: KeyGeometry, word: String, jitter: Float = 18f): List<String> {
        val pts = word.map { g.centers[KeyGeometry.base(it)]!! }
        val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
        val rnd = java.util.Random(word.hashCode().toLong())
        for (i in 0 until pts.size - 1) for (s in 0 until 10) {
            val t = s / 10f
            xs += pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t + (rnd.nextFloat() - 0.5f) * jitter
            ys += pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t + (rnd.nextFloat() - 0.5f) * jitter
        }
        xs += pts.last()[0]; ys += pts.last()[1]
        val dec = SwipeDecoder(d, UserDictionary(File.createTempFile("user", ".txt").also { it.delete() }))
        val t0 = System.nanoTime()
        val r = dec.decode(xs.toFloatArray(), ys.toFloatArray(), xs.size, g)
        println("swipe $word -> $r (${(System.nanoTime() - t0) / 1_000_000} ms)")
        return r
    }

    @Test fun corrections() {
        val s = suggester(de, geoDe)
        for ((typed, expect) in listOf("hsus" to "Haus", "haus" to "Haus", "unf" to "und", "schpn" to "schön", "fur" to "für", "Tschüss" to "Tschüss")) {
            val t0 = System.nanoTime()
            val r = s.suggest(typed)
            println("$typed -> ${r.map { it.word + ":" + it.kind }} (${(System.nanoTime() - t0) / 1_000_000} ms)")
            assertTrue("$typed -> $r", r.take(3).any { it.word == expect })
        }
        val e = suggester(en, geoEn)
        for ((typed, expect) in listOf("teh" to "the", "helo" to "hello", "i" to "I", "wierd" to "weird")) {
            val r = e.suggest(typed)
            println("$typed -> ${r.map { it.word + ":" + it.kind }}")
            assertTrue("$typed -> $r", r.take(3).any { it.word == expect })
        }
    }

    @Test fun swipeTyping() {
        for (w in listOf("hallo", "danke", "heute", "morgen", "zeit", "wasser")) assertEquals(w, swipe(de, geoDe, w).firstOrNull()?.lowercase())
        for (w in listOf("hello", "world", "thanks", "keyboard", "people")) assertEquals(w, swipe(en, geoEn, w).firstOrNull()?.lowercase())
    }
}
