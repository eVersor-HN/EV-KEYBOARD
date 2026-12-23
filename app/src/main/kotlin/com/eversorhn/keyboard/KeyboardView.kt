package com.eversorhn.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.SparseArray
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.eversorhn.keyboard.engine.KeyGeometry
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The whole keyboard surface in one view: the strip on top (suggestions or toolbar) and the keys
 * below. Drawn on a Canvas for low latency; several fingers at once are handled (rollover).
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val prefs: Prefs, private val fonts: Fonts) : View(context) {

    interface Listener {
        fun onKey(key: Key)
        fun onText(text: String)
        fun onSwipe(xs: FloatArray, ys: FloatArray, count: Int, geometry: KeyGeometry)
        fun onCursor(steps: Int)
        fun onDeleteWord()
        fun onSuggestion(index: Int)
        fun onSuggestionLongPress(index: Int)
        fun onToolbar(action: String)
        fun onLanguageLongPress()
        fun onSwipeStart()
        /** While swiping, about every 150 ms: the trace so far, for a live preview. */
        fun onSwipeProgress(xs: FloatArray, ys: FloatArray, count: Int, geometry: KeyGeometry) {}
    }

    var listener: Listener? = null
    var palette = Palette.DARK
        set(v) { field = v; invalidate() }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    // ---- state set by the service ----
    var layout: Layout = Layouts.letters("de", true, false, false)
        set(v) { field = v; requestLayout(); computeKeys(); invalidate() }
    /** 0 off, 1 next letter only, 2 caps lock. */
    var shift = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var enterLabel = "ENTER"
        set(v) { if (field != v) { field = v; invalidate() } }
    var spaceLabel = ""
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Strip content: suggestions (index 0 = left) or empty for the toolbar. [highlight] is the autocorrect pick. */
    var suggestions: List<String> = emptyList()
        private set
    private var highlight = -1
    /** Toolbar entries: action id to label; [activeTools] are drawn in accent. */
    var toolbar: List<Pair<String, String>> = emptyList()
        set(v) { field = v; invalidate() }
    var activeTools: Set<String> = emptySet()
        set(v) { field = v; invalidate() }
    /** When true only the strip is drawn here; a panel (emoji, clipboard) covers the key area. */
    var keysHidden = false
        set(v) { field = v; invalidate() }

    /** Resize mode: dragging anywhere on the keys changes their height; RESET and DONE in the middle. */
    var resizeMode = false
        set(v) { field = v; invalidate() }
    private var resizeStartY = 0f
    private var resizeStartPct = 100
    private var resizeMoved = false
    private val resizeReset = RectF()
    private val resizeDone = RectF()

    /** Short confirmation in the strip ("✓ SAVED  word"), gone after 1.6 s. */
    private var flashText: String? = null
    val flashing get() = flashText != null
    private val clearFlash = Runnable { flashText = null; invalidate() }
    fun flash(message: String) {
        flashText = message
        handler.removeCallbacks(clearFlash)
        handler.postDelayed(clearFlash, 1600)
        invalidate()
    }

    fun setSuggestions(list: List<String>, highlightIndex: Int) {
        suggestions = list
        highlight = highlightIndex
        invalidate()
    }

    // ---- geometry ----
    private val landscape get() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val stripHeight get() = ((if (landscape) 36 else 44) * dp).toInt()
    /** Height of one row at the user's size; in landscape about 60 %, so the text stays visible. */
    private val baseRowHeight get() = (if (landscape) 34 else 54) * dp * prefs.heightPercent / 100f
    /** All layers get the height of the tallest one (the letters), so switching never moves keys. */
    var minRows = 0
        set(v) { if (field != v) { field = v; requestLayout(); computeKeys(); invalidate() } }
    val keysHeight get() = (maxOf(layout.rows.size, minRows) * baseRowHeight + 8 * dp).toInt()
    private val rowHeight get() = (keysHeight - 8 * dp) / layout.rows.size
    private val gap get() = 4 * dp

    private class KeyBox(val key: Key, val rect: RectF, val hit: RectF)
    private var boxes: List<KeyBox> = emptyList()
    private var keysLeft = 0f
    private var keysWidth = 0f
    /** Free area beside the keys in one-hand mode (holds the side/exit buttons). */
    private var sideArea: RectF? = null
    var geometry: KeyGeometry? = null
        private set

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, stripHeight + keysHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = computeKeys()

    fun computeKeys() {
        val w = width.toFloat()
        if (w <= 0f) return
        val oneHand = prefs.oneHand
        keysWidth = if (oneHand == 0) w else w * 0.82f
        keysLeft = if (oneHand == 2) w - keysWidth else 0f
        sideArea = when (oneHand) {
            1 -> RectF(keysWidth, stripHeight.toFloat(), w, stripHeight + keysHeight.toFloat())
            2 -> RectF(0f, stripHeight.toFloat(), keysLeft, stripHeight + keysHeight.toFloat())
            else -> null
        }
        val rh = rowHeight
        val top0 = stripHeight + 4 * dp
        val result = ArrayList<KeyBox>()
        // Width unit: the widest row (in key units) fills the width; shorter rows are centred.
        val unitsMax = layout.rows.maxOf { r -> r.sumOf { it.width.toDouble() } }.toFloat()
        val unit = (keysWidth - gap) / unitsMax
        for ((r, row) in layout.rows.withIndex()) {
            val units = row.sumOf { it.width.toDouble() }.toFloat()
            var x = keysLeft + gap / 2 + (unitsMax - units) * unit / 2
            val top = top0 + r * rh
            for ((i, key) in row.withIndex()) {
                val kw = key.width * unit
                val rect = RectF(x + gap / 2, top + gap / 2, x + kw - gap / 2, top + rh - gap / 2)
                // Hit area: up to the neighbours; the first and last key of a row reach the edge.
                val hit = RectF(
                    if (i == 0) keysLeft else x, top,
                    if (i == row.lastIndex) keysLeft + keysWidth else x + kw, top + rh,
                )
                result += KeyBox(key, rect, hit)
                x += kw
            }
        }
        boxes = result
        val centers = HashMap<Char, FloatArray>()
        for (b in result) if (b.key.isLetter) centers[b.key.code.toChar()] = floatArrayOf(b.rect.centerX(), b.rect.centerY())
        geometry = if (layout.isLetters) KeyGeometry(centers, unit) else null
    }

    private fun keyAt(x: Float, y: Float): KeyBox? {
        if (y < stripHeight) return null
        boxes.firstOrNull { it.hit.contains(x, y) }?.let { return it }
        if (sideArea?.contains(x, y) == true) return null
        return boxes.minByOrNull { hypot(it.rect.centerX() - x, it.rect.centerY() - y) }
    }

    // ---- touch ----
    private enum class Mode { TAP, LONG, SWIPE, CURSOR, DELETE_SWIPE, STRIP, SIDE, DONE }

    private inner class Pointer(val box: KeyBox?, val downX: Float, val downY: Float) {
        var mode = if (box == null) Mode.STRIP else Mode.TAP
        var lastX = downX
        var cursorAcc = 0f
        var popup: List<String> = emptyList()
        var popupRect = RectF()
        var popupSel = 0
        val xs = FloatArray(MAX_TRACE)
        val ys = FloatArray(MAX_TRACE)
        var n = 0
    }

    private val pointers = SparseArray<Pointer>()
    private var lastPreview = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var pressed: KeyBox? = null
    private var preview: KeyBox? = null
    private var trail: Pointer? = null
    private var longPressFor: Pointer? = null
    private var repeatFor: Pointer? = null

    private val longPress = Runnable {
        val p = longPressFor ?: return@Runnable
        val box = p.box ?: return@Runnable
        if (p.mode != Mode.TAP) return@Runnable
        when {
            box.key.code == Code.LANGUAGE || box.key.code == Code.SPACE && !prefs.spaceCursor -> {
                p.mode = Mode.DONE; listener?.onLanguageLongPress()
            }
            box.key.popup.isNotEmpty() -> {
                p.mode = Mode.LONG
                p.popup = box.key.popup.map { if (shift > 0) it.uppercase() else it }
                val cw = box.rect.width().coerceAtMost(48 * dp).coerceAtLeast(36 * dp)
                val pw = cw * p.popup.size
                var left = box.rect.centerX() - cw / 2
                left = left.coerceIn(0f, max(0f, width - pw))
                val top = max(0f, box.rect.top - rowHeight * 1.1f)
                p.popupRect = RectF(left, top, left + pw, top + rowHeight)
                p.popupSel = ((box.rect.centerX() - left) / cw).toInt().coerceIn(0, p.popup.lastIndex)
                preview = null
                invalidate()
            }
        }
    }

    private var stripPressFor: Pointer? = null
    private val stripLongPress = Runnable {
        val p = stripPressFor ?: return@Runnable
        if (p.mode != Mode.STRIP) return@Runnable
        val slot = suggestionSlotAt(p.downX)
        if (slot >= 0 && slot < suggestions.size && suggestions[slot].isNotEmpty()) {
            p.mode = Mode.DONE
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener?.onSuggestionLongPress(slot)
        }
    }

    private val repeat = object : Runnable {
        override fun run() {
            val p = repeatFor ?: return
            if (p.mode != Mode.TAP) return
            p.box?.let { listener?.onKey(it.key) }
            handler.postDelayed(this, 50)
        }
    }

    private fun resizeTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { resizeStartY = e.rawY; resizeStartPct = prefs.heightPercent; resizeMoved = false }
            MotionEvent.ACTION_MOVE -> {
                val dy = resizeStartY - e.rawY
                if (abs(dy) > 8 * dp) resizeMoved = true
                if (resizeMoved) {
                    // Raw coordinates: the view itself grows and moves while it is dragged.
                    val pct = (resizeStartPct + dy / (maxOf(layout.rows.size, minRows) * (if (landscape) 34 else 54) * dp) * 100).toInt().coerceIn(70, 140)
                    if (pct != prefs.heightPercent) { prefs.heightPercent = pct; feedback(light = true) }
                }
            }
            MotionEvent.ACTION_UP -> if (!resizeMoved) {
                when {
                    resizeReset.contains(e.x, e.y) -> { feedback(); prefs.heightPercent = 100 }
                    resizeDone.contains(e.x, e.y) || e.y < stripHeight -> { feedback(); resizeMode = false; listener?.onToolbar("resize_done") }
                }
            }
        }
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (resizeMode) return resizeTouch(e)
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // Rollover: a new finger commits the key the previous finger is still holding.
                for (i in 0 until pointers.size()) {
                    val other = pointers.valueAt(i)
                    if (other.mode == Mode.TAP && other.box != null && other.box.key.code != Code.DELETE && other.box.key.code != Code.SHIFT) {
                        commitTap(other)
                        other.mode = Mode.DONE
                    }
                }
                val x = e.getX(idx)
                val y = e.getY(idx)
                val sideHit = sideArea?.contains(x, y) == true
                val box = if (sideHit) null else keyAt(x, y)
                val p = Pointer(box, x, y)
                if (sideHit) p.mode = Mode.SIDE
                if (keysHidden && y >= stripHeight) return true
                pointers.put(e.getPointerId(idx), p)
                if (box == null && !sideHit && y < stripHeight && suggestions.isNotEmpty()) {
                    stripPressFor = p
                    handler.removeCallbacks(stripLongPress)
                    handler.postDelayed(stripLongPress, 500)
                }
                if (box != null) {
                    feedback()
                    pressed = box
                    if (prefs.keyPreview && !box.key.isSpecial && box.key.code != Code.SPACE) preview = box
                    longPressFor = p
                    handler.removeCallbacks(longPress)
                    val lpDelay = if (box.key.code == Code.SPACE) 600L else prefs.longPressMs.toLong()
                    handler.postDelayed(longPress, lpDelay)
                    if (box.key.code == Code.DELETE) {
                        listener?.onKey(box.key)
                        p.mode = Mode.TAP
                        repeatFor = p
                        handler.removeCallbacks(repeat)
                        handler.postDelayed(repeat, 400)
                    }
                    p.xs[0] = x; p.ys[0] = y; p.n = 1
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) {
                    val p = pointers.get(e.getPointerId(i)) ?: continue
                    val x = e.getX(i)
                    val y = e.getY(i)
                    onMove(p, x, y, e, i)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(idx)
                val p = pointers.get(id)
                pointers.remove(id)
                if (p != null) onUp(p, e.getX(idx), e.getY(idx))
                if (pointers.size() == 0) { pressed = null; preview = null }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                pointers.clear(); pressed = null; preview = null; trail = null
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeat)
                invalidate()
            }
        }
        return true
    }

    private fun onMove(p: Pointer, x: Float, y: Float, e: MotionEvent, i: Int) {
        val box = p.box ?: return
        val kw = geometry?.keyWidth ?: (width / 10f)
        when (p.mode) {
            Mode.TAP -> {
                val dx = x - p.downX
                val dy = y - p.downY
                val dist = hypot(dx, dy)
                when {
                    box.key.code == Code.SPACE && prefs.spaceCursor && abs(dx) > kw * 0.6f -> {
                        p.mode = Mode.CURSOR; p.lastX = p.downX; cancelTimers(); preview = null
                    }
                    box.key.code == Code.DELETE && dx < -kw * 1.2f -> {
                        p.mode = Mode.DELETE_SWIPE; cancelTimers()
                    }
                    box.key.isLetter && prefs.swipeTyping && layout.isLetters && pointers.size() == 1 && dist > kw * 0.55f -> {
                        p.mode = Mode.SWIPE; cancelTimers(); preview = null; pressed = null; trail = p
                        listener?.onSwipeStart()
                        addPoints(p, e, i)
                    }
                    !box.hit.contains(x, y) && dist > kw * 0.9f && box.key.popup.isEmpty() -> {
                        // Slid far off a key: the tap is abandoned only for special keys (no accidental ENTER).
                        if (box.key.isSpecial && box.key.code != Code.DELETE) { p.mode = Mode.DONE; cancelTimers(); pressed = null; invalidate() }
                    }
                }
            }
            Mode.SWIPE -> {
                addPoints(p, e, i)
                invalidate()
                val now = android.os.SystemClock.uptimeMillis()
                val g = geometry
                if (g != null && now - lastPreview > 150 && p.n >= 4) {
                    lastPreview = now
                    listener?.onSwipeProgress(p.xs.copyOf(p.n), p.ys.copyOf(p.n), p.n, g)
                }
            }
            Mode.CURSOR -> {
                p.cursorAcc += x - p.lastX
                p.lastX = x
                val step = kw * 0.4f
                val steps = (p.cursorAcc / step).toInt()
                if (steps != 0) { p.cursorAcc -= steps * step; listener?.onCursor(steps); feedback(light = true) }
            }
            Mode.LONG -> {
                val cw = p.popupRect.width() / p.popup.size
                val sel = ((x - p.popupRect.left) / cw).toInt().coerceIn(0, p.popup.lastIndex)
                if (sel != p.popupSel) { p.popupSel = sel; invalidate() }
            }
            else -> {}
        }
    }

    private fun addPoints(p: Pointer, e: MotionEvent, i: Int) {
        for (h in 0 until e.historySize) add(p, e.getHistoricalX(i, h), e.getHistoricalY(i, h))
        add(p, e.getX(i), e.getY(i))
    }

    private fun add(p: Pointer, x: Float, y: Float) {
        if (p.n >= MAX_TRACE) return
        p.xs[p.n] = x; p.ys[p.n] = y; p.n++
    }

    private fun onUp(p: Pointer, x: Float, y: Float) {
        if (longPressFor === p) { handler.removeCallbacks(longPress); longPressFor = null }
        if (repeatFor === p) { handler.removeCallbacks(repeat); repeatFor = null }
        if (stripPressFor === p) { handler.removeCallbacks(stripLongPress); stripPressFor = null }
        when (p.mode) {
            Mode.TAP -> if (p.box?.key?.code != Code.DELETE) commitTap(p)
            Mode.LONG -> listener?.onText(p.popup[p.popupSel])
            Mode.SWIPE -> {
                trail = null
                val g = geometry
                if (g != null && p.n >= 2) listener?.onSwipe(p.xs.copyOf(p.n), p.ys.copyOf(p.n), p.n, g)
            }
            Mode.DELETE_SWIPE -> listener?.onDeleteWord()
            Mode.STRIP -> stripTap(p.downX, x, y, long = false)
            Mode.SIDE -> sideTap(x, y)
            else -> {}
        }
    }

    private fun commitTap(p: Pointer) { p.box?.let { listener?.onKey(it.key) } }

    private fun cancelTimers() { handler.removeCallbacks(longPress); handler.removeCallbacks(repeat) }

    private val vibrator = context.getSystemService(android.os.Vibrator::class.java)

    private fun feedback(light: Boolean = false) {
        val level = prefs.vibration
        if (level > 0) {
            // Own short pulse: works even where the system's touch vibration is switched off.
            val ms = longArrayOf(0, 8, 12, 18)[level]
            val amp = intArrayOf(0, 60, 130, 255)[level]
            runCatching { vibrator?.vibrate(android.os.VibrationEffect.createOneShot(if (light) 5 else ms, if (light) amp / 2 + 1 else amp)) }
        }
        if (prefs.sound && !light) audio.playSoundEffect(android.media.AudioManager.FX_KEYPRESS_STANDARD, 0.4f)
    }

    // ---- strip ----
    /** With suggestions the strip is: [⋯ tools] [3 suggestions] [▾ more]. */
    private val sideButton get() = 44 * dp

    private fun suggestionSlotAt(x: Float): Int {
        if (x < sideButton || x > width - sideButton) return -1
        val w = (width - 2 * sideButton) / 3f
        return ((x - sideButton) / w).toInt().coerceIn(0, 2)
    }

    private fun stripTap(downX: Float, x: Float, y: Float, long: Boolean) {
        if (y > stripHeight + 8 * dp || abs(x - downX) > 40 * dp) return
        if (suggestions.isNotEmpty()) {
            when {
                x < sideButton -> { feedback(); listener?.onToolbar("show_tools") }
                x > width - sideButton -> { feedback(); listener?.onToolbar("more") }
                else -> {
                    val slot = suggestionSlotAt(x)
                    if (slot in suggestions.indices && suggestions[slot].isNotEmpty()) { feedback(); listener?.onSuggestion(slot) }
                }
            }
        } else if (toolbar.isNotEmpty()) {
            val slot = (x / (width.toFloat() / toolbar.size)).toInt().coerceIn(0, toolbar.lastIndex)
            feedback(); listener?.onToolbar(toolbar[slot].first)
        }
    }

    private fun sideTap(x: Float, y: Float) {
        val a = sideArea ?: return
        feedback()
        listener?.onToolbar(if (y < a.centerY()) "one_hand_swap" else "one_hand_off")
    }

    // ---- drawing ----
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val pal = palette
        c.drawColor(pal.bg)
        drawStrip(c, pal)
        if (keysHidden) return
        for (b in boxes) drawKey(c, pal, b)
        sideArea?.let { drawSide(c, pal, it) }
        preview?.let { drawPreview(c, pal, it) }
        for (i in 0 until pointers.size()) { val p = pointers.valueAt(i); if (p.mode == Mode.LONG) drawPopup(c, pal, p) }
        trail?.let { drawTrail(c, pal, it) }
        if (resizeMode) drawResize(c, pal)
    }

    private fun drawResize(c: Canvas, pal: Palette) {
        val top = stripHeight.toFloat()
        fill.color = (pal.bg and 0x00FFFFFF) or 0xD9000000.toInt()
        c.drawRect(0f, top, width.toFloat(), height.toFloat(), fill)
        // Handle on the top edge.
        fill.color = pal.accent
        c.drawRect(width / 2f - 28 * dp, top + 6 * dp, width / 2f + 28 * dp, top + 9 * dp, fill)
        text.typeface = fonts.mono
        text.textSize = 11 * sp
        text.letterSpacing = 0.12f
        text.color = pal.text
        val cy = top + (height - top) / 2
        c.drawText("DRAG UP OR DOWN  ${prefs.heightPercent} %", width / 2f, cy - 30 * dp, text)
        val bw = 120 * dp
        val bh = 44 * dp
        resizeReset.set(width / 2f - bw - 6 * dp, cy - bh / 2 + 6 * dp, width / 2f - 6 * dp, cy + bh / 2 + 6 * dp)
        resizeDone.set(width / 2f + 6 * dp, cy - bh / 2 + 6 * dp, width / 2f + bw + 6 * dp, cy + bh / 2 + 6 * dp)
        stroke.color = pal.line
        c.drawRect(resizeReset, stroke)
        fill.color = pal.accent
        c.drawRect(resizeDone, fill)
        text.color = pal.text
        c.drawText("RESET", resizeReset.centerX(), resizeReset.centerY() + text.textSize * 0.35f, text)
        text.color = pal.onAccent
        c.drawText("DONE", resizeDone.centerX(), resizeDone.centerY() + text.textSize * 0.35f, text)
        text.letterSpacing = 0f
    }

    private fun drawStrip(c: Canvas, pal: Palette) {
        val h = stripHeight.toFloat()
        stroke.color = pal.line
        c.drawLine(0f, h - 0.5f, width.toFloat(), h - 0.5f, stroke)
        val flash = flashText
        if (flash != null) {
            text.typeface = fonts.mono
            text.textSize = 11 * sp
            text.letterSpacing = 0.12f
            text.color = pal.text
            c.drawText(ellipsize(flash, width - 24 * dp), width / 2f, h / 2 + text.textSize * 0.35f, text)
            text.letterSpacing = 0f
        } else if (suggestions.isNotEmpty()) {
            val sb = sideButton
            val w = (width - 2 * sb) / 3f
            text.typeface = fonts.mono
            text.textSize = 14 * sp
            text.color = pal.muted
            c.drawText("⋯", sb / 2, h / 2 + text.textSize * 0.35f, text)
            // "More" chevron, drawn (the mono font has no arrow glyph).
            stroke.color = pal.muted
            stroke.strokeWidth = 1.5f * dp
            val cx = width - sb / 2
            c.drawLine(cx - 6 * dp, h / 2 - 3 * dp, cx, h / 2 + 3 * dp, stroke)
            c.drawLine(cx, h / 2 + 3 * dp, cx + 6 * dp, h / 2 - 3 * dp, stroke)
            stroke.strokeWidth = 1f
            stroke.color = pal.line
            for (i in 0 until 3) {
                val left = sb + i * w
                if (i > 0) c.drawLine(left, h * 0.25f, left, h * 0.75f, stroke)
                val s = suggestions.getOrNull(i) ?: continue
                text.typeface = fonts.sans
                text.textSize = 16 * sp
                text.color = if (i == highlight) pal.text else pal.muted
                if (i == highlight) {
                    fill.color = pal.accent
                    c.drawRect(left + w * 0.3f, h - 3 * dp, left + w - w * 0.3f, h - 1 * dp, fill)
                }
                c.drawText(ellipsize(s, w - 12 * dp), left + w / 2, h / 2 + text.textSize * 0.35f, text)
            }
        } else if (toolbar.isNotEmpty()) {
            val w = width.toFloat() / toolbar.size
            text.typeface = fonts.mono
            text.textSize = 11 * sp
            text.letterSpacing = 0.12f
            // Narrow screens: shrink all labels together until the longest fits its slot.
            val longest = toolbar.maxOf { text.measureText(it.second) }
            if (longest > w - 8 * dp) text.textSize *= (w - 8 * dp) / longest
            for ((i, t) in toolbar.withIndex()) {
                text.color = if (t.first in activeTools) pal.accent else pal.muted
                c.drawText(t.second, i * w + w / 2, h / 2 + text.textSize * 0.35f, text)
            }
            text.letterSpacing = 0f
        }
    }

    private fun ellipsize(s: String, max: Float): String {
        if (text.measureText(s) <= max) return s
        var t = s
        while (t.length > 1 && text.measureText("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }

    private fun drawKey(c: Canvas, pal: Palette, b: KeyBox) {
        val k = b.key
        val isPressed = pressed === b
        val shiftOn = k.code == Code.SHIFT && shift > 0
        fill.color = when {
            shiftOn -> pal.accent
            isPressed -> pal.surfacePressed
            k.isSpecial || k.code == Code.ENTER -> pal.bg
            else -> pal.surface
        }
        c.drawRect(b.rect, fill)
        stroke.color = if (k.code == Code.ENTER) pal.accent else pal.line
        c.drawRect(b.rect, stroke)
        if (k.code == Code.SHIFT && shift == 2) {
            // Caps lock: a bar under the label.
            fill.color = pal.onAccent
            c.drawRect(b.rect.centerX() - 8 * dp, b.rect.bottom - 7 * dp, b.rect.centerX() + 8 * dp, b.rect.bottom - 5 * dp, fill)
        }
        val label = when (k.code) {
            Code.ENTER -> enterLabel
            Code.SPACE -> spaceLabel
            else -> if (k.isLetter && shift > 0) k.label.uppercase() else k.label
        }
        val special = k.isSpecial || k.code == Code.SPACE || k.code == Code.ENTER
        text.typeface = if (special) fonts.mono else fonts.sans
        text.textSize = if (special) 11 * sp else if (label.length > 1) 16 * sp else 22 * sp
        text.letterSpacing = if (special) 0.12f else 0f
        text.color = when {
            shiftOn -> pal.onAccent
            k.code == Code.SPACE -> pal.muted
            k.code == Code.ENTER -> pal.accent
            special -> pal.muted
            else -> pal.text
        }
        c.drawText(label, b.rect.centerX(), b.rect.centerY() + text.textSize * 0.35f, text)
        text.letterSpacing = 0f
        if (k.hint.isNotEmpty() && !special) {
            text.typeface = fonts.mono
            text.textSize = 9 * sp
            text.color = pal.muted
            c.drawText(k.hint, b.rect.right - 7 * dp, b.rect.top + 11 * dp, text)
        } else if (k.popup.isNotEmpty() && !special) {
            // More characters on long press: a small dot in the corner.
            fill.color = pal.muted
            c.drawRect(b.rect.right - 7 * dp, b.rect.top + 5 * dp, b.rect.right - 5 * dp, b.rect.top + 7 * dp, fill)
        }
    }

    private fun drawPreview(c: Canvas, pal: Palette, b: KeyBox) {
        val w = max(b.rect.width() * 1.25f, 44 * dp)
        val h = rowHeight * 1.15f
        val left = (b.rect.centerX() - w / 2).coerceIn(0f, width - w)
        val bottom = b.rect.top - 2 * dp
        val r = RectF(left, max(0f, bottom - h), left + w, bottom)
        drawPanel(c, pal, r)
        text.typeface = fonts.sans
        text.textSize = 28 * sp
        text.color = pal.text
        val label = if (b.key.isLetter && shift > 0) b.key.label.uppercase() else b.key.label
        c.drawText(label, r.centerX(), r.centerY() + text.textSize * 0.35f, text)
    }

    private fun drawPopup(c: Canvas, pal: Palette, p: Pointer) {
        val r = p.popupRect
        drawPanel(c, pal, r)
        val cw = r.width() / p.popup.size
        for ((i, s) in p.popup.withIndex()) {
            val cell = RectF(r.left + i * cw, r.top, r.left + (i + 1) * cw, r.bottom)
            if (i == p.popupSel) { fill.color = pal.accent; c.drawRect(cell, fill) }
            text.typeface = fonts.sans
            text.textSize = 20 * sp
            text.color = if (i == p.popupSel) pal.onAccent else pal.text
            c.drawText(s, cell.centerX(), cell.centerY() + text.textSize * 0.35f, text)
        }
    }

    /** Panel with the standard's cut corner (top right, 10 dp). */
    private fun drawPanel(c: Canvas, pal: Palette, r: RectF) {
        val cut = 10 * dp
        path.reset()
        path.moveTo(r.left, r.top); path.lineTo(r.right - cut, r.top); path.lineTo(r.right, r.top + cut)
        path.lineTo(r.right, r.bottom); path.lineTo(r.left, r.bottom); path.close()
        fill.color = pal.surface
        c.drawPath(path, fill)
        stroke.color = pal.line
        c.drawPath(path, stroke)
    }

    private fun drawTrail(c: Canvas, pal: Palette, p: Pointer) {
        if (p.n < 2) return
        trailPaint.color = pal.accent
        trailPaint.strokeWidth = 3 * dp
        path.reset()
        val from = max(0, p.n - 120)
        path.moveTo(p.xs[from], p.ys[from])
        for (i in from + 1 until p.n) path.lineTo(p.xs[i], p.ys[i])
        c.drawPath(path, trailPaint)
    }

    private fun drawSide(c: Canvas, pal: Palette, a: RectF) {
        text.typeface = fonts.mono
        text.textSize = 11 * sp
        text.color = pal.muted
        text.letterSpacing = 0.12f
        val swap = if (prefs.oneHand == 1) "▶" else "◀"
        c.drawText(swap, a.centerX(), a.top + a.height() * 0.25f + text.textSize * 0.35f, text)
        c.drawText("FULL", a.centerX(), a.top + a.height() * 0.75f + text.textSize * 0.35f, text)
        text.letterSpacing = 0f
        stroke.color = pal.line
        c.drawLine(a.left + 8 * dp, a.centerY(), a.right - 8 * dp, a.centerY(), stroke)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelTimers()
    }

    companion object {
        const val MAX_TRACE = 2000
    }
}
