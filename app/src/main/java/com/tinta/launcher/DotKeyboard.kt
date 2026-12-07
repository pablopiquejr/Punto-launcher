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
 * - Distribución como Gboard: ?123 para números y símbolos, =\< para más símbolos.
 * - Mantener pulsada una tecla abre sus opciones (fila de arriba: número; vocales: tildes) y se desliza para elegir.
 * - Mantener el espacio = cambiar de teclado.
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

    /**
     * [pops]: opciones al mantener pulsada (la primera queda elegida; se desliza para elegir otra).
     * [hint]: número pequeño en la esquina, como en Gboard. [target]: página a la que lleva una tecla de modo.
     */
    private class Key(val label: String, val w: Float = 1f, val type: Int = CHAR,
                      val pops: List<String> = emptyList(), val hint: String? = null, val target: Int = 0) {
        val rect = RectF()
    }

    companion object {
        private const val CHAR = 0
        private const val SHIFT = 1
        private const val BACK = 2
        private const val ENTER = 3
        private const val SPACE = 4
        private const val MODE = 5

        // Igual que Gboard en español: fila de arriba con números al mantener, vocales con sus tildes
        private val POPS = mapOf(
            "Q" to listOf("1"), "W" to listOf("2"), "E" to listOf("3", "é", "è", "ë", "ê"), "R" to listOf("4"),
            "T" to listOf("5"), "Y" to listOf("6"), "U" to listOf("7", "ú", "ü", "ù", "û"), "I" to listOf("8", "í", "ï", "ì", "î"),
            "O" to listOf("9", "ó", "ò", "ö", "ô", "º"), "P" to listOf("0"),
            "A" to listOf("á", "à", "ä", "â", "ª"), "C" to listOf("ç"), "N" to listOf("ñ"),
            "." to listOf("…", "?", "!", ",", ";", ":", "-", "'", "\""),
            "?" to listOf("¿"), "!" to listOf("¡"), "€" to listOf("$", "£", "¥", "¢"), "-" to listOf("_", "–", "—"),
            "\"" to listOf("«", "»", "“", "”"), "'" to listOf("‘", "’"), "%" to listOf("‰"),
        )
        private fun k(c: String, w: Float = 1f) = Key(c, w, pops = POPS[c] ?: emptyList())

        /** Página 0: letras. */
        private fun letters(): List<List<Key>> = listOf(
            "QWERTYUIOP".mapIndexed { i, c -> Key("$c", pops = POPS["$c"]!!, hint = "${(i + 1) % 10}") },
            "ASDFGHJKLÑ".map { k("$it") },
            listOf(Key("⇧", 1.5f, SHIFT)) + "ZXCVBNM".map { k("$it") } + Key("⌫", 1.5f, BACK),
            listOf(Key("?123", 1.5f, MODE, target = 1), k(","), Key(" ", 5f, SPACE), k("."), Key("↵", 1.5f, ENTER)),
        )

        /** Página 1: números y símbolos (como el ?123 de Gboard). */
        private fun symbols(): List<List<Key>> = listOf(
            "1234567890".map { k("$it") },
            listOf("@", "#", "€", "_", "&", "-", "+", "(", ")", "/").map { k(it) },
            listOf(Key("=\\<", 1.5f, MODE, target = 2)) + listOf("*", "\"", "'", ":", ";", "!", "?").map { k(it) } + Key("⌫", 1.5f, BACK),
            listOf(Key("ABC", 1.5f, MODE, target = 0), k(","), Key(" ", 5f, SPACE), k("."), Key("↵", 1.5f, ENTER)),
        )

        /** Página 2: más símbolos (el =\< de Gboard). */
        private fun symbols2(): List<List<Key>> = listOf(
            listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "∆").map { k(it) },
            listOf("£", "¥", "$", "¢", "^", "°", "=", "{", "}", "\\").map { k(it) },
            listOf(Key("?123", 1.5f, MODE, target = 1)) + listOf("%", "©", "®", "™", "✓", "[", "]").map { k(it) } + Key("⌫", 1.5f, BACK),
            listOf(Key("ABC", 1.5f, MODE, target = 0), k("<"), Key(" ", 5f, SPACE), k(">"), Key("↵", 1.5f, ENTER)),
        )
    }

    var listener: Listener? = null
    var shift = false
        set(v) { field = v; invalidate() }
    var capsLock = false
        set(v) { field = v; invalidate() }
    /** 0 letras, 1 números y símbolos, 2 más símbolos. */
    private var page = 0
        set(v) { field = v; rows = when (v) { 1 -> symbols(); 2 -> symbols2(); else -> letters() }; popup = null; requestLayout(); invalidate() }
    var symbols: Boolean
        get() = page != 0
        set(v) { page = if (v) 1 else 0 }
    var enterLabel = "↵"

    private var rows = letters()
    private val d = resources.displayMetrics.density
    // Medidas parecidas a Gboard: teclas bajas y bien separadas
    private val keyH = 46f * d
    private val gap = 6f * d      // entre teclas de una fila
    private val vGap = 10f * d    // entre filas
    private val pad = 5f * d
    // ventanita de opciones al mantener pulsada
    private var popup: List<String>? = null
    private var popupSel = 0
    private val popupRect = RectF()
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
            val raw = if (Build.VERSION.SDK_INT >= 30) maxOf(
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                insets.getInsets(WindowInsets.Type.tappableElement()).bottom)
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            // Con gestos, Android pinta debajo del teclado los botones "ocultar" y "cambiar teclado":
            // se deja siempre hueco suficiente para ellos (la barra con gestos mide menos que esos botones)
            val b = if (raw > 0) maxOf(raw, (52 * d).toInt()) else 0
            if (b != bottomInset) { bottomInset = b; requestLayout() }
            insets
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); requestApplyInsets() }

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
        val h = (pad * 2 + rows.size * keyH + (rows.size - 1) * vGap + 6 * d).toInt() + bottomInset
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
            y += keyH + vGap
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
                // las letras se ven en minúscula y pasan a mayúscula con ⇧, como en Gboard
                CHAR -> if (k.label.length == 1 && k.label[0].isLetter()) caseOf(k.label) else k.label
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
            // número pequeño en la esquina de la fila de arriba (mantener = número)
            k.hint?.let { drawDots(c, it, k.rect.right - 7 * d, k.rect.top + 8 * d, 1.1f * d, dim) }
            if (k.type == SHIFT && capsLock) { paint.color = accent; c.drawCircle(k.rect.centerX(), k.rect.bottom - 7 * d, 2f * d, paint) }
        }
        drawPopup(c)
    }

    /** Marcas de las letras con tilde (posiciones columna/fila por encima del glifo 5×7). */
    private val MARKS = mapOf(
        '\u0301' to listOf(3 to -2, 2 to -1), '\u0300' to listOf(1 to -2, 2 to -1),
        '\u0308' to listOf(1 to -1, 3 to -1), '\u0302' to listOf(1 to -1, 2 to -2, 3 to -1),
        '\u0303' to listOf(0 to -1, 1 to -2, 2 to -1, 3 to -2),
    )

    private fun drawDots(c: Canvas, text: String, cx: Float, cy: Float, dot: Float, color: Int) {
        if (text.isEmpty()) return
        // una letra con tilde (é, ü, ô…): la base y la marca encima, en puntos
        val nfd = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        if (text.length == 1 && nfd.length == 2 && MARKS.containsKey(nfd[1]) && DotFont.canRenderExact(nfd.substring(0, 1))) {
            val lowerCase = nfd[0].isLowerCase()
            // la marca va separada de la letra por una fila vacía (si no, í / ì / ï no se distinguen)
            val shift = if (lowerCase) dot * 0.5f else dot * 1.5f
            val top = cy - DotFont.H * dot / 2f + shift
            val left = cx - (DotFont.W * dot) / 2f
            paint.color = color
            val g = DotFont.glyph(nfd[0])
            // en minúscula se quitan las dos filas de arriba (el punto de la i): ahí va la marca
            for (r in (if (lowerCase) 2 else 0) until DotFont.H) for (col in 0 until DotFont.W) if (g[r * DotFont.W + col])
                c.drawCircle(left + col * dot + dot / 2, top + r * dot + dot / 2, dot * 0.42f, paint)
            val k = if (lowerCase) 1 else -1
            for ((col, row) in MARKS[nfd[1]]!!) c.drawCircle(left + col * dot + dot / 2, top + (row + k) * dot + dot / 2, dot * 0.42f, paint)
            return
        }
        val t = when {
            DotFont.canRenderExact(text) -> text // respeta minúsculas
            DotFont.canRender(text) -> DotFont.normalize(text)
            else -> text
        }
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
            val dy = maxOf(k.rect.top - y, 0f, y - k.rect.bottom) * gap / vGap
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
            k.pops.size == 1 -> {
                longFired = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                listener?.text(caseOf(k.pops[0]))
            }
            k.pops.size > 1 -> {
                longFired = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                openPopup(k)
            }
        }
    }

    private fun openPopup(k: Key) {
        val opts = k.pops
        val cw = maxOf(k.rect.width(), 34f * d)
        val w = cw * opts.size
        var left = k.rect.left
        if (left + w > width - pad) left = width - pad - w
        if (left < pad) left = pad
        popupRect.set(left, k.rect.top - keyH - 8 * d, left + w, k.rect.top - 8 * d)
        if (popupRect.top < 0) popupRect.offset(0f, -popupRect.top)
        popup = opts; popupSel = 0
        invalidate()
    }

    private fun selectPopup(x: Float) {
        val opts = popup ?: return
        val cw = popupRect.width() / opts.size
        val sel = ((x - popupRect.left) / cw).toInt().coerceIn(0, opts.size - 1)
        if (sel != popupSel) { popupSel = sel; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); invalidate() }
    }

    private fun drawPopup(c: Canvas) {
        val opts = popup ?: return
        paint.color = keyBg2; paint.alpha = 255
        val r = 12f * d
        paint.color = mix(bg, fg, 0.18f)
        c.drawRoundRect(popupRect.left - 4 * d, popupRect.top - 4 * d, popupRect.right + 4 * d, popupRect.bottom + 4 * d, r, r, paint)
        val cw = popupRect.width() / opts.size
        for ((i, o) in opts.withIndex()) {
            val cell = RectF(popupRect.left + i * cw, popupRect.top, popupRect.left + (i + 1) * cw, popupRect.bottom)
            if (i == popupSel) { paint.color = accent; c.drawRoundRect(cell, 9f * d, 9f * d, paint) }
            drawDots(c, caseOf(o), cell.centerX(), cell.centerY(), 2.8f * d, if (i == popupSel) Color.WHITE else fg)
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
                if (popup != null) { selectPopup(e.x); return true }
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
                val opts = popup
                if (opts != null) { popup = null; listener?.text(caseOf(opts[popupSel])) }
                else if (k != null && !longFired) release(k)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress); handler.removeCallbacks(repeatDelete)
                pressed = null; popup = null; invalidate()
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
            MODE -> page = k.target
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
