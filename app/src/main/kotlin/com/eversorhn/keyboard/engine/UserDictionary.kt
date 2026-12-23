package com.eversorhn.keyboard.engine

import java.io.File

/**
 * Words the user typed that the dictionary doesn't know, with a use count. Stored only on the
 * device, one file per language ("word<TAB>count"). Never fed from password or incognito fields.
 */
class UserDictionary(private val file: File) {
    private val counts = HashMap<String, Int>()
    /** Word pairs the user typed ("prev\tnext", lowercase prev) for next-word suggestions. */
    private val pairs = HashMap<String, Int>()
    private val pairFile = File(file.parentFile, file.name.replace("user_", "pairs_"))
    private var dirty = false

    init {
        load(file, counts)
        load(pairFile, pairs)
    }

    private fun load(f: File, into: HashMap<String, Int>) {
        if (f.exists()) runCatching {
            f.forEachLine { line ->
                val tab = line.lastIndexOf('\t')
                if (tab > 0) into[line.substring(0, tab)] = line.substring(tab + 1).toIntOrNull() ?: 1
            }
        }
    }

    /** Counts that [next] followed [prev]. */
    @Synchronized fun learnPair(prev: String, next: String) {
        if (prev.isEmpty() || next.isEmpty() || next.length > 40 || next.any { it.isWhitespace() || it.isDigit() }) return
        val k = prev.lowercase() + "\t" + next
        pairs[k] = (pairs[k] ?: 0) + 1
        dirty = true
        if (pairs.size > 20000) pairs.entries.removeAll { it.value <= 1 }
    }

    /** Words that followed [prev] before, most frequent first. */
    @Synchronized fun followers(prev: String, limit: Int): List<String> {
        val p = prev.lowercase() + "\t"
        return pairs.entries.filter { it.key.startsWith(p) }.sortedByDescending { it.value }.take(limit).map { it.key.substring(p.length) }
    }

    /** A word counts as known after [KNOWN] uses, so a one-off typo is never suggested. */
    @Synchronized fun contains(word: String) = (counts[word] ?: 0) >= KNOWN

    /** Most-used known word with this lowercase key. */
    @Synchronized fun find(lower: String): Pair<String, Int>? =
        counts.entries.filter { it.value >= KNOWN && it.key.lowercase() == lower }.maxByOrNull { it.value }?.toPair()

    @Synchronized fun withPrefix(lower: String): List<Pair<String, Int>> =
        counts.entries.filter { it.value >= KNOWN && it.key.lowercase().startsWith(lower) }.sortedByDescending { it.value }.take(4).map { it.toPair() }

    /** Counts one use; [weight] 2 makes a word known at once (picked explicitly by the user). */
    @Synchronized fun learn(word: String, weight: Int = 1) {
        if (word.length < 2 || word.length > 40 || word.any { it.isWhitespace() || it.isDigit() }) return
        counts[word] = (counts[word] ?: 0) + weight
        dirty = true
    }

    @Synchronized fun forget(word: String) {
        if (counts.remove(word) != null) dirty = true
        if (pairs.keys.removeAll { it.endsWith("\t" + word) }) dirty = true
    }

    @Synchronized fun clear() { counts.clear(); pairs.clear(); dirty = true; save() }

    @Synchronized fun size() = counts.size

    /** Copies of all counts and word pairs, for a backup. */
    @Synchronized fun snapshot(): Pair<Map<String, Int>, Map<String, Int>> = HashMap(counts) to HashMap(pairs)

    /** Merges a backup: each word or pair keeps the higher of both counts. */
    @Synchronized fun merge(words: Map<String, Int>, wordPairs: Map<String, Int>) {
        for ((k, v) in words) if (k.length in 2..40 && k.none { it.isWhitespace() }) counts[k] = maxOf(counts[k] ?: 0, v)
        for ((k, v) in wordPairs) if (k.count { it == '\t' } == 1) pairs[k] = maxOf(pairs[k] ?: 0, v)
        dirty = true
        save()
    }

    @Synchronized fun words(): List<String> = counts.filter { it.value >= KNOWN }.keys.sortedBy { it.lowercase() }

    /** Adds a word by hand: known (suggested) at once. */
    @Synchronized fun add(word: String) {
        val w = word.trim()
        if (w.length < 2 || w.length > 40 || w.any { it.isWhitespace() }) return
        counts[w] = maxOf(counts[w] ?: 0, KNOWN + 3)
        dirty = true
        save()
    }

    @Synchronized fun save() {
        if (!dirty) return
        write(file, counts)
        write(pairFile, pairs)
        dirty = false
    }

    private fun write(f: File, map: Map<String, Int>) = runCatching {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.bufferedWriter().use { w -> for ((k, v) in map) w.write("$k\t$v\n") }
        tmp.renameTo(f)
    }

    companion object {
        const val KNOWN = 2
    }
}
