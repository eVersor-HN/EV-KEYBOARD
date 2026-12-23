package com.eversorhn.keyboard

import android.content.Context
import android.content.SharedPreferences

/** All settings in one SharedPreferences file, read synchronously by the input method. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Enabled languages in switch order, e.g. ["de", "en"]. */
    var languages: List<String>
        get() = (sp.getString("languages", "de,en") ?: "de,en").split(",").filter { it in LANGUAGES }.ifEmpty { listOf("de") }
        set(v) = sp.edit().putString("languages", v.joinToString(",")).apply()
    var currentLanguage: String
        get() = sp.getString("current_language", languages.first())!!.takeIf { it in languages } ?: languages.first()
        set(v) = sp.edit().putString("current_language", v).apply()

    var suggestions by bool("suggestions", true)
    var autocorrect by bool("autocorrect", true)
    var swipeTyping by bool("swipe_typing", true)
    var numberRow by bool("number_row", false)
    var umlautKeys by bool("umlaut_keys", true)
    var autoCapitalize by bool("auto_capitalize", true)
    var doubleSpacePeriod by bool("double_space_period", true)
    var spaceCursor by bool("space_cursor", true)
    /** 0 off, 1 light, 2 medium, 3 strong. (Older versions stored only on/off in "haptics".) */
    var vibration: Int
        get() = sp.getInt("vibration", if (sp.getBoolean("haptics", true)) 1 else 0)
        set(v) = sp.edit().putInt("vibration", v).apply()
    val haptics get() = vibration > 0
    var sound by bool("sound", false)
    var keyPreview by bool("key_preview", true)
    var clipboardHistory by bool("clipboard_history", true)
    var learnWords by bool("learn_words", true)
    var emojiSuggestions by bool("emoji_suggestions", true)
    /** Suggestions, autocorrect and swipe typing use both enabled languages at once. */
    var bilingual by bool("bilingual", true)
    /** Logins and other autofill data from the password manager as chips in the bar (Android 11+). */
    var inlineAutofill by bool("inline_autofill", true)
    var lightTheme by bool("light_theme", false)
    /** 70..140 % of the default keyboard height. */
    var heightPercent by int("height_percent", 100)
    /** 0 = off, 1 = left, 2 = right. */
    var oneHand by int("one_hand", 0)
    var longPressMs by int("long_press_ms", 300)

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) { sp.edit().putBoolean(key, value).apply() }
    }

    private fun int(key: String, def: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getInt(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) { sp.edit().putInt(key, value).apply() }
    }

    companion object {
        val LANGUAGES = listOf("de", "en")
        fun languageName(code: String) = when (code) { "de" -> "DEUTSCH"; "en" -> "ENGLISH"; else -> code.uppercase() }
    }
}
