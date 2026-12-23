package com.eversorhn.keyboard.settings

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import com.eversorhn.keyboard.BuildConfigInfo
import com.eversorhn.keyboard.Palette
import com.eversorhn.keyboard.Prefs
import com.eversorhn.keyboard.R
import java.io.File

class SettingsActivity : ComponentActivity() {
    /** Bumped whenever the keyboard's enabled/selected state may have changed. */
    internal val setupTick = androidx.compose.runtime.mutableIntStateOf(0)

    // Android's input method picker is a small dialog that doesn't pause this screen, so the setup
    // status is also refreshed when the system settings change and when the window regains focus.
    private val imeObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { setupTick.intValue++ }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = Prefs(this)
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, imeObserver)
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS), false, imeObserver)
        setContent { SettingsScreen(prefs) }
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(imeObserver)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) setupTick.intValue++
    }

    internal fun isEnabled(): Boolean {
        val imm = getSystemService(InputMethodManager::class.java)
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    internal fun isSelected(): Boolean {
        val id = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return false
        return ComponentName.unflattenFromString(id)?.packageName == packageName
    }

    internal fun openEnable() = startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    internal fun openPicker() = getSystemService(InputMethodManager::class.java).showInputMethodPicker()

    internal fun clearLearned(prefs: Prefs) {
        Prefs.LANGUAGES.forEach { com.eversorhn.keyboard.engine.UserData.dict(this, it).clear() }
        filesDir.listFiles { f -> f.name.startsWith("user_") || f.name.startsWith("pairs_") }?.forEach { it.delete() }
        prefs.sp.edit().putInt("user_epoch", prefs.sp.getInt("user_epoch", 0) + 1).apply()
    }

    internal fun clearPinned(prefs: Prefs) {
        File(filesDir, "clips_pinned.txt").delete()
        prefs.sp.edit().putInt("clips_epoch", prefs.sp.getInt("clips_epoch", 0) + 1).apply()
    }

    internal fun learnedCount(): Int = Prefs.LANGUAGES.sumOf { com.eversorhn.keyboard.engine.UserData.dict(this, it).words().size }
}

private val Head = FontFamily(Font(R.font.chakrapetch_semibold))
private val Mono = FontFamily(Font(R.font.plexmono_medium))
private val Sans = FontFamily(Font(R.font.plexsans_regular))

private class Colors(p: Palette) {
    val bg = Color(p.bg); val surface = Color(p.surface); val line = Color(p.line); val text = Color(p.text)
    val muted = Color(p.muted); val accent = Color(p.accent); val onAccent = Color(p.onAccent); val ok = Color(0xFF3FB68B)
}

@Composable
private fun SettingsScreen(prefs: Prefs) {
    val activity = androidx.compose.ui.platform.LocalContext.current as SettingsActivity
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    @Suppress("UNUSED_EXPRESSION") tick
    @Suppress("UNUSED_EXPRESSION") activity.setupTick.intValue
    val c = Colors(if (prefs.lightTheme) Palette.LIGHT else Palette.DARK)
    // Status bar icons dark on the light theme, light on the dark one.
    val light = prefs.lightTheme
    androidx.compose.runtime.LaunchedEffect(light) {
        val style = if (light) androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        else androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
    val enabled = activity.isEnabled()
    val selected = activity.isSelected()
    fun bump() { tick++ }

    Column(
        Modifier.fillMaxSize().background(c.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            buildAnnotatedString { withStyle(SpanStyle(color = c.accent)) { append("EV") }; withStyle(SpanStyle(color = c.text)) { append("-KEYBOARD") } },
            fontFamily = Head, fontSize = 26.sp, modifier = Modifier.padding(vertical = 8.dp)
        )
        Label("VERSION ${BuildConfigInfo.versionName(activity)}  ·  OFFLINE  ·  NO INTERNET PERMISSION", c)

        Section("SETUP", c)
        StepRow("1  ENABLE EV-KEYBOARD", enabled, c) { activity.openEnable() }
        if (!enabled) Note("SWITCH ON EV-KEYBOARD WITH THE SWITCH ON THE RIGHT (TAPPING THE NAME ONLY OPENS THESE SETTINGS). ANDROID THEN SHOWS TWO NOTES: CONFIRM BOTH WITH OK.", c)
        StepRow("2  SELECT AS INPUT METHOD", selected, c) { activity.openPicker() }
        var test by remember { mutableStateOf("") }
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).border(1.dp, c.line).background(c.surface).padding(12.dp)) {
            if (test.isEmpty()) Text("TEST FIELD", color = c.muted, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp)
            BasicTextField(test, { test = it }, textStyle = TextStyle(color = c.text, fontFamily = Sans, fontSize = 16.sp), cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth())
        }

        Section("LANGUAGES", c)
        for (lang in Prefs.LANGUAGES) {
            val on = lang in prefs.languages
            Toggle(Prefs.languageName(lang), on, c) {
                val list = prefs.languages.toMutableList()
                if (on && list.size > 1) list.remove(lang) else if (!on) list.add(lang)
                prefs.languages = Prefs.LANGUAGES.filter { it in list }
                bump()
            }
        }
        Note("SWITCH WITH THE LANG KEY. LONG PRESS LANG: OTHER INPUT METHODS.", c)
        if (prefs.languages.size > 1) {
            Toggle("TYPE IN BOTH LANGUAGES", prefs.bilingual, c) { prefs.bilingual = it; bump() }
            Note("SUGGESTIONS, AUTOCORRECT AND SWIPE TYPING USE GERMAN AND ENGLISH TOGETHER; A WORD OF EITHER LANGUAGE IS NEVER CORRECTED. LANG STILL SWITCHES THE KEY LAYOUT.", c)
        }

        Section("TYPING", c)
        Toggle("WORD SUGGESTIONS", prefs.suggestions, c) { prefs.suggestions = it; bump() }
        Toggle("AUTOCORRECT ON SPACE", prefs.autocorrect, c) { prefs.autocorrect = it; bump() }
        Note("DELETE RIGHT AFTER A CORRECTION RESTORES WHAT WAS TYPED.", c)
        Toggle("SWIPE TYPING", prefs.swipeTyping, c) { prefs.swipeTyping = it; bump() }
        Toggle("LEARN NEW WORDS", prefs.learnWords, c) { prefs.learnWords = it; bump() }
        Toggle("EMOJI SUGGESTIONS", prefs.emojiSuggestions, c) { prefs.emojiSuggestions = it; bump() }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            Toggle("PASSWORDS AND AUTOFILL IN THE BAR", prefs.inlineAutofill, c) { prefs.inlineAutofill = it; bump() }
            Note("YOUR PASSWORD MANAGER (E.G. GOOGLE, BITWARDEN) OFFERS LOGINS AS CHIPS IN THE BAR. ANDROID DRAWS THEM; THE KEYBOARD NEVER SEES THEIR CONTENT.", c)
        }
        Toggle("AUTO CAPITALISATION", prefs.autoCapitalize, c) { prefs.autoCapitalize = it; bump() }
        Toggle("DOUBLE SPACE TYPES PERIOD", prefs.doubleSpacePeriod, c) { prefs.doubleSpacePeriod = it; bump() }
        Toggle("SPACE BAR MOVES CURSOR", prefs.spaceCursor, c) { prefs.spaceCursor = it; bump() }

        Section("LAYOUT", c)
        Toggle("UMLAUT KEYS (GERMAN)", prefs.umlautKeys, c) { prefs.umlautKeys = it; bump() }
        Toggle("NUMBER ROW", prefs.numberRow, c) { prefs.numberRow = it; bump() }
        Label("KEY HEIGHT  ${prefs.heightPercent} %", c, top = 12.dp)
        var height by remember { mutableIntStateOf(prefs.heightPercent) }
        Slider(
            value = height.toFloat(), onValueChange = { height = it.toInt() }, valueRange = 70f..140f, steps = 13,
            onValueChangeFinished = { prefs.heightPercent = height; bump() },
            colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent, inactiveTrackColor = c.line, activeTickColor = c.accent, inactiveTickColor = c.line)
        )
        Segments("ONE-HAND MODE", listOf("OFF", "LEFT", "RIGHT"), prefs.oneHand, c) { prefs.oneHand = it; bump() }
        Segments("LONG PRESS", listOf("200 MS", "300 MS", "450 MS"), listOf(200, 300, 450).indexOf(prefs.longPressMs).coerceAtLeast(1), c) {
            prefs.longPressMs = listOf(200, 300, 450)[it]; bump()
        }

        Section("FEEDBACK", c)
        Segments("VIBRATION", listOf("OFF", "LIGHT", "MEDIUM", "STRONG"), prefs.vibration, c) { prefs.vibration = it; bump() }
        Toggle("SOUND", prefs.sound, c) { prefs.sound = it; bump() }
        Toggle("KEY PREVIEW", prefs.keyPreview, c) { prefs.keyPreview = it; bump() }

        Section("LOOK", c)
        Segments("THEME", listOf("DARK", "LIGHT"), if (prefs.lightTheme) 1 else 0, c) { prefs.lightTheme = it == 1; bump() }

        Section("CLIPBOARD", c)
        Toggle("CLIPBOARD HISTORY", prefs.clipboardHistory, c) { prefs.clipboardHistory = it; bump() }
        Note("TEXT COPIED IN THE LAST 3 MINUTES IS OFFERED IN THE BAR FOR ONE-TAP PASTING. LAST 30 COPIES, KEPT IN MEMORY FOR ONE HOUR. LONG PRESS AN ENTRY TO PIN IT; ONLY PINNED ENTRIES ARE STORED. TEXT MARKED SENSITIVE (PASSWORDS) IS NEVER RECORDED.", c)
        Action("DELETE PINNED ENTRIES", c) { activity.clearPinned(prefs); bump() }

        MyWords(activity, prefs, c) { bump() }

        BackupSection(activity, c) { bump() }

        Section("LEARNED WORDS", c)
        Note("WORDS YOU WRITE TWICE ARE LEARNED AUTOMATICALLY. TAP A WORD IN QUOTES IN THE BAR TO SAVE IT AT ONCE. LONG PRESS A LEARNED SUGGESTION TO REMOVE IT. ALSO LEARNED: WHICH WORD YOU USUALLY WRITE NEXT. TAP AT THE END OF A WRITTEN WORD TO SEE SUGGESTIONS FOR IT AND SWAP IT.", c)
        val learned = activity.learnedCount()
        Label(if (learned == 1) "1 WORD" else "$learned WORDS", c)
        Action("CLEAR LEARNED WORDS", c) { activity.clearLearned(prefs); bump() }

        Section("ABOUT", c)
        Note("NO INTERNET PERMISSION. NOTHING YOU TYPE LEAVES THE DEVICE. PASSWORD AND INCOGNITO FIELDS: NO SUGGESTIONS, NOTHING LEARNED.", c)
        Note("GPL-3.0. DICTIONARIES: AOSP WORD LISTS (APACHE-2.0). EMOJI DATA AND EMOJI KEYWORDS: UNICODE (CLDR). FONTS: CHAKRA PETCH, IBM PLEX (SIL OFL 1.1).", c)
        Note("GITHUB.COM/EVERSOR-HN/EV-KEYBOARD", c)
        Spacer(Modifier.height(32.dp))
    }
}

@Composable private fun Section(title: String, c: Colors) {
    Spacer(Modifier.height(20.dp))
    Text(title, color = c.accent, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp)
    Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(1.dp).background(c.line))
}

@Composable private fun Label(t: String, c: Colors, top: androidx.compose.ui.unit.Dp = 0.dp) =
    Text(t, color = c.muted, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp, modifier = Modifier.padding(top = top))

@Composable private fun Note(t: String, c: Colors) =
    Text(t, color = c.muted, fontFamily = Mono, fontSize = 10.sp, letterSpacing = 1.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 6.dp))

@Composable private fun StepRow(t: String, done: Boolean, c: Colors, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp).border(1.dp, if (done) c.line else c.accent).clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(t, color = c.text, fontFamily = Mono, fontSize = 12.sp, letterSpacing = 1.3.sp, modifier = Modifier.weight(1f))
        Text(if (done) "✓ DONE" else "OPEN", color = if (done) c.ok else c.accent, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp)
    }
}

@Composable private fun Toggle(t: String, on: Boolean, c: Colors, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Text(t, color = c.text, fontFamily = Mono, fontSize = 12.sp, letterSpacing = 1.3.sp, modifier = Modifier.weight(1f))
        Box(Modifier.width(40.dp).height(20.dp).border(1.dp, if (on) c.accent else c.line).background(if (on) c.accent else c.bg).padding(3.dp)) {
            Box(Modifier.size(14.dp).align(if (on) Alignment.CenterEnd else Alignment.CenterStart).background(if (on) c.onAccent else c.muted))
        }
    }
}

@Composable private fun Segments(t: String, options: List<String>, selected: Int, c: Colors, onSelect: (Int) -> Unit) {
    Label(t, c, top = 12.dp)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { i, o ->
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).border(1.dp, if (i == selected) c.accent else c.line)
                    .background(if (i == selected) c.accent else c.bg).clickable { onSelect(i) },
                contentAlignment = Alignment.Center
            ) { Text(o, color = if (i == selected) c.onAccent else c.text, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp) }
        }
    }
}

@Composable private fun Action(t: String, c: Colors, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp).border(1.dp, c.line).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(t, color = c.text, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp) }
}

/** MY WORDS: the words the keyboard knows from you (add, remove) and text shortcuts. */
@Composable private fun MyWords(activity: SettingsActivity, prefs: Prefs, c: Colors, changed: () -> Unit) {
    val ud = com.eversorhn.keyboard.engine.UserData
    var lang by remember { mutableStateOf(prefs.currentLanguage) }
    var refresh by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") refresh
    val dict = ud.dict(activity, lang)
    val words = dict.words()

    Section("MY WORDS", c)
    Note("WORDS ADDED HERE ARE SUGGESTED AT ONCE: NAMES, PLACES, TERMS.", c)
    Segments("LANGUAGE", Prefs.LANGUAGES.map { Prefs.languageName(it) }, Prefs.LANGUAGES.indexOf(lang), c) { lang = Prefs.LANGUAGES[it]; refresh++ }
    var newWord by remember { mutableStateOf("") }
    InputRow("NEW WORD", newWord, { newWord = it.replace(" ", "") }, "ADD", c) {
        if (newWord.length >= 2) { dict.add(newWord); newWord = ""; refresh++; changed() }
    }
    if (words.isEmpty()) Note("NO WORDS YET.", c)
    for (w in words) ItemRow(w, c) { dict.forget(w); dict.save(); refresh++; changed() }

    Section("SHORTCUTS", c)
    Note("TYPE THE SHORTCUT AND ITS TEXT APPEARS IN THE MIDDLE OF THE BAR; TAP IT TO INSERT. EXAMPLE: MFG → MIT FREUNDLICHEN GRÜSSEN.", c)
    var key by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    InputRow("SHORTCUT", key, { key = it.replace(" ", "").take(12) }, null, c) {}
    InputRow("TEXT", text, { text = it.take(500) }, "ADD", c) {
        if (key.length >= 2 && text.isNotBlank()) { ud.setShortcut(activity, key, text); key = ""; text = ""; refresh++ }
    }
    val sc = ud.shortcuts(activity)
    if (sc.isEmpty()) Note("NO SHORTCUTS YET.", c)
    for ((k, v) in sc.entries.toList()) ItemRow("$k  →  $v", c) { ud.setShortcut(activity, k, null); refresh++ }
}

@Composable private fun InputRow(label: String, value: String, onChange: (String) -> Unit, action: String?, c: Colors, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).heightIn(min = 48.dp).border(1.dp, c.line).background(c.surface).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(label, color = c.muted, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp)
            BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(color = c.text, fontFamily = Sans, fontSize = 16.sp), cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth())
        }
        if (action != null) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.heightIn(min = 48.dp).width(72.dp).border(1.dp, c.accent).clickable(onClick = onAction), contentAlignment = Alignment.Center) {
                Text(action, color = c.accent, fontFamily = Mono, fontSize = 11.sp, letterSpacing = 1.3.sp)
            }
        }
    }
}

@Composable private fun ItemRow(t: String, c: Colors, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, color = c.text, fontFamily = Sans, fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f))
        Box(Modifier.size(44.dp).clickable(onClick = onRemove), contentAlignment = Alignment.Center) {
            Text("✕", color = c.muted, fontFamily = Mono, fontSize = 14.sp)
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
}

/** BACKUP: export and import of learned words, MY WORDS, word pairs and shortcuts. */
@Composable private fun BackupSection(activity: SettingsActivity, c: Colors, changed: () -> Unit) {
    var status by remember { mutableStateOf("") }
    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = runCatching {
            val (json, words) = com.eversorhn.keyboard.engine.Backup.export(activity)
            activity.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) }
            "✓ EXPORTED  " + plural(words, "WORD")
        }.getOrElse { "! EXPORT FAILED" }
    }
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = runCatching {
            val text = activity.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            val r = com.eversorhn.keyboard.engine.Backup.import(activity, text)
            if (r == null) "! NOT AN EV-KEYBOARD BACKUP" else "✓ IMPORTED  " + plural(r.first, "WORD") + ", " + plural(r.second, "SHORTCUT")
        }.getOrElse { "! IMPORT FAILED" }
        changed()
    }
    Section("BACKUP", c)
    Note("SAVES LEARNED WORDS, MY WORDS, WORD PAIRS AND SHORTCUTS TO A FILE YOU CHOOSE, E.G. FOR A NEW PHONE. IMPORT ADDS A BACKUP TO WHAT IS THERE.", c)
    Action("EXPORT", c) {
        val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date())
        exportLauncher.launch("ev-keyboard-backup-$day.json")
    }
    Action("IMPORT", c) { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) }
    if (status.isNotEmpty()) Label(status, c, top = 8.dp)
}

private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}S"
