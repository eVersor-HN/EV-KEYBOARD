package com.eversorhn.keyboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import java.io.File

/**
 * Clipboard history. Unpinned entries live only in memory and expire after one hour; only pinned
 * entries are written to the device (app storage). Clips marked sensitive by the source app
 * (passwords, Android 13+) are never recorded.
 */
class ClipHistory(private val file: File) {
    class Item(val text: String, var pinned: Boolean, val time: Long)

    private val list = ArrayList<Item>()

    val items: List<Item>
        get() {
            val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
            list.removeAll { !it.pinned && it.time < cutoff }
            return list
        }

    init {
        if (file.exists()) runCatching {
            file.readText().split(SEP).filter { it.isNotEmpty() }.forEach { list += Item(it, true, System.currentTimeMillis()) }
        }
    }

    fun record(cm: ClipboardManager) {
        val clip = cm.primaryClip ?: return
        val desc = cm.primaryClipDescription
        if (desc != null && Build.VERSION.SDK_INT >= 33 && desc.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) return
        if (clip.itemCount == 0) return
        val t = clip.getItemAt(0).text?.toString()?.takeIf { it.isNotBlank() } ?: return
        if (t.length > 5000) return
        // The time the text was actually copied (also when the keyboard wasn't running then).
        // ClipDescription.timestamp is wall-clock time (System.currentTimeMillis base).
        val copied = desc?.timestamp?.takeIf { it in 1..System.currentTimeMillis() } ?: System.currentTimeMillis()
        val existing = list.firstOrNull { it.text == t }
        if (existing != null && existing.time >= copied - 1000) return
        list.remove(existing)
        list.add(0, Item(t, existing?.pinned ?: false, copied))
        while (list.size > MAX) list.removeAt(list.indexOfLast { !it.pinned }.takeIf { it >= 0 } ?: break)
    }

    /** Newest entry if it was copied less than [maxAgeMs] ago. */
    fun fresh(maxAgeMs: Long): Item? = list.firstOrNull()?.takeIf { System.currentTimeMillis() - it.time < maxAgeMs }

    fun togglePin(item: Item) { item.pinned = !item.pinned; save() }

    fun clear() { list.removeAll { !it.pinned } }

    fun clearAll() { list.clear(); save() }

    private fun save() {
        runCatching { file.writeText(list.filter { it.pinned }.joinToString(SEP) { it.text }) }
    }

    companion object {
        const val MAX = 30
        private const val SEP = "\u0000"
    }
}
