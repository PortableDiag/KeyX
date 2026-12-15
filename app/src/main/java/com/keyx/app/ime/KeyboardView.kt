package com.keyx.app.ime

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import com.keyx.app.layout.Key
import com.keyx.app.layout.KeyRow
import com.keyx.app.layout.KeyType
import com.keyx.app.predict.AimModel
import com.keyx.app.predict.GestureDecoder
import com.keyx.app.predict.Strip
import com.keyx.app.predict.Suggestion
import com.keyx.app.predict.Touch
import com.keyx.app.theme.KeyboardTheme
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** What the keyboard view asks the service to do. */
interface KeyboardActions {
    /** [touch] is where on the key the finger landed, for the touch model; null when not from a key tap. */
    fun onChar(text: String, touch: Touch? = null)
    /** [touch] is where on the space bar the finger landed. */
    fun onSpace(touch: Touch? = null)
    fun onLanguageSwipe(forward: Boolean)
    fun onCursorSteps(steps: Int)
    fun onBackspace()
    fun onDeleteWord()
    fun onEnter()
    fun onShift(doubleTap: Boolean)
    fun onPageKey(type: KeyType)
    fun onVoice()
    fun onArrow(keyCode: Int)
    fun onPick(s: Suggestion)
    fun onPanel(panel: Panel)
    fun onRemoveSuggestion(word: String)
    fun onPasteClip(text: String)
    fun onGesture(trace: List<GestureDecoder.Point>)
    fun onEmoji(e: String)
    /** Opens (true) or closes the emoji search: the letters type the query, the strip shows what it finds. */
    fun onEmojiSearch(open: Boolean)
    fun onTool(tool: Tool)
    fun onOpenClipX()
    fun onSaveToClipX(text: String)
    fun onClearClips()
    fun onKeyDown()
}

enum class Tool { CLIPBOARD, EMOJI, VOICE, SETTINGS, HIDE }
enum class Panel { KEYS, EMOJI, CLIPBOARD, WORDS }

/**
 * The whole keyboard as one view: candidate strip, keys, arrow row, and the
 * emoji and clipboard panels that take the keys' place. One view means a key
 * preview or long-press popup on the top row can draw over the strip, as
 * SwiftKey's do, with no popup windows.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val actions: KeyboardActions) : View(context) {

    // ---- state the service sets -------------------------------------------

    var theme: KeyboardTheme? = null
        set(v) { field = v; invalidate() }
    var rows: List<KeyRow> = emptyList()
        set(v) { field = v; requestLayout(); computeKeys(); invalidate() }
    var shift = Shift.OFF
        set(v) { field = v; invalidate() }
    var spaceLabel = ""
        set(v) { field = v; invalidate() }
    var languageCount = 1
    /** Null draws the newline glyph. */
    var enterLabel: String? = null
        set(v) { field = v; invalidate() }
    var strip: Strip = Strip.EMPTY
        set(v) { field = v; invalidate() }
    /** A fresh clipboard item to offer in the strip, or null. */
    var clipChip: String? = null
        set(v) { field = v; invalidate() }
    var panel = Panel.KEYS
        set(v) {
            val changed = field != v
            field = v
            panelScroll = 0f
            confirmRemove = null
            scroller.forceFinished(true)
            toolbarOpen = false
            requestLayout()
            invalidate()
            if (changed) actions.onPanel(v)
        }
    var emojiGroups: List<Pair<String, List<String>>> = emptyList()
        set(v) { field = v; emojiLayoutDirty = true; invalidate() }
    /** The emoji search being typed; null when there is none. The strip is its results while it is open. */
    var emojiQuery: String? = null
        set(v) { field = v; toolbarOpen = false; confirmRemove = null; invalidate() }
    var emojiResults: List<String> = emptyList()
        set(v) { field = v; invalidate() }
    var clips: List<String> = emptyList()
        set(v) { field = v; invalidate() }
    var clipXInstalled = false
    var swipeTyping = true
    var keyPopups = true
    var cursorControl = true
    var quickDelete = true
    var arrowRow = true
        set(v) { field = v; requestLayout() }
    /** Suggestions in two stacked rows, in the strip's one height. */
    var twoRows = false
        set(v) { field = v; invalidate() }
    /** The strip's right end holds a button that turns the keys into a grid of words. */
    var wordGridButton = false
        set(v) {
            field = v
            if (!v && panel == Panel.WORDS) panel = Panel.KEYS
            invalidate()
        }
    var heightPercent = 100
        set(v) { field = v; requestLayout() }
    var lettersPage = true

    // ---- geometry -----------------------------------------------------------

    private val dp = resources.displayMetrics.density
    private val stripH get() = 46 * dp
    private val rowUnit get() = 54 * dp * heightPercent / 100f
    private val arrowH get() = if (arrowRow) 40 * dp else 0f
    private val padX get() = 2.5f * dp
    private val padY get() = 4f * dp
    private val corner get() = 7f * dp

    private class Box(val key: Key, val rect: RectF, val row: Int)

    private val boxes = ArrayList<Box>()
    private var keysTop = 0f
    private var keysBottom = 0f

    /** Width of a standard one-unit key, for gesture tolerances. */
    var keyUnit = 0f
        private set

    private fun keysHeight(): Float = rows.sumOf { (rowUnit * it.height).toDouble() }.toFloat()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = stripH + keysHeight() + arrowH
        setMeasuredDimension(w, h.toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        computeKeys()
        emojiLayoutDirty = true
    }

    private fun computeKeys() {
        boxes.clear()
        val w = width.toFloat()
        if (w <= 0f) return
        keysTop = stripH
        var y = keysTop
        keyUnit = 0f
        rows.forEachIndexed { r, row ->
            val h = rowUnit * row.height
            val total = row.keys.sumOf { it.weight.toDouble() }.toFloat()
            val unit = w / total
            if (keyUnit == 0f || row.height == 1f && keyUnit < unit) keyUnit = unit
            var x = 0f
            for (k in row.keys) {
                val kw = unit * k.weight
                boxes += Box(k, RectF(x, y, x + kw, y + h), r)
                x += kw
            }
            y += h
        }
        keysBottom = y
    }

    /** The operator's learned aim; null when it is turned off. */
    var aim: AimModel? = null
    private var aimZone = -1
    private var aimOffset = Touch(0f, 0f)

    /**
     * The key meant by a touch on letter [hit], with the operator's usual miss taken out.
     * Letters only, in portrait: space, backspace and the rest stay exactly where drawn.
     */
    private fun aimed(hit: Box, x: Float, y: Float): Box {
        aimZone = -1
        aimOffset = Touch(0f, 0f)
        val model = aim ?: return hit
        if (!lettersPage || !isLetter(hit) || resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) return hit
        val firstRow = boxes.first { isLetter(it) }.row
        aimZone = AimModel.zone(hit.row - firstRow, x > width / 2f)
        aimOffset = model.offset(aimZone)
        val meant = boxAt(x - aimOffset.dx * hit.rect.width(), y - aimOffset.dy * hit.rect.height())
        return meant?.takeIf { isLetter(it) } ?: hit
    }

    private fun isLetter(b: Box) = b.key.type == KeyType.CHAR && b.key.text.length == 1 && b.key.text[0].isLetter()

    /** The space bar, when a touch on the comma or period next to it only just missed it. */
    private fun spaceBeside(b: Box, x: Float): Box? {
        if (!lettersPage || b.rect.width() <= 0f) return null
        val space = boxes.firstOrNull { it.key.type == KeyType.SPACE } ?: return null
        if (space.rect.top != b.rect.top) return null
        val into = when {
            abs(b.rect.right - space.rect.left) < 1f -> b.rect.right - x
            abs(b.rect.left - space.rect.right) < 1f -> x - b.rect.left
            else -> return null
        }
        return space.takeIf { SpaceEdge.claims(b.key.type, into / b.rect.width()) }
    }

    /** Centers of the letter keys, for the swipe decoder. */
    fun letterCenters(): Map<Char, Pair<Float, Float>> =
        boxes.filter { it.key.type == KeyType.CHAR && it.key.text.length == 1 && it.key.text[0].isLetter() }
            .associate { it.key.text[0].lowercaseChar() to (it.rect.centerX() to it.rect.centerY()) }

    private fun boxAt(x: Float, y: Float): Box? {
        val inRow = boxes.filter { y >= it.rect.top && y < it.rect.bottom }
        if (inRow.isEmpty()) return null
        val hit = inRow.firstOrNull { x >= it.rect.left && x < it.rect.right }
        if (hit != null && hit.key.type != KeyType.SPACER) return hit
        // A touch on a row's side padding belongs to the nearest real key.
        return inRow.filter { it.key.type != KeyType.SPACER }
            .minByOrNull { min(abs(x - it.rect.left), abs(x - it.rect.right)) }
    }

    // ---- paint --------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val tmp = RectF()

    override fun onDraw(canvas: Canvas) {
        val t = theme ?: return
        canvas.drawColor(t.keyboardBackground)
        fill.color = t.stripBackground
        canvas.drawRect(0f, 0f, width.toFloat(), stripH, fill)
        drawStrip(canvas, t)
        when (panel) {
            Panel.KEYS -> {
                for (b in boxes) drawKey(canvas, t, b)
                if (mode == Mode.GESTURE) drawTrail(canvas, t)
            }
            Panel.EMOJI -> drawEmojiPanel(canvas, t)
            Panel.CLIPBOARD -> drawClipPanel(canvas, t)
            Panel.WORDS -> drawWordGrid(canvas, t)
        }
        if (arrowRow) drawArrows(canvas, t)
        drawPopups(canvas, t)
    }

    private fun centerText(canvas: Canvas, s: String, cx: Float, cy: Float, size: Float, color: Int) {
        text.textSize = size
        text.color = color
        val fm = text.fontMetrics
        canvas.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, text)
    }

    private fun faceRect(r: RectF): RectF {
        tmp.set(r.left + padX, r.top + padY, r.right - padX, r.bottom - padY)
        return tmp
    }

    /** [border] null draws the face bare; a theme's glow and edge apply to every outline. */
    private fun drawFace(canvas: Canvas, t: KeyboardTheme, r: RectF, pressed: Boolean, border: Int?) {
        val f = faceRect(r)
        fill.color = if (pressed) t.keyPressed else t.keyFace
        if (pressed || (t.keyFace ushr 24) != 0) canvas.drawRoundRect(f, corner, corner, fill)
        if (border != null) outline(canvas, t, f, border)
    }

    private fun outline(canvas: Canvas, t: KeyboardTheme, f: RectF, border: Int) {
        val width = 1.2f * dp
        if (t.glow > 0f) {
            // Stacked wide, faint strokes: a halo that needs no BlurMaskFilter, which
            // hardware rendering only supports from API 28.
            for (i in 3 downTo 1) {
                stroke.color = withAlpha(border, t.glow * 0.16f)
                stroke.strokeWidth = width + i * 2.2f * dp
                canvas.drawRoundRect(f, corner, corner, stroke)
            }
        }
        val edge = t.keyEdge
        if (edge != null) {
            // The same outline dropped a little and kept to the lower half: a lip under the key.
            val drop = 1.6f * dp
            canvas.save()
            canvas.clipRect(f.left - 4 * dp, f.centerY(), f.right + 4 * dp, f.bottom + drop + 4 * dp)
            f.offset(0f, drop)
            stroke.color = edge
            stroke.strokeWidth = width * 2f
            canvas.drawRoundRect(f, corner, corner, stroke)
            f.offset(0f, -drop)
            canvas.restore()
        }
        stroke.color = border
        stroke.strokeWidth = width
        canvas.drawRoundRect(f, corner, corner, stroke)
    }

    private fun withAlpha(color: Int, a: Float): Int =
        (((color ushr 24) * a).toInt().coerceIn(0, 255) shl 24) or (color and 0xFFFFFF)

    private fun drawKey(canvas: Canvas, t: KeyboardTheme, b: Box) {
        val k = b.key
        if (k.type == KeyType.SPACER) return
        val r = b.rect
        val pressed = pressedBox === b
        val h = r.height()
        val cx = r.centerX()
        val cy = r.centerY()
        when (k.type) {
            KeyType.CHAR -> {
                val numberRow = b.row == 0 && rows.firstOrNull()?.height?.let { it < 1f } == true
                drawFace(canvas, t, r, pressed, if (numberRow) t.functionBorder ?: t.keyBorder else t.keyBorder)
                val label = when (shift) {
                    Shift.OFF -> k.text
                    else -> k.text.uppercase()
                }
                val size = if (numberRow) h * 0.42f else min(h * 0.42f, r.width() * 0.62f)
                if (k.hint != null && !numberRow) {
                    centerText(canvas, k.hint, cx, r.top + padY + h * 0.2f, h * 0.2f, t.hintText)
                    centerText(canvas, label, cx, cy + h * 0.1f, size, t.keyText)
                } else {
                    centerText(canvas, label, cx, cy, size, t.keyText)
                }
            }
            KeyType.SPACE -> {
                drawFace(canvas, t, r, pressed, t.keyBorder)
                centerText(canvas, spaceLabel, cx, cy, h * 0.24f, t.hintText)
                if (languageCount > 1) {
                    val s = h * 0.13f
                    triangle(canvas, r.left + padX + s * 2.2f, cy, s, left = true, color = t.functionText)
                    triangle(canvas, r.right - padX - s * 2.2f, cy, s, left = false, color = t.functionText)
                }
            }
            KeyType.SHIFT -> {
                drawFace(canvas, t, r, pressed, t.functionBorder)
                drawShift(canvas, t, cx, cy, h * 0.42f)
            }
            KeyType.BACKSPACE -> {
                drawFace(canvas, t, r, pressed, t.functionBorder)
                drawBackspace(canvas, t, cx, cy, h * 0.3f)
            }
            KeyType.ENTER -> {
                drawFace(canvas, t, r, pressed, t.functionBorder)
                val label = enterLabel
                if (label == null) drawEnter(canvas, t, cx, cy, h * 0.3f)
                else centerText(canvas, label, cx, cy, h * 0.27f, t.functionText)
            }
            KeyType.SYMBOLS, KeyType.SYMBOLS_MORE, KeyType.ALPHA -> {
                drawFace(canvas, t, r, pressed, t.functionBorder)
                centerText(canvas, k.text, cx, cy, h * if (k.text.length > 3) 0.26f else 0.38f, t.functionText)
            }
            KeyType.EMOJI -> {
                drawFace(canvas, t, r, pressed, t.functionBorder)
                drawSmiley(canvas, t, cx, cy, h * 0.2f)
            }
            KeyType.COMMA, KeyType.PERIOD -> {
                drawFace(canvas, t, r, pressed, t.functionBorder)
                if (k.hint == "mic") drawMic(canvas, t, cx, r.top + padY + h * 0.2f, h * 0.1f)
                else if (k.hint != null) centerText(canvas, k.hint, cx, r.top + padY + h * 0.2f, h * 0.2f, t.hintText)
                centerText(canvas, k.text, cx, cy + h * 0.1f, h * 0.42f, t.keyText)
            }
            KeyType.SPACER -> Unit
        }
    }

    private fun triangle(canvas: Canvas, cx: Float, cy: Float, s: Float, left: Boolean, color: Int) {
        path.reset()
        if (left) {
            path.moveTo(cx - s * 0.6f, cy); path.lineTo(cx + s * 0.6f, cy - s); path.lineTo(cx + s * 0.6f, cy + s)
        } else {
            path.moveTo(cx + s * 0.6f, cy); path.lineTo(cx - s * 0.6f, cy - s); path.lineTo(cx - s * 0.6f, cy + s)
        }
        path.close()
        fill.color = color
        canvas.drawPath(path, fill)
    }

    private fun upTriangle(canvas: Canvas, cx: Float, cy: Float, s: Float, up: Boolean, color: Int) {
        path.reset()
        val d = if (up) -1 else 1
        path.moveTo(cx, cy + d * s * 0.6f); path.lineTo(cx - s, cy - d * s * 0.6f); path.lineTo(cx + s, cy - d * s * 0.6f)
        path.close()
        fill.color = color
        canvas.drawPath(path, fill)
    }

    private fun chevron(canvas: Canvas, cx: Float, cy: Float, s: Float, keyCode: Int, color: Int) {
        path.reset()
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { path.moveTo(cx - s, cy + s / 2); path.lineTo(cx, cy - s / 2); path.lineTo(cx + s, cy + s / 2) }
            KeyEvent.KEYCODE_DPAD_DOWN -> { path.moveTo(cx - s, cy - s / 2); path.lineTo(cx, cy + s / 2); path.lineTo(cx + s, cy - s / 2) }
            KeyEvent.KEYCODE_DPAD_LEFT -> { path.moveTo(cx + s / 2, cy - s); path.lineTo(cx - s / 2, cy); path.lineTo(cx + s / 2, cy + s) }
            else -> { path.moveTo(cx - s / 2, cy - s); path.lineTo(cx + s / 2, cy); path.lineTo(cx - s / 2, cy + s) }
        }
        stroke.color = color
        stroke.strokeWidth = 2.2f * dp
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, stroke)
    }

    private fun drawShift(canvas: Canvas, t: KeyboardTheme, cx: Float, cy: Float, s: Float) {
        // An arrow: outline when off, filled when shifted, filled and underlined when locked.
        path.reset()
        val top = cy - s * 0.55f
        path.moveTo(cx, top)
        path.lineTo(cx + s * 0.5f, top + s * 0.5f)
        path.lineTo(cx + s * 0.22f, top + s * 0.5f)
        path.lineTo(cx + s * 0.22f, top + s * 0.95f)
        path.lineTo(cx - s * 0.22f, top + s * 0.95f)
        path.lineTo(cx - s * 0.22f, top + s * 0.5f)
        path.lineTo(cx - s * 0.5f, top + s * 0.5f)
        path.close()
        val color = if (shift == Shift.OFF) t.functionText else t.keyText
        if (shift == Shift.OFF) {
            stroke.color = color
            stroke.strokeWidth = 2f * dp
            stroke.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(path, stroke)
        } else {
            fill.color = color
            canvas.drawPath(path, fill)
        }
        if (shift == Shift.LOCKED) {
            fill.color = color
            canvas.drawRect(cx - s * 0.5f, top + s * 1.1f, cx + s * 0.5f, top + s * 1.1f + 2.5f * dp, fill)
        }
    }

    private fun drawBackspace(canvas: Canvas, t: KeyboardTheme, cx: Float, cy: Float, s: Float) {
        path.reset()
        val w = s * 1.5f
        path.moveTo(cx - w, cy)
        path.lineTo(cx - w * 0.5f, cy - s * 0.6f)
        path.lineTo(cx + w, cy - s * 0.6f)
        path.lineTo(cx + w, cy + s * 0.6f)
        path.lineTo(cx - w * 0.5f, cy + s * 0.6f)
        path.close()
        fill.color = t.functionText
        canvas.drawPath(path, fill)
        stroke.color = t.keyboardBackground
        stroke.strokeWidth = 2.2f * dp
        stroke.strokeCap = Paint.Cap.ROUND
        val x0 = cx + w * 0.25f
        val d = s * 0.28f
        canvas.drawLine(x0 - d, cy - d, x0 + d, cy + d, stroke)
        canvas.drawLine(x0 - d, cy + d, x0 + d, cy - d, stroke)
    }

    private fun drawEnter(canvas: Canvas, t: KeyboardTheme, cx: Float, cy: Float, s: Float) {
        fill.color = t.functionText
        val w = s * 1.4f
        val bar = s * 0.32f
        // the vertical stem on the right, the horizontal bar, the arrowhead on the left
        canvas.drawRect(cx + w - bar, cy - s * 0.9f, cx + w, cy + bar / 2, fill)
        canvas.drawRect(cx - w + s * 0.6f, cy - bar / 2, cx + w, cy + bar / 2, fill)
        path.reset()
        path.moveTo(cx - w, cy)
        path.lineTo(cx - w + s * 0.7f, cy - s * 0.6f)
        path.lineTo(cx - w + s * 0.7f, cy + s * 0.6f)
        path.close()
        canvas.drawPath(path, fill)
    }

    private fun drawSmiley(canvas: Canvas, t: KeyboardTheme, cx: Float, cy: Float, r: Float) {
        stroke.color = t.functionText
        stroke.strokeWidth = 1.8f * dp
        canvas.drawCircle(cx, cy, r, stroke)
        fill.color = t.functionText
        canvas.drawCircle(cx - r * 0.35f, cy - r * 0.25f, r * 0.12f, fill)
        canvas.drawCircle(cx + r * 0.35f, cy - r * 0.25f, r * 0.12f, fill)
        tmp.set(cx - r * 0.5f, cy - r * 0.3f, cx + r * 0.5f, cy + r * 0.55f)
        canvas.drawArc(tmp, 20f, 140f, false, stroke)
    }

    private fun drawMic(canvas: Canvas, t: KeyboardTheme, cx: Float, cy: Float, s: Float) {
        fill.color = t.hintText
        tmp.set(cx - s * 0.45f, cy - s, cx + s * 0.45f, cy + s * 0.3f)
        canvas.drawRoundRect(tmp, s * 0.45f, s * 0.45f, fill)
        stroke.color = t.hintText
        stroke.strokeWidth = 1.2f * dp
        tmp.set(cx - s * 0.75f, cy - s * 0.4f, cx + s * 0.75f, cy + s * 0.75f)
        canvas.drawArc(tmp, 0f, 180f, false, stroke)
        canvas.drawLine(cx, cy + s * 0.75f, cx, cy + s * 1.1f, stroke)
    }

    // ---- strip --------------------------------------------------------------

    private var toolbarOpen = false
    private val tools = listOf(Tool.CLIPBOARD to "clipboard", Tool.EMOJI to "emoji", Tool.VOICE to "voice",
        Tool.SETTINGS to "settings", Tool.HIDE to "hide")

    /** Left, center, right; with two rows those sit on the bottom one and the extras above. */
    private fun stripSlots(): List<RectF> {
        val left = stripH
        val w = (stripRight() - left) / 3f
        if (!twoRows) return (0 until 3).map { RectF(left + it * w, 0f, left + (it + 1) * w, stripH) }
        val mid = stripH / 2
        val bottom = (0 until 3).map { RectF(left + it * w, mid, left + (it + 1) * w, stripH) }
        val top = (0 until 3).map { RectF(left + it * w, 0f, left + (it + 1) * w, mid) }
        return bottom + top
    }

    /** Where the suggestions end: the word-grid button, when shown, takes the last square. */
    private fun stripRight(): Float = width - if (wordGridButton) stripH else 0f

    private fun toolSlots(): List<RectF> {
        val left = stripH
        val w = (stripRight() - left) / tools.size
        return tools.indices.map { RectF(left + it * w, 0f, left + (it + 1) * w, stripH) }
    }

    /** A suggestion long-pressed for removal; the strip asks before it goes. */
    private var confirmRemove: String? = null

    /** The confirmation's buttons: remove, cancel. */
    private fun confirmSlots(): List<RectF> {
        val w = width * 0.22f
        return listOf(RectF(width - 2 * w, 0f, width - w, stripH), RectF(width - w, 0f, width.toFloat(), stripH))
    }

    private fun drawConfirm(canvas: Canvas, t: KeyboardTheme, word: String) {
        tmp.set(padX, stripH * 0.08f, width - padX, stripH * 0.92f)
        fill.color = t.popupBackground
        canvas.drawRoundRect(tmp, corner, corner, fill)
        outline(canvas, t, RectF(tmp), t.popupBorder)
        val slots = confirmSlots()
        val size = stripH * 0.34f
        text.textSize = size
        val labelW = slots[0].left - 12 * dp
        val shown = TextUtils.ellipsize("Remove “$word”?", text, labelW, TextUtils.TruncateAt.MIDDLE)
        centerText(canvas, shown.toString(), 6 * dp + labelW / 2, stripH / 2, size, t.candidateText)
        listOf("Remove", "Cancel").forEachIndexed { i, label ->
            val r = slots[i]
            tmp.set(r.left + padX, r.top + stripH * 0.18f, r.right - padX * 2, r.bottom - stripH * 0.18f)
            fill.color = if (pressedStrip == CONFIRM_REMOVE + i) t.keyPressed else t.keyFace
            canvas.drawRoundRect(tmp, corner, corner, fill)
            outline(canvas, t, RectF(tmp), if (i == 0) t.accent else t.keyBorder)
            centerText(canvas, label, r.centerX() - padX / 2, r.centerY(), size, if (i == 0) t.accent else t.candidateText)
        }
    }

    // ---- emoji search, in the strip ----------------------------------------------

    /** The query box, from the back button to here; the results fill the rest. */
    private fun searchBoxRight() = stripH + width * 0.32f

    private fun searchResultSlots(): List<RectF> {
        val left = searchBoxRight()
        val n = max(1, ((width - left) / (stripH * 0.95f)).toInt())
        val w = (width - left) / n
        return (0 until n).map { RectF(left + it * w, 0f, left + (it + 1) * w, stripH) }
    }

    private fun drawSearchStrip(canvas: Canvas, t: KeyboardTheme, query: String) {
        // Back to the emoji panel: a left-pointing chevron in the toolbar's circle.
        fill.color = t.keyPressed
        canvas.drawCircle(stripH / 2, stripH / 2, stripH * 0.3f, fill)
        chevron(canvas, stripH / 2, stripH / 2, stripH * 0.12f, KeyEvent.KEYCODE_DPAD_LEFT, t.functionText)
        tmp.set(stripH, stripH * 0.14f, searchBoxRight() - padX, stripH * 0.86f)
        fill.color = t.keyFace
        if ((t.keyFace ushr 24) != 0) canvas.drawRoundRect(tmp, corner, corner, fill)
        outline(canvas, t, RectF(tmp), t.accent)
        val size = stripH * 0.36f
        text.textSize = size
        val box = RectF(tmp)
        val shown = if (query.isEmpty()) "🔍 search emoji" else TextUtils.ellipsize("$query▏", text, box.width() - 12 * dp, TextUtils.TruncateAt.START).toString()
        text.textAlign = Paint.Align.LEFT
        text.color = if (query.isEmpty()) t.hintText else t.candidateText
        val fm = text.fontMetrics
        canvas.drawText(shown, box.left + 6 * dp, box.centerY() - (fm.ascent + fm.descent) / 2f, text)
        text.textAlign = Paint.Align.CENTER
        val slots = searchResultSlots()
        if (query.isNotEmpty() && emojiResults.isEmpty()) {
            centerText(canvas, "no emoji", (slots.first().left + width) / 2f, stripH / 2, stripH * 0.32f, t.hintText)
        }
        emojiResults.take(slots.size).forEachIndexed { i, e ->
            val r = slots[i]
            if (pressedStrip == SEARCH_RESULT + i) {
                fill.color = t.keyPressed
                canvas.drawRect(r, fill)
            }
            centerText(canvas, e, r.centerX(), r.centerY(), stripH * 0.52f, t.keyText)
        }
    }

    private fun drawStrip(canvas: Canvas, t: KeyboardTheme) {
        emojiQuery?.let { drawSearchStrip(canvas, t, it); return }
        confirmRemove?.let { drawConfirm(canvas, t, it); return }
        // The toolbar toggle, SwiftKey's circle on the left.
        val r = stripH * 0.3f
        fill.color = t.keyPressed
        canvas.drawCircle(stripH / 2, stripH / 2, r, fill)
        upTriangle(canvas, stripH / 2, stripH / 2, r * 0.4f, up = !toolbarOpen, color = t.functionText)
        if (wordGridButton) drawGridButton(canvas, t)

        if (toolbarOpen) {
            toolSlots().forEachIndexed { i, s ->
                centerText(canvas, tools[i].second, s.centerX(), s.centerY(), stripH * 0.3f, t.candidateText)
            }
            return
        }
        val chip = clipChip
        if (chip != null && strip.all.none { it.kind == Suggestion.Kind.TYPED || it.kind == Suggestion.Kind.CORRECTION }) {
            val s = RectF(stripH, 0f, stripRight(), stripH)
            text.textSize = stripH * 0.34f
            val shown = TextUtils.ellipsize("paste: " + chip.replace('\n', ' '), text, s.width() - 24 * dp, TextUtils.TruncateAt.END)
            centerText(canvas, shown.toString(), s.centerX(), s.centerY(), stripH * 0.34f, t.candidateText)
            return
        }
        val slots = stripSlots()
        // Two rows share the one height; the words shrink with them, a little less than half.
        val scale = if (twoRows) 0.62f else 1f
        shownSuggestions().forEachIndexed { i, s ->
            if (s == null) return@forEachIndexed
            val slot = slots[i]
            t.functionBorder?.let { border ->
                tmp.set(slot.left + padX, slot.top + slot.height() * 0.12f, slot.right - padX, slot.bottom - slot.height() * 0.12f)
                outline(canvas, t, tmp, border)
            }
            if (pressedStrip == i) {
                fill.color = t.keyPressed
                canvas.drawRect(slot, fill)
            }
            val label = if (s.kind == Suggestion.Kind.TYPED && i != 1) "“${s.text}”" else s.text
            val size = stripH * scale * if (i == 1) 0.5f else 0.44f
            text.textSize = size
            val shown = TextUtils.ellipsize(label, text, slot.width() - 8 * dp, TextUtils.TruncateAt.END)
            centerText(canvas, shown.toString(), slot.centerX(), slot.centerY(), size,
                if (i == 1) t.candidateHighlight else t.candidateText)
        }
    }

    /** A three-by-three of small squares; filled in while the grid is up. */
    private fun drawGridButton(canvas: Canvas, t: KeyboardTheme) {
        val cx = width - stripH / 2
        val cy = stripH / 2
        if (panel == Panel.WORDS || pressedStrip == GRID_BUTTON) {
            fill.color = t.keyPressed
            canvas.drawCircle(cx, cy, stripH * 0.3f, fill)
        }
        val cell = stripH * 0.11f
        val gap = stripH * 0.04f
        fill.color = if (panel == Panel.WORDS) t.accent else t.functionText
        for (row in -1..1) for (col in -1..1) {
            val x = cx + col * (cell + gap)
            val y = cy + row * (cell + gap)
            canvas.drawRect(x - cell / 2, y - cell / 2, x + cell / 2, y + cell / 2, fill)
        }
    }

    // ---- arrow row ----------------------------------------------------------

    /** SwiftKey's order: up, down, left, right. */
    private val arrowCodes = listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

    private fun arrowSlots(): List<RectF> {
        val top = height - arrowH
        val w = width / 4f
        return (0 until 4).map { RectF(it * w, top, (it + 1) * w, height.toFloat()) }
    }

    private fun drawArrows(canvas: Canvas, t: KeyboardTheme) {
        arrowSlots().forEachIndexed { i, r ->
            val pressed = pressedArrow == i
            drawFace(canvas, t, r, pressed, t.functionBorder)
            // Chevrons, as SwiftKey draws them.
            chevron(canvas, r.centerX(), r.centerY(), r.height() * 0.16f, arrowCodes[i], t.functionText)
        }
    }

    // ---- popups ---------------------------------------------------------------

    private var popupOptions: List<String> = emptyList()
    private val popupCells = ArrayList<RectF>()
    private var popupSelected = 0

    private fun drawPopups(canvas: Canvas, t: KeyboardTheme) {
        val b = pressedBox
        if (popupOptions.isNotEmpty()) {
            popupCells.forEachIndexed { i, c ->
                fill.color = if (i == popupSelected) t.keyPressed else t.popupBackground
                canvas.drawRect(c, fill)
                centerText(canvas, popupOptions[i], c.centerX(), c.centerY(), c.height() * 0.5f,
                    if (i == popupSelected) t.candidateHighlight else t.keyText)
            }
            val outline = RectF(popupCells.minOf { it.left }, popupCells.minOf { it.top },
                popupCells.maxOf { it.right }, popupCells.maxOf { it.bottom })
            stroke.color = t.popupBorder
            stroke.strokeWidth = 1.5f * dp
            canvas.drawRoundRect(outline, corner, corner, stroke)
            return
        }
        if (b != null && keyPopups && mode == Mode.KEY && b.key.type == KeyType.CHAR) {
            val w = b.rect.width() * 1.15f
            val h = b.rect.height() * 1.1f
            val left = (b.rect.centerX() - w / 2).coerceIn(0f, width - w)
            val top = max(0f, b.rect.top - h)
            tmp.set(left, top, left + w, top + h)
            fill.color = t.popupBackground
            canvas.drawRoundRect(tmp, corner, corner, fill)
            stroke.color = t.popupBorder
            stroke.strokeWidth = 1.5f * dp
            canvas.drawRoundRect(tmp, corner, corner, stroke)
            val label = if (shift == Shift.OFF) b.key.text else b.key.text.uppercase()
            centerText(canvas, label, tmp.centerX(), tmp.centerY(), h * 0.5f, t.keyText)
        }
    }

    private fun openPopup(b: Box, options: List<String>, anchor: Int) {
        popupOptions = if (shift == Shift.OFF) options else options.map { it.uppercase() }
        popupCells.clear()
        val cellW = min(b.rect.width(), width / 8f).coerceAtLeast(36 * dp)
        val cellH = b.rect.height() * 0.95f
        val perRow = max(1, min(options.size, (width / cellW).toInt()))
        val rowsN = (options.size + perRow - 1) / perRow
        val totalW = perRow * cellW
        // The anchor cell goes over the key; the rest keep their left-right order around it.
        // Near the right edge that order would push the popup left and put the next entry
        // under the finger ("l" long-pressed for ")" gave "ł"), so there the row runs leftward.
        val keyLeft = b.rect.centerX() - cellW / 2
        val mirror = rowsN == 1 && keyLeft - anchor * cellW + totalW > width
        val col = { i: Int -> if (mirror) perRow - 1 - i % perRow else i % perRow }
        val left = (keyLeft - col(anchor) * cellW).coerceIn(0f, width - totalW)
        val top = max(0f, b.rect.top - cellH * rowsN)
        options.indices.forEach { i ->
            val r = i / perRow
            val c = col(i)
            popupCells += RectF(left + c * cellW, top + r * cellH, left + (c + 1) * cellW, top + (r + 1) * cellH)
        }
        popupSelected = anchor.coerceIn(0, options.size - 1)
        invalidate()
    }

    private fun trackPopup(x: Float, y: Float) {
        if (popupCells.isEmpty()) return
        val i = popupCells.indices.minByOrNull { i ->
            val c = popupCells[i]
            val dx = if (x < c.left) c.left - x else if (x > c.right) x - c.right else 0f
            val dy = if (y < c.top) c.top - y else if (y > c.bottom) y - c.bottom else 0f
            dx + dy * 0.5f
        } ?: 0
        if (i != popupSelected) { popupSelected = i; invalidate() }
    }

    private fun closePopup() {
        popupOptions = emptyList()
        popupCells.clear()
    }

    // ---- gesture trail --------------------------------------------------------

    private val trail = ArrayList<GestureDecoder.Point>()

    private fun drawTrail(canvas: Canvas, t: KeyboardTheme) {
        if (trail.size < 2) return
        path.reset()
        path.moveTo(trail[0].x, trail[0].y)
        for (i in 1 until trail.size) path.lineTo(trail[i].x, trail[i].y)
        stroke.color = t.gestureTrail
        stroke.strokeWidth = 5f * dp
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, stroke)
    }

    // ---- emoji panel ----------------------------------------------------------

    private val emojiCols = 8
    private var emojiLayoutDirty = true
    private val emojiCells = ArrayList<Pair<String, RectF>>() // in content coordinates
    private val groupStarts = ArrayList<Float>()
    private var contentHeight = 0f
    private var panelScroll = 0f
    private val scroller = OverScroller(context)

    private val tabIcons = mapOf(
        "recent" to "🕘", "smileys" to "😀", "people" to "👋", "nature" to "🐶", "food" to "🍔",
        "travel" to "✈️", "activities" to "⚽", "objects" to "💡", "symbols" to "❤️", "flags" to "🏁",
    )

    private fun panelTop() = keysTop
    private fun panelBottom() = keysTop + keysHeight()
    private fun tabH() = 40 * dp
    private fun controlH() = rowUnit
    private fun gridTop() = panelTop() + tabH()
    private fun gridBottom() = panelBottom() - controlH()

    private fun layoutEmoji() {
        if (!emojiLayoutDirty || width == 0) return
        emojiCells.clear()
        groupStarts.clear()
        val cw = width / emojiCols.toFloat()
        val ch = min(cw, 48 * dp)
        var y = 0f
        for ((_, list) in emojiGroups) {
            groupStarts += y
            list.forEachIndexed { i, e ->
                val c = i % emojiCols
                if (i > 0 && c == 0) y += ch
                emojiCells += e to RectF(c * cw, y, (c + 1) * cw, y + ch)
            }
            y += ch
        }
        contentHeight = y
        emojiLayoutDirty = false
    }

    private fun maxScroll(viewH: Float) = max(0f, contentHeight - viewH)

    private fun drawEmojiPanel(canvas: Canvas, t: KeyboardTheme) {
        layoutEmoji()
        // tabs
        val tw = width / max(1, emojiGroups.size).toFloat()
        val current = groupStarts.indexOfLast { it <= panelScroll + 1 }.coerceAtLeast(0)
        emojiGroups.forEachIndexed { i, (g, _) ->
            val r = RectF(i * tw, panelTop(), (i + 1) * tw, panelTop() + tabH())
            if (i == current) {
                fill.color = t.keyPressed
                canvas.drawRect(r, fill)
            }
            centerText(canvas, tabIcons[g] ?: "•", r.centerX(), r.centerY(), tabH() * 0.5f, t.keyText)
        }
        // grid
        canvas.save()
        canvas.clipRect(0f, gridTop(), width.toFloat(), gridBottom())
        val top = gridTop() - panelScroll
        for ((e, r) in emojiCells) {
            if (r.bottom + top < gridTop() || r.top + top > gridBottom()) continue
            centerText(canvas, e, r.centerX(), r.centerY() + top, r.height() * 0.62f, t.keyText)
        }
        canvas.restore()
        drawPanelControls(canvas, t)
    }

    private fun controlSlots(n: Int, weights: List<Float>? = null): List<RectF> {
        val top = gridBottom()
        val ws = weights ?: List(n) { 1f }
        val unit = width / ws.sum()
        var x = 0f
        return ws.map { w -> RectF(x, top, x + unit * w, panelBottom()).also { x += unit * w } }
    }

    private fun controlLabels(): List<String> = when (panel) {
        Panel.EMOJI -> listOf("ABC", "🔍", " ", "⌫")
        Panel.WORDS -> listOf("ABC", ",", " ", ".", "⌫", "↵")
        else -> clipControls()
    }

    private fun controlWeights(): List<Float>? = when (panel) {
        Panel.EMOJI -> listOf(1.5f, 1.2f, 3.8f, 1.5f)
        Panel.WORDS -> listOf(1.5f, 1f, 4f, 1f, 1.5f, 1.5f)
        else -> null
    }

    private fun drawPanelControls(canvas: Canvas, t: KeyboardTheme) {
        val labels = controlLabels()
        val slots = controlSlots(labels.size, controlWeights())
        slots.forEachIndexed { i, r ->
            val pressed = pressedControl == i
            drawFace(canvas, t, r, pressed, if (labels[i] == " ") t.keyBorder else t.functionBorder)
            when (labels[i]) {
                "⌫" -> drawBackspace(canvas, t, r.centerX(), r.centerY(), r.height() * 0.3f)
                " " -> Unit
                "↵" -> enterLabel?.let { centerText(canvas, it, r.centerX(), r.centerY(), r.height() * 0.27f, t.functionText) }
                    ?: drawEnter(canvas, t, r.centerX(), r.centerY(), r.height() * 0.3f)
                ",", "." -> centerText(canvas, labels[i], r.centerX(), r.centerY(), r.height() * 0.4f, t.keyText)
                "🔍" -> centerText(canvas, labels[i], r.centerX(), r.centerY(), r.height() * 0.36f, t.functionText)
                else -> centerText(canvas, labels[i], r.centerX(), r.centerY(), r.height() * 0.28f, t.functionText)
            }
        }
    }

    // ---- clipboard panel --------------------------------------------------------

    private fun clipRowH() = 44 * dp

    private fun clipControls(): List<String> =
        if (clipXInstalled) listOf("ABC", "open ClipX", "save to ClipX", "clear") else listOf("ABC", "clear")

    private fun drawClipPanel(canvas: Canvas, t: KeyboardTheme) {
        val title = if (clipXInstalled) "This session only — the history lives in ClipX"
        else "This session only — install ClipX for a history"
        centerText(canvas, title, width / 2f, panelTop() + tabH() / 2, tabH() * 0.34f, t.hintText)
        canvas.save()
        canvas.clipRect(0f, gridTop(), width.toFloat(), gridBottom())
        if (clips.isEmpty()) {
            centerText(canvas, "Nothing copied yet", width / 2f, (gridTop() + gridBottom()) / 2, clipRowH() * 0.36f, t.candidateText)
        }
        clips.forEachIndexed { i, c ->
            val top = gridTop() + i * clipRowH() - panelScroll
            val r = RectF(0f, top, width.toFloat(), top + clipRowH())
            drawFace(canvas, t, r, pressedClip == i, t.keyBorder)
            text.textSize = clipRowH() * 0.36f
            val shown = TextUtils.ellipsize(c.replace('\n', ' '), text, width - 32 * dp, TextUtils.TruncateAt.END)
            centerText(canvas, shown.toString(), r.centerX(), r.centerY(), clipRowH() * 0.36f, t.keyText)
        }
        contentHeight = clips.size * clipRowH()
        canvas.restore()
        drawPanelControls(canvas, t)
    }

    // ---- word grid ----------------------------------------------------------------

    private val wordCols = 3

    /** Everything the strip knows, the word space would commit first; each word once. */
    private fun gridWords(): List<Suggestion> =
        (listOf(strip.center, strip.left, strip.right) + strip.extra).filterNotNull()
            .filter { it.text.isNotBlank() }.distinctBy { it.text }

    /** The cells over the keys' area, above the controls, row by row. */
    private fun wordCells(): List<RectF> {
        val top = panelTop()
        val h = gridBottom() - top
        val rows = max(2, (h / (40 * dp)).toInt())
        val cw = width / wordCols.toFloat()
        val ch = h / rows
        return (0 until rows * wordCols).map { i ->
            val c = i % wordCols
            val r = i / wordCols
            RectF(c * cw, top + r * ch, (c + 1) * cw, top + (r + 1) * ch)
        }
    }

    private fun drawWordGrid(canvas: Canvas, t: KeyboardTheme) {
        val words = gridWords()
        val cells = wordCells()
        if (words.isEmpty()) {
            centerText(canvas, "No suggestions here", width / 2f, (panelTop() + gridBottom()) / 2,
                rowUnit * 0.3f, t.hintText)
        }
        words.take(cells.size).forEachIndexed { i, s ->
            val r = cells[i]
            drawFace(canvas, t, r, pressedWord == i, t.keyBorder)
            val label = if (s.kind == Suggestion.Kind.TYPED) "“${s.text}”" else s.text
            val size = min(r.height() * 0.42f, 20 * dp)
            text.textSize = size
            val shown = TextUtils.ellipsize(label, text, r.width() - 10 * dp, TextUtils.TruncateAt.END)
            centerText(canvas, shown.toString(), r.centerX(), r.centerY(), size,
                if (i == 0) t.candidateHighlight else t.keyText)
        }
        drawPanelControls(canvas, t)
    }

    // ---- touch ------------------------------------------------------------------

    private enum class Mode { NONE, KEY, GESTURE, POPUP, SPACE, CURSOR, BACKSPACE, STRIP, ARROW, PANEL, CONTROL }

    private var mode = Mode.NONE
    private var pointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var pressedBox: Box? = null
    private var pressedStrip = -1
    private var pressedArrow = -1
    private var pressedControl = -1
    private var pressedClip = -1
    private var pressedWord = -1
    private var cursorAnchorX = 0f
    private var cursorSent = 0
    private var repeats = 0
    private var lastShiftTap = 0L
    private var lastTapAt = 0L
    private var velocity: VelocityTracker? = null
    private var panelDragging = false
    private var lastPanelY = 0f

    private val handler = Handler(Looper.getMainLooper())

    private val longPress = Runnable {
        val b = pressedBox ?: return@Runnable
        when (mode) {
            Mode.KEY -> when {
                b.key.type == KeyType.COMMA && b.key.hint == "mic" -> {
                    actions.onVoice()
                    mode = Mode.NONE
                    pressedBox = null
                    invalidate()
                }
                b.key.popup.isNotEmpty() -> {
                    mode = Mode.POPUP
                    openPopup(b, b.key.popup, b.key.popupAnchor)
                    actions.onKeyDown()
                }
            }
            Mode.SPACE -> if (cursorControl) {
                mode = Mode.CURSOR
                cursorAnchorX = lastX
                cursorSent = 0
                actions.onKeyDown()
            }
            else -> Unit
        }
    }

    /** Held on a suggestion: offer to remove it. */
    private val stripLongPress = Runnable {
        if (mode != Mode.STRIP) return@Runnable
        val s = shownSuggestions().getOrNull(pressedStrip) ?: return@Runnable
        if (s.kind == Suggestion.Kind.EMOJI || s.text.isBlank()) return@Runnable
        confirmRemove = s.text
        mode = Mode.NONE
        pressedStrip = -1
        actions.onKeyDown()
        invalidate()
    }

    /** The slots as drawn, in [stripSlots] order; empty when the toolbar or a clipboard chip has the strip. */
    private fun shownSuggestions(): List<Suggestion?> {
        if (toolbarOpen) return emptyList()
        if (clipChip != null && strip.all.none { it.kind == Suggestion.Kind.TYPED || it.kind == Suggestion.Kind.CORRECTION }) {
            return emptyList()
        }
        val main = listOf(strip.left, strip.center, strip.right)
        return if (twoRows) main + List(3) { strip.extra.getOrNull(it) } else main
    }

    private val repeat = object : Runnable {
        override fun run() {
            when (mode) {
                Mode.BACKSPACE -> {
                    repeats++
                    // Held, it takes a few letters and then whole words, as SwiftKey's does:
                    // the hold is for words, a tap is for letters.
                    val words = repeats > HOLD_LETTERS
                    if (words) actions.onDeleteWord() else actions.onBackspace()
                    handler.postDelayed(this, if (words) HOLD_WORD_MS else HOLD_LETTER_MS)
                }
                Mode.ARROW -> {
                    repeats++
                    actions.onArrow(arrowCodes[pressedArrow])
                    handler.postDelayed(this, 60)
                }
                else -> Unit
            }
        }
    }

    private var lastX = 0f

    override fun performClick(): Boolean = super.performClick()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointerId = e.getPointerId(0)
                down(e.x, e.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Two-thumb typing: a second finger lands before the first lifts —
                // on a letter, the space bar or backspace alike. The first key is
                // typed now and the new finger takes over, so no key is dropped.
                // A "swipe" a second finger lands on was a slid tap, unless it is long.
                val rolling = mode == Mode.KEY || mode == Mode.SPACE ||
                    (mode == Mode.BACKSPACE && repeats == 0) || mode == Mode.NONE ||
                    (mode == Mode.GESTURE && TypingStroke.rollsAsTap(trailLength(), keyUnit))
                if (rolling) {
                    val i = e.findPointerIndex(pointerId)
                    if (mode == Mode.GESTURE) {
                        trail.clear()
                        mode = Mode.KEY
                    }
                    if (i >= 0 && mode != Mode.NONE) up(e.getX(i), e.getY(i))
                    val n = e.actionIndex
                    pointerId = e.getPointerId(n)
                    down(e.getX(n), e.getY(n))
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val i = e.findPointerIndex(pointerId)
                if (i >= 0) {
                    velocity?.addMovement(e)
                    move(e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (e.getPointerId(e.actionIndex) == pointerId) {
                    up(e.getX(e.actionIndex), e.getY(e.actionIndex))
                    pointerId = -1
                }
            }
            MotionEvent.ACTION_UP -> {
                val i = e.findPointerIndex(pointerId)
                if (i >= 0) up(e.getX(i), e.getY(i))
                pointerId = -1
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> reset()
        }
        return true
    }

    private fun down(x: Float, y: Float) {
        downX = x; downY = y; lastX = x
        downTime = SystemClock.uptimeMillis()
        repeats = 0
        handler.removeCallbacks(longPress)
        handler.removeCallbacks(stripLongPress)
        handler.removeCallbacks(repeat)
        if (confirmRemove != null) {
            if (y < stripH) {
                mode = Mode.STRIP
                pressedStrip = CONFIRM_REMOVE + confirmSlots().indexOfFirst { it.contains(x, y) }.coerceAtLeast(-1)
                invalidate()
                return
            }
            // Typing on is a "no": the question goes, and the key is typed.
            confirmRemove = null
        }
        when {
            y < stripH && emojiQuery != null -> {
                mode = Mode.STRIP
                pressedStrip = when {
                    x < stripH -> -2
                    x < searchBoxRight() -> SEARCH_BOX
                    else -> searchResultSlots().indexOfFirst { it.contains(x, y) }
                        .takeIf { it in emojiResults.indices }?.let { SEARCH_RESULT + it } ?: -1
                }
                if (pressedStrip >= SEARCH_RESULT) actions.onKeyDown()
            }
            y < stripH -> {
                mode = Mode.STRIP
                pressedStrip = when {
                    x < stripH -> -2
                    wordGridButton && x >= stripRight() -> GRID_BUTTON
                    toolbarOpen -> -1
                    else -> stripSlots().indexOfFirst { it.contains(x, y) }
                }
                if (pressedStrip >= 0) handler.postDelayed(stripLongPress, STRIP_LONG_PRESS_MS)
            }
            arrowRow && y >= height - arrowH -> {
                mode = Mode.ARROW
                pressedArrow = arrowSlots().indexOfFirst { x >= it.left && x < it.right }.coerceIn(0, 3)
                actions.onKeyDown()
                actions.onArrow(arrowCodes[pressedArrow])
                handler.postDelayed(repeat, 400)
            }
            panel != Panel.KEYS -> panelDown(x, y)
            else -> keyDown(x, y)
        }
        invalidate()
    }

    private fun keyDown(x: Float, y: Float) {
        val hit = boxAt(x, y)?.let { spaceBeside(it, x) ?: it } ?: run { mode = Mode.NONE; return }
        val b = aimed(hit, x, y)
        pressedBox = b
        actions.onKeyDown()
        when (b.key.type) {
            KeyType.SPACE -> {
                mode = Mode.SPACE
                handler.postDelayed(longPress, SpaceGesture.LONG_PRESS_MS)
            }
            KeyType.BACKSPACE -> {
                mode = Mode.BACKSPACE
                handler.postDelayed(repeat, 400)
            }
            KeyType.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                actions.onShift(doubleTap = now - lastShiftTap < 350)
                lastShiftTap = now
                mode = Mode.NONE
            }
            else -> {
                mode = Mode.KEY
                if (b.key.popup.isNotEmpty() || b.key.hint == "mic") handler.postDelayed(longPress, 400)
            }
        }
    }

    private fun move(x: Float, y: Float) {
        lastX = x
        when (mode) {
            Mode.KEY -> {
                val b = pressedBox ?: return
                // A swipe has left its key; a fast, sloppy tap has only smeared on it.
                val far = TypingStroke.startsSwipe(hypot(x - downX, y - downY), downTime - lastTapAt, keyUnit) &&
                    !b.rect.contains(x, y)
                val letter = b.key.type == KeyType.CHAR && b.key.text.length == 1 && b.key.text[0].isLetter()
                if (far && swipeTyping && lettersPage && letter && emojiQuery == null) {
                    handler.removeCallbacks(longPress)
                    mode = Mode.GESTURE
                    trail.clear()
                    trail += GestureDecoder.Point(downX, downY)
                    trail += GestureDecoder.Point(x, y)
                    invalidate()
                }
            }
            Mode.GESTURE -> {
                trail += GestureDecoder.Point(x, y)
                invalidate()
            }
            Mode.POPUP -> trackPopup(x, y)
            Mode.SPACE -> {
                if (!SpaceGesture.startsCursor(x - downX, y - downY, keyUnit)) handler.removeCallbacks(longPress)
            }
            Mode.CURSOR -> {
                val steps = SpaceGesture.cursorSteps(x - cursorAnchorX, keyUnit)
                if (steps != cursorSent) {
                    actions.onCursorSteps(steps - cursorSent)
                    cursorSent = steps
                }
            }
            Mode.PANEL -> panelMove(y)
            Mode.STRIP -> if (hypot(x - downX, y - downY) > 12 * dp) handler.removeCallbacks(stripLongPress)
            else -> Unit
        }
    }

    private fun up(x: Float, y: Float) {
        handler.removeCallbacks(longPress)
        handler.removeCallbacks(stripLongPress)
        handler.removeCallbacks(repeat)
        val b = pressedBox
        when (mode) {
            Mode.KEY -> if (b != null) {
                val flick = if (b.key.type == KeyType.PERIOD) {
                    PeriodFlick.onRelease(x - downX, y - downY, SystemClock.uptimeMillis() - downTime, keyUnit)
                } else {
                    null
                }
                lastTapAt = SystemClock.uptimeMillis()
                if (flick != null) actions.onChar(flick) else tap(b)
            }
            Mode.GESTURE -> {
                trail += GestureDecoder.Point(x, y)
                if (b != null && TypingStroke.endsAsTap(trailLength(), SystemClock.uptimeMillis() - downTime, keyUnit)) {
                    lastTapAt = SystemClock.uptimeMillis()
                    tap(b)
                } else {
                    actions.onGesture(ArrayList(trail))
                }
                trail.clear()
            }
            Mode.POPUP -> {
                popupOptions.getOrNull(popupSelected)?.let { actions.onChar(it) }
                closePopup()
            }
            Mode.SPACE -> when (SpaceGesture.onRelease(x - downX, y - downY, SystemClock.uptimeMillis() - downTime,
                false, keyUnit, languageCount)) {
                SpaceGesture.Result.SPACE -> {
                    lastTapAt = SystemClock.uptimeMillis()
                    actions.onSpace(b?.takeIf { it.key.type == KeyType.SPACE }?.let { touchOn(it) })
                }
                SpaceGesture.Result.LANGUAGE_NEXT -> actions.onLanguageSwipe(true)
                SpaceGesture.Result.LANGUAGE_PREVIOUS -> actions.onLanguageSwipe(false)
                SpaceGesture.Result.NONE -> Unit
            }
            Mode.BACKSPACE -> if (repeats == 0) {
                if (quickDelete && x - downX < -keyUnit) actions.onDeleteWord() else actions.onBackspace()
            }
            Mode.STRIP -> stripUp(x, y)
            Mode.PANEL, Mode.CONTROL -> panelUp(x, y)
            else -> Unit
        }
        reset()
    }

    private fun tap(b: Box) {
        val k = b.key
        when (k.type) {
            KeyType.CHAR -> actions.onChar(k.text, touchOn(b))
            KeyType.COMMA, KeyType.PERIOD -> actions.onChar(k.text)
            KeyType.ENTER -> actions.onEnter()
            KeyType.SYMBOLS, KeyType.SYMBOLS_MORE, KeyType.ALPHA -> actions.onPageKey(k.type)
            KeyType.EMOJI -> actions.onTool(Tool.EMOJI)
            KeyType.SPACE -> actions.onSpace()
            else -> Unit
        }
    }

    /** Where the finger landed on [b], from its center, in key widths and heights. */
    private fun touchOn(b: Box): Touch? {
        val r = b.rect
        if (r.width() <= 0f || r.height() <= 0f) return null
        if (!isLetter(b)) return Touch((downX - r.centerX()) / r.width(), (downY - r.centerY()) / r.height())
        val o = aimOffset
        return Touch((downX - r.centerX()) / r.width() - o.dx, (downY - r.centerY()) / r.height() - o.dy, aimZone, o.dx, o.dy)
    }

    private fun stripUp(x: Float, y: Float) {
        if (emojiQuery != null) {
            if (y > stripH * 1.5f) return
            when {
                pressedStrip == -2 || pressedStrip == SEARCH_BOX -> actions.onEmojiSearch(false)
                pressedStrip >= SEARCH_RESULT -> emojiResults.getOrNull(pressedStrip - SEARCH_RESULT)?.let { actions.onEmoji(it) }
            }
            return
        }
        val word = confirmRemove
        if (word != null) {
            if (y > stripH * 1.5f) return
            val i = confirmSlots().indexOfFirst { it.contains(x, y.coerceAtMost(stripH - 1)) }
            // Anywhere but "Remove" is a cancel.
            confirmRemove = null
            if (i == 0 && pressedStrip == CONFIRM_REMOVE) actions.onRemoveSuggestion(word)
            return
        }
        if (y > stripH * 1.5f) return
        if (pressedStrip == -2) {
            toolbarOpen = !toolbarOpen
            return
        }
        if (pressedStrip == GRID_BUTTON) {
            panel = if (panel == Panel.WORDS) Panel.KEYS else Panel.WORDS
            return
        }
        if (toolbarOpen) {
            val i = toolSlots().indexOfFirst { x >= it.left && x < it.right }
            if (i >= 0) {
                toolbarOpen = false
                actions.onTool(tools[i].first)
            }
            return
        }
        val chip = clipChip
        if (chip != null && strip.all.none { it.kind == Suggestion.Kind.TYPED || it.kind == Suggestion.Kind.CORRECTION }) {
            actions.onPasteClip(chip)
            return
        }
        val s = shownSuggestions().getOrNull(pressedStrip) ?: return
        actions.onPick(s)
    }

    private fun panelDown(x: Float, y: Float) {
        scroller.forceFinished(true)
        velocity?.recycle()
        velocity = VelocityTracker.obtain()
        panelDragging = false
        lastPanelY = y
        mode = Mode.PANEL
        pressedClip = -1
        pressedWord = -1
        pressedControl = -1
        if (y >= gridBottom()) {
            mode = Mode.CONTROL
            val labels = controlLabels()
            val slots = controlSlots(labels.size, controlWeights())
            pressedControl = slots.indexOfFirst { x >= it.left && x < it.right }
            actions.onKeyDown()
            if (labels.getOrNull(pressedControl) == "⌫") {
                mode = Mode.BACKSPACE
                handler.postDelayed(repeat, 400)
            }
        } else if (panel == Panel.WORDS) {
            val i = wordCells().indexOfFirst { it.contains(x, y) }
            pressedWord = if (i in gridWords().indices) i else -1
            if (pressedWord >= 0) actions.onKeyDown()
        } else if (panel == Panel.CLIPBOARD && y >= gridTop()) {
            val i = ((y - gridTop() + panelScroll) / clipRowH()).toInt()
            pressedClip = if (i in clips.indices) i else -1
        }
    }

    private fun panelMove(y: Float) {
        if (panel == Panel.WORDS) return
        if (!panelDragging && abs(y - downY) > 8 * dp && downY >= gridTop()) {
            panelDragging = true
            pressedClip = -1
        }
        if (panelDragging) {
            val viewH = gridBottom() - gridTop()
            panelScroll = (panelScroll - (y - lastPanelY)).coerceIn(0f, maxScroll(viewH))
            lastPanelY = y
            invalidate()
        }
    }

    private fun panelUp(x: Float, y: Float) {
        if (mode == Mode.CONTROL) {
            controlTap(pressedControl)
            return
        }
        if (panelDragging) {
            val v = velocity ?: return
            v.computeCurrentVelocity(1000)
            val viewH = gridBottom() - gridTop()
            scroller.fling(0, panelScroll.toInt(), 0, -v.yVelocity.toInt(), 0, 0, 0, maxScroll(viewH).toInt())
            postInvalidateOnAnimation()
            return
        }
        when {
            y < gridTop() && panel == Panel.EMOJI -> {
                val tw = width / max(1, emojiGroups.size).toFloat()
                val i = (x / tw).toInt()
                groupStarts.getOrNull(i)?.let {
                    panelScroll = min(it, maxScroll(gridBottom() - gridTop()))
                    invalidate()
                }
            }
            panel == Panel.EMOJI -> {
                val cy = y - gridTop() + panelScroll
                emojiCells.firstOrNull { it.second.contains(x, cy) }?.let { actions.onEmoji(it.first) }
            }
            panel == Panel.CLIPBOARD -> clips.getOrNull(pressedClip)?.let { actions.onPasteClip(it) }
            panel == Panel.WORDS -> gridWords().getOrNull(pressedWord)?.let { actions.onPick(it) }
        }
    }

    private fun controlTap(i: Int) {
        when (controlLabels().getOrNull(i)) {
            "ABC" -> panel = Panel.KEYS
            "🔍" -> actions.onEmojiSearch(true)
            " " -> actions.onSpace()
            ",", "." -> actions.onChar(controlLabels()[i])
            "↵" -> actions.onEnter()
            "open ClipX" -> actions.onOpenClipX()
            "save to ClipX" -> clips.firstOrNull()?.let { actions.onSaveToClipX(it) }
            "clear" -> actions.onClearClips()
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            panelScroll = scroller.currY.toFloat()
            postInvalidateOnAnimation()
        }
    }

    /** How far the finger has traveled along [trail]. */
    private fun trailLength(): Float {
        var d = 0f
        for (i in 1 until trail.size) d += hypot(trail[i].x - trail[i - 1].x, trail[i].y - trail[i - 1].y)
        return d
    }

    private fun reset() {
        handler.removeCallbacks(longPress)
        handler.removeCallbacks(stripLongPress)
        handler.removeCallbacks(repeat)
        mode = Mode.NONE
        pressedBox = null
        pressedStrip = -1
        pressedArrow = -1
        pressedControl = -1
        pressedClip = -1
        pressedWord = -1
        closePopup()
        trail.clear()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
        velocity?.recycle()
        velocity = null
    }

    private companion object {
        /** [pressedStrip] for the confirmation's buttons: remove, then cancel. */
        const val CONFIRM_REMOVE = 10
        /** [pressedStrip] for the word-grid button. */
        const val GRID_BUTTON = -3
        /** [pressedStrip] for the emoji search's query box, and its first result. */
        const val SEARCH_BOX = -4
        const val SEARCH_RESULT = 100
        const val STRIP_LONG_PRESS_MS = 500L
        /** Held backspace: this many single letters after the 400 ms wait, then a word per [HOLD_WORD_MS]. */
        const val HOLD_LETTERS = 3
        const val HOLD_LETTER_MS = 70L
        const val HOLD_WORD_MS = 250L
    }
}
