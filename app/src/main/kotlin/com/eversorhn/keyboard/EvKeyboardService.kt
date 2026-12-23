package com.eversorhn.keyboard

import android.content.ClipboardManager
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import com.eversorhn.keyboard.engine.Candidate
import com.eversorhn.keyboard.engine.Dictionary
import com.eversorhn.keyboard.engine.KeyGeometry
import com.eversorhn.keyboard.engine.Suggester
import com.eversorhn.keyboard.engine.SwipeDecoder
import com.eversorhn.keyboard.engine.UserDictionary
import com.eversorhn.keyboard.settings.SettingsActivity
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class EvKeyboardService : InputMethodService(), KeyboardView.Listener {

    private lateinit var prefs: Prefs
    private lateinit var fonts: Fonts
    private lateinit var root: FrameLayout
    private lateinit var kv: KeyboardView
    private var panel: ScrollPanel? = null
    /** Inline autofill chips (Android 11+), laid over the suggestion bar while offered. */
    private var inlineBar: android.widget.HorizontalScrollView? = null
    private var inlineRow: android.widget.LinearLayout? = null
    private lateinit var clips: ClipHistory
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val generation = AtomicInteger()

    // ---- language engines (loaded once per language, in the background) ----
    private class Engine(val suggester: Suggester, val swipe: SwipeDecoder, val user: UserDictionary, val emoji: com.eversorhn.keyboard.engine.EmojiKeywords)
    private val engines = HashMap<String, Engine>()
    @Volatile private var engine: Engine? = null

    // ---- field state ----
    private var language = "de"
    private val word = StringBuilder()
    private var suggestionsAllowed = true
    private var learnAllowed = true
    private var autocorrectAllowed = true
    private var autoCapAllowed = true
    private var enterAction = EditorInfo.IME_ACTION_NONE
    private var symbolsPage = 0
    private var lastShiftTap = 0L
    private var lastSpaceTap = 0L
    /** Shown candidates per strip slot, and the slot autocorrect would take. */
    private var shown: List<String> = emptyList()
    private var autoPick: String? = null
    /** After autocorrect: what was typed, so DELETE can undo it. */
    private var undoCorrection: Pair<String, String>? = null
    /** After a swipe: the inserted word and its alternatives. */
    private var swiped: String? = null
    private var autoSpace = false
    private var userEpoch = -1
    private var clipsEpoch = -1
    /** Last word written (for next-word suggestions and learning word pairs); "" at a sentence start. */
    private var prevWord = ""
    /** Strip slot holding an emoji for the typed word (-1 none). */
    private var emojiSlot = -1
    /** The strip shows next-word suggestions (nothing typed yet). */
    private var predicting = false
    /** Text just copied, offered in the strip when a field opens; its copy time once used. */
    private var clipOffer: String? = null
    private var clipUsedTime = 0L
    /** Last time this keyboard changed the text itself — selection moves later than that are the user's. */
    private var lastOwnEdit = 0L
    /** The composing word was picked up by tapping it (not typed): never autocorrected as it is. */
    private var wordFromTap = false
    private fun markEdit() { lastOwnEdit = android.os.SystemClock.uptimeMillis() }
    private var selEnd = -1
    /** A space was just typed after a word: sentence punctuation then moves in front of it. */
    private var spaceAfterWord = false

    /** Settings changed while the keyboard is open (e.g. in the settings screen above it): apply at once. */
    private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!::kv.isInitialized || key == null || key == "emoji_recent" || key == "current_language") return@OnSharedPreferenceChangeListener
        when (key) {
            "light_theme" -> applyTheme()
            "languages" -> {
                if (prefs.currentLanguage != language) loadEngine(prefs.currentLanguage)
                otherLanguage()?.let { if (engines[it] == null) startLoad(it) }
                if (kv.layout.isLetters) kv.layout = lettersLayout() else if (symbolsPage > 0) kv.layout = Layouts.symbols(symbolsPage, prefs.languages.size > 1)
                updateSpaceLabel()
            }
            "number_row", "umlaut_keys" -> if (kv.layout.isLetters) { kv.layout = lettersLayout(); engine?.suggester?.geometry = kv.geometry }
            "height_percent", "one_hand" -> {
                kv.computeKeys(); kv.requestLayout(); kv.invalidate()
                panel?.let { p -> p.layoutParams = (p.layoutParams as FrameLayout.LayoutParams).apply { height = kv.keysHeight }; p.requestLayout() }
                if (key == "one_hand" && kv.suggestions.isEmpty()) showToolbar()
            }
            "suggestions", "autocorrect", "learn_words", "auto_capitalize" -> currentInputEditorInfo?.let { refreshFieldFlags(it) }
            "bilingual" -> otherLanguage()?.let { if (engines[it] == null) startLoad(it) }
        }
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (prefs.clipboardHistory) (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).let { clips.record(it) }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        fonts = Fonts(this)
        clips = ClipHistory(File(filesDir, "clips_pinned.txt"))
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).addPrimaryClipChangedListener(clipListener)
        userEpoch = prefs.sp.getInt("user_epoch", 0)
        prefs.sp.registerOnSharedPreferenceChangeListener(prefsListener)
        loadEngine(prefs.currentLanguage)
    }

    override fun onDestroy() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefsListener)
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).removePrimaryClipChangedListener(clipListener)
        engines.values.forEach { it.user.save() }
        worker.shutdownNow()
        super.onDestroy()
    }

    private val loading = HashSet<String>()

    private fun loadEngine(lang: String) {
        language = lang
        engine = engines[lang]
        if (engine == null) startLoad(lang)
        // Both languages at once: keep the other one ready as well.
        otherLanguage()?.let { if (engines[it] == null) startLoad(it) }
    }

    /** The second enabled language when TYPE IN BOTH LANGUAGES is on, else null. */
    private fun otherLanguage(): String? =
        if (prefs.bilingual) prefs.languages.firstOrNull { it != language } else null

    private val second: Engine? get() = otherLanguage()?.let { engines[it] }

    private fun startLoad(lang: String) {
        if (!loading.add(lang)) return
        worker.execute {
            val limit = Int.MAX_VALUE // the whole list: more words to correct to and to complete
            val dict = assets.open("dict_$lang.txt").use { Dictionary.load(it, limit) }
            val user = com.eversorhn.keyboard.engine.UserData.dict(this, lang)
            val emoji = runCatching { assets.open("emoji_kw_$lang.txt").use { com.eversorhn.keyboard.engine.EmojiKeywords.load(it) } }
                .getOrElse { com.eversorhn.keyboard.engine.EmojiKeywords(emptyMap()) }
            val e = Engine(Suggester(dict, user), SwipeDecoder(dict, user), user, emoji)
            main.post {
                engines[lang] = e
                loading.remove(lang)
                if (::kv.isInitialized) e.suggester.geometry = kv.geometry
                if (language == lang) engine = e
            }
        }
    }

    // ---- views ----
    override fun onCreateInputView(): View {
        kv = KeyboardView(this, prefs, fonts)
        kv.listener = this
        root = FrameLayout(this)
        root.addView(kv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        InlineAutofill.newBar(this).let { (bar, row) ->
            inlineBar = bar; inlineRow = row
            root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kv.stripHeight))
        }
        // Edge-to-edge: keep the keys above the navigation bar, fill the bar area with the background.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bottom = if (android.os.Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            v.setPadding(0, 0, 0, bottom)
            insets
        }
        applyTheme()
        return root
    }

    private fun applyTheme() {
        val pal = if (prefs.lightTheme) Palette.LIGHT else Palette.DARK
        kv.palette = pal
        panel?.palette = pal
        root.setBackgroundColor(pal.bg)
        window?.window?.navigationBarColor = pal.bg
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // Settings → CLEAR LEARNED WORDS bumps this counter; drop what is held in memory too.
        val epoch = prefs.sp.getInt("user_epoch", 0)
        if (epoch != userEpoch) { userEpoch = epoch; engines.values.forEach { it.user.clear() } }
        val ce = prefs.sp.getInt("clips_epoch", 0)
        if (ce != clipsEpoch) { if (clipsEpoch >= 0) clips.clearAll(); clipsEpoch = ce }
        // Always start clean: a new field (or the app resetting this one) must never inherit the
        // word that was being typed before.
        word.clear(); wordFromTap = false
        if (!restarting) { undoCorrection = null; swiped = null; autoSpace = false; prevWord = "" }
        // The same field restarting (e.g. after a paste) keeps an open panel such as EDIT.
        if (!restarting) { closePanel(); hideInline(); if (::kv.isInitialized) kv.resizeMode = false }
        prefs.currentLanguage.let { if (it != language) loadEngine(it) }
        applyTheme()

        refreshFieldFlags(info)
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val multiLine = info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        enterAction = if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 || multiLine) EditorInfo.IME_ACTION_NONE
        else info.imeOptions and EditorInfo.IME_MASK_ACTION
        kv.enterLabel = when (enterAction) {
            EditorInfo.IME_ACTION_GO -> "GO"
            EditorInfo.IME_ACTION_SEARCH -> "SEARCH"
            EditorInfo.IME_ACTION_SEND -> "SEND"
            EditorInfo.IME_ACTION_NEXT -> "NEXT"
            EditorInfo.IME_ACTION_DONE -> "DONE"
            EditorInfo.IME_ACTION_PREVIOUS -> "PREV"
            else -> "ENTER"
        }

        symbolsPage = 0
        kv.layout = when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME -> Layouts.numbers(phone = false)
            InputType.TYPE_CLASS_PHONE -> Layouts.numbers(phone = true)
            else -> lettersLayout()
        }
        engine?.suggester?.geometry = kv.geometry
        updateSpaceLabel()
        showToolbar()
        if (panel == null) offerClip()
        updateShift()
    }

    /** Recently copied text (last 3 minutes, not yet pasted) as a one-tap suggestion. */
    private fun offerClip() {
        if (!prefs.clipboardHistory || !kv.layout.isLetters) return
        // Pick up a copy made while the keyboard wasn't running.
        runCatching { clips.record(getSystemService(CLIPBOARD_SERVICE) as ClipboardManager) }
        val item = clips.fresh(3 * 60 * 1000L) ?: return
        if (item.time == clipUsedTime) return
        val one = item.text.replace('\n', ' ').trim()
        clipOffer = item.text
        clipUsedTime = item.time
        shown = listOf("", "⧉ " + (if (one.length > 24) one.take(23) + "…" else one), "")
        kv.setSuggestions(shown, -1)
    }

    /** Suggestions, learning, autocorrect and auto-caps for this field and the current settings. */
    private fun refreshFieldFlags(info: EditorInfo) {
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val password = cls == InputType.TYPE_CLASS_TEXT && variation in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        ) || cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val addressLike = cls == InputType.TYPE_CLASS_TEXT && variation in listOf(
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
        )
        val noSuggest = info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        val incognito = info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        fieldKind = when {
            cls != InputType.TYPE_CLASS_TEXT -> 0
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> 1
            variation == InputType.TYPE_TEXT_VARIATION_URI -> 2
            else -> 0
        }
        // Addresses are no words: no suggestions there (and so no learning or autocorrect).
        suggestionsAllowed = prefs.suggestions && cls == InputType.TYPE_CLASS_TEXT && !password && !noSuggest && fieldKind == 0
        learnAllowed = prefs.learnWords && suggestionsAllowed && !incognito
        // Same rule as Android's reference keyboard: a single-line field that doesn't ask for
        // autocorrect (search boxes, app filters, names) gets suggestions but no replacement on space.
        val wantsAutoCorrect = info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT != 0
        val multiLine = info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        val webField = variation == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        val noAutoCorrect = (webField && !wantsAutoCorrect) || (!wantsAutoCorrect && !multiLine)
        autocorrectAllowed = prefs.autocorrect && suggestionsAllowed && !addressLike && !noAutoCorrect
        autoCapAllowed = prefs.autoCapitalize && !addressLike && !password
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        word.clear()
        engines.values.forEach { it.user.save() }
    }

    /** 0 text, 1 e-mail, 2 web address — set per field in [refreshFieldFlags]. */
    private var fieldKind = 0

    private fun lettersLayout(): Layout {
        val l = Layouts.letters(language, prefs.umlautKeys, prefs.numberRow, prefs.languages.size > 1, fieldKind)
        if (::kv.isInitialized) kv.minRows = l.rows.size
        return l
    }

    private fun updateSpaceLabel() { kv.spaceLabel = Prefs.languageName(language) }

    // ---- key handling ----
    override fun onKey(key: Key) {
        markEdit()
        when (key.code) {
            Code.SHIFT -> {
                val now = System.currentTimeMillis()
                kv.shift = when {
                    kv.shift == 0 -> 1
                    kv.shift == 1 && now - lastShiftTap < 400 -> 2
                    else -> 0
                }
                lastShiftTap = now
            }
            Code.DELETE -> delete()
            Code.ENTER -> enter()
            Code.SYMBOLS -> { finishWord(correct = false); swiped = null; autoSpace = false; symbolsPage = 1; kv.layout = Layouts.symbols(1, prefs.languages.size > 1); showToolbar() }
            Code.SYMBOLS2 -> { symbolsPage = 2; kv.layout = Layouts.symbols(2, prefs.languages.size > 1) }
            Code.LETTERS -> { symbolsPage = 0; kv.layout = lettersLayout(); engine?.suggester?.geometry = kv.geometry; updateShift() }
            Code.LANGUAGE -> switchLanguage()
            Code.SPACE -> space()
            else -> type(key.text)
        }
    }

    override fun onText(text: String) { markEdit(); type(text) }

    private fun type(text: String) {
        val ic = currentInputConnection ?: return
        if (text.isEmpty()) return
        undoCorrection = null
        val isWordChar = text.all { it.isLetter() } || (text == "'" && word.isNotEmpty())
        if (isWordChar) {
            hideInline()
            spaceAfterWord = false
            predicting = false
            clipOffer = null
            wordFromTap = false
            if (autoSpace && word.isEmpty()) { ic.commitText(" ", 1) }
            else if (word.isEmpty() && suggestionsAllowed) resumeWord(ic)
            autoSpace = false
            swiped = null
            val t = if (kv.shift > 0) text.uppercase() else text
            // The word being typed must still be right before the cursor (the app may have cleared
            // or changed the text); otherwise start a new one.
            if (word.isNotEmpty() && ic.getTextBeforeCursor(word.length, 0)?.toString() != word.toString()) word.clear()
            if (suggestionsAllowed) {
                word.append(t)
                ic.setComposingText(word, 1)
                requestSuggestions()
            } else ic.commitText(t, 1)
            if (kv.shift == 1) kv.shift = 0
        } else {
            // Punctuation and symbols end the word (with autocorrect for sentence punctuation).
            val attach = word.isEmpty() && spaceAfterWord && text in ".,!?;:" &&
                ic.getTextBeforeCursor(1, 0)?.toString() == " "
            finishWord(correct = text in ".,!?;:)\"")
            autoSpace = false
            swiped = null
            if (attach) { ic.deleteSurroundingText(1, 0); ic.commitText("$text ", 1) } else ic.commitText(text, 1)
            if (text in ".!?\n") prevWord = ""
            spaceAfterWord = false
            if (symbolsPage > 0 && text == "'") { symbolsPage = 0; kv.layout = lettersLayout() }
            updateShift()
            showToolbar()
        }
    }

    private fun space() {
        val ic = currentInputConnection ?: return
        val now = System.currentTimeMillis()
        if (word.isNotEmpty() || swiped != null) {
            finishWord(correct = true)
            ic.commitText(" ", 1)
            spaceAfterWord = true
            lastSpaceTap = now
            autoSpace = false
            swiped = null
            if (symbolsPage > 0) { symbolsPage = 0; kv.layout = lettersLayout(); engine?.suggester?.geometry = kv.geometry }
            updateShift()
            showPredictions()
            return
        } else {
            val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
            if (prefs.doubleSpacePeriod && now - lastSpaceTap < 600 && before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
            } else ic.commitText(" ", 1)
        }
        lastSpaceTap = now
        autoSpace = false
        swiped = null
        if (symbolsPage > 0) { symbolsPage = 0; kv.layout = lettersLayout(); engine?.suggester?.geometry = kv.geometry }
        updateShift()
        showToolbar()
    }

    private fun enter() {
        val ic = currentInputConnection ?: return
        finishWord(correct = true)
        undoCorrection = null
        autoSpace = false
        swiped = null
        prevWord = ""
        if (enterAction != EditorInfo.IME_ACTION_NONE && enterAction != EditorInfo.IME_ACTION_UNSPECIFIED) ic.performEditorAction(enterAction)
        else ic.commitText("\n", 1)
        updateShift()
        showToolbar()
    }

    private fun delete() {
        val ic = currentInputConnection ?: return
        autoSpace = false
        val wasSpaceAfterWord = spaceAfterWord
        spaceAfterWord = false
        undoCorrection?.let { (typed, corrected) ->
            // Undo autocorrect: put back exactly what was typed, and remember it as a real word.
            undoCorrection = null
            val before = ic.getTextBeforeCursor(corrected.length + 1, 0)?.toString() ?: ""
            if (before == "$corrected " && wasSpaceAfterWord) {
                ic.deleteSurroundingText(corrected.length + 1, 0)
                ic.commitText("$typed ", 1)
                spaceAfterWord = true
                if (learnAllowed) engine?.user?.learn(typed, weight = 2)
                return
            }
        }
        if (swiped != null) {
            // Delete a swiped word as a whole.
            val w = swiped!!
            swiped = null
            val before = ic.getTextBeforeCursor(w.length, 0)?.toString() ?: ""
            if (before == w) { ic.deleteSurroundingText(w.length, 0); showToolbar(); updateShift(); return }
        }
        if (word.isNotEmpty() && ic.getTextBeforeCursor(word.length, 0)?.toString() != word.toString()) word.clear()
        if (word.isNotEmpty()) {
            word.setLength(word.length - Character.charCount(word.codePointBefore(word.length)))
            ic.setComposingText(word, 1)
            if (word.isEmpty()) { ic.finishComposingText(); showToolbar() } else requestSuggestions()
        } else {
            val sel = ic.getSelectedText(0)
            if (!sel.isNullOrEmpty()) ic.commitText("", 1)
            else ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)).also { ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL)) }
        }
        updateShift()
    }

    override fun onDeleteWord() {
        markEdit()
        val ic = currentInputConnection ?: return
        if (word.isNotEmpty()) { word.clear(); ic.setComposingText("", 1); ic.finishComposingText(); showToolbar(); return }
        val before = ic.getTextBeforeCursor(64, 0)?.toString() ?: return
        var n = before.length
        while (n > 0 && before[n - 1].isWhitespace()) n--
        while (n > 0 && !before[n - 1].isWhitespace()) n--
        ic.deleteSurroundingText(before.length - n, 0)
        swiped = null
        undoCorrection = null
        updateShift()
    }

    /**
     * Typing at the end of a word that is already in the text (after an app switch, a tap into the
     * text, or a cursor move) continues that word: it becomes the word being composed again, so
     * suggestions and autocorrect see all of it ("wel" + "t" = "welt", not "t").
     */
    private fun resumeWord(ic: android.view.inputmethod.InputConnection) {
        if (selEnd < 0) return
        val after = ic.getTextAfterCursor(1, 0)?.toString() ?: ""
        if (after.isNotEmpty() && after[0].isLetter()) return
        if (ic.getSelectedText(0)?.isNotEmpty() == true) return
        val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: return
        var n = before.length
        while (n > 0 && before[n - 1].isLetter()) n--
        val tail = before.substring(n)
        if (tail.isEmpty() || tail.length > 40) return
        ic.setComposingRegion(selEnd - tail.length, selEnd)
        word.append(tail)
    }

    /** Commits the composing word, replaced by the autocorrect pick if [correct] and one applies. */
    /** Commits the composing word (autocorrected if [correct]); returns what was written, or null. */
    private fun finishWord(correct: Boolean): String? {
        val ic = currentInputConnection ?: return null
        if (word.isEmpty()) return null
        val typed = word.toString()
        val pick = if (correct && autocorrectAllowed && !wordFromTap) autoPickFor(typed) else null
        wordFromTap = false
        if (pick != null && pick != typed) {
            ic.setComposingText(pick, 1)
            undoCorrection = typed to pick
        } else undoCorrection = null
        ic.finishComposingText()
        word.clear()
        val written = pick ?: typed
        if (learnAllowed) engine?.let { e ->
            // A new word written as-is is remembered; from the second time on it is suggested.
            if (pick == null && !known(typed)) {
                e.user.learn(typed)
                if (e.user.contains(typed)) kv.flash("✓ LEARNED  $typed")
            }
            if (prevWord.isNotEmpty()) e.user.learnPair(prevWord, written)
        }
        prevWord = written
        return written
    }

    /** After a word and a space: likely next words (sentence starts get capitals). */
    private fun showPredictions() {
        val e = engine
        if (!suggestionsAllowed || e == null || !kv.layout.isLetters) { showToolbar(); return }
        val ic = currentInputConnection
        val sentenceStart = prevWord.isEmpty() || (ic?.getTextBeforeCursor(3, 0)?.toString()?.trimEnd()?.lastOrNull()?.let { it in ".!?" } ?: false)
        if (sentenceStart) prevWord = ""
        val words = e.suggester.predict(prevWord, sentenceStart, 3)
        if (words.isEmpty()) { showToolbar(); return }
        generation.incrementAndGet()
        predicting = true
        autoPick = null
        shownFor = ""
        shown = listOf(words.getOrElse(1) { "" }, words[0], words.getOrElse(2) { "" })
        kv.setSuggestions(shown, -1)
    }

    /** Autocorrect pick for [typed], computed synchronously (short words, cheap). */
    private fun autoPickFor(typed: String): String? {
        if (autoPick != null && shownFor == typed) return autoPick
        val e = engine ?: return null
        return choosePick(typed, mergedSuggest(e, typed) { false }, e.suggester)
    }

    /** Swipe words from both languages (the other one slightly behind), best first. */
    private fun mergedSwipe(e: Engine, xs: FloatArray, ys: FloatArray, count: Int, geometry: KeyGeometry, cancelled: () -> Boolean): List<String> {
        val a = e.swipe.decodeScored(xs, ys, count, geometry, isCancelled = cancelled)
        val o = second ?: return a.map { it.first }
        val b = o.swipe.decodeScored(xs, ys, count, geometry, isCancelled = cancelled).map { it.first to it.second + 0.15f }
        return (a + b).sortedBy { it.second }.map { it.first }.distinctBy { it.lowercase() }.take(4)
    }

    /** True if [word] is a word of the current language or (both languages on) of the other one. */
    private fun known(word: String): Boolean =
        engine?.suggester?.isKnown(word) == true || second?.suggester?.isKnown(word) == true

    /**
     * Suggestions for [typed] from the current language and, with TYPE IN BOTH LANGUAGES, the
     * other one: merged by score (the other language a little lower), best first. The typed text
     * itself is listed only if it is a word in neither language.
     */
    private fun mergedSuggest(e: Engine, typed: String, cancelled: () -> Boolean): List<Candidate> {
        val a = e.suggester.suggest(typed, isCancelled = cancelled)
        val o = second ?: return a
        o.suggester.geometry = e.suggester.geometry
        val b = o.suggester.suggest(typed, isCancelled = cancelled)
        val best = LinkedHashMap<String, Candidate>()
        for (c in a + b.map { it.copy(score = it.score - 25f) }) {
            if (c.kind == Candidate.Kind.TYPED) continue
            val k = c.word.lowercase()
            if ((best[k]?.score ?: Float.NEGATIVE_INFINITY) < c.score) best[k] = c
        }
        val merged = best.values.sortedByDescending { it.score }.toMutableList()
        if (!known(typed)) { merged.removeAll { it.word == typed }; merged.add(0, Candidate(typed, -1f, Candidate.Kind.TYPED)) }
        return merged.take(5)
    }

    private fun choosePick(typed: String, cands: List<Candidate>, s: Suggester): String? {
        if (typed.length < 2 || typed.any { it.isDigit() }) return null
        if (com.eversorhn.keyboard.engine.UserData.shortcut(this, typed) != null) return null
        val best = cands.firstOrNull { it.kind != Candidate.Kind.TYPED } ?: return null
        return when {
            // German nouns: "haus" → "Haus" when only the capitalised form exists.
            best.kind == Candidate.Kind.EXACT && best.word != typed && !known(typed) -> best.word
            known(typed) -> null
            best.kind == Candidate.Kind.USER -> best.word
            // Replace only near-certain slips: about one wrong key (1.5 for long words). Words
            // further away stay suggestions, so new words can be written and learned.
            best.kind == Candidate.Kind.CORRECTION && best.cost <= (if (typed.length >= 8) 1.5f else 1.0f) -> best.word
            else -> null
        }
    }

    // ---- suggestions ----
    private var shownFor = ""

    private fun requestSuggestions() {
        val e = engine ?: return
        val typed = word.toString()
        val gen = generation.incrementAndGet()
        worker.execute {
            if (gen != generation.get()) return@execute
            val cands = mergedSuggest(e, typed) { gen != generation.get() }
            val pick = if (autocorrectAllowed) choosePick(typed, cands, e.suggester) else null
            main.post {
                if (gen != generation.get() || word.toString() != typed) return@post
                val words = cands.map { it.word }
                // Middle slot = best choice; left = typed text when unknown, else second; right = next.
                val typedFirst = cands.firstOrNull()?.kind == Candidate.Kind.TYPED
                val rest = if (typedFirst) words.drop(1) else words
                val slots = listOf(
                    if (typedFirst) "\"${words[0]}\"" else rest.getOrElse(1) { "" },
                    rest.getOrElse(0) { "" },
                    rest.getOrElse(if (typedFirst) 1 else 2) { "" },
                )
                val emo = if (prefs.emojiSuggestions) e.emoji.lookup(typed).firstOrNull() else null
                var finalSlots = if (emo != null) slots.toMutableList().also { it[2] = emo } else slots
                // A text shortcut ("mfg") offers its full text in the middle; never applied by itself.
                val sc = com.eversorhn.keyboard.engine.UserData.shortcut(this, typed)
                if (sc != null) finalSlots = finalSlots.toMutableList().also { it[0] = it[1]; it[1] = sc }
                emojiSlot = if (emo != null) 2 else -1
                shown = finalSlots
                autoPick = pick
                shownFor = typed
                if (sc != null) autoPick = null
                kv.setSuggestions(finalSlots, if (sc == null && pick != null && finalSlots[1] == pick) 1 else -1)
            }
        }
    }

    override fun onSuggestion(index: Int) {
        markEdit()
        val ic = currentInputConnection ?: return
        clipOffer?.let { text ->
            if (index == 1 && word.isEmpty()) { clipOffer = null; ic.commitText(text, 1); showToolbar(); updateShift(); return }
        }
        clipOffer = null
        if (index == emojiSlot && word.isNotEmpty()) {
            // Emoji suggestion: replaces the typed word.
            val emo = shown.getOrNull(index) ?: return
            ic.setComposingText(emo, 1)
            ic.finishComposingText()
            ic.commitText(" ", 1)
            word.clear(); wordFromTap = false; undoCorrection = null; emojiSlot = -1
            spaceAfterWord = false
            updateShift()
            showPredictions()
            return
        }
        var choice = shown.getOrNull(index)?.takeIf { it.isNotEmpty() } ?: return
        val explicitTyped = choice.startsWith("\"") && choice.endsWith("\"") && choice.length > 2
        if (explicitTyped) choice = choice.substring(1, choice.length - 1)
        val sw = swiped
        if (sw != null && word.isEmpty()) {
            // Replace the swiped word with the chosen alternative.
            val before = ic.getTextBeforeCursor(sw.length, 0)?.toString() ?: ""
            if (before == sw) { ic.deleteSurroundingText(sw.length, 0); ic.commitText(choice, 1); swiped = choice; prevWord = choice }
            if (learnAllowed) engine?.user?.learn(choice, weight = if (explicitTyped) 2 else 1)
            return
        }
        if (word.isEmpty()) {
            if (!predicting) return
            // Next-word suggestion: write it with a space and suggest the one after.
            ic.commitText("$choice ", 1)
            if (learnAllowed && prevWord.isNotEmpty()) engine?.user?.learnPair(prevWord, choice)
            prevWord = choice
            spaceAfterWord = true
            undoCorrection = null
            updateShift()
            showPredictions()
            return
        }
        commitChoice(choice, explicitTyped)
    }

    /** Writes [choice] instead of the composing word, plus a space. */
    private fun commitChoice(choice: String, explicitTyped: Boolean) {
        val ic = currentInputConnection ?: return
        val tapped = wordFromTap
        wordFromTap = false
        ic.setComposingText(choice, 1)
        ic.finishComposingText()
        // A word replaced in the middle of the text already has its space after it.
        val next = ic.getTextAfterCursor(1, 0)?.toString() ?: ""
        if (!(tapped && next.isNotEmpty() && next[0].isWhitespace())) ic.commitText(" ", 1)
        engine?.let { e ->
            if (learnAllowed && (explicitTyped || !known(choice))) {
                e.user.learn(choice, weight = 2)
                kv.flash("✓ SAVED  $choice")
            }
            if (learnAllowed && prevWord.isNotEmpty()) e.user.learnPair(prevWord, choice)
        }
        prevWord = choice
        word.clear()
        undoCorrection = null
        spaceAfterWord = true
        updateShift()
        showPredictions()
    }

    /** Long press on a suggestion: a learned word is forgotten (dictionary words stay). */
    override fun onSuggestionLongPress(index: Int) {
        val raw = shown.getOrNull(index)?.takeIf { it.isNotEmpty() } ?: return
        val w = raw.removeSurrounding("\"")
        val e = engine ?: return
        if (e.user.contains(w)) {
            e.user.forget(w)
            kv.flash("✕ REMOVED  $w")
            if (word.isNotEmpty()) requestSuggestions() else if (predicting) showPredictions()
        } else kv.flash("BUILT-IN WORD  CAN'T BE REMOVED")
    }

    /** Opens the full list of suggestions (up to 40) for the current word or the next word. */
    private fun openMore() {
        val e = engine ?: return
        val typed = word.toString()
        val gen = generation.get()
        worker.execute {
            val list = if (typed.isEmpty()) e.suggester.predict(prevWord, prevWord.isEmpty(), 40)
            else ((if (prefs.emojiSuggestions) e.emoji.lookup(typed) else emptyList()) + e.suggester.suggest(typed, 40).map { it.word } +
                (second?.suggester?.suggest(typed, 20)?.map { it.word } ?: emptyList())).distinctBy { it.lowercase() }
            main.post {
                if (gen != generation.get() || word.toString() != typed) return@post
                openPanel(SuggestionPanel(this, prefs, fonts, list).also { p ->
                    p.onPick = { choice ->
                        markEdit()
                        closePanel()
                        if (typed.isEmpty()) {
                            currentInputConnection?.commitText("$choice ", 1)
                            if (learnAllowed && prevWord.isNotEmpty()) e.user.learnPair(prevWord, choice)
                            prevWord = choice
                            updateShift()
                            showPredictions()
                        } else if (choice.isNotEmpty() && !choice[0].isLetter()) {
                            // An emoji from the list replaces the typed word.
                            currentInputConnection?.let { ic -> ic.setComposingText(choice, 1); ic.finishComposingText(); ic.commitText(" ", 1) }
                            word.clear(); updateShift(); showPredictions()
                        } else commitChoice(choice, explicitTyped = choice == typed)
                    }
                })
            }
        }
    }


    private fun showToolbar() {
        emojiSlot = -1
        generation.incrementAndGet()
        predicting = false
        clipOffer = null
        shown = emptyList()
        autoPick = null
        shownFor = ""
        kv.setSuggestions(emptyList(), -1)
        kv.toolbar = listOf("clip" to "CLIP", "emoji" to "EMOJI", "edit" to "EDIT", "mic" to "MIC", "resize" to "SIZE", "one_hand" to "1-HAND", "settings" to "SETTINGS")
        kv.activeTools = buildSet { if (prefs.oneHand != 0) add("one_hand"); if (kv.resizeMode) add("resize") }
    }

    // ---- swipe ----
    override fun onSwipeStart() {
        if (word.isNotEmpty()) {
            finishWord(correct = true)
            currentInputConnection?.commitText(" ", 1)
            autoSpace = false
        }
    }

    /** Live preview while the finger is still moving: the best word so far, in the middle slot. */
    @Volatile private var previewBusy = false
    override fun onSwipeProgress(xs: FloatArray, ys: FloatArray, count: Int, geometry: KeyGeometry) {
        val e = engine ?: return
        if (previewBusy) return
        previewBusy = true
        val gen = generation.get()
        worker.execute {
            val w = runCatching { e.swipe.decode(xs, ys, count, geometry, limit = 1) { gen != generation.get() } }.getOrNull()?.firstOrNull()
            previewBusy = false
            if (w != null) main.post {
                if (gen != generation.get()) return@post
                val shaped = when (kv.shift) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercaseChar() }; else -> w }
                kv.setSuggestions(listOf("", shaped, ""), 1)
            }
        }
    }

    override fun onSwipe(xs: FloatArray, ys: FloatArray, count: Int, geometry: KeyGeometry) {
        val e = engine ?: return
        val gen = generation.incrementAndGet()
        val caps = kv.shift
        worker.execute {
            val words = mergedSwipe(e, xs, ys, count, geometry) { gen != generation.get() }
            main.post {
                if (gen != generation.get() || words.isEmpty()) return@post
                markEdit()
                val ic = currentInputConnection ?: return@post
                val shaped = words.map { w -> when (caps) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercaseChar() }; else -> w } }
                val before = ic.getTextBeforeCursor(1, 0)?.toString() ?: ""
                if (before.isNotEmpty() && !before[0].isWhitespace() && before[0] !in "([{\"'/@#") ic.commitText(" ", 1)
                ic.commitText(shaped[0], 1)
                swiped = shaped[0]
                if (learnAllowed && prevWord.isNotEmpty()) e.user.learnPair(prevWord, shaped[0])
                prevWord = shaped[0]
                autoSpace = true
                undoCorrection = null
                if (kv.shift == 1) kv.shift = 0
                shown = listOf(shaped.getOrElse(1) { "" }, shaped[0], shaped.getOrElse(2) { "" })
                kv.setSuggestions(shown, 1)
            }
        }
    }

    // ---- cursor, toolbar, language ----
    override fun onCursor(steps: Int) {
        markEdit()
        val ic = currentInputConnection ?: return
        if (word.isNotEmpty()) { ic.finishComposingText(); word.clear(); showToolbar() }
        swiped = null
        undoCorrection = null
        // Set the selection directly (single arrow-key events get dropped by some editors when
        // they arrive fast), moving by whole characters so emoji and accents are never split.
        val pos = selEnd.takeIf { it >= 0 } ?: return
        val n = kotlin.math.abs(steps)
        val target = if (steps < 0) {
            val before = ic.getTextBeforeCursor(n * 8 + 8, 0)?.toString() ?: return
            val bi = java.text.BreakIterator.getCharacterInstance().apply { setText(before) }
            var b = before.length
            repeat(n) { val p = bi.preceding(b); if (p != java.text.BreakIterator.DONE) b = p }
            pos - (before.length - b)
        } else {
            val after = ic.getTextAfterCursor(n * 8 + 8, 0)?.toString() ?: return
            val bi = java.text.BreakIterator.getCharacterInstance().apply { setText(after) }
            var a = 0
            repeat(n) { val p = bi.following(a); if (p != java.text.BreakIterator.DONE) a = p }
            pos + a
        }
        ic.setSelection(target, target)
    }

    override fun onToolbar(action: String) {
        when (action) {
            "clip" -> openPanel(ClipboardPanel(this, prefs, fonts, clips).also { p -> p.onPick = { pasteClip(it) } })
            "emoji" -> openPanel(EmojiPanel(this, prefs, fonts, emojiGroups).also { p ->
                p.onEmoji = { e -> markEdit(); finishWord(correct = false); currentInputConnection?.commitText(e, 1); p.remember(e) }
            })
            "one_hand" -> { prefs.oneHand = if (prefs.oneHand == 0) 1 else 0; kv.computeKeys(); showToolbar(); kv.invalidate() }
            "one_hand_swap" -> { prefs.oneHand = if (prefs.oneHand == 1) 2 else 1; kv.computeKeys(); kv.invalidate() }
            "one_hand_off" -> { prefs.oneHand = 0; kv.computeKeys(); showToolbar(); kv.invalidate() }
            "settings" -> startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "hide" -> requestHideSelf(0)
            "resize" -> { closePanel(); kv.resizeMode = true; showToolbar() }
            "resize_done" -> showToolbar()
            "show_tools" -> showToolbar()
            "mic" -> switchToVoice()
            "edit" -> openPanel(EditPanel(this, prefs, fonts).also { p -> p.onAction = { a -> editAction(p, a) } })
            "more" -> openMore()
        }
    }

    /**
     * MIC: hands over to the installed voice input (e.g. Google Voice Typing). EV-KEYBOARD itself
     * has no microphone or internet access; Android switches back via the voice keyboard's own key.
     */
    private fun switchToVoice() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val voice = imm.enabledInputMethodList.firstOrNull { info ->
            info.packageName != packageName && (0 until info.subtypeCount).any { info.getSubtypeAt(it).mode == "voice" }
        }
        if (voice == null) { kv.flash("NO VOICE INPUT ENABLED  SEE ANDROID KEYBOARD SETTINGS"); return }
        finishWord(correct = false)
        if (android.os.Build.VERSION.SDK_INT >= 28) switchInputMethod(voice.id)
        else @Suppress("DEPRECATION") imm.setInputMethod(window.window!!.attributes.token, voice.id)
    }

    private val emojiGroups by lazy { EmojiPanel.loadTones(this); EmojiPanel.loadGroups(this) }

    /** EDIT panel actions. With SELECT on, the arrows and line keys extend the selection. */
    private fun editAction(p: EditPanel, action: String) {
        markEdit()
        val ic = currentInputConnection ?: return
        if (word.isNotEmpty()) { ic.finishComposingText(); word.clear() }
        fun key(code: Int) {
            val meta = if (p.selecting) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
            val now = android.os.SystemClock.uptimeMillis()
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
        }
        when (action) {
            "left" -> key(KeyEvent.KEYCODE_DPAD_LEFT)
            "right" -> key(KeyEvent.KEYCODE_DPAD_RIGHT)
            "up" -> key(KeyEvent.KEYCODE_DPAD_UP)
            "down" -> key(KeyEvent.KEYCODE_DPAD_DOWN)
            "home" -> key(KeyEvent.KEYCODE_MOVE_HOME)
            "end" -> key(KeyEvent.KEYCODE_MOVE_END)
            "select" -> p.selecting = !p.selecting
            "all" -> ic.performContextMenuAction(android.R.id.selectAll)
            "copy" -> { ic.performContextMenuAction(android.R.id.copy); kv.flash("✓ COPIED") }
            "cut" -> ic.performContextMenuAction(android.R.id.cut)
            "paste" -> ic.performContextMenuAction(android.R.id.paste)
            "undo" -> {
                val now = android.os.SystemClock.uptimeMillis()
                ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
                ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_Z, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
            }
        }
    }

    private fun pasteClip(text: String) {
        markEdit()
        finishWord(correct = false)
        currentInputConnection?.commitText(text, 1)
    }

    private fun openPanel(p: ScrollPanel) {
        closePanel()
        p.palette = kv.palette
        p.onBar = { id ->
            when {
                id == "abc" -> closePanel()
                id == "del" -> delete()
                id == "clear" -> { clips.clear(); p.invalidate() }
                id.startsWith("s") -> (p as? EmojiPanel)?.showSection(id.drop(1).toInt())
            }
        }
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kv.keysHeight).apply { topMargin = kv.stripHeight }
        root.addView(p, lp)
        panel = p
        kv.keysHidden = true
    }

    private fun closePanel() {
        panel?.let { root.removeView(it) }
        panel = null
        if (::kv.isInitialized) kv.keysHidden = false
    }

    private fun switchLanguage() {
        finishWord(correct = false)
        val list = prefs.languages
        val next = list[(list.indexOf(language) + 1) % list.size]
        prefs.currentLanguage = next
        syncSubtype(next)
        loadEngine(next)
        symbolsPage = 0
        kv.layout = lettersLayout()
        engine?.suggester?.geometry = kv.geometry
        updateSpaceLabel()
        updateShift()
    }

    /** Picked "Deutsch (QWERTZ)" / "English (QWERTY)" in Android's input method list. */
    override fun onCurrentInputMethodSubtypeChanged(subtype: android.view.inputmethod.InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(subtype)
        val lang = subtype?.languageTag?.take(2) ?: return
        if (lang !in Prefs.LANGUAGES || lang == language || !::kv.isInitialized) return
        if (lang !in prefs.languages) prefs.languages = Prefs.LANGUAGES.filter { it in prefs.languages || it == lang }
        finishWord(correct = false)
        prefs.currentLanguage = lang
        loadEngine(lang)
        symbolsPage = 0
        kv.layout = lettersLayout()
        engine?.suggester?.geometry = kv.geometry
        updateSpaceLabel()
        updateShift()
    }

    /** Tells Android which of our subtypes is active, so its input method list shows the right one. */
    private fun syncSubtype(lang: String) {
        runCatching {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            val info = imm.enabledInputMethodList.firstOrNull { it.packageName == packageName } ?: return
            val sub = imm.getEnabledInputMethodSubtypeList(info, true).firstOrNull { it.languageTag.startsWith(lang) } ?: return
            if (android.os.Build.VERSION.SDK_INT >= 28) switchInputMethod(info.id, sub)
        }
    }

    override fun onLanguageLongPress() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    // ---- selection and capitalisation ----
    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selEnd = newSelEnd
        if (!::kv.isInitialized) return
        // Cursor moved away from the word being typed (tap elsewhere): finish it unchanged.
        if (word.isNotEmpty() && (candidatesStart == -1 || newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            word.clear()
            currentInputConnection?.finishComposingText()
            showToolbar()
        }
        if (word.isEmpty()) updateShift()
        // The user put the cursor at the end of a written word (tap or drag): show suggestions for
        // it, so a wrong word can be swapped with one tap. Not after this keyboard's own edits.
        if (word.isEmpty() && suggestionsAllowed && newSelStart == newSelEnd && candidatesStart == -1 &&
            android.os.SystemClock.uptimeMillis() - lastOwnEdit > 400 && ::kv.isInitialized && panel == null
        ) {
            val ic = currentInputConnection ?: return
            val after = ic.getTextAfterCursor(1, 0)?.toString() ?: ""
            if (after.isNotEmpty() && after[0].isLetter()) return
            val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: return
            var n = before.length
            while (n > 0 && before[n - 1].isLetter()) n--
            val tail = before.substring(n)
            if (tail.length < 2 || tail.length > 40) return
            markEdit()
            ic.setComposingRegion(newSelEnd - tail.length, newSelEnd)
            word.append(tail)
            wordFromTap = true
            selEnd = newSelEnd
            requestSuggestions()
        }
    }

    private fun updateShift() {
        // Android can report selection changes before the keyboard view exists (field focused,
        // keyboard not shown yet).
        if (!::kv.isInitialized || kv.shift == 2) return
        val ic = currentInputConnection
        val info = currentInputEditorInfo
        val caps = autoCapAllowed && ic != null && info != null && info.inputType != InputType.TYPE_NULL &&
            ic.getCursorCapsMode(info.inputType) != 0
        if (::kv.isInitialized) kv.shift = if (caps && kv.layout.isLetters) 1 else 0
    }

    override fun onEvaluateFullscreenMode() = false

    // ---- inline autofill (Android 11+) ----
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): android.view.inputmethod.InlineSuggestionsRequest? {
        if (android.os.Build.VERSION.SDK_INT < 30 || !prefs.inlineAutofill || !::kv.isInitialized) return null
        return InlineAutofill.request(this, kv.palette, kv.stripHeight)
    }

    override fun onInlineSuggestionsResponse(response: android.view.inputmethod.InlineSuggestionsResponse): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        if (!::kv.isInitialized) return false
        val bar = inlineBar ?: return false
        val row = inlineRow ?: return false
        bar.setBackgroundColor(kv.palette.bg)
        InlineAutofill.show(this, response, row, kv.stripHeight) { n -> bar.visibility = if (n > 0 && word.isEmpty()) View.VISIBLE else View.GONE }
        return true
    }

    /** Typing hides the autofill chips (they come back with the next field). */
    private fun hideInline() { inlineBar?.visibility = View.GONE }
}
