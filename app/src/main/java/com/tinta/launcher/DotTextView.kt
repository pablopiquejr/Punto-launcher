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

    fun reset() { masks.clear(); taken = emptySet() }

    /** Tamaño de punto permitido más cercano a [dot] (o el mayor que no lo supere, si [floor]). */
    fun snap(dot: Float, floor: Boolean = false): Float {
        if (!active || dot <= 0f) return dot
        // solo mitades, cuartos, octavos…: así cada punto pequeño que cae entre dos bombillas
        // queda justo en el centro (y los de nivel inferior, centrados entre dos del nivel de arriba)
        val ratio = pitch / dot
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

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); LedGrid.setMask(this, emptySet()) }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) LedGrid.setMask(this, emptySet())
    }

    var text: String = ""
        set(v) { field = v; requestLayout(); invalidate() }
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

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

    private var dotDrawn = 6f
    private val charW get() = (DotFont.W + 1) * dotDrawn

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
        val n = text.length + if (cursorOn) 1 else 0
        if (fitWidth && n > 0 && MeasureSpec.getMode(wSpec) != MeasureSpec.UNSPECIFIED) {
            val avail = MeasureSpec.getSize(wSpec) - paddingLeft - paddingRight
            dotDrawn = minOf(dot, avail / ((DotFont.W + 1) * n - 1f))
            if (grid) dotDrawn = LedGrid.snap(dotDrawn, floor = true)
        } else dotDrawn = if (grid) LedGrid.snap(dot) else dot
        val dot = dotDrawn
        val wantW = (n * charW + paddingLeft + paddingRight).toInt()
        val wantH = (DotFont.H * dot + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(resolveSize(wantW, wSpec), resolveSize(wantH, hSpec))
    }

    override fun onDraw(c: Canvas) {
        val dot = dotDrawn
        val avail = width - paddingLeft - paddingRight
        var top = paddingTop + (height - paddingTop - paddingBottom - DotFont.H * dot) / 2f

        if (!DotFont.canRender(text)) {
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

        val r = dot * 0.4f
        val chars = s.length + reserve
        var x0 = startX(chars * charW - (dot))
        val claiming = grid && LedGrid.active && getGlobalVisibleRect(vis)
        claimed.clear()
        if (grid && LedGrid.active) {
            // centros de los puntos sobre la rejilla común
            getLocationInWindow(loc)
            var sx = LedGrid.shift(loc[0] + x0 + dot / 2, LedGrid.ox, dot)
            // que el ajuste no saque el texto de su caja
            if (sx > 0 && x0 + chars * charW - dot + sx > width - paddingRight + 0.5f) sx -= dot
            if (sx < 0 && x0 + sx < paddingLeft - 0.5f) sx += dot
            x0 += sx
            top += LedGrid.shift(loc[1] + top + dot / 2, LedGrid.oy, dot)
        }
        s.forEachIndexed { i, ch ->
            val g = DotFont.glyph(ch)
            val on = if (i in accentChars) accent else color
            for (row in 0 until DotFont.H) for (col in 0 until DotFont.W) {
                val lit = g[row * DotFont.W + col]
                if (lit) paint.color = on else paint.color = ghost ?: continue
                c.drawCircle(x0 + col * dot + dot / 2, top + row * dot + dot / 2, r, paint)
                if (claiming) LedGrid.claim(loc[0] + x0 + col * dot + dot / 2, loc[1] + top + row * dot + dot / 2, r, claimed, vis)
            }
            x0 += charW
        }
        if (cursorOn) {
            paint.color = accent
            for (row in 0 until DotFont.H) for (col in 0 until DotFont.W) {
                c.drawCircle(x0 + col * dot + dot / 2, top + row * dot + dot / 2, r, paint)
                if (claiming) LedGrid.claim(loc[0] + x0 + col * dot + dot / 2, loc[1] + top + row * dot + dot / 2, r, claimed, vis)
            }
        }
        LedGrid.setMask(this, if (claiming) HashSet(claimed) else emptySet())
    }
}
