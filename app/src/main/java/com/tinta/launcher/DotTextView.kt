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
class DotTextView(ctx: Context) : View(ctx) {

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
        } else dotDrawn = dot
        val dot = dotDrawn
        val wantW = (n * charW + paddingLeft + paddingRight).toInt()
        val wantH = (DotFont.H * dot + paddingTop + paddingBottom).toInt()
        setMeasuredDimension(resolveSize(wantW, wSpec), resolveSize(wantH, hSpec))
    }

    override fun onDraw(c: Canvas) {
        val dot = dotDrawn
        val avail = width - paddingLeft - paddingRight
        val top = paddingTop + (height - paddingTop - paddingBottom - DotFont.H * dot) / 2f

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
        s.forEachIndexed { i, ch ->
            val g = DotFont.glyph(ch)
            val on = if (i in accentChars) accent else color
            for (row in 0 until DotFont.H) for (col in 0 until DotFont.W) {
                val lit = g[row * DotFont.W + col]
                if (lit) paint.color = on else paint.color = ghost ?: continue
                c.drawCircle(x0 + col * dot + dot / 2, top + row * dot + dot / 2, r, paint)
            }
            x0 += charW
        }
        if (cursorOn) {
            paint.color = accent
            for (row in 0 until DotFont.H) for (col in 0 until DotFont.W)
                c.drawCircle(x0 + col * dot + dot / 2, top + row * dot + dot / 2, r, paint)
        }
    }
}
