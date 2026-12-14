package com.tinta.launcher

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Matriz redonda de puntos en inicio (como la pantallita de puntos de los Nothing) con juguetes
 * sencillos: se toca para jugar (lanzar moneda, tirar el dado…) y se mantiene pulsada para elegir otro.
 */
object Glyph {
    class Toy(val id: Int, val name: String, val help: String)

    val toys = listOf(
        Toy(0, "CARA O CRUZ", "Toca para lanzar la moneda."),
        Toy(1, "DADO", "Toca para tirar el dado."),
        Toy(2, "BOLA MAGICA", "Piensa una pregunta de si o no y toca."),
        Toy(3, "PIEDRA PAPEL TIJERA", "Toca y juega contra Punto."),
        Toy(4, "CARITAS", "Toca para cambiar de cara."),
        Toy(5, "BOTELLA", "Toca para girar la botella."),
        Toy(6, "RELOJ", "Agujas de puntos con segundero rojo."),
        Toy(7, "BATERIA", "Carga que queda, como un vaso lleno."),
        Toy(8, "CRONOMETRO", "Toca: empezar, parar y volver a cero."),
        Toy(9, "NIVEL", "Burbuja para ver si algo esta recto."),
        Toy(10, "MASCOTA", "Un animalito con emociones: te saluda al desbloquear, reacciona al tocarlo y hace su sonido."),
        Toy(11, "ANIMO", "Toca hasta tu carita de hoy, de mal a genial. Se apunta en el diario y por la noche te recuerda añadir el resto."),
    )
    /** Carita del ánimo (1 mal … 5 genial, 0 sin elegir) en una matriz de 25×25: la usan el Glyph y el diario. */
    internal fun drawMood(m: Mat, k: Int, closed: Boolean = false) {
        val l = if (k == 0) 0.35f else 1f
        if (closed) { m.line(6.5f, 9f, 10.5f, 9f, l); m.line(13.5f, 9f, 17.5f, 9f, l) }
        else { m.disc(8.5f, 9f, 1.6f, l); m.disc(15.5f, 9f, 1.6f, l) }
        when (k) {
            1 -> { m.line(6f, 6.5f, 10f, 5f, l); m.line(18f, 6.5f, 14f, 5f, l); m.arc(12f, 22f, 6f, 215f, 325f, l) } // MAL: cejas caídas y boca muy abajo
            2 -> m.arc(12f, 26f, 9f, 240f, 300f, l)            // REGULAR: un poco hacia abajo
            3 -> m.line(8f, 17f, 16f, 17f, l)                   // NORMAL: recta
            4 -> m.arc(12f, 7f, 10f, 62f, 118f, l)              // BIEN: sonrisa suave
            5 -> { m.arc(12f, 11f, 7f, 20f, 160f, l); m.line(5.4f, 13.4f, 18.6f, 13.4f, l) } // GENIAL: sonrisa abierta
            else -> { m.line(9f, 17f, 15f, 17f, l); m.disc(12f, 21.5f, 0.9f, 0f) }
        }
    }
    /** Animales de la mascota (el perro es un shiba inu). */
    val pets = listOf("SHIBA", "GATO", "CONEJO", "POLLITO", "PANDA", "PINGUINO")
}

/** Lienzo de N×N niveles: 0 apagado, 0..1 brillo, ≥ 2 en color de acento. */
internal class Mat(val n: Int) {
    val v = FloatArray(n * n)
    val c = (n - 1) / 2f
    fun clear() = v.fill(0f)
    fun set(x: Int, y: Int, l: Float) { if (x in 0 until n && y in 0 until n) { val i = y * n + x; if (l > v[i] || l >= 2f) v[i] = l } }
    fun each(f: (x: Int, y: Int) -> Float) { for (y in 0 until n) for (x in 0 until n) { val l = f(x, y); if (l > 0f) set(x, y, l) } }
    fun disc(cx: Float, cy: Float, r: Float, l: Float) = each { x, y -> if (hypot(x - cx, y - cy) <= r) l else 0f }
    fun ring(cx: Float, cy: Float, r: Float, l: Float, w: Float = 0.6f) = each { x, y -> if (abs(hypot(x - cx, y - cy) - r) <= w) l else 0f }
    fun line(x0: Float, y0: Float, x1: Float, y1: Float, l: Float, w: Float = 0.55f) = each { x, y ->
        val dx = x1 - x0; val dy = y1 - y0; val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((x - x0) * dx + (y - y0) * dy) / len2).coerceIn(0f, 1f)
        if (hypot(x - (x0 + t * dx), y - (y0 + t * dy)) <= w) l else 0f
    }
    /** Arco de circunferencia entre [a0] y [a1] grados (0 = derecha, 90 = abajo). */
    fun arc(cx: Float, cy: Float, r: Float, a0: Float, a1: Float, l: Float) = each { x, y ->
        val d = hypot(x - cx, y - cy)
        var a = Math.toDegrees(atan2((y - cy).toDouble(), (x - cx).toDouble())).toFloat(); if (a < 0) a += 360f
        if (abs(d - r) <= 0.6f && a in a0..a1) l else 0f
    }
    /** Texto de la fuente de puntos centrado en (cx, cy), a escala [k]. */
    fun text(s: String, cx: Float, cy: Float, l: Float, k: Int = 1) {
        val t = DotFont.normalize(s)
        val w = (t.length * (DotFont.W + 1) - 1) * k
        val x0 = Math.round(cx - w / 2f + 0.01f); val y0 = Math.round(cy - DotFont.H * k / 2f + 0.01f)
        t.forEachIndexed { i, ch ->
            val g = DotFont.glyph(ch)
            for (row in 0 until DotFont.H) for (col in 0 until DotFont.W) if (g[row * DotFont.W + col])
                for (a in 0 until k) for (b in 0 until k) set(x0 + i * (DotFont.W + 1) * k + col * k + a, y0 + row * k + b, l)
        }
    }
    // pintura que pisa lo de debajo (también para apagar, l = 0): las figuras se dibujan por capas
    fun put(x: Int, y: Int, l: Float) { if (x in 0 until n && y in 0 until n) v[y * n + x] = l }
    fun fill(l: Float, test: (x: Int, y: Int) -> Boolean) { for (y in 0 until n) for (x in 0 until n) if (test(x, y)) v[y * n + x] = l }
    fun fe(cx: Float, cy: Float, rx: Float, ry: Float, l: Float) = fill(l) { x, y -> ((x - cx) / rx).let { it * it } + ((y - cy) / ry).let { it * it } <= 1f }
    fun ft(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, l: Float) = fill(l) { x, y ->
        val d1 = (x - bx) * (ay - by) - (ax - bx) * (y - by)
        val d2 = (x - cx) * (by - cy) - (bx - cx) * (y - cy)
        val d3 = (x - ax) * (cy - ay) - (cx - ax) * (y - ay)
        !(((d1 < 0) || (d2 < 0) || (d3 < 0)) && ((d1 > 0) || (d2 > 0) || (d3 > 0)))
    }
    fun fl(x0: Float, y0: Float, x1: Float, y1: Float, l: Float, w: Float = 0.5f) = fill(l) { x, y ->
        val dx = x1 - x0; val dy = y1 - y0; val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((x - x0) * dx + (y - y0) * dy) / len2).coerceIn(0f, 1f)
        hypot(x - (x0 + t * dx), y - (y0 + t * dy)) <= w
    }
    fun heart(cx: Float, cy: Float, s: Float, l: Float) = each { x, y ->
        val X = (x - cx) / s; val Y = -(y - cy) / s
        val q = X * X + Y * Y - 1f
        if (q * q * q - X * X * Y * Y * Y <= 0f) l else 0f
    }
}

class GlyphView(ctx: Context) : View(ctx), SensorEventListener {
    var fg = 0xFFF2F2F2.toInt()
    var accent = 0xFFD71921.toInt()
    var ghost = 0xFF1E1E1E.toInt()
    var dim = 0xFF6E6E6E.toInt()
    /** 0 izquierda, 1 centro, 2 derecha */
    var align = 2
    var toy = 0
        set(v) { field = v.coerceIn(0, Glyph.toys.size - 1); resetToy(); updateSensor(); requestLayout(); invalidate() }
    var pet = 0
        set(v) { field = v.coerceIn(0, Glyph.pets.size - 1); invalidate() }

    private val N = 25
    private val m = Mat(N)
    private val d = ctx.resources.displayMetrics.density
    // un tercio de la cuadrícula (4 dp): más grande que antes y cada tres puntos cae en un LED del fondo
    private val pitch get() = if (LedGrid.active) LedGrid.pitch / 3f else 4f * d
    private val labelDot get() = LedGrid.snap(1.6f * d)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val loc = IntArray(2)
    private val vis = android.graphics.Rect()
    private val claimed = HashSet<Long>()
    private val rnd = Random(SystemClock.uptimeMillis())

    // estado de los juguetes
    private var t0 = 0L          // inicio de la animación en curso (0 = ninguna)
    private var result = 0
    private var prev = 0
    private var label = ""
        set(v) { field = I18n.tr(v) }
    private var swStart = 0L; private var swAcc = 0L; private var swRun = false
    private var bottleFrom = 0f; private var bottleTo = 0f
    private var gx = 0f; private var gy = 0f
    private var batInfo: Intent? = null; private var batAt = 0L

    private fun now() = SystemClock.uptimeMillis()
    private fun since() = if (t0 == 0L) Float.MAX_VALUE else (now() - t0) / 1000f

    private fun resetToy() {
        t0 = 0L; label = ""; result = 0; prev = 0
        swRun = false; swAcc = 0L
        when (toy) {
            0 -> label = "TOCA Y LANZA"
            1 -> { result = 0; label = "TOCA Y TIRA" }
            2 -> label = "PREGUNTA Y TOCA"
            3 -> label = "TOCA Y JUEGA"
            4 -> { result = 0; label = FACES[0] }
            5 -> { bottleFrom = -90f; bottleTo = -90f; label = "TOCA Y GIRA" }
        }
    }

    init {
        isClickable = true
        setOnClickListener { tap() }
        resetToy()
    }

    fun tap() {
        val busy = since() < 2.6f
        when (toy) {
            0 -> if (!busy) { prev = result; result = rnd.nextInt(2); t0 = now(); label = "" }
            1 -> if (!busy) { prev = result; result = rnd.nextInt(6); t0 = now(); label = "" }
            2 -> if (!busy) { result = rnd.nextInt(ANSWERS.size); t0 = now(); label = "" }
            3 -> if (!busy) { result = rnd.nextInt(3); t0 = now(); label = "" }
            4 -> { result = (result + 1 + rnd.nextInt(FACES.size - 1)) % FACES.size; label = FACES[result]; t0 = now() }
            5 -> if (!busy) { bottleFrom = bottleTo % 360f; bottleTo = bottleFrom + 720f + rnd.nextFloat() * 720f; t0 = now(); label = "" }
            10 -> petTap()
            11 -> moodTap()
            8 -> {
                when {
                    swRun -> { swAcc += now() - swStart; swRun = false }
                    swAcc > 0 -> swAcc = 0L
                    else -> { swStart = now(); swRun = true }
                }
            }
        }
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        invalidate()
    }

    // ---------------------------------------------------------------- sensores (nivel)
    private var sensorOn = false
    private fun updateSensor() {
        val sm = context.getSystemService(SensorManager::class.java) ?: return
        val want = toy == 9 && isAttachedToWindow && windowVisibility == VISIBLE && visibility == VISIBLE
        if (want && !sensorOn) {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI); sensorOn = true }
        } else if (!want && sensorOn) { sm.unregisterListener(this); sensorOn = false }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); updateSensor() }
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        context.getSystemService(SensorManager::class.java)?.unregisterListener(this); sensorOn = false
        LedGrid.forget(this)
    }
    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v); updateSensor()
        if (v == VISIBLE && toy == 11) { moodDay = null; invalidate() } // puede haber cambiado en el diario
    }
    override fun onVisibilityChanged(changed: View, v: Int) { super.onVisibilityChanged(changed, v); if (isAttachedToWindow) updateSensor() }
    override fun onSensorChanged(e: SensorEvent) {
        // suavizado para que la burbuja no tiemble
        gx += (e.values[0] - gx) * 0.25f; gy += (e.values[1] - gy) * 0.25f
        invalidate()
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    // ---------------------------------------------------------------- medida y dibujo
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val longest = Glyph.toys.maxOf { it.name.length }.coerceAtLeast(14)
        val w = maxOf(N * pitch, longest * (DotFont.W + 1) * labelDot) + 4 * d
        val h = N * pitch + 8 * d + DotFont.H * labelDot + 4 * d
        setMeasuredDimension(resolveSize(w.toInt(), wSpec), resolveSize(h.toInt(), hSpec))
    }

    override fun onDraw(c: Canvas) {
        m.clear()
        val animating = render()
        val p = pitch
        val iconW = N * p
        var x0 = when (align) { 0 -> 0f; 1 -> (width - iconW) / 2f; else -> width - iconW - 2 * d }
        var y0 = 2 * d
        claimed.clear()
        val active = LedGrid.active
        val shown = active && getGlobalVisibleRect(vis)
        if (active) {
            getLocationInWindow(loc)
            x0 += LedGrid.shift(loc[0] + x0 + p / 2, LedGrid.ox, p)
            y0 += LedGrid.shift(loc[1] + y0 + p / 2, LedGrid.oy, p)
        }
        val r = p * 0.42f
        val R = N / 2f
        for (y in 0 until N) for (x in 0 until N) {
            if (hypot(x - m.c, y - m.c) > R - 0.2f) continue // matriz redonda
            val l = m.v[y * N + x]
            // solo blanco y negro, como la matriz de los Nothing: niveles de gris y nada de color
            // la mascota usa la escala de grises de su primera versión (más luminosa y suave)
            paint.color = if (l <= 0f) ghost else if (toy == 10) blend(ghost, fg, 0.25f + 0.75f * l.coerceAtMost(1f))
                else blend(ghost, fg, 0.1f + 0.9f * l.coerceAtMost(1f).pow(1.4f))
            val cx = x0 + x * p + p / 2; val cy = y0 + y * p + p / 2
            c.drawCircle(cx, cy, r, paint)
            if (shown && l > 0f) LedGrid.claim(loc[0] + cx, loc[1] + cy, r, claimed, vis)
        }
        // etiqueta debajo (resultado del juguete o su nombre)
        val text = DotFont.normalize(label.ifEmpty { Glyph.toys[toy].name })
        val ld = labelDot
        val tw = text.length * (DotFont.W + 1) * ld - ld
        // centrada bajo la matriz (sin salirse de la vista si el texto es más ancho que ella)
        var lx = (x0 + (iconW - tw) / 2f).coerceIn(0f, maxOf(0f, width - tw))
        var ly = y0 + iconW + 8 * d
        if (active) { lx += LedGrid.shift(loc[0] + lx + ld / 2, LedGrid.ox, ld); ly += LedGrid.shift(loc[1] + ly + ld / 2, LedGrid.oy, ld) }
        paint.color = if (label.isNotEmpty() && t0 != 0L && toy in listOf(0, 1, 2, 3, 5)) fg else dim
        text.forEachIndexed { i, ch ->
            val g = DotFont.glyph(ch)
            for (row in 0 until DotFont.H) for (col in 0 until DotFont.W) if (g[row * DotFont.W + col])
                c.drawCircle(lx + i * (DotFont.W + 1) * ld + col * ld + ld / 2, ly + row * ld + ld / 2, ld * 0.42f, paint)
        }
        if (active) {
            LedGrid.setMask(this, HashSet(claimed))
            LedGrid.drawn(this, loc[0], loc[1], if (shown) vis else null)
        }
        if (isShown) postInvalidateDelayed(if (animating) 40L else if (toy in 6..9 || toy == 4 || toy == 11) 250L else 1000L)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt() shl s
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    /** Pinta el juguete en [m]; devuelve true si está animándose. */
    private fun render(): Boolean {
        val s = since()
        return when (toy) {
            0 -> coin(s)
            1 -> dice(s)
            2 -> ball(s)
            3 -> rps(s)
            4 -> { face(result, s); s < 0.4f || blink() }
            5 -> bottle(s)
            6 -> { clock(); false }
            7 -> { battery(); false }
            8 -> { stopwatch(); swRun }
            9 -> { level(); false }
            11 -> { moodFace(); s < 0.4f }
            else -> { petFace(s); true }
        }
    }

    // ---------- moneda: gira sobre sí misma y cae en CARA (cara sonriente) o CRUZ (+)
    private fun coin(s: Float): Boolean {
        val dur = 1.4f
        val p = (s / dur).coerceIn(0f, 1f)
        val e = 1f - (1f - p).pow(3)
        val turns = 8 + result // medias vueltas: la paridad decide la cara final
        val ang = PI.toFloat() * turns * e
        val sx = abs(cos(ang)).coerceAtLeast(0.08f)
        val side = if (s >= dur) result else (((turns * e + 0.5f).toInt() + result + turns) % 2)
        val tmp = Mat(N)
        tmp.ring(m.c, m.c, 10.5f, 1f)
        tmp.ring(m.c, m.c, 9f, 0.25f, 0.3f)
        if (side == 0) { // cara
            tmp.disc(9f, 10f, 1.3f, 1f); tmp.disc(15f, 10f, 1.3f, 1f)
            tmp.arc(12f, 12f, 5f, 25f, 155f, 1f)
        } else { // cruz
            tmp.line(12f, 6f, 12f, 18f, 1f, 1f); tmp.line(6f, 12f, 18f, 12f, 1f, 1f)
        }
        val bounce = if (s < dur) -3f * sin(PI.toFloat() * p) else 0f
        m.each { x, y ->
            val xs = ((x - m.c) / sx + m.c); val ys = y - bounce
            val xi = Math.round(xs); val yi = Math.round(ys)
            if (xi in 0 until N && yi in 0 until N) tmp.v[yi * N + xi] else 0f
        }
        if (s >= dur && t0 != 0L && label.isEmpty()) { label = if (result == 0) "CARA" else "CRUZ"; performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
        return s < dur
    }

    // ---------- dado: caras que cambian cada vez más despacio hasta pararse
    private fun dice(s: Float): Boolean {
        val dur = 1.2f
        val face = if (s < dur) ((s * s * 18f).toInt() * 7 + prev) % 6 else result
        val j = if (s < dur) ((s * 30).toInt() % 3 - 1).toFloat() else 0f
        val c = m.c
        // cuadrado redondeado
        m.each { x, y ->
            val qx = abs(x - c - j) - 6.5f; val qy = abs(y - c + j) - 6.5f
            val sdf = hypot(maxOf(qx, 0f), maxOf(qy, 0f)) + minOf(maxOf(qx, qy), 0f) - 2.5f
            if (abs(sdf) <= 0.55f) 1f else 0f
        }
        val o = 4.5f
        val pips = when (face) {
            0 -> listOf(0f to 0f)
            1 -> listOf(-o to -o, o to o)
            2 -> listOf(-o to -o, 0f to 0f, o to o)
            3 -> listOf(-o to -o, o to -o, -o to o, o to o)
            4 -> listOf(-o to -o, o to -o, 0f to 0f, -o to o, o to o)
            else -> listOf(-o to -o, o to -o, -o to 0f, o to 0f, -o to o, o to o)
        }
        for ((px, py) in pips) m.disc(c + px + j, c + py - j, 1.5f, if (face == 0) 2f else 1f)
        if (s >= dur && t0 != 0L && label.isEmpty()) { label = "${face + 1}"; performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
        return s < dur
    }

    // ---------- bola mágica: se agita y aparece un triángulo con la respuesta
    private fun ball(s: Float): Boolean {
        val dur = 1.0f
        val c = m.c
        if (s < dur) {
            val j = sin(s * 40f) * 2.5f * (1f - s / dur)
            m.ring(c + j, c, 10.5f, 0.7f)
            m.text("8", c + j, c, 1f, 2)
            return true
        }
        if (t0 == 0L) { m.ring(c, c, 10.5f, 0.7f); m.text("8", c, c, 1f, 2); return false }
        // triángulo que sube desde el fondo
        val up = ((s - dur) / 0.5f).coerceIn(0f, 1f)
        val k = 0.3f + 0.7f * up
        m.ring(c, c, 10.5f, 0.35f)
        m.each { x, y ->
            val X = (x - c); val Y = (y - c - 1f)
            val inside = Y < 5f && Y > -7f && abs(X) < (Y + 7f) * 0.62f
            val edge = inside && (Y > 3.5f || abs(X) > (Y + 7f) * 0.62f - 1.1f)
            if (edge) 2f * (if (up >= 1f) 1f else 0f) + (if (up < 1f) k else 0f) else 0f
        }
        if (up >= 1f && label.isEmpty()) { label = ANSWERS[result]; performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
        return up < 1f
    }

    // ---------- piedra, papel o tijera
    private fun rps(s: Float): Boolean {
        val dur = 1.3f
        val k = if (s < dur) ((s * s * 14f).toInt() + result) % 3 else result
        rpsIcon(if (t0 == 0L) ((now() / 900) % 3).toInt() else k)
        if (s >= dur && t0 != 0L && label.isEmpty()) {
            label = listOf("PIEDRA", "PAPEL", "TIJERA")[result]; performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        }
        return s < dur || t0 == 0L
    }

    private fun rpsIcon(k: Int) {
        val c = m.c
        when (k) {
            0 -> { // piedra: canto rodado con un par de grietas
                m.each { x, y -> if (((x - c) / 8.5f).pow(2) + ((y - c - 1) / 7f).pow(2) <= 1f) 0.8f else 0f }
                clearLine(8f, 10f, 11f, 13f); clearLine(14f, 15f, 17f, 13f)
            }
            1 -> { // papel: hoja con renglones y esquina doblada
                m.each { x, y ->
                    val inX = x in 6..18; val inY = y in 4..20
                    if (!inX || !inY) 0f
                    else if (x == 6 || x == 18 || y == 4 || y == 20) (if (x >= 15 && y <= 7 && x - 15 > y - 4) 0f else 1f)
                    else if ((y - 8) % 3 == 0 && x in 8..16 && y >= 8) 0.45f else 0f
                }
                m.line(15f, 4f, 18f, 7f, 1f)
            }
            else -> { // tijera: dos anillas y hojas cruzadas
                m.ring(8f, 18f, 2.6f, 1f); m.ring(16f, 18f, 2.6f, 1f)
                m.line(9.5f, 15.5f, 17f, 4f, 1f, 0.7f); m.line(14.5f, 15.5f, 7f, 4f, 1f, 0.7f)
                m.disc(12f, 11.7f, 0.9f, 2f)
            }
        }
    }

    private fun clearLine(x0: Float, y0: Float, x1: Float, y1: Float) {
        for (y in 0 until N) for (x in 0 until N) {
            val dx = x1 - x0; val dy = y1 - y0
            val t = (((x - x0) * dx + (y - y0) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
            if (hypot(x - (x0 + t * dx), y - (y0 + t * dy)) <= 0.55f) m.v[y * N + x] = 0f
        }
    }

    // ---------- caritas
    private fun blink(): Boolean = (now() % 3600) < 160

    private fun face(k: Int, s: Float) {
        val closed = blink() && k in listOf(0, 2, 4, 7)
        fun eyes() {
            if (closed) { m.line(6.5f, 9f, 10.5f, 9f, 1f); m.line(13.5f, 9f, 17.5f, 9f, 1f) }
            else { m.disc(8.5f, 9f, 1.6f, 1f); m.disc(15.5f, 9f, 1.6f, 1f) }
        }
        // pequeño salto al cambiar de cara
        when (k) {
            0 -> { eyes(); m.arc(12f, 11f, 7f, 30f, 150f, 1f) }                       // FELIZ
            1 -> { m.line(6.5f, 9f, 10.5f, 9f, 1f); m.disc(15.5f, 9f, 1.6f, 1f); m.arc(12f, 11f, 7f, 30f, 150f, 1f) } // GUIÑO
            2 -> { if (closed) eyes() else { m.ring(8.5f, 9f, 2.2f, 1f); m.ring(15.5f, 9f, 2.2f, 1f) }; m.ring(12f, 17f, 2.4f, 1f) } // SORPRESA
            3 -> { eyes(); m.arc(12f, 21f, 6f, 215f, 325f, 1f) }                      // TRISTE
            4 -> { eyes(); m.line(6f, 5.5f, 10.5f, 7f, 1f); m.line(18f, 5.5f, 13.5f, 7f, 1f); m.line(8f, 17f, 16f, 17f, 1f) } // ENFADO
            5 -> { m.heart(8.5f, 9f, 2.6f, 2f); m.heart(15.5f, 9f, 2.6f, 2f); m.arc(12f, 11f, 7f, 30f, 150f, 1f) } // AMOR
            6 -> { // DORMIDO: ojos cerrados y zetas que suben
                m.arc(8.5f, 7f, 2.5f, 30f, 150f, 1f); m.arc(15.5f, 7f, 2.5f, 30f, 150f, 1f); m.ring(12f, 17f, 1.4f, 0.6f)
                val zy = 6f - ((now() % 2000) / 2000f) * 4f
                m.line(18f, zy, 21f, zy, 2f); m.line(21f, zy, 18f, zy + 3f, 2f); m.line(18f, zy + 3f, 21f, zy + 3f, 2f)
            }
            else -> { eyes(); m.arc(12f, 11f, 7f, 30f, 150f, 1f); m.disc(14f, 19.2f, 1.7f, 2f) } // LENGUA
        }
        if (s < 0.4f) { // rebote: se desplaza la imagen hacia arriba un instante
            val dy = (2f * sin(PI.toFloat() * s / 0.4f)).toInt()
            if (dy > 0) {
                val copy = m.v.copyOf(); m.clear()
                for (y in 0 until N) for (x in 0 until N) if (y + dy < N) m.v[y * N + x] = copy[(y + dy) * N + x]
            }
        }
    }

    // ---------- botella que gira y se para señalando a alguien
    private fun bottle(s: Float): Boolean {
        val dur = 3f
        val p = (s / dur).coerceIn(0f, 1f)
        val e = 1f - (1f - p).pow(3)
        val a = Math.toRadians((bottleFrom + (bottleTo - bottleFrom) * e).toDouble()).toFloat()
        val ux = cos(a); val uy = sin(a)
        val c = m.c
        // marcas alrededor
        for (i in 0 until 12) { val q = i * PI.toFloat() / 6; m.disc(c + cos(q) * 11f, c + sin(q) * 11f, 0.5f, 0.3f) }
        m.each { x, y ->
            val X = x - c; val Y = y - c
            val along = X * ux + Y * uy; val perp = abs(-X * uy + Y * ux)
            when {
                along in 7.5f..9f && perp < 1.2f -> 2f            // tapón
                along in 3f..7.5f && perp < 1.1f -> 1f            // cuello
                along in 1.5f..3f && perp < 1.1f + (3f - along) * 1.1f -> 1f // hombros
                along in -8f..1.5f && perp < 2.8f -> if (perp > 1.8f || along < -7f) 1f else 0.35f
                else -> 0f
            }
        }
        if (s >= dur && t0 != 0L && label.isEmpty()) { label = "TE TOCA"; performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
        return s < dur
    }

    // ---------- reloj de agujas
    private fun clock() {
        val cal = java.util.Calendar.getInstance()
        val h = cal.get(java.util.Calendar.HOUR) + cal.get(java.util.Calendar.MINUTE) / 60f
        val mi = cal.get(java.util.Calendar.MINUTE) + cal.get(java.util.Calendar.SECOND) / 60f
        val se = cal.get(java.util.Calendar.SECOND)
        val c = m.c
        for (i in 0 until 12) {
            val q = i * PI.toFloat() / 6 - PI.toFloat() / 2
            m.disc(c + cos(q) * 11f, c + sin(q) * 11f, 0.5f, if (i % 3 == 0) 1f else 0.3f)
        }
        val ah = h / 12f * 2 * PI.toFloat() - PI.toFloat() / 2
        val am = mi / 60f * 2 * PI.toFloat() - PI.toFloat() / 2
        val asec = se / 60f * 2 * PI.toFloat() - PI.toFloat() / 2
        m.line(c, c, c + cos(ah) * 5.5f, c + sin(ah) * 5.5f, 1f, 0.75f)
        m.line(c, c, c + cos(am) * 8.5f, c + sin(am) * 8.5f, 0.8f)
        m.disc(c + cos(asec) * 9.6f, c + sin(asec) * 9.6f, 0.6f, 2f)
        m.disc(c, c, 0.6f, 2f)
        label = String.format("%02d:%02d", cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
    }

    // ---------- batería: el círculo se llena hasta el nivel, con una ola arriba
    private fun battery() {
        if (now() - batAt > 5000 || batInfo == null) { batInfo = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)); batAt = now() }
        val b = batInfo
        val lvl = b?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) } ?: 0
        val charging = (b?.getIntExtra(BatteryManager.EXTRA_STATUS, 0) ?: 0).let {
            it == BatteryManager.BATTERY_STATUS_CHARGING || it == BatteryManager.BATTERY_STATUS_FULL
        }
        val c = m.c
        val t = now() / 1000f
        val top = c + 10.5f - 21f * lvl / 100f
        val l = if (lvl <= 20) 2f else 0.85f
        m.ring(c, c, 11.5f, 0.5f)
        m.each { x, y ->
            val wave = top + 0.6f * sin(x * 0.7f + t * 3f)
            if (hypot(x - c, y - c) <= 10.3f && y >= wave) l else 0f
        }
        if (charging) { // rayo
            m.line(13f, 5f, 10f, 12f, 2f, 0.6f); m.line(10f, 12f, 14f, 12f, 2f, 0.6f); m.line(14f, 12f, 11f, 19f, 2f, 0.6f)
        }
        label = "$lvl%" + if (charging) " CARGANDO" else ""
    }

    // ---------- cronómetro: arco de segundos y minutos en el centro
    private fun stopwatch() {
        val ms = swAcc + if (swRun) now() - swStart else 0L
        val sec = (ms / 1000) % 60; val min = ms / 60000
        val c = m.c
        val frac = (ms % 60000) / 60000f
        for (i in 0 until 60) {
            val q = i / 60f * 2 * PI.toFloat() - PI.toFloat() / 2
            val on = i / 60f <= frac && ms > 0
            m.disc(c + cos(q) * 11f, c + sin(q) * 11f, 0.45f, if (on) 1f else 0.15f)
        }
        val q = frac * 2 * PI.toFloat() - PI.toFloat() / 2
        if (ms > 0) m.disc(c + cos(q) * 11f, c + sin(q) * 11f, 0.7f, 2f)
        m.text(String.format("%02d", sec), c, c, 1f)
        label = String.format("%02d:%02d", min, sec) + when { swRun -> ""; ms > 0 -> " PAUSA"; else -> "" }
    }

    // ---------- mascota: cara de animalito con emociones
    // emociones: 0 normal, 1 feliz, 2 enamorada, 3 risa, 4 sorpresa, 5 guiño, 6 mareada, 7 saludo,
    //            8 dormida, 9 aburrida, 10 hambre
    private var petMood = 0
    private var greetAt = 0L
    private var lastTouch = SystemClock.uptimeMillis()
    private var soundAt = 0L
    private val taps = ArrayDeque<Long>()
    /** 0 nunca, 1 al tocarla, 2 al tocarla y al saludar. */
    var soundMode = 1

    /** Saluda contenta (al desbloquear el móvil y volver a inicio). */
    fun greet() {
        if (toy != 10) return
        greetAt = now(); lastTouch = now()
        if (soundMode >= 2) { soundAt = now(); PetSound.play(context, pet) }
        invalidate()
    }

    private fun petTap() {
        val n = now()
        taps.addLast(n); while (taps.isNotEmpty() && n - taps.first() > 3000) taps.removeFirst()
        petMood = if (taps.size >= 5) 6 else intArrayOf(1, 2, 3, 4, 5)[rnd.nextInt(5)]
        if (taps.size >= 5) taps.clear()
        t0 = n; lastTouch = n; greetAt = 0L
        if (soundMode >= 1) { soundAt = n; PetSound.play(context, pet) }
    }

    private fun petFace(s: Float) {
        val nowS = now() / 1000f
        val hour = hourForTests ?: java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val idle = (now() - lastTouch) / 1000f
        val g = if (greetAt == 0L) 99f else (now() - greetAt) / 1000f
        val mood = when {
            g < 2.6f -> 7
            t0 != 0L && s < 2.4f -> petMood
            (hour >= 23 || hour < 7) && idle > 20f -> 8
            (hour in 13..14 || hour in 20..21) && idle > 60f && (nowS % 45f) < 14f -> 10
            idle > 900f && (nowS % 30f) < 10f -> 9
            else -> 0
        }
        val ms = if (mood == 7) g else s // segundos dentro de la emoción
        val blink = (now() % 4300) < 150
        // modo de cada ojo: 0 abierto, 1 cerrado, 2 feliz ^, 3 corazón, 4 sorpresa, 5 mareo X, 7 medio cerrado
        val (eL, eR) = when (mood) {
            1, 3, 7 -> 2 to 2
            2 -> 3 to 3
            4 -> 4 to 4
            5 -> 1 to 0
            6 -> 5 to 5
            8 -> 1 to 1
            9 -> 7 to 7
            else -> if (blink) 1 to 1 else 0 to 0
        }
        val twitch = if (mood == 7) (now() / 160) % 2 == 0L else (now() % 7300) < 220
        val tmp = Mat(N)
        fun eye(cx: Float, cy: Float, mode: Int, l: Float, r: Float = 1.3f, cat: Boolean = false) {
            when (mode) {
                0 -> if (cat) { tmp.fe(cx, cy, 1.8f, 2.1f, 1f); tmp.fe(cx, cy + 0.3f, 0.9f, 1f, 0f) } // pupila dentro del ojo
                     else {
                         tmp.fe(cx, cy, r, r, l)
                         // siempre un puntito dentro (brillo en los ojos oscuros, pupila en los claros): no inquieta
                         tmp.put(Math.round(cx - 0.6f), Math.round(cy - 0.6f), if (l < 0.5f) 1f else 0f)
                     }
                1 -> tmp.fl(cx - 1.6f, cy + 0.4f, cx + 1.6f, cy + 0.4f, l)
                2 -> { tmp.fl(cx - 1.6f, cy + 0.8f, cx, cy - 0.8f, l); tmp.fl(cx, cy - 0.8f, cx + 1.6f, cy + 0.8f, l) }
                3 -> { // ojos de corazón dibujados punto a punto (5×4) para que se lea bien la forma
                    val hx = if (cx < 12f) floor(cx).toInt() else ceil(cx).toInt()
                    val hy = Math.round(cy - 1.5f)
                    // corazón blanco con borde negro: se distingue sobre cualquier cara (clara u oscura)
                    for (j in -1..4) for (i in -1..5) {
                        val near = (-1..1).any { dj -> (-1..1).any { di ->
                            HEART.getOrNull(j + dj)?.getOrNull(i + di) == '#' } }
                        if (near) tmp.put(hx - 2 + i, hy + j, 0f)
                    }
                    HEART.forEachIndexed { j, row -> row.forEachIndexed { i, ch -> if (ch == '#') tmp.put(hx - 2 + i, hy + j, 1f) } }
                }
                4 -> { tmp.fill(l) { x, y -> abs(hypot(x - cx, y - cy) - 1.9f) <= 0.55f }; tmp.put(Math.round(cx), Math.round(cy), l) }
                5 -> { tmp.fl(cx - 1.4f, cy - 1.4f, cx + 1.4f, cy + 1.4f, l, 0.45f); tmp.fl(cx - 1.4f, cy + 1.4f, cx + 1.4f, cy - 1.4f, l, 0.45f) }
                else -> { tmp.fl(cx - 1.6f, cy, cx + 1.6f, cy, l); tmp.fe(cx, cy + 0.9f, 1f, 0.6f, l) }
            }
        }
        // diseños de la primera versión: caras rellenas con ojos y rasgos en contraste
        var mx = 12f; var my = 18f; var ml = 1f; val outline = false
        when (pet) {
            0 -> { // shiba inu: orejas de punta, cejas y hocico blancos, lengua fuera a ratos
                tmp.ft(if (twitch) 5f else 4f, 2f, 3f, 11f, 10f, 7f, 0.55f); tmp.ft(20f, 2f, 21f, 11f, 14f, 7f, 0.55f)
                tmp.ft(5f, 4.5f, 4.5f, 9f, 8f, 7.2f, 0.25f); tmp.ft(19f, 4.5f, 19.5f, 9f, 16f, 7.2f, 0.25f)
                tmp.fe(12f, 13.5f, 9f, 8f, 0.55f)
                tmp.fe(12f, 17.5f, 5.5f, 4f, 1f); tmp.fe(6.5f, 15.5f, 2.5f, 2f, 1f); tmp.fe(17.5f, 15.5f, 2.5f, 2f, 1f)
                tmp.fe(8.5f, 9.2f, 1.1f, 0.7f, 1f); tmp.fe(15.5f, 9.2f, 1.1f, 0.7f, 1f)
                eye(8.5f, 12f, eL, 0f, 1.5f); eye(15.5f, 12f, eR, 0f, 1.5f)
                tmp.fe(12f, 15.3f, 1.6f, 1.1f, 0f)
                tmp.put(12, 16, 0f); tmp.put(11, 17, 0f); tmp.put(13, 17, 0f)
                if (mood in intArrayOf(1, 7, 10) || (mood == 0 && (now() % 6000) < 2500)) tmp.fe(12f, 19f, 1.3f, 1.4f, 0.35f)
                mx = 12f; my = 18.5f; ml = 0f
            }
            1 -> { // gato: orejas altas, rayas en la frente, ojos grandes con pupila y bigotes
                tmp.ft(3f, if (twitch) 2f else 1f, 3f, 11f, 10f, 6f, 0.5f); tmp.ft(21f, 1f, 21f, 11f, 14f, 6f, 0.5f)
                tmp.ft(4f, 3.5f, 4f, 9f, 8f, 6.2f, 0.2f); tmp.ft(20f, 3.5f, 20f, 9f, 16f, 6.2f, 0.2f)
                tmp.fe(12f, 14f, 9.5f, 7.5f, 0.5f)
                tmp.fl(12f, 7f, 12f, 9.5f, 0.2f); tmp.fl(10f, 7.5f, 10f, 9.5f, 0.2f); tmp.fl(14f, 7.5f, 14f, 9.5f, 0.2f)
                eye(8.5f, 12.5f, eL, 1f, cat = true); eye(15.5f, 12.5f, eR, 1f, cat = true)
                tmp.ft(10.8f, 15.4f, 13.2f, 15.4f, 12f, 16.7f, 1f)
                tmp.fl(12f, 16.7f, 10.8f, 17.6f, 0.15f, 0.4f); tmp.fl(12f, 16.7f, 13.2f, 17.6f, 0.15f, 0.4f)
                tmp.fl(7f, 16f, 1f, 15f, 0.8f, 0.4f); tmp.fl(7f, 17f, 1f, 18.5f, 0.8f, 0.4f)
                tmp.fl(17f, 16f, 23f, 15f, 0.8f, 0.4f); tmp.fl(17f, 17f, 23f, 18.5f, 0.8f, 0.4f)
                mx = 12f; my = 18.6f; ml = 1f
            }
            2 -> { // conejo: orejas largas (una se mueve a ratos), mofletes blancos y dientes
                val rx = if (twitch) 16f else 15f
                tmp.fe(9f, 6.5f, 1.9f, 6f, 0.6f); tmp.fe(rx, 6.5f, 1.9f, 6f, 0.6f)
                tmp.fe(9f, 6.5f, 0.8f, 4.5f, 0.25f); tmp.fe(rx, 6.5f, 0.8f, 4.5f, 0.25f)
                tmp.fe(12f, 16f, 8f, 6.5f, 0.6f)
                tmp.fe(9f, 19f, 2.5f, 1.8f, 1f); tmp.fe(15f, 19f, 2.5f, 1.8f, 1f)
                eye(8.5f, 15f, eL, 0f, 1.4f); eye(15.5f, 15f, eR, 0f, 1.4f)
                tmp.ft(11f, 17.2f, 13f, 17.2f, 12f, 18.3f, 1f)
                tmp.put(12, 19, 0f); tmp.put(12, 20, 1f); tmp.put(12, 21, 1f)
                mx = 12f; my = 20.5f; ml = 0f
            }
            3 -> { // pollito: cuerpo redondo, alas que aletean, pico y patitas
                val flap = if (mood == 1 || mood == 7 || mood == 3) (2f * sin(nowS * 18f)) else 0f
                tmp.fl(12f, 5f, 11f, 2f, 0.55f); tmp.fl(12f, 5f, 13.5f, 2.5f, 0.55f)
                tmp.fe(3.5f, 15f + flap, 2f, 3.5f, 0.4f); tmp.fe(20.5f, 15f + flap, 2f, 3.5f, 0.4f)
                tmp.fe(12f, 13.5f, 8.5f, 8.5f, 0.55f)
                tmp.fe(12f, 17.5f, 5f, 3.5f, 0.8f)
                eye(9f, 11f, eL, 0f, 1.4f); eye(15f, 11f, eR, 0f, 1.4f)
                tmp.fe(6.5f, 13.5f, 1.2f, 0.8f, 0.85f); tmp.fe(17.5f, 13.5f, 1.2f, 0.8f, 0.85f)
                tmp.ft(10.5f, 13f, 13.5f, 13f, 12f, 15.5f, 1f)
                tmp.fl(10f, 22f, 10f, 23.5f, 1f, 0.4f); tmp.fl(14f, 22f, 14f, 23.5f, 1f, 0.4f)
                mx = 12f; my = 17f; ml = 0f
            }
            4 -> { // panda: cara blanca, orejas y manchas de los ojos oscuras
                tmp.fe(5f, 5f, 3f, 3f, 0.35f); tmp.fe(19f, if (twitch) 4f else 5f, 3f, 3f, 0.35f)
                tmp.fe(12f, 13.5f, 9.5f, 8.5f, 1f)
                tmp.fe(8f, 12.5f, 2.6f, 3.2f, 0.3f); tmp.fe(16f, 12.5f, 2.6f, 3.2f, 0.3f)
                eye(8.2f, 12f, eL, 1f, 1.3f); eye(15.8f, 12f, eR, 1f, 1.3f)
                tmp.fe(12f, 16.5f, 1.8f, 1.2f, 0.3f)
                tmp.fl(12f, 17.5f, 12f, 18.5f, 0.3f, 0.4f); tmp.fl(12f, 18.5f, 10.5f, 19.3f, 0.3f, 0.4f); tmp.fl(12f, 18.5f, 13.5f, 19.3f, 0.3f, 0.4f)
                mx = 12f; my = 19.5f; ml = 0.3f
            }
            else -> { // pingüino: cabeza oscura, cara blanca, pico y aletas que saludan
                val wave = if (mood == 1 || mood == 7) 2f * sin(nowS * 14f) else 0f
                tmp.fe(2.5f, 17f + wave, 1.5f, 4f, 0.35f); tmp.fe(21.5f, 17f - wave, 1.5f, 4f, 0.35f)
                tmp.fe(12f, 13.5f, 9.5f, 9.5f, 0.35f)
                tmp.fe(9f, 13f, 4f, 5f, 1f); tmp.fe(15f, 13f, 4f, 5f, 1f); tmp.fe(12f, 16.5f, 5.5f, 4.5f, 1f)
                eye(9.5f, 12f, eL, 0f, 1.3f); eye(14.5f, 12f, eR, 0f, 1.3f)
                tmp.fe(7f, 15f, 1.2f, 0.8f, 0.6f); tmp.fe(17f, 15f, 1.2f, 0.8f, 0.6f)
                tmp.ft(10.5f, 14.3f, 13.5f, 14.3f, 12f, 16.8f, 0.6f)
                mx = 12f; my = 18.3f; ml = 0f
            }
        }
        // boca según la emoción
        when (mood) {
            3 -> tmp.fe(mx, my + 0.6f, 1.8f, 1.3f, ml)                              // risa: boca abierta
            4 -> tmp.fill(ml) { x, y -> abs(hypot(x - mx, y - my - 0.6f) - 1.2f) <= 0.5f } // sorpresa: "o"
            9 -> tmp.fl(mx - 1.6f, my, mx + 1.6f, my, ml)                           // aburrida: boca recta
            10 -> { tmp.fe(mx, my + 0.8f, 1.2f, 1.5f, 0.6f); tmp.fe(mx + 2.2f, my + 2.2f + (nowS % 1.5f), 0.6f, 0.9f, 1f) } // hambre: lengua y babilla
        }
        // contorno de la silueta (menos el shiba, que va relleno como al principio)
        if (outline) {
            val shape = tmp.v.copyOf()
            for (y in 0 until N) for (x in 0 until N) {
                val i = y * N + x
                if (shape[i] <= 0f) continue
                val edge = x == 0 || y == 0 || x == N - 1 || y == N - 1 ||
                    shape[i - 1] <= 0f && shape[i] < 0.5f || shape[i + 1] <= 0f && shape[i] < 0.5f ||
                    shape[i - N] <= 0f && shape[i] < 0.5f || shape[i + N] <= 0f && shape[i] < 0.5f
                if (edge) tmp.v[i] = maxOf(shape[i], 0.75f)
            }
        }
        // movimiento: saltos de alegría, temblor de risa, vaivén de mareo o respiración tranquila
        val dy = when (mood) {
            1, 7 -> -Math.round(2.5f * abs(sin(PI.toFloat() * ms / 0.45f)))
            4 -> if (ms < 0.25f) -2 else -1
            2 -> -Math.round(1f + sin(nowS * 4f))
            else -> if (sin(nowS * 1.6f) > 0.75f) 1 else 0
        }
        val dx = when (mood) {
            3 -> if ((now() / 70) % 2 == 0L) 1 else -1
            6 -> Math.round(1.6f * sin(nowS * 5f))
            else -> 0
        }
        for (y in 0 until N) for (x in 0 until N) {
            val sy = y - dy; val sx = x - dx
            if (sy in 0 until N && sx in 0 until N) { val l = tmp.v[sy * N + sx]; if (l > 0f) m.set(x, y, l) }
        }
        // adornos encima
        when (mood) {
            1, 7 -> m.heart(20f, 6f - ms * 2f, 1.6f, 1f)
            2 -> { m.heart(19.5f, 7f - (ms % 1.2f) * 3f, 1.5f, 1f); m.heart(5f, 8f - ((ms + 0.6f) % 1.2f) * 3f, 1.2f, 1f) }
            4 -> { m.line(21f, 1.5f, 21f, 4.5f, 1f, 0.45f); m.disc(21f, 6.3f, 0.5f, 1f) }
            6 -> for (k in 0 until 3) { val q = nowS * 4f + k * 2.09f; m.disc(12f + 6f * cos(q), 2.6f + 1.3f * sin(q), 0.6f, 1f) }
            8 -> {
                val zy = 6f - ((now() % 2400) / 2400f) * 4f
                m.line(18f, zy, 21f, zy, 1f, 0.4f); m.line(21f, zy, 18f, zy + 3f, 1f, 0.4f); m.line(18f, zy + 3f, 21f, zy + 3f, 1f, 0.4f)
            }
            9 -> for (k in 0 until ((nowS * 1.5f).toInt() % 4)) m.disc(17f + k * 2f, 3f, 0.5f, 1f) // "..."
        }
        // al sonar se lee la onomatopeya; luego, cómo se siente
        val talking = soundAt != 0L && now() - soundAt < 1100
        label = when {
            talking -> PetSound.words[pet]
            else -> when (mood) {
                1 -> "FELIZ"; 2 -> "TE QUIERO"; 3 -> "JAJAJA"; 4 -> "OH!"; 5 -> "GUIÑO"; 6 -> "MAREADO"
                7 -> "HOLA!"; 8 -> "DURMIENDO"; 9 -> "ABURRIDO"; 10 -> "TENGO HAMBRE"
                else -> Glyph.pets[pet]
            }
        }
    }

    // ---------- nivel de burbuja
    // ---------- ánimo del día (diario de bienestar)
    private var moodDay: java.time.LocalDate? = null
    private var moodNow = 0
    private val moodHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val saveMood = Runnable {
        try { Diary.setMood(context, java.time.LocalDate.now(), moodNow) } catch (_: Exception) { }
    }

    /** El ánimo de hoy, leído del diario (una vez por día o al volver a la pantalla). */
    private fun todayMood(): Int {
        val today = java.time.LocalDate.now()
        if (moodDay != today) {
            moodDay = today
            moodNow = try { Diary.get(context, today)?.mood ?: 0 } catch (_: Exception) { 0 }
        }
        return moodNow
    }

    private fun moodTap() {
        moodNow = todayMood() % 5 + 1 // de mal a genial y vuelta a empezar
        t0 = now()
        // se guarda cuando dejas de tocar, para no apuntar cada paso
        moodHandler.removeCallbacks(saveMood); moodHandler.postDelayed(saveMood, 1200)
    }

    /** Carita de 1 (mal) a 5 (genial); sin elegir aún, una carita tenue que pregunta. */
    private fun moodFace() {
        val k = todayMood()
        label = if (k == 0) "¿COMO ESTAS?" else Diary.moodName(k)
        Glyph.drawMood(m, k, blink() && k >= 3)
        val s = since()
        if (s < 0.4f) { // pequeño salto al cambiar
            val dy = (2f * sin(PI.toFloat() * s / 0.4f)).toInt()
            if (dy > 0) {
                val copy = m.v.copyOf(); m.clear()
                for (y in 0 until N) for (x in 0 until N) if (y + dy < N) m.v[y * N + x] = copy[(y + dy) * N + x]
            }
        }
    }

    /** Solo para pruebas. */
    internal fun moodForTests() = todayMood()

    private fun level() {
        val c = m.c
        m.line(c, 2f, c, 22f, 0.2f, 0.4f); m.line(2f, c, 22f, c, 0.2f, 0.4f)
        m.ring(c, c, 3.2f, 0.6f)
        val bx = c - (gx / 9.81f * 18f).coerceIn(-9f, 9f)
        val by = c + (gy / 9.81f * 18f).coerceIn(-9f, 9f)
        val flat = hypot(gx, gy) < 0.35f
        m.disc(bx, by, 2.2f, if (flat) 2f else 1f)
        val deg = Math.toDegrees(atan2(hypot(gx, gy).toDouble(), 9.81)).toInt()
        label = if (flat) "RECTO" else "$deg°"
    }

    companion object {
        private val HEART = listOf(".#.#.", "#####", ".###.", "..#..")
        /** Solo para las pruebas: hora fija (de día la mascota no se duerme). */
        var hourForTests: Int? = null
        val FACES = listOf("FELIZ", "GUIÑO", "SORPRESA", "TRISTE", "ENFADO", "AMOR", "DORMIDO", "LENGUA")
        val ANSWERS = listOf("SI", "NO", "SEGURO QUE SI", "NI DE BROMA", "QUIZAS", "PREGUNTA LUEGO", "TODO APUNTA A SI", "MEJOR NO", "SIN DUDA")
    }
}
