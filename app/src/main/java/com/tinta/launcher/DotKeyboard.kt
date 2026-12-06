package com.tinta.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager

/**
 * Teclado con teclas dibujadas en matriz de puntos.
 * - Mayúsculas: un toque = una letra; doble toque = bloqueo. Se activa solo al empezar frase.
 * - Mantener pulsada una vocal = vocal con tilde; mantener Q..P = número; mantener el espacio = cambiar de teclado.
 * - Mantener borrar = borrado continuo.
 */
class DotKeyboardService : InputMethodService() {
    private var view: KeyboardView? = null

    override fun onCreateInputView(): View = KeyboardView(this).also { kv ->
        view = kv
        kv.listener = object : KeyboardView.Listener {
            override fun text(s: String) = commit(s)
            override fun backspace() = delete()
            override fun enter() = doEnter()
            override fun switchIme() {
                getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            }
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        val kv = view ?: return
        kv.applyTheme()
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        kv.symbols = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
        kv.enterLabel = when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_SEND -> "↵"
            else -> "↵"
        }
        updateShift()
    }

    private fun updateShift() {
        val kv = view ?: return
        if (kv.capsLock) return
        val ic = currentInputConnection ?: return
        val type = currentInputEditorInfo?.inputType ?: 0
        kv.shift = type != 0 && ic.getCursorCapsMode(type) != 0
    }

    private fun commit(s: String) {
        val ic = currentInputConnection ?: return
        ic.commitText(s, 1)
        view?.let { if (it.shift && !it.capsLock && s.length == 1 && s[0].isLetter()) it.shift = false }
        if (s == " " || s == "." || s == "?" || s == "!") updateShift()
    }

    private fun delete() {
        val ic = currentInputConnection ?: return
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) ic.commitText("", 1)
        else {
            val before = ic.getTextBeforeCursor(2, 0)
            val n = if (before != null && before.length == 2 && Character.isSurrogatePair(before[0], before[1])) 2 else 1
            ic.deleteSurroundingText(n, 0)
        }
        updateShift()
    }

    private fun doEnter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnter = ((info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val multiLine = ((info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        if (!noEnter && !multiLine && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
        updateShift()
    }
}

class KeyboardView(ctx: Context) : View(ctx) {

    interface Listener {
        fun text(s: String)
        fun backspace()
        fun enter()
        fun switchIme()
    }

    private class Key(val label: String, val w: Float = 1f, val type: Int = CHAR, val alt: String? = null) {
        val rect = RectF()
    }

    companion object {
        private const val CHAR = 0
        private const val SHIFT = 1
        private const val BACK = 2
        private const val ENTER = 3
        private const val SPACE = 4
        private const val MODE = 5

        private val ACCENTS = mapOf("A" to "Á", "E" to "É", "I" to "Í", "O" to "Ó", "U" to "Ú", "N" to "Ñ")
        private val DIGITS = mapOf("Q" to "1", "W" to "2", "R" to "4", "T" to "5", "Y" to "6", "P" to "0")

        private fun letters(): List<List<Key>> = listOf(
            "QWERTYUIOP".map { c -> Key("$c", alt = ACCENTS["$c"] ?: DIGITS["$c"]) },
            "ASDFGHJKLÑ".map { c -> Key("$c", alt = ACCENTS["$c"]) },
            listOf(Key("⇧", 1.5f, SHIFT)) + "ZXCVBNM".map { c -> Key("$c", alt = ACCENTS["$c"]) } + Key("⌫", 1.5f, BACK),
            listOf(Key("123", 1.5f, MODE), Key(",", 1f), Key(" ", 5f, SPACE), Key(".", 1f), Key("↵", 1.5f, ENTER)),
        )

        private fun symbols(): List<List<Key>> = listOf(
            "1234567890".map { Key("$it") },
            listOf("@", "#", "€", "%", "&", "-", "+", "(", ")", "/").map { Key(it) },
            listOf("¿", "?", "¡", "!", "\"", "'", ":", ";").map { Key(it) } + Key("⌫", 1.5f, BACK),
            listOf(Key("ABC", 1.5f, MODE), Key(",", 1f), Key(" ", 5f, SPACE), Key(".", 1f), Key("↵", 1.5f, ENTER)),
        )
    }

    var listener: Listener? = null
    var shift = false
        set(v) { field = v; invalidate() }
    var capsLock = false
        set(v) { field = v; invalidate() }
    var symbols = false
        set(v) { field = v; rows = if (v) symbols() else letters(); requestLayout(); invalidate() }
    var enterLabel = "↵"

    private var rows = letters()
    private val d = resources.displayMetrics.density
    private val keyH = 54f * d
    private val gap = 5f * d
    private val pad = 4f * d
    private var bottomInset = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private var pressed: Key? = null
    private var longFired = false
    private var lastShiftTap = 0L

    // Colores (del fondo elegido en Punto)
    private var bg = Color.BLACK
    private var keyBg = Color.rgb(28, 28, 28)
    private var keyBg2 = Color.rgb(18, 18, 18)
    private var fg = Color.WHITE
    private var dim = Color.GRAY
    private var accent = Color.rgb(215, 25, 33)

    init {
        applyTheme()
        isHapticFeedbackEnabled = true
        setOnApplyWindowInsetsListener { _, insets ->
            val b = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            if (b != bottomInset) { bottomInset = b; requestLayout() }
            insets
        }
    }

    fun applyTheme() {
        val pal = Wallpapers.byId(Config(context).wallpaper).palette
        bg = pal.bg
        fg = pal.fg
        dim = pal.dim
        accent = pal.accent
        keyBg = mix(pal.bg, pal.fg, if (pal.isLight) 0.07f else 0.11f)
        keyBg2 = mix(pal.bg, pal.fg, if (pal.isLight) 0.16f else 0.05f)
        invalidate()
    }

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val h = (pad * 2 + rows.size * keyH + (rows.size - 1) * gap + 6 * d).toInt() + bottomInset
        setMeasuredDimension(MeasureSpec.getSize(wSpec), h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = layoutKeys()

    private fun layoutKeys() {
        val unitsMax = 10f
        val unit = (width - pad * 2 - gap * (unitsMax - 1)) / unitsMax
        var y = pad + 3 * d
        for (row in rows) {
            val total = row.sumOf { it.w.toDouble() }.toFloat()
            val rowW = total * unit + (row.size - 1) * gap + (total - row.size) * gap
            var x = (width - rowW) / 2f
            for (k in row) {
                val kw = k.w * unit + (k.w - 1f) * gap
                k.rect.set(x, y, x + kw, y + keyH)
                x += kw + gap
            }
            y += keyH + gap
        }
    }

    override fun onDraw(c: Canvas) {
        if (rows.first().first().rect.isEmpty) layoutKeys()
        c.drawColor(bg)
        val radius = 10f * d
        for (row in rows) for (k in row) {
            val isPressed = k === pressed
            val special = k.type != CHAR && k.type != SPACE
            paint.color = when {
                isPressed -> fg
                k.type == ENTER -> accent
                k.type == SHIFT && (shift || capsLock) -> fg
                special -> keyBg2
                else -> keyBg
            }
            c.drawRoundRect(k.rect, radius, radius, paint)
            val labelColor = when {
                isPressed -> bg
                k.type == ENTER -> Color.WHITE
                k.type == SHIFT && (shift || capsLock) -> bg
                k.type == MODE -> dim
                else -> fg
            }
            val text = when (k.type) {
                ENTER -> enterLabel
                SPACE -> ""
                else -> k.label
            }
            val dot = when {
                text.length > 1 -> 2.0f * d
                k.type == SHIFT || k.type == BACK || k.type == ENTER -> 3.4f * d
                else -> 3.0f * d
            }
            drawDots(c, text, k.rect.centerX(), k.rect.centerY(), dot, labelColor)
            if (k.type == SPACE) { // tres puntos discretos
                paint.color = dim
                for (i in -1..1) c.drawCircle(k.rect.centerX() + i * 6 * d, k.rect.centerY(), 1.4f * d, paint)
            }
            k.alt?.let {
                // pista de la pulsación larga: tilde, Ñ o número
                val hint = if (it in listOf("Á", "É", "Í", "Ó", "Ú")) "´" else it
                if (!symbols) drawDots(c, hint, k.rect.right - 8 * d, k.rect.top + 9 * d, 1.1f * d, dim)
            }
            if (k.type == SHIFT && capsLock) { paint.color = accent; c.drawCircle(k.rect.centerX(), k.rect.bottom - 7 * d, 2f * d, paint) }
        }
    }

    private fun drawDots(c: Canvas, text: String, cx: Float, cy: Float, dot: Float, color: Int) {
        if (text.isEmpty()) return
        val t = if (DotFont.canRender(text)) DotFont.normalize(text) else text
        if (!DotFont.canRender(t)) {
            paint.color = color; paint.textSize = dot * 8f; paint.textAlign = Paint.Align.CENTER
            c.drawText(text, cx, cy + dot * 3f, paint); return
        }
        val w = t.length * (DotFont.W + 1) * dot - dot
        var x = cx - w / 2f
        val top = cy - DotFont.H * dot / 2f
        paint.color = color
        for (ch in t) {
            val g = DotFont.glyph(ch)
            for (r in 0 until DotFont.H) for (col in 0 until DotFont.W) if (g[r * DotFont.W + col])
                c.drawCircle(x + col * dot + dot / 2, top + r * dot + dot / 2, dot * 0.42f, paint)
            x += (DotFont.W + 1) * dot
        }
    }

    private fun keyAt(x: Float, y: Float): Key? {
        var best: Key? = null; var bestD = Float.MAX_VALUE
        for (row in rows) for (k in row) {
            if (k.rect.contains(x, y)) return k
            val dx = maxOf(k.rect.left - x, 0f, x - k.rect.right)
            val dy = maxOf(k.rect.top - y, 0f, y - k.rect.bottom)
            val dd = dx * dx + dy * dy
            if (dd < bestD) { bestD = dd; best = k }
        }
        return if (bestD < (gap * 2) * (gap * 2)) best else null
    }

    private val longPress = Runnable {
        val k = pressed ?: return@Runnable
        when {
            k.type == BACK -> { longFired = true; repeatDelete.run() }
            k.type == SPACE -> { longFired = true; listener?.switchIme() }
            k.alt != null && !symbols -> {
                longFired = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                listener?.text(caseOf(k.alt))
            }
        }
    }

    private val repeatDelete = object : Runnable {
        override fun run() {
            if (pressed?.type != BACK) return
            listener?.backspace()
            handler.postDelayed(this, 55)
        }
    }

    private fun caseOf(s: String) = if (shift || capsLock) s.uppercase() else s.lowercase()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val k = keyAt(e.x, e.y) ?: return true
                pressed = k; longFired = false
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                handler.postDelayed(longPress, if (k.type == BACK) 380L else 420L)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val k = keyAt(e.x, e.y)
                if (k !== pressed && pressed?.type != BACK) {
                    handler.removeCallbacks(longPress)
                    pressed = k; longFired = false
                    if (k != null) handler.postDelayed(longPress, 420L)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeatDelete)
                val k = pressed
                pressed = null
                if (k != null && !longFired) release(k)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeatDelete)
                pressed = null; invalidate()
            }
        }
        return true
    }

    private fun release(k: Key) {
        when (k.type) {
            CHAR -> listener?.text(caseOf(k.label))
            SPACE -> listener?.text(" ")
            BACK -> listener?.backspace()
            ENTER -> listener?.enter()
            MODE -> symbols = !symbols
            SHIFT -> {
                val now = System.currentTimeMillis()
                when {
                    capsLock -> { capsLock = false; shift = false }
                    now - lastShiftTap < 350 -> { capsLock = true; shift = true }
                    else -> shift = !shift
                }
                lastShiftTap = now
            }
        }
    }
}
