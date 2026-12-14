package com.tinta.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View

/**
 * Texto dibujado como una matriz de puntos (5×7 por carácter).
 * - [dot]: separación entre puntos en px (el diámetro es ~80 % de ella).
 * - [ghost]: si se indica un color, los puntos apagados también se dibujan, tenues, como un panel LED.
 * - [accentChars]: posiciones del texto que se pintan con el color de acento.
 * Si el texto no cabe se recorta con "..", y si tiene caracteres que la matriz no conoce
 * (otros alfabetos, emoji) se dibuja con una fuente monoespaciada normal.
 */
/**
 * Cuadrícula de LEDs común a toda la pantalla de inicio: el fondo pone un punto cada [pitch] px
 * empezando en ([ox], [oy]) (coordenadas de ventana). Los textos usan como punto una división exacta
 * de [pitch] (pitch/1, /2, /3…) y se colocan sobre esa misma rejilla, así que sus puntos caen
 * justo encima de los del fondo o en divisiones exactas entre ellos: nada queda descuadrado.
 */
object LedGrid {
    var pitch = 0f
    var ox = 0f
    var oy = 0f
    val active get() = pitch > 0f

    // ---- Bombillas: cada LED del fondo solo luce un color, y manda la capa de encima ----
    /** Radio de una bombilla del fondo (px). Un punto de delante que la toque la "ocupa". */
    var bulbR = 0f
    /** Se llama cuando cambia qué bombillas ocupan los elementos de delante (para redibujar el fondo). */
    var onMaskChanged: (() -> Unit)? = null
    private val masks = HashMap<Any, Set<Long>>()
    /** Bombillas del fondo ocupadas por algún elemento de delante: el fondo no las pinta. */
    @Volatile var taken: Set<Long> = emptySet()
        private set

    fun id(col: Int, row: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xffffffffL)

    /** Si un punto de delante (centro en ventana [wx],[wy], radio [r]) toca una bombilla, la apunta en [out].
     *  Solo cuenta si el punto se ve de verdad (dentro de [vis]; p. ej. no recortado por un scroll). */
    fun claim(wx: Float, wy: Float, r: Float, out: MutableSet<Long>, vis: android.graphics.Rect? = null) {
        if (!active || bulbR <= 0f) return
        if (vis != null && !vis.contains(wx.toInt(), wy.toInt())) return
        val col = Math.round((wx - ox) / pitch); val row = Math.round((wy - oy) / pitch)
        val dx = wx - (ox + col * pitch); val dy = wy - (oy + row * pitch)
        val reach = bulbR + r
        if (dx * dx + dy * dy < reach * reach) out += id(col, row)
    }

    fun setMask(owner: Any, s: Set<Long>) {
        val old = masks[owner] ?: emptySet()
        if (old == s) return
        if (s.isEmpty()) masks.remove(owner) else masks[owner] = s
        taken = masks.values.flatten().toHashSet()
        onMaskChanged?.invoke()
    }

    fun reset() { masks.clear(); claimants.clear(); taken = emptySet() }

    // ---- que ninguna reserva se quede vieja ----
    // Una vista que se mueve sin redibujarse (se abre el teclado, scroll, cambia el diseño) dejaría sus
    // bombillas apagadas en el sitio antiguo: parecerían píxeles muertos. Antes de cada fotograma se
    // comprueba dónde está cada una y, si se ha movido o dejado de verse, se corrige.
    private class Seen(val x: Int, val y: Int, val vis: android.graphics.Rect)
    private val claimants = HashMap<android.view.View, Seen>()
    private val tmpLoc = IntArray(2)
    private val tmpVis = android.graphics.Rect()

    /** Lo llama cada vista al dibujarse: posición en ventana y zona visible con la que reservó. */
    fun drawn(v: android.view.View, x: Int, y: Int, vis: android.graphics.Rect?) {
        claimants[v] = Seen(x, y, android.graphics.Rect(vis ?: android.graphics.Rect()))
    }

    fun forget(v: android.view.View) { claimants.remove(v); setMask(v, emptySet()) }

    /** Antes de cada fotograma (desde el inicio). */
    fun revalidate() {
        if (claimants.isEmpty()) return
        for ((v, s) in claimants.entries.toList()) {
            if (!v.isAttachedToWindow) { forget(v); continue }
            val shown = v.isShown && v.getGlobalVisibleRect(tmpVis)
            if (!shown) { if (masks.containsKey(v)) setMask(v, emptySet()); continue }
            v.getLocationInWindow(tmpLoc)
            if (tmpLoc[0] != s.x || tmpLoc[1] != s.y || tmpVis != s.vis) v.invalidate()
        }
    }

    /** Tamaño de punto permitido más cercano a [dot] (o el mayor que no lo supere, si [floor]). */
    /** Permite tamaños de punto de un tercio de la cuadrícula (tamaño de letra distinto del normal). */
    var thirds = false

    fun snap(dot: Float, floor: Boolean = false): Float {
        if (!active || dot <= 0f) return dot
        // solo mitades, cuartos, octavos…: así cada punto pequeño que cae entre dos bombillas
        // queda justo en el centro (y los de nivel inferior, centrados entre dos del nivel de arriba)
        val ratio = pitch / dot
        if (thirds) {
            // con letra más grande o más pequeña también se permiten tercios de la cuadrícula
            val ns = intArrayOf(1, 2, 3, 4, 6, 8, 12, 16)
            val n = if (floor) ns.firstOrNull { it >= ratio - 1e-3f } ?: 16
                else ns.minBy { kotlin.math.abs(kotlin.math.ln(it / ratio)) }
            return pitch / n
        }
        val e = if (floor) kotlin.math.ceil(kotlin.math.log2(ratio) - 1e-3f) else Math.round(kotlin.math.log2(ratio)).toFloat()
        val n = 1 shl e.toInt().coerceIn(0, 4)
        return pitch / n
    }

    /** Desplazamiento a sumar a una coordenada de ventana [v] para que caiga en la rejilla de paso [step]. */
    fun shift(v: Float, origin: Float, step: Float): Float {
        var d = (origin - v) % step
        if (d > step / 2) d -= step
        if (d < -step / 2) d += step
        return d
    }
}

class DotTextView(ctx: Context) : View(ctx) {
    /** Encajar en la cuadrícula de LEDs del fondo ([LedGrid]). */
    var grid = false
        set(v) { field = v; requestLayout(); invalidate() }
    private val loc = IntArray(2)
    private val claimed = HashSet<Long>()
    private val vis = android.graphics.Rect()
    /** Radio de cada punto respecto a su paso (0.4 normal; más = puntos más gordos). */
    var radius = 0.4f
        set(v) { field = v; invalidate() }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); LedGrid.forget(this) }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) LedGrid.setMask(this, emptySet())
    }

    /** Texto tal cual, sin traducir (lo que escribe el usuario en el buscador). */
    var raw = false
    var text: String = ""
        set(v) { field = if (raw) v else I18n.tr(v); requestLayout(); invalidate() }
    var dot: Float = 6f
        set(v) { field = v; requestLayout(); invalidate() }
    var color: Int = 0xFFFFFFFF.toInt()
        set(v) { field = v; invalidate() }
    var ghost: Int? = null
        set(v) { field = v; invalidate() }
    var accent: Int = 0xFFD71921.toInt()
    var accentChars: Set<Int> = emptySet()
        set(v) { field = v; invalidate() }
    /** Dibuja un bloque-cursor parpadeante al final (para la barra de búsqueda). */
    var cursorOn = false
        set(v) { field = v; invalidate() }
    /** Cursor con puntos gruesos (uno sí, uno no), como los botones de bombillas. */
    var cursorBig = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

    private var dotDrawn = 6f
    private val charW get() = (DotFont.W + 1) * dotDrawn
    /** Los dos puntos van en una celda estrecha de 3 columnas (las 3 centrales de su dibujo), con fondo también de 3. */
    private fun narrow(ch: Char) = ch == ':'
    private fun narrowCount(t: CharSequence) = t.count { narrow(it) }

    /** 0 izquierda, 1 centro, 2 derecha */
    var align = 0
        set(v) { field = v; invalidate() }

    private fun startX(contentW: Float): Float {
        val avail = width - paddingLeft - paddingRight
        return paddingLeft + when (align) { 1 -> (avail - contentW) / 2f; 2 -> avail - contentW; else -> 0f }.coerceAtLeast(0f)
    }

    /** Si es true, el tamaño de punto se reduce lo necesario para que el texto quepa a lo ancho. */
    var fitWidth = false

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val n = (if (DotFont.canRender(text)) DotFont.normalize(text).length else text.length) + if (cursorOn) 1 else 0
        if (fitWidth && n > 0 && MeasureSpec.getMode(wSpec) != MeasureSpec.UNSPECIFIED) {
            val avail = MeasureSpec.getSize(wSpec) - paddingLeft - paddingRight
            dotDrawn = minOf(dot, avail / ((DotFont.W + 1) * n - 1f))
            if (grid) dotDrawn = LedGrid.snap(dotDrawn, floor = true)
        } else dotDrawn = if (grid) LedGrid.snap(dot) else dot
        val dot = dotDrawn
        val wantW = (n * charW - narrowCount(text) * 2 * dot + paddingLeft + paddingRight).toInt()
        val wantH = (DotFont.H * dot + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(resolveSize(wantW, wSpec), resolveSize(wantH, hSpec))
    }

    override fun onDraw(c: Canvas) {
        val dot = dotDrawn
        val avail = width - paddingLeft - paddingRight
        var top = paddingTop + (height - paddingTop - paddingBottom - DotFont.H * dot) / 2f

        if (!DotFont.canRender(text)) {
            LedGrid.setMask(this, emptySet())
            fallback.color = color
            fallback.textSize = DotFont.H * dot * 1.15f
            val t = android.text.TextUtils.ellipsize(text, android.text.TextPaint(fallback), avail.toFloat(),
                android.text.TextUtils.TruncateAt.END).toString()
            c.drawText(t, startX(fallback.measureText(t)), top + DotFont.H * dot * 0.95f, fallback)
            return
        }

        var s = DotFont.normalize(text)
        val maxChars = ((avail + dot) / charW).toInt().coerceAtLeast(1) // el último carácter no necesita hueco
        val reserve = if (cursorOn) 1 else 0
        if (s.length + reserve > maxChars) s = s.take((maxChars - reserve - 2).coerceAtLeast(0)) + ".."

        val r = dot * radius
        val chars = s.length + reserve
        val textW = chars * charW - dot - narrowCount(s) * 2 * dot
        var x0 = startX(textW)
        val claiming = grid && LedGrid.active && getGlobalVisibleRect(vis)
        claimed.clear()
        if (grid && LedGrid.active) {
            // centros de los puntos sobre la rejilla común
            getLocationInWindow(loc)
            var sx = LedGrid.shift(loc[0] + x0 + dot / 2, LedGrid.ox, dot)
            // que el ajuste no saque el texto de su caja
            if (sx > 0 && x0 + textW + sx > width - paddingRight + 0.5f) sx -= dot
            if (sx < 0 && x0 + sx < paddingLeft - 0.5f) sx += dot
            x0 += sx
            top += LedGrid.shift(loc[1] + top + dot / 2, LedGrid.oy, dot)
        }
        s.forEachIndexed { i, ch ->
            val g = DotFont.glyph(ch)
            val on = if (i in accentChars) accent else color
            val nar = narrow(ch)
            val first = if (nar) 1 else 0
            val last = if (nar) DotFont.W - 2 else DotFont.W - 1
            for (row in 0 until DotFont.H) for (col in first..last) {
                val lit = g[row * DotFont.W + col]
                if (lit) paint.color = on else paint.color = ghost ?: continue
                val cx = x0 + (col - first) * dot + dot / 2
                c.drawCircle(cx, top + row * dot + dot / 2, r, paint)
                if (claiming) LedGrid.claim(loc[0] + cx, loc[1] + top + row * dot + dot / 2, r, claimed, vis)
            }
            x0 += if (nar) charW - 2 * dot else charW
        }
        if (cursorOn && cursorBig && grid && LedGrid.active) {
            // cursor grande: con las mismas bombillas que el fondo (y que los tres puntos de ajustes)
            paint.color = accent
            val P = LedGrid.pitch; val rc = P * 0.36f
            // bloque de 2×3 bombillas (6 puntos), pegado a la última letra y centrado en la altura del texto
            var bx = x0 + dot / 2; bx += LedGrid.shift(loc[0] + bx, LedGrid.ox, P); if (bx < x0 - 0.5f) bx += P
            var by = top + DotFont.H * dot / 2 - P; by += LedGrid.shift(loc[1] + by, LedGrid.oy, P)
            for (j in 0 until 3) for (i in 0 until 2) {
                val xx = bx + i * P; val yy = by + j * P
                c.drawCircle(xx, yy, rc, paint)
                if (claiming) LedGrid.claim(loc[0] + xx, loc[1] + yy, rc, claimed, vis)
            }
        } else if (cursorOn) {
            paint.color = accent
            val step = if (cursorBig) 2 else 1
            val rc = if (cursorBig) dot * 0.8f else r
            for (row in 0 until DotFont.H step step) for (col in 0 until DotFont.W step step) {
                c.drawCircle(x0 + col * dot + dot / 2, top + row * dot + dot / 2, rc, paint)
                if (claiming) LedGrid.claim(loc[0] + x0 + col * dot + dot / 2, loc[1] + top + row * dot + dot / 2, rc, claimed, vis)
            }
        }
        LedGrid.setMask(this, if (claiming) HashSet(claimed) else emptySet())
        if (grid && LedGrid.active) LedGrid.drawn(this, loc[0], loc[1], if (claiming) vis else null)
    }
}

/**
 * [n] bombillas seguidas encendidas en [color], del mismo tamaño que los LEDs del fondo y sobre ellos
 * (p. ej. los tres puntos de ajustes). Si la rejilla no está activa, usa [fallbackPitch].
 */
class BulbDots(ctx: android.content.Context, private val n: Int, color: Int) : android.view.View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    var fallbackPitch = 12f * d
    private val loc = IntArray(2)
    private val vis = android.graphics.Rect()
    private val claimed = HashSet<Long>()
    private val pitch get() = if (LedGrid.active) LedGrid.pitch else fallbackPitch

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = (n * pitch + paddingLeft + paddingRight).toInt()
        val h = (pitch + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(resolveSize(w, wSpec), resolveSize(h, hSpec))
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); LedGrid.forget(this) }

    override fun onDraw(c: Canvas) {
        val p = pitch
        val r = p * 0.36f
        // a la derecha del hueco y centrado en vertical
        var x0 = width - paddingRight - (n - 1) * p - p / 2
        var y0 = paddingTop + (height - paddingTop - paddingBottom) / 2f
        claimed.clear()
        val active = LedGrid.active
        val shown = active && getGlobalVisibleRect(vis)
        if (active) {
            getLocationInWindow(loc)
            x0 += LedGrid.shift(loc[0] + x0, LedGrid.ox, p)
            y0 += LedGrid.shift(loc[1] + y0, LedGrid.oy, p)
        }
        for (i in 0 until n) {
            val cx = x0 + i * p
            c.drawCircle(cx, y0, r, paint)
            if (shown) LedGrid.claim(loc[0] + cx, loc[1] + y0, r, claimed, vis)
        }
        if (active) {
            LedGrid.setMask(this, HashSet(claimed))
            LedGrid.drawn(this, loc[0], loc[1], if (shown) vis else null)
        }
    }
}

/**
 * Dibujo pequeño hecho con puntos gruesos (p. ej. la flecha del buscador): cada '#' de [rows] es un
 * punto, separados [stepFrac] de la cuadrícula y de radio [rFrac] del paso, centrados en la vista.
 */
class BulbGlyph(ctx: android.content.Context, private val rows: List<String>, color: Int,
                private val stepFrac: Float = 0.5f, private val rFrac: Float = 0.4f) : android.view.View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val loc = IntArray(2)
    private val vis = android.graphics.Rect()
    private val claimed = HashSet<Long>()
    private val cols = rows.maxOf { it.length }
    private val step get() = (if (LedGrid.active) LedGrid.pitch else 12f * d) * stepFrac

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val s = step
        val w = (cols * s + paddingLeft + paddingRight).toInt()
        val h = (rows.size * s + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(resolveSize(w, wSpec), resolveSize(h, hSpec))
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); LedGrid.forget(this) }

    override fun onDraw(c: Canvas) {
        val s = step
        val r = s * rFrac
        var x0 = paddingLeft + s / 2
        var y0 = paddingTop + (height - paddingTop - paddingBottom - rows.size * s) / 2f + s / 2
        claimed.clear()
        val active = LedGrid.active
        val shown = active && getGlobalVisibleRect(vis)
        if (active) {
            getLocationInWindow(loc)
            x0 += LedGrid.shift(loc[0] + x0, LedGrid.ox, s)
            y0 += LedGrid.shift(loc[1] + y0, LedGrid.oy, s)
        }
        rows.forEachIndexed { j, line ->
            line.forEachIndexed { i, ch ->
                if (ch != '#') return@forEachIndexed
                val cx = x0 + i * s; val cy = y0 + j * s
                c.drawCircle(cx, cy, r, paint)
                if (shown) LedGrid.claim(loc[0] + cx, loc[1] + cy, r, claimed, vis)
            }
        }
        if (active) {
            LedGrid.setMask(this, HashSet(claimed))
            LedGrid.drawn(this, loc[0], loc[1], if (shown) vis else null)
        }
    }
}

/** Párrafo en tipografía de puntos que se parte en varias líneas por palabras (p. ej. explicaciones de ajustes). */
class DotParagraph(ctx: android.content.Context) : android.view.View(ctx) {
    /** Texto tal cual, sin traducir (lo que escribe el usuario). */
    var raw = false
    var text: String = ""
        set(v) { field = if (raw) v else I18n.tr(v); requestLayout(); invalidate() }
    var dot = 1.5f * ctx.resources.displayMetrics.density
        set(v) { field = v; requestLayout(); invalidate() }
    var color = 0xFF6E6E6E.toInt()
        set(v) { field = v; paint.color = v; invalidate() }
    /** Espacio entre líneas, en puntos. */
    var lineGap = 3
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6E6E6E.toInt() }
    private var lines: List<String> = emptyList()
    private val charW get() = (DotFont.W + 1) * dot

    private fun wrap(width: Int): List<String> {
        val maxChars = ((width - paddingLeft - paddingRight + dot) / charW).toInt().coerceAtLeast(1)
        val out = ArrayList<String>()
        for (para in DotFont.normalize(text).split('\n')) {
            var cur = ""
            for (w0 in para.split(' ').filter { it.isNotEmpty() }) {
                var w = w0
                while (w.length > maxChars) { // palabra más larga que la línea: se corta
                    if (cur.isNotEmpty()) { out += cur; cur = "" }
                    out += w.take(maxChars); w = w.drop(maxChars)
                }
                cur = if (cur.isEmpty()) w else if (cur.length + 1 + w.length <= maxChars) "$cur $w" else { out += cur; w }
            }
            if (cur.isNotEmpty()) out += cur
        }
        return out
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        lines = wrap(w)
        val h = lines.size * DotFont.H * dot + (lines.size - 1).coerceAtLeast(0) * lineGap * dot + paddingTop + paddingBottom
        setMeasuredDimension(w, resolveSize(h.toInt(), hSpec))
    }

    override fun onDraw(c: Canvas) {
        var top = paddingTop.toFloat()
        val r = dot * 0.4f
        for (line in lines) {
            var x = paddingLeft.toFloat()
            for (ch in line) {
                val g = DotFont.glyph(ch)
                for (row in 0 until DotFont.H) for (col in 0 until DotFont.W) if (g[row * DotFont.W + col])
                    c.drawCircle(x + col * dot + dot / 2, top + row * dot + dot / 2, r, paint)
                x += charW
            }
            top += (DotFont.H + lineGap) * dot
        }
    }
}
