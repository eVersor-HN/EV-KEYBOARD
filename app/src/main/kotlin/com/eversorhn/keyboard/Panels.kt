package com.eversorhn.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.max

/**
 * Base for the panels that replace the key area: a scrolling content area above a bar of
 * equally wide buttons. Subclasses draw content and handle taps on it.
 */
@SuppressLint("ViewConstructor")
abstract class ScrollPanel(context: Context, protected val prefs: Prefs, protected val fonts: Fonts) : View(context) {
    var palette = Palette.DARK
        set(v) { field = v; invalidate() }
    var onBar: (String) -> Unit = {}

    protected val dp = resources.displayMetrics.density
    protected val sp = resources.displayMetrics.scaledDensity
    protected val barHeight get() = 44 * dp
    protected val contentHeight get() = height - barHeight
    protected abstract val bar: List<Pair<String, String>>
    protected open val activeBar: String? = null
    protected abstract val contentLength: Float
    protected var scrollPos = 0f
    private val scroller = OverScroller(context)
    private var velocity: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var longPressed = false
    private val handler = Handler(Looper.getMainLooper())
    private val longPress = Runnable { if (!dragging && downY < contentHeight) { longPressed = true; onContentLongPress(downX, downY + scrollPos) } }

    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    protected val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    protected abstract fun drawContent(c: Canvas)
    protected abstract fun onContentTap(x: Float, y: Float)
    protected open fun onContentLongPress(x: Float, y: Float) {}

    fun scrollToPos(y: Float) { scroller.forceFinished(true); scrollPos = clamp(y); invalidate() }
    private fun clamp(y: Float) = y.coerceIn(0f, max(0f, contentLength - contentHeight))

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { scrollPos = clamp(scroller.currY.toFloat()); postInvalidateOnAnimation() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                downX = e.x; downY = e.y; lastY = e.y; dragging = false; longPressed = false
                velocity = VelocityTracker.obtain().also { it.addMovement(e) }
                handler.postDelayed(longPress, 450)
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                if (!dragging && abs(e.y - downY) > 8 * dp && downY < contentHeight) { dragging = true; handler.removeCallbacks(longPress) }
                if (dragging) { scrollPos = clamp(scrollPos - (e.y - lastY)); invalidate() }
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                velocity?.let { v ->
                    v.addMovement(e); v.computeCurrentVelocity(1000)
                    if (dragging) {
                        scroller.fling(0, scrollPos.toInt(), 0, -v.yVelocity.toInt(), 0, 0, 0, max(0f, contentLength - contentHeight).toInt())
                        postInvalidateOnAnimation()
                    }
                    v.recycle()
                }
                velocity = null
                if (!dragging && !longPressed) {
                    if (e.y >= contentHeight) {
                        val slot = (e.x / (width.toFloat() / bar.size)).toInt().coerceIn(0, bar.lastIndex)
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onBar(bar[slot].first)
                    } else {
                        if (prefs.haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onContentTap(e.x, e.y + scrollPos)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> { handler.removeCallbacks(longPress); velocity?.recycle(); velocity = null }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(palette.bg)
        c.save()
        c.clipRect(0f, 0f, width.toFloat(), contentHeight)
        c.translate(0f, -scrollPos)
        drawContent(c)
        c.restore()
        // Bar.
        stroke.color = palette.line
        c.drawLine(0f, contentHeight, width.toFloat(), contentHeight, stroke)
        val w = width.toFloat() / bar.size
        text.typeface = fonts.mono
        text.textSize = 10 * sp
        text.letterSpacing = 0.12f
        for ((i, b) in bar.withIndex()) {
            text.color = if (b.first == activeBar) palette.accent else palette.muted
            c.drawText(b.second, i * w + w / 2, contentHeight + barHeight / 2 + text.textSize * 0.35f, text)
            if (b.first == activeBar) { fill.color = palette.accent; c.drawRect(i * w + w * 0.25f, height - 3 * dp, (i + 1) * w - w * 0.25f, height - 1 * dp, fill) }
        }
        text.letterSpacing = 0f
    }
}

/** Emoji by Unicode group, recently used first. Emoji the system font can't draw are left out. */
@SuppressLint("ViewConstructor")
class EmojiPanel(context: Context, prefs: Prefs, fonts: Fonts, groups: List<Pair<String, List<String>>>) : ScrollPanel(context, prefs, fonts) {
    var onEmoji: (String) -> Unit = {}

    private val sections: List<Pair<String, List<String>>>
    private val columns = 8
    private val cell get() = width.toFloat() / columns
    private val headerH get() = 26 * dp

    init {
        val probe = Paint()
        sections = listOf("RECENT" to recents()) + groups.map { (name, list) -> name to list.filter { probe.hasGlyph(it) } }
    }

    private fun recents(): List<String> = (prefs.sp.getString("emoji_recent", "") ?: "").split(" ").filter { it.isNotEmpty() }

    fun remember(emoji: String) {
        val list = (listOf(emoji) + recents().filter { it != emoji }).take(columns * 3)
        prefs.sp.edit().putString("emoji_recent", list.joinToString(" ")).apply()
    }

    private val sectionTop = ArrayList<Float>()
    override val contentLength: Float
        get() {
            sectionTop.clear()
            var y = 0f
            for ((_, list) in sections) {
                sectionTop += y
                y += headerH + ((list.size + columns - 1) / columns).coerceAtLeast(1) * cell
            }
            return y
        }

    override val bar = listOf(
        "abc" to "ABC", "s0" to "REC", "s1" to "SMI", "s2" to "PPL", "s3" to "NAT", "s4" to "FOOD",
        "s5" to "TRVL", "s6" to "ACT", "s7" to "OBJ", "s8" to "SYM", "s9" to "FLAG", "del" to "DEL",
    )
    override val activeBar: String?
        get() {
            contentLength
            val i = sectionTop.indexOfLast { it <= scrollPos + 1f }.coerceAtLeast(0)
            return "s$i"
        }

    fun showSection(i: Int) { contentLength; scrollToPos(sectionTop.getOrElse(i) { 0f }) }

    override fun drawContent(c: Canvas) {
        contentLength
        for ((s, pair) in sections.withIndex()) {
            val (name, list) = pair
            val top = sectionTop[s]
            if (top > scrollPos + contentHeight || top + headerH + (list.size / columns + 1) * cell < scrollPos) continue
            text.typeface = fonts.mono
            text.textSize = 10 * sp
            text.letterSpacing = 0.12f
            text.color = palette.muted
            text.textAlign = Paint.Align.LEFT
            c.drawText(if (list.isEmpty() && s == 0) "$name  EMPTY" else name, 12 * dp, top + headerH * 0.7f, text)
            text.textAlign = Paint.Align.CENTER
            text.letterSpacing = 0f
            text.typeface = null
            text.textSize = 26 * sp
            text.color = palette.text
            for ((i, e) in list.withIndex()) {
                val cx = (i % columns) * cell + cell / 2
                val cy = top + headerH + (i / columns) * cell + cell / 2
                if (cy + cell < scrollPos || cy - cell > scrollPos + contentHeight) continue
                c.drawText(e, cx, cy + text.textSize * 0.35f, text)
            }
        }
        drawTones(c)
    }

    /** Emoji at a content position, with the centre of its cell. */
    private fun emojiAt(x: Float, y: Float): Triple<String, Float, Float>? {
        contentLength
        val s = sectionTop.indexOfLast { it <= y }
        if (s < 0) return null
        val local = y - sectionTop[s] - headerH
        if (local < 0) return null
        val row = (local / cell).toInt()
        val col = (x / cell).toInt().coerceIn(0, columns - 1)
        val e = sections[s].second.getOrNull(row * columns + col) ?: return null
        return Triple(e, col * cell + cell / 2, sectionTop[s] + headerH + row * cell + cell / 2)
    }

    // Skin tones: long press shows the base emoji and its five variants above it.
    private var toneOptions: List<String> = emptyList()
    private val toneRect = android.graphics.RectF()

    override fun onContentTap(x: Float, y: Float) {
        if (toneOptions.isNotEmpty()) {
            if (toneRect.contains(x, y)) {
                val i = ((x - toneRect.left) / (toneRect.width() / toneOptions.size)).toInt().coerceIn(0, toneOptions.lastIndex)
                onEmoji(toneOptions[i])
            }
            toneOptions = emptyList(); invalidate(); return
        }
        emojiAt(x, y)?.let { onEmoji(it.first) }
    }

    override fun onContentLongPress(x: Float, y: Float) {
        val (e, cx, cy) = emojiAt(x, y) ?: return
        val tones = TONES[e.replace("\uFE0F", "")] ?: return
        toneOptions = listOf(e) + tones
        val w = cell * toneOptions.size
        val left = (cx - w / 2).coerceIn(0f, width - w)
        val top = (cy - cell * 1.5f).coerceAtLeast(scrollPos)
        toneRect.set(left, top, left + w, top + cell)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun drawTones(c: Canvas) {
        if (toneOptions.isEmpty()) return
        fill.color = palette.surface
        c.drawRect(toneRect, fill)
        stroke.color = palette.accent
        c.drawRect(toneRect, stroke)
        text.typeface = null
        text.textSize = 26 * sp
        val w = toneRect.width() / toneOptions.size
        for ((i, e) in toneOptions.withIndex()) c.drawText(e, toneRect.left + i * w + w / 2, toneRect.centerY() + text.textSize * 0.35f, text)
    }

    companion object {
        /** Base emoji (without FE0F) → its five skin-tone variants; filled by [loadTones]. */
        var TONES: Map<String, List<String>> = emptyMap()

        fun loadTones(context: Context) {
            if (TONES.isNotEmpty()) return
            val m = HashMap<String, List<String>>()
            runCatching {
                context.assets.open("emoji_tones.txt").bufferedReader().useLines { lines ->
                    for (l in lines) { val p = l.split(' '); if (p.size == 6) m[p[0]] = p.drop(1) }
                }
            }
            TONES = m
        }

        fun loadGroups(context: Context): List<Pair<String, List<String>>> {
            val out = ArrayList<Pair<String, List<String>>>()
            context.assets.open("emoji.txt").bufferedReader().useLines { lines ->
                var name = ""
                for (l in lines) if (l.startsWith("#")) name = l.substring(1) else out += name to l.split(" ").filter { it.isNotEmpty() }
            }
            return out
        }
    }
}

/** Clipboard history: tap inserts, long press pins or unpins. Pinned entries survive CLEAR. */
@SuppressLint("ViewConstructor")
class ClipboardPanel(context: Context, prefs: Prefs, fonts: Fonts, private val history: ClipHistory) : ScrollPanel(context, prefs, fonts) {
    var onPick: (String) -> Unit = {}
    private val rowH get() = 52 * dp

    override val contentLength get() = max(1, history.items.size) * rowH
    override val bar = listOf("abc" to "ABC", "clear" to "CLEAR", "del" to "DEL")

    override fun drawContent(c: Canvas) {
        val items = history.items
        text.textAlign = Paint.Align.LEFT
        if (items.isEmpty()) {
            text.typeface = fonts.mono; text.textSize = 11 * sp; text.color = palette.muted; text.letterSpacing = 0.12f
            c.drawText(if (prefs.clipboardHistory) "EMPTY  COPIED TEXT APPEARS HERE" else "CLIPBOARD HISTORY IS OFF  SEE SETTINGS", 16 * dp, rowH / 2 + 4 * dp, text)
            text.letterSpacing = 0f
        }
        for ((i, item) in items.withIndex()) {
            val top = i * rowH
            stroke.color = palette.line
            c.drawLine(0f, top + rowH, width.toFloat(), top + rowH, stroke)
            if (item.pinned) { fill.color = palette.accent; c.drawRect(0f, top + 8 * dp, 2 * dp, top + rowH - 8 * dp, fill) }
            text.typeface = fonts.sans; text.textSize = 15 * sp; text.color = palette.text
            val one = item.text.replace('\n', ' ').trim()
            var shown = one
            val maxW = width - 32 * dp
            if (text.measureText(shown) > maxW) { while (shown.length > 1 && text.measureText("$shown…") > maxW) shown = shown.dropLast(1); shown += "…" }
            c.drawText(shown, 16 * dp, top + rowH / 2 + 5 * dp, text)
        }
        text.textAlign = Paint.Align.CENTER
    }

    override fun onContentTap(x: Float, y: Float) {
        history.items.getOrNull((y / rowH).toInt())?.let { onPick(it.text) }
    }

    override fun onContentLongPress(x: Float, y: Float) {
        history.items.getOrNull((y / rowH).toInt())?.let { history.togglePin(it); performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); invalidate() }
    }
}

/** All suggestions for the word being typed (up to 40), three per row; tap one to take it. */
@SuppressLint("ViewConstructor")
class SuggestionPanel(context: Context, prefs: Prefs, fonts: Fonts, private val words: List<String>) : ScrollPanel(context, prefs, fonts) {
    var onPick: (String) -> Unit = {}
    private val columns = 3
    private val rowH get() = 52 * dp

    override val contentLength get() = max(1, (words.size + columns - 1) / columns) * rowH
    override val bar = listOf("abc" to "ABC", "del" to "DEL")

    override fun drawContent(c: Canvas) {
        val w = width.toFloat() / columns
        text.typeface = fonts.sans
        text.textSize = 16 * sp
        for ((i, word) in words.withIndex()) {
            val col = i % columns
            val top = (i / columns) * rowH
            stroke.color = palette.line
            c.drawLine(0f, top + rowH, width.toFloat(), top + rowH, stroke)
            if (col > 0) c.drawLine(col * w, top + 10 * dp, col * w, top + rowH - 10 * dp, stroke)
            text.color = if (i == 0) palette.text else palette.muted
            var shown = word
            if (text.measureText(shown) > w - 16 * dp) { while (shown.length > 1 && text.measureText("$shown…") > w - 16 * dp) shown = shown.dropLast(1); shown += "…" }
            c.drawText(shown, col * w + w / 2, top + rowH / 2 + 6 * dp, text)
        }
    }

    override fun onContentTap(x: Float, y: Float) {
        val i = (y / rowH).toInt() * columns + (x / (width.toFloat() / columns)).toInt()
        words.getOrNull(i)?.let { onPick(it) }
    }
}

/**
 * Text editing: arrows, line start/end, SELECT (arrows then extend the selection), select all,
 * copy, cut, paste, undo. [onAction] gets the action id.
 */
@SuppressLint("ViewConstructor")
class EditPanel(context: Context, prefs: Prefs, fonts: Fonts) : ScrollPanel(context, prefs, fonts) {
    var onAction: (String) -> Unit = {}
    var selecting = false
        set(v) { field = v; invalidate() }

    private val cells = listOf(
        listOf("home" to "|◀", "up" to "▲", "end" to "▶|", "copy" to "COPY"),
        listOf("left" to "◀", "select" to "SELECT", "right" to "▶", "cut" to "CUT"),
        listOf("all" to "ALL", "down" to "▼", "undo" to "UNDO", "paste" to "PASTE"),
    )

    override val contentLength get() = contentHeight
    override val bar = listOf("abc" to "ABC", "del" to "DEL")

    private fun cellRect(r: Int, c: Int): android.graphics.RectF {
        val w = width / 4f
        val h = contentHeight / 3f
        val g = 4 * dp
        return android.graphics.RectF(c * w + g / 2, r * h + g / 2, (c + 1) * w - g / 2, (r + 1) * h - g / 2)
    }

    override fun drawContent(c: Canvas) {
        for ((r, row) in cells.withIndex()) for ((col, cell) in row.withIndex()) {
            val rect = cellRect(r, col)
            val active = cell.first == "select" && selecting
            fill.color = if (active) palette.accent else palette.surface
            c.drawRect(rect, fill)
            stroke.color = palette.line
            c.drawRect(rect, stroke)
            val word = cell.second.length > 2
            text.typeface = if (word) fonts.mono else fonts.sans
            text.textSize = if (word) 11 * sp else 20 * sp
            text.letterSpacing = if (word) 0.12f else 0f
            text.color = if (active) palette.onAccent else if (word) palette.muted else palette.text
            c.drawText(cell.second, rect.centerX(), rect.centerY() + text.textSize * 0.35f, text)
            text.letterSpacing = 0f
        }
    }

    override fun onContentTap(x: Float, y: Float) {
        val r = (y / (contentHeight / 3f)).toInt().coerceIn(0, 2)
        val col = (x / (width / 4f)).toInt().coerceIn(0, 3)
        onAction(cells[r][col].first)
    }
}
