package com.tinta.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** Colores de una tonalidad: fondo, puntos del fondo, texto, texto tenue, acento y puntos apagados del reloj. */
data class Palette(
    val id: String, val name: String,
    val bg: Int, val dot: Int, val fg: Int, val dim: Int, val accent: Int, val ghost: Int,
    /** Color de los puntos más intensos (la figura). Por defecto, el mismo que la rejilla. */
    val hot: Int = dot,
) {
    val isLight get() = (Color.red(bg) * 299 + Color.green(bg) * 587 + Color.blue(bg) * 114) / 1000 > 128
}

/**
 * Un patrón devuelve, para cada punto de la rejilla, una intensidad 0..1.
 * u, v: posición normalizada (0..1); a: alto/ancho; c, r: columna y fila; t: tiempo en segundos.
 * Coordenadas "cuadradas": X = u, Y = v * a (así los círculos son redondos).
 */
class Pattern(val id: String, val name: String, val baseGrid: Boolean = true,
              val f: (u: Float, v: Float, a: Float, c: Int, r: Int, t: Float) -> Float) {
    /** Se llama antes de pintar cada fotograma con el tamaño real de la rejilla (p. ej. para simular el juego de la vida). */
    var prepare: ((cols: Int, rows: Int, t: Float) -> Unit)? = null
}

data class Wallpaper(val palette: Palette, val pattern: Pattern) {
    val id get() = "${palette.id}/${pattern.id}"
}

private fun rgb(hex: Long) = (0xFF000000 or hex).toInt()
private fun clamp(x: Float) = x.coerceIn(0f, 1f)
private fun hash(c: Int, r: Int, seed: Int = 0): Float {
    var h = c * 374761393 + r * 668265263 + seed * 982451653
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

object Wallpapers {
    const val DEFAULT = "negro/rejilla"
    private const val RED = 0xD71921L

    // Solo negro, blanco y grises. Las variantes "· ROJO" pintan la figura en rojo sobre la rejilla neutra.
    private val R = rgb(RED)
    val palettes = listOf(
        Palette("negro", "NEGRO", rgb(0x000000), rgb(0xF2F2F2), rgb(0xF2F2F2), rgb(0x6E6E6E), R, rgb(0x1E1E1E)),
        Palette("negrorojo", "NEGRO · ROJO", rgb(0x000000), rgb(0xF2F2F2), rgb(0xF2F2F2), rgb(0x6E6E6E), R, rgb(0x1E1E1E), hot = R),
        Palette("rojo", "NEGRO · TODO ROJO", rgb(0x000000), R, rgb(0xF2F2F2), rgb(0x7A7A7A), R, rgb(0x220808)),
        Palette("carbon", "CARBON", rgb(0x111111), rgb(0xD0D0D0), rgb(0xEDEDED), rgb(0x767676), R, rgb(0x232323)),
        Palette("grafito", "GRAFITO", rgb(0x262626), rgb(0xBDBDBD), rgb(0xEDEDED), rgb(0x858585), R, rgb(0x363636)),
        Palette("grafitorojo", "GRAFITO · ROJO", rgb(0x262626), rgb(0xBDBDBD), rgb(0xEDEDED), rgb(0x858585), R, rgb(0x363636), hot = R),
        Palette("acero", "ACERO", rgb(0x5A5A5A), rgb(0xF0F0F0), rgb(0xFAFAFA), rgb(0xB4B4B4), R, rgb(0x6A6A6A)),
        Palette("niebla", "NIEBLA", rgb(0xCFCFCD), rgb(0x1A1A1A), rgb(0x111111), rgb(0x6E6E6C), R, rgb(0xBEBEBC)),
        Palette("nieblarojo", "NIEBLA · ROJO", rgb(0xCFCFCD), rgb(0x1A1A1A), rgb(0x111111), rgb(0x6E6E6C), R, rgb(0xBEBEBC), hot = R),
        Palette("blanco", "BLANCO", rgb(0xF2F2F0), rgb(0x111111), rgb(0x111111), rgb(0x8C8C8C), R, rgb(0xDCDCDA)),
        Palette("blancorojo", "BLANCO · ROJO", rgb(0xF2F2F0), rgb(0x111111), rgb(0x111111), rgb(0x8C8C8C), R, rgb(0xDCDCDA), hot = R),
        Palette("papel", "BLANCO · TODO ROJO", rgb(0xF2F2F0), R, rgb(0x111111), rgb(0x8C8C8C), R, rgb(0xE6DCDA)),
    )

    // Cada patrón recibe t (segundos) y se mueve de forma lenta y sencilla.
    val patterns = listOf(
        Pattern("liso", "LISO", baseGrid = false) { _, _, _, _, _, _ -> 0f },
        Pattern("rejilla", "REJILLA") { u, v, _, _, _, t ->
            // un barrido de luz diagonal muy suave cada ~25 s
            val pos = (t * 0.07f) % 1.8f - 0.3f
            0.35f * exp(-((u * 0.5f + v * 0.5f - pos) / 0.05f).pow(2))
        },
        Pattern("degradado", "DEGRADADO") { _, v, _, _, _, t -> clamp((v - 0.35f - 0.05f * sin(t * 0.6f)) / 0.65f).pow(1.6f) },
        Pattern("cenit", "CENIT") { _, v, _, _, _, t -> clamp((0.55f + 0.05f * sin(t * 0.6f) - v) / 0.55f).pow(1.6f) },
        Pattern("diagonal", "DIAGONAL") { u, v, _, _, _, t ->
            val d = (u + v) / 2f
            clamp((d - 0.35f) / 0.65f).pow(2f) * (0.75f + 0.25f * sin(d * 25f - t * 1.5f))
        },
        Pattern("sol", "SOL") { u, v, a, _, r, t ->
            val cx = 0.5f; val cy = a * 0.74f; val rad = 0.3f
            val d = hypot(u - cx, v * a - cy)
            if (d > rad) 0f else {
                val below = (v * a - cy) / rad // franjas retro que bajan despacio
                val rr = r - (t * 1.2f).toInt()
                if (below > 0.05f && Math.floorMod(rr, 4) < (1 + below * 3).toInt()) 0f else 1f
            }
        },
        Pattern("orbe", "ORBE") { u, v, a, _, _, t ->
            clamp(1f - hypot(u - 0.5f, v * a - a * 0.78f) / (0.6f + 0.06f * sin(t * 0.9f))).pow(1.4f)
        },
        Pattern("luna", "LUNA") { u, v, a, c, r, t ->
            val Y = v * a
            val inA = hypot(u - 0.68f, Y - a * 0.74f) < 0.2f
            val inB = hypot(u - 0.6f, Y - a * 0.71f) < 0.18f
            val h = hash(c, r, 9)
            when {
                inA && !inB -> 0.85f + 0.15f * sin(t * 0.8f)
                h > 0.992f && v > 0.5f -> 0.5f + 0.5f * sin(t * 2f + h * 40f) // estrellas que titilan
                else -> 0f
            }
        },
        Pattern("planeta", "PLANETA") { u, v, a, _, _, t ->
            val cx = 0.6f; val cy = a * 0.76f; val R = 0.2f
            val Y = v * a
            val d = hypot(u - cx, Y - cy)
            val ex = (u - cx) / 0.42f; val ey = (Y - cy + (u - cx) * 0.25f) / 0.07f
            val ring = abs(ex * ex + ey * ey - 1f) < 0.16f
            when {
                // un brillo recorre el anillo
                ring && !(d < R && ey < 0) -> 0.55f + 0.45f * sin(kotlin.math.atan2(ey, ex) * 2f - t * 1.2f)
                d < R -> 0.25f + 0.75f * clamp((cx + R - u) / (2 * R))
                else -> 0f
            }
        },
        Pattern("anillos", "ANILLOS") { u, v, a, _, _, t ->
            val d = hypot(u - 1f, v * a - a)
            val k = d * 9f - t * 0.35f // los anillos se expanden
            if (k - floor(k) < 0.3f) clamp(1.1f - d / 1.5f) else 0f
        },
        Pattern("ondas", "ONDAS") { u, v, a, _, _, t ->
            var m = 0f
            for (k in 0 until 5) {
                val y = a * (0.5f + 0.09f * k) + 0.04f * sin(u * 2 * PI.toFloat() * 1.3f + k * 0.9f + t * 0.7f)
                m = maxOf(m, exp(-((v * a - y) / 0.014f).pow(2)) * (0.5f + 0.1f * k))
            }
            m
        },
        Pattern("dunas", "DUNAS") { u, v, a, _, _, t ->
            val Y = v * a; val s = t * 0.12f
            when {
                Y > a * (0.9f + 0.03f * sin(u * 9f + 2f + s * 3f)) -> 1f
                Y > a * (0.8f + 0.04f * sin(u * 6f + 1f + s * 2f)) -> 0.65f
                Y > a * (0.69f + 0.05f * sin(u * 4f + s)) -> 0.35f
                else -> 0f
            }
        },
        Pattern("barras", "BARRAS") { _, v, _, c, _, t ->
            if (c % 3 == 2) 0f else {
                val col = c / 3
                val h = (0.12f + 0.38f * hash(col, 0, 11)) * (0.7f + 0.3f * sin(t * 1.6f + col * 1.7f))
                if (v > 1f - h) 0.4f + 0.6f * clamp((v - (1f - h)) / h) else 0f
            }
        },
        Pattern("lluvia", "LLUVIA") { _, v, _, c, _, t ->
            if (hash(c, 0, 5) <= 0.72f) 0f else {
                val speed = 0.05f + 0.05f * hash(c, 3, 5)
                val start = 0.45f + ((hash(c, 1, 5) + t * speed) % 1f) * 0.65f
                val len = 0.1f + 0.2f * hash(c, 2, 5)
                if (v > start - len && v < start) 1f - (start - v) / len else 0f
            }
        },
        Pattern("estrellas", "ESTRELLAS") { _, _, _, c, r, t ->
            val h = hash(c, r, 3)
            when {
                h > 0.985f -> 0.6f + 0.4f * sin(t * 2f + h * 50f)
                h > 0.95f -> 0.45f * (0.5f + 0.5f * sin(t * 1.3f + h * 90f))
                else -> 0f
            }
        },
        Pattern("pulso", "PULSO") { u, v, a, _, _, t ->
            val x = u
            val base = a * 0.78f
            val y = base - when {
                x in 0.40f..0.44f -> (x - 0.40f) / 0.04f * 0.05f
                x in 0.44f..0.48f -> 0.05f - (x - 0.44f) / 0.04f * 0.25f
                x in 0.48f..0.53f -> -0.2f + (x - 0.48f) / 0.05f * 0.45f
                x in 0.53f..0.57f -> 0.25f - (x - 0.53f) / 0.04f * 0.25f
                else -> 0f
            }
            val line = clamp(1.2f - abs(v * a - y) / 0.012f)
            val head = (t * 0.3f) % 1.3f // un punto recorre la línea y deja estela
            val dist = head - x
            line * (0.3f + 0.7f * if (dist >= 0) exp(-dist * 5f) else 0f)
        },
        Pattern("esquina", "ESQUINA") { u, v, a, _, _, t ->
            val d = hypot(u, v * a - a)
            val R = 0.75f + 0.04f * sin(t * 0.8f)
            if (d < R) 0.3f + 0.7f * (1f - d / R) else 0f
        },
        Pattern("cuadricula", "CUADRICULA") { _, _, _, c, r, t ->
            if (c % 6 == 0 || r % 6 == 0) 0.3f + 0.35f * (0.5f + 0.5f * sin((c + r) * 0.25f - t * 1.5f)) else 0f
        },
        Pattern("tablero", "TABLERO") { _, v, _, c, r, t ->
            if (((c / 4) + (r / 4) + (t / 4f).toInt()) % 2 == 0) clamp(v * 1.1f) * 0.8f else 0f
        },
    )

    val all: List<Wallpaper> = palettes.flatMap { p -> patterns.map { Wallpaper(p, it) } }

    fun byId(id: String): Wallpaper {
        val (p, t) = id.split("/").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
        val pat = patterns.firstOrNull { it.id == t } ?: Generator.pattern(t) ?: patterns[1]
        return Wallpaper(palettes.firstOrNull { it.id == p } ?: palettes[0], pat)
    }
}

/**
 * Dibuja un fondo de puntos. [pitch]: distancia entre puntos en px.
 * - [cache]: guarda el resultado en bitmaps (pantalla completa); sin caché dibuja directo (miniaturas).
 * - [animated]: la rejilla base va en caché y en cada fotograma solo se redibujan los puntos "encendidos"
 *   según [time], así la animación gasta muy poco.
 */
class WallpaperDrawable(
    private val w: Wallpaper, private val pitch: Float,
    private val cache: Boolean = true, private val animated: Boolean = false,
) : Drawable() {
    companion object {
        /**
         * Paso de punto para una vista previa de [viewWidth] px: el de la pantalla de inicio a escala, para que
         * cualquier fondo (de serie, creado, foto o juego de la vida) se vea con los mismos puntos que en el móvil.
         */
        fun previewPitch(ctx: android.content.Context, viewWidth: Int): Float {
            val dm = ctx.resources.displayMetrics
            val screenW = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
            return MainActivity.GRID_DP * dm.density * viewWidth / screenW
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var base: Bitmap? = null
    private var still: Bitmap? = null
    /** Segundos desde el inicio de la animación. */
    var time = 0f
    /** Bombillas ocupadas por capas de encima (id de [LedGrid.id]): aquí se quedan apagadas. */
    var taken: () -> Set<Long> = { emptySet() }

    private val baseAlpha get() = if (w.palette.isLight) 0.10f else 0.13f
    /** Color exacto de un LED apagado del fondo (para que otros elementos lo imiten). */
    val offColor: Int get() {
        val p = w.palette; val a = baseAlpha
        return android.graphics.Color.rgb(
            (android.graphics.Color.red(p.bg) + (android.graphics.Color.red(p.dot) - android.graphics.Color.red(p.bg)) * a).toInt(),
            (android.graphics.Color.green(p.bg) + (android.graphics.Color.green(p.dot) - android.graphics.Color.green(p.bg)) * a).toInt(),
            (android.graphics.Color.blue(p.bg) + (android.graphics.Color.blue(p.dot) - android.graphics.Color.blue(p.bg)) * a).toInt())
    }
    private val maxAlpha = 0.62f // los puntos del fondo nunca compiten del todo con el texto

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val ox = b.left.toFloat(); val oy = b.top.toFloat()
        if (!cache) {
            paintBase(canvas, b.width(), b.height(), ox, oy)
            paintFigure(canvas, b.width(), b.height(), ox, oy, time)
            return
        }
        if (animated) {
            canvas.drawBitmap(baseBitmap(b.width(), b.height()), ox, oy, null)
            paintFigure(canvas, b.width(), b.height(), ox, oy, time)
        } else {
            val cur = still
            if (cur == null || cur.width != b.width() || cur.height != b.height()) {
                still = render(b.width(), b.height(), 0f)
            }
            canvas.drawBitmap(still!!, ox, oy, null)
        }
        freeTaken(canvas, b.width(), b.height(), ox, oy)
    }

    /** Cada bombilla solo luce un color: las que pisa una capa de encima se apagan aquí del todo. */
    private fun freeTaken(c: Canvas, width: Int, height: Int, ox: Float, oy: Float) {
        if (!w.pattern.baseGrid) return
        val set = taken()
        if (set.isEmpty()) return
        val cols = (width / pitch).toInt() + 1
        val rows = (height / pitch).toInt() + 1
        val offX = (width - (cols - 1) * pitch) / 2f
        val offY = (height - (rows - 1) * pitch) / 2f
        paint.color = w.palette.bg
        val rad = pitch * 0.36f + 1f
        for (id in set) {
            val r = (id shr 32).toInt(); val cc = id.toInt()
            if (r !in 0 until rows || cc !in 0 until cols) continue
            c.drawCircle(ox + offX + cc * pitch, oy + offY + r * pitch, rad, paint)
        }
    }

    private fun baseBitmap(width: Int, height: Int): Bitmap {
        val cur = base
        if (cur != null && cur.width == width && cur.height == height) return cur
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            paintBase(Canvas(it), width, height, 0f, 0f); base = it
        }
    }

    /** Imagen fija del fondo en el instante [t] (también se usa para el fondo del sistema). */
    fun render(width: Int, height: Int, t: Float): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            paintBase(c, width, height, 0f, 0f)
            paintFigure(c, width, height, 0f, 0f, t)
        }

    private inline fun grid(width: Int, height: Int, f: (x: Float, y: Float, c: Int, r: Int) -> Unit) {
        val cols = (width / pitch).toInt() + 1
        val rows = (height / pitch).toInt() + 1
        val offX = (width - (cols - 1) * pitch) / 2f
        val offY = (height - (rows - 1) * pitch) / 2f
        for (r in 0 until rows) for (cc in 0 until cols) f(offX + cc * pitch, offY + r * pitch, cc, r)
    }

    private fun paintBase(c: Canvas, width: Int, height: Int, ox: Float, oy: Float) {
        val pal = w.palette
        paint.color = pal.bg
        c.drawRect(ox, oy, ox + width, oy + height, paint)
        if (!w.pattern.baseGrid) return
        paint.color = pal.dot
        paint.alpha = (baseAlpha * 255).toInt()
        val rad = pitch * 0.36f * 0.5f
        grid(width, height) { x, y, _, _ -> c.drawCircle(ox + x, oy + y, rad, paint) }
    }

    private fun paintFigure(c: Canvas, width: Int, height: Int, ox: Float, oy: Float, t: Float) {
        val pal = w.palette
        if (!w.pattern.baseGrid) return
        val a = height.toFloat() / width
        val rMax = pitch * 0.36f
        w.pattern.prepare?.invoke((width / pitch).toInt() + 1, (height / pitch).toInt() + 1, t)
        grid(width, height) { x, y, cc, r ->
            val i = clamp(w.pattern.f(x / width, y / height, a, cc, r, t))
            if (i > 0.02f) {
                // fondo del punto para tapar el punto base y no sumar brillo
                paint.color = pal.bg
                c.drawCircle(ox + x, oy + y, rMax * 0.5f + 1f, paint)
                paint.color = if (i > 0.05f && pal.hot != pal.dot) pal.hot else pal.dot
                paint.alpha = ((baseAlpha + (maxAlpha - baseAlpha) * i) * 255).toInt()
                // todos los puntos encendidos del mismo grosor en todos los fondos: la intensidad solo cambia el brillo
                c.drawCircle(ox + x, oy + y, rMax, paint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
