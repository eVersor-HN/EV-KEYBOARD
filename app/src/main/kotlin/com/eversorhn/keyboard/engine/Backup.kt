package com.eversorhn.keyboard.engine

import android.content.Context
import org.json.JSONObject

/**
 * Backup of the user's own data as JSON: learned and added words with use counts, word pairs per
 * language, and text shortcuts. Written to and read from a file the user picks (no permission).
 */
object Backup {
    private val LANGS = listOf("de", "en")

    fun export(context: Context): Pair<String, Int> {
        val root = JSONObject()
        root.put("ev_keyboard_backup", 1)
        root.put("created", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.ROOT).format(java.util.Date()))
        val langs = JSONObject()
        var words = 0
        for (l in LANGS) {
            val (w, p) = UserData.dict(context, l).snapshot()
            words += w.count { it.value >= UserDictionary.KNOWN }
            langs.put(l, JSONObject().put("words", JSONObject(w as Map<*, *>)).put("pairs", JSONObject(p as Map<*, *>)))
        }
        root.put("languages", langs)
        root.put("shortcuts", JSONObject(UserData.shortcuts(context) as Map<*, *>))
        return root.toString(1) to words
    }

    /** Merges [json] into the current data; returns (words, shortcuts) read, or null if it is no backup. */
    fun import(context: Context, json: String): Pair<Int, Int>? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (!root.has("ev_keyboard_backup")) return null
        var words = 0
        val langs = root.optJSONObject("languages") ?: JSONObject()
        for (l in LANGS) {
            val o = langs.optJSONObject(l) ?: continue
            val w = toMap(o.optJSONObject("words"))
            words += w.size
            UserData.dict(context, l).merge(w, toMap(o.optJSONObject("pairs")))
        }
        val sc = root.optJSONObject("shortcuts")
        var n = 0
        if (sc != null) for (k in sc.keys()) { UserData.setShortcut(context, k, sc.optString(k)); n++ }
        return words to n
    }

    private fun toMap(o: JSONObject?): Map<String, Int> {
        if (o == null) return emptyMap()
        val m = HashMap<String, Int>()
        for (k in o.keys()) m[k] = o.optInt(k, 1)
        return m
    }
}
