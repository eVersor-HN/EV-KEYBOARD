package com.eversorhn.keyboard.engine

import android.content.Context
import java.io.File

/**
 * The user's own data, one instance per process, shared by the keyboard and the settings screen:
 * learned/added words per language and text shortcuts ("mfg" → "Mit freundlichen Grüßen").
 * All of it stays in the app's private storage.
 */
object UserData {
    private val dicts = HashMap<String, UserDictionary>()
    private var shortcuts: LinkedHashMap<String, String>? = null

    @Synchronized fun dict(context: Context, lang: String): UserDictionary =
        dicts.getOrPut(lang) { UserDictionary(File(context.filesDir, "user_$lang.txt")) }

    @Synchronized fun shortcuts(context: Context): LinkedHashMap<String, String> =
        shortcuts ?: LinkedHashMap<String, String>().also { map ->
            val f = File(context.filesDir, "shortcuts.txt")
            if (f.exists()) runCatching {
                f.readText().split(SEP).filter { it.contains('\t') }.forEach { e ->
                    val tab = e.indexOf('\t'); map[e.substring(0, tab)] = e.substring(tab + 1)
                }
            }
            shortcuts = map
        }

    @Synchronized fun setShortcut(context: Context, key: String, text: String?) {
        val map = shortcuts(context)
        val k = key.trim().lowercase()
        if (k.isEmpty()) return
        if (text.isNullOrBlank()) map.remove(k) else map[k] = text.trim()
        runCatching { File(context.filesDir, "shortcuts.txt").writeText(map.entries.joinToString(SEP) { it.key + "\t" + it.value }) }
    }

    @Synchronized fun shortcut(context: Context, typed: String): String? = shortcuts(context)[typed.lowercase()]

    private const val SEP = "\u0000"
}
