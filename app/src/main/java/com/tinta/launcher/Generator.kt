package com.tinta.launcher

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Fondos creados al vuelo. Cada fondo es un id de patrón:
 *  - "gen-<tema>+<tema>-<semilla>": figura original a partir de uno o dos temas y una semilla.
 *  - "foto-<n>[-i]": una foto pasada a puntos (i = invertida).
 * Todos se animan igual que los de serie (reciben el tiempo t).
 */
private typealias F = (u: Float, v: Float, a: Float, c: Int, r: Int, t: Float) -> Float

object Generator {
    class Theme(val id: String, val name: String)

    val themes = listOf(
        Theme("musica", "MUSICA"), Theme("espacio", "ESPACIO"), Theme("mar", "MAR"),
        Theme("montana", "MONTAÑA"), Theme("ciudad", "CIUDAD"), Theme("naturaleza", "NATURALEZA"),
        Theme("geometrico", "GEOMETRICO"), Theme("amor", "AMOR"),
        Theme("informatica", "INFORMATICA"), Theme("videojuegos", "VIDEOJUEGOS"),
        Theme("gato", "GATO"), Theme("perro", "PERRO"), Theme("ciervo", "CIERVO"), Theme("pajaros", "PAJAROS"),
        Theme("peces", "PECES"), Theme("buho", "BUHO"), Theme("ballena", "BALLENA"),
    )

    /** Temas de paisaje: ocupan la parte de abajo (horizonte); el resto son figuras que flotan encima. */
    private val ground = setOf("mar", "montana", "ciudad", "naturaleza")

    private val cache = HashMap<String, Pattern>()
    /** Carpeta de la app (la pone PuntoApp al arrancar) para leer las fotos guardadas. */
    @Volatile var dir: File? = null

    fun isCustom(id: String) = id.startsWith("gen-") || id.startsWith("foto-") || id.startsWith("vida-")

    fun id(themeIds: List<String>, seed: Int) = "gen-${themeIds.joinToString("+")}-$seed"

    fun pattern(id: String): Pattern? = synchronized(cache) {
        cache[id]?.let { return it }
        val p = when {
            id.startsWith("gen-") -> build(id)
            id.startsWith("foto-") -> photo(id)
            id.startsWith("vida-") -> Life.pattern(id)
            else -> null
        } ?: return null
        cache[id] = p
        p
    }

    fun nameOf(id: String): String = when {
        id.startsWith("foto-") -> "FOTO"
        id.startsWith("vida-") -> "JUEGO DE LA VIDA"
        id.startsWith("gen-") -> id.removePrefix("gen-").substringBeforeLast('-').split('+')
            .mapNotNull { t -> themes.firstOrNull { it.id == t }?.name }.joinToString(" + ").ifEmpty { "CREADO" }
        else -> ""
    }

    // ---------------------------------------------------------------- temas
    private fun build(id: String): Pattern? {
        val body = id.removePrefix("gen-")
        val seed = body.substringAfterLast('-').toIntOrNull() ?: return null
        val ts = body.substringBeforeLast('-').split('+').filter { it.isNotEmpty() }
        if (ts.isEmpty()) return null
        val layers = ts.mapIndexed { i, t -> layer(t, Random(seed * 31 + i * 7919), second = i > 0) }
        if (layers.size == 1) return Pattern(id, nameOf(id)) { u, v, a, c, r, t -> layers[0](u, v, a, c, r, t).coerceIn(0f, 1f) }
        // dos temas: cada uno en su sitio para que no se monten.
        //  - paisaje + figura: el paisaje abajo y la figura en la franja de arriba, sobre el horizonte
        //  - dos paisajes: el segundo detrás, más alto y más tenue (como montañas al fondo)
        //  - dos figuras: una arriba y otra abajo
        // y el de delante tapa al de detrás en vez de sumarse
        val g0 = ts[0] in ground; val g1 = ts.getOrNull(1) in ground
        val front: F; val back: F
        when {
            g0 && g1 -> { front = layers[0]; back = shifted(layers[1], -0.14f, 0.55f) }
            g0 -> { front = layers[0]; back = band(layers[1], 0.04f, 0.56f) }
            g1 -> { front = layers[1]; back = band(layers[0], 0.04f, 0.56f) }
            else -> { front = band(layers[0], 0.32f, 1f); back = band(layers[1], -0.02f, 0.56f) }
        }
        return Pattern(id, nameOf(id)) { u, v, a, c, r, t ->
            val m = front(u, v, a, c, r, t)
            (if (m > 0f) m else back(u, v, a, c, r, t)).coerceIn(0f, 1f)
        }
    }

    /** Dibuja [f] dentro de la franja vertical [v0]..[v1] de la pantalla (como si fuera la pantalla entera). */
    private fun band(f: F, v0: Float, v1: Float): F = { u, v, a, c, r, t ->
        val k = v1 - v0
        val vv = (v - v0) / k
        if (vv < 0f || vv > 1f) 0f else f(u, vv, a * k, c, r, t)
    }

    /** Desplaza [f] en vertical [dv] (negativo = más arriba) y lo atenúa a [k]. */
    private fun shifted(f: F, dv: Float, k: Float): F = { u, v, a, c, r, t ->
        val vv = v - dv
        if (vv > 1f) f(u, 1f, a, c, r, t) * k else f(u, vv, a, c, r, t) * k
    }

    private fun Random.f(a: Float, b: Float) = a + nextFloat() * (b - a)
    private fun clamp(x: Float) = x.coerceIn(0f, 1f)
    private fun hash(c: Int, r: Int, seed: Int): Float {
        var h = c * 374761393 + r * 668265263 + seed * 982451653
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }

    /** [second]: es el segundo tema; se coloca en otra zona y algo más tenue para que no tape al primero. */
    private fun layer(theme: String, rnd: Random, second: Boolean): F {
        val k = if (second) 0.8f else 1f
        val f: F = when (theme) {
            "musica" -> music(rnd)
            "espacio" -> space(rnd)
            "mar" -> sea(rnd)
            "montana" -> mountain(rnd)
            "ciudad" -> city(rnd)
            "naturaleza" -> nature(rnd)
            "geometrico" -> geometric(rnd)
            "amor" -> love(rnd)
            "informatica" -> computing(rnd)
            "videojuegos" -> games(rnd)
            "gato" -> cat(rnd)
            "perro" -> dog(rnd)
            "ciervo" -> deer(rnd)
            "pajaros" -> birds(rnd)
            "peces" -> fishes(rnd)
            "buho" -> owl(rnd)
            "ballena" -> whale(rnd)
            else -> { _, _, _, _, _, _ -> 0f }
        }
        return { u, v, a, c, r, t -> f(u, v, a, c, r, t) * k }
    }

    private fun music(rnd: Random): F {
        val seed = rnd.nextInt()
        return when (rnd.nextInt(3)) {
            0 -> { // ecualizador: grupos de barras que suben y bajan
                val w = rnd.nextInt(2, 4); val gap = 1
                val maxH = rnd.f(0.25f, 0.45f); val speed = rnd.f(1.2f, 2.2f)
                ; { _, v, _, c, _, t ->
                    val g = c / (w + gap)
                    if (c % (w + gap) >= w) 0f else {
                        val h = maxH * (0.25f + 0.75f * hash(g, 0, seed)) *
                            (0.55f + 0.45f * sin(t * speed + g * 1.3f + hash(g, 1, seed) * 6f))
                        if (v > 1f - h) 0.45f + 0.55f * clamp((v - (1f - h)) / h) else 0f
                    }
                }
            }
            1 -> { // vinilo: surcos, etiqueta y un brillo que gira
                val cx = rnd.f(0.3f, 0.7f); val cyK = rnd.f(0.64f, 0.78f); val R = rnd.f(0.26f, 0.36f)
                val grooves = rnd.nextInt(5, 9); val rpm = rnd.f(0.4f, 0.9f)
                ; { u, v, a, _, _, t ->
                    val x = u - cx; val y = v * a - a * cyK
                    val d = hypot(x, y)
                    when {
                        d > R -> 0f
                        d < R * 0.12f -> 0f
                        d < R * 0.32f -> 0.85f
                        else -> {
                            val ring = if (((d / R) * grooves * 2).toInt() % 2 == 0) 0.55f else 0.3f
                            val ang = atan2(y, x) - t * rpm
                            ring + 0.4f * exp(-((sin(ang) - 0.85f) / 0.12f).pow(2))
                        }
                    }
                }
            }
            else -> { // onda de sonido que avanza
                val y0 = rnd.f(0.62f, 0.82f); val amp = rnd.f(0.05f, 0.1f)
                val f1 = rnd.f(6f, 12f); val f2 = rnd.f(14f, 26f); val sp = rnd.f(0.8f, 1.6f)
                ; { u, v, a, _, _, t ->
                    val env = sin(PI.toFloat() * u).pow(0.7f) * (0.6f + 0.4f * sin(u * 5f + t * 0.7f))
                    val y = a * y0 + amp * env * (sin(u * f1 - t * sp) + 0.5f * sin(u * f2 + t * sp * 1.7f))
                    val mid = a * y0
                    val lo = minOf(y, mid); val hi = maxOf(y, mid)
                    when {
                        abs(v * a - y) < 0.024f -> 1f
                        v * a in lo..hi -> 0.35f
                        else -> 0f
                    }
                }
            }
        }
    }

    private fun space(rnd: Random): F {
        val cx = rnd.f(0.25f, 0.75f); val cyK = rnd.f(0.6f, 0.8f); val R = rnd.f(0.14f, 0.26f)
        val lightAng = rnd.f(0f, 2 * PI.toFloat())
        val ring = rnd.nextBoolean(); val tilt = rnd.f(-0.35f, 0.35f)
        val seed = rnd.nextInt(); val cometEvery = rnd.f(9f, 16f)
        val lx = cos(lightAng); val ly = sin(lightAng)
        return { u, v, a, c, r, t ->
            val X = u - cx; val Y = v * a - a * cyK
            val d = hypot(X, Y)
            val ex = X / (R * 2.1f); val ey = (Y + X * tilt) / (R * 0.38f)
            val onRing = ring && abs(ex * ex + ey * ey - 1f) < 0.18f && !(d < R && ey < 0)
            val h = hash(c, r, seed)
            // cometa: cruza en diagonal de vez en cuando
            val ph = (t / cometEvery) % 1f
            val hx = -0.2f + ph * 1.6f; val hy = a * (0.15f + ph * 0.4f)
            val along = (u - hx) * 0.8f + (v * a - hy) * 0.6f
            val across = abs(-(u - hx) * 0.6f + (v * a - hy) * 0.8f)
            when {
                onRing -> 0.5f + 0.4f * sin(atan2(ey, ex) * 2f - t)
                d < R -> clamp(0.25f + 0.75f * ((X * lx + Y * ly) / R * 0.5f + 0.5f))
                across < 0.022f && along < 0f && along > -0.22f -> clamp(1f + along * 5f)
                h > 0.985f -> 0.5f + 0.5f * sin(t * 2f + h * 60f)
                else -> 0f
            }
        }
    }

    private fun sea(rnd: Random): F {
        val n = rnd.nextInt(3, 6)
        val base = rnd.f(0.55f, 0.68f)
        val fr = FloatArray(n) { rnd.f(1.5f, 4f) }; val ph = FloatArray(n) { rnd.f(0f, 6f) }
        val sp = FloatArray(n) { rnd.f(0.4f, 1.1f) * if (rnd.nextBoolean()) 1 else -1 }
        val sun = rnd.nextBoolean(); val sx = rnd.f(0.25f, 0.75f)
        return { u, v, a, _, _, t ->
            val Y = v * a
            var m = 0f
            for (k in 0 until n) {
                val y = a * (base + (1f - base) * k / n) + 0.025f * sin(u * 2 * PI.toFloat() * fr[k] + ph[k] + t * sp[k])
                if (Y > y) m = maxOf(m, 0.3f + 0.7f * (k + 1f) / n * if (Y - y < 0.025f) 1.2f else 0.75f)
            }
            if (sun) {
                val sy = a * (base - 0.05f)
                if (hypot(u - sx, Y - sy) < 0.12f && Y < a * base) m = maxOf(m, 0.9f)
                // reflejo que tiembla
                if (Y > a * base && abs(u - sx) < 0.1f * (1f - (Y / a - base)) &&
                    sin(Y * 90f + t * 3f) > 0.3f) m = maxOf(m, 0.95f)
            }
            clamp(m)
        }
    }

    private fun mountain(rnd: Random): F {
        val layers = 3
        val amps = Array(layers) { FloatArray(3) { rnd.f(0.02f, 0.07f) } }
        val frs = Array(layers) { FloatArray(3) { rnd.f(3f, 14f) } }
        val phs = Array(layers) { FloatArray(3) { rnd.f(0f, 6f) } }
        val tops = FloatArray(layers) { 0.55f + it * 0.1f + rnd.f(-0.03f, 0.03f) }
        val sx = rnd.f(0.2f, 0.8f); val sr = rnd.f(0.08f, 0.14f)
        val cloudY = rnd.f(0.38f, 0.5f)
        return { u, v, a, _, _, t ->
            val Y = v * a
            var m = 0f
            for (l in 0 until layers) {
                var h = tops[l]
                for (k in 0 until 3) h -= amps[l][k] * abs(sin(u * frs[l][k] + phs[l][k]))
                if (Y > a * h) { m = maxOf(m, 0.3f + 0.35f * l); if (Y - a * h < 0.03f && l == 0) m = 1f }
            }
            if (m == 0f) {
                if (hypot(u - sx, Y - a * 0.45f) < sr) m = 0.7f
                // nubes que pasan
                val cx = ((t * 0.02f) % 1.6f) - 0.3f
                if (hypot((u - cx) * 0.6f, Y - a * cloudY) < 0.06f || hypot((u - cx - 0.1f) * 0.6f, Y - a * cloudY + 0.03f) < 0.06f) m = 0.45f
            }
            m
        }
    }

    private fun city(rnd: Random): F {
        val seed = rnd.nextInt()
        // edificios: anchos y alturas aleatorios a lo largo de las columnas
        val blds = ArrayList<Triple<Int, Int, Float>>() // inicio, ancho, alto (0..1)
        var c0 = 0
        while (c0 < 200) { val w = rnd.nextInt(3, 7); blds += Triple(c0, w, rnd.f(0.12f, 0.42f)); c0 += w + rnd.nextInt(0, 2) }
        val moon = rnd.nextBoolean(); val mx = rnd.f(0.2f, 0.8f)
        return { u, v, a, c, r, t ->
            val b = blds.firstOrNull { c >= it.first && c < it.first + it.second }
            when {
                b != null && v > 1f - b.third -> {
                    val edge = c == b.first || c == b.first + b.second - 1 || v < 1f - b.third + 0.008f
                    if (edge) 0.8f else {
                        // ventanas que se encienden y apagan
                        val slot = (t / 3f).toInt()
                        if (r % 2 == 0 && c % 2 == 1 && hash(c, r + slot * 977, seed) > 0.5f) 1f else 0.3f
                    }
                }
                moon && hypot(u - mx, v * a - a * 0.42f) < 0.07f -> 0.85f
                else -> 0f
            }
        }
    }

    private fun nature(rnd: Random): F {
        val h1 = rnd.f(0.6f, 0.7f); val h2 = rnd.f(0.78f, 0.86f)
        val f1 = rnd.f(2f, 4f); val f2 = rnd.f(3f, 6f); val p1 = rnd.f(0f, 6f); val p2 = rnd.f(0f, 6f)
        val seed = rnd.nextInt()
        return { u, v, a, c, r, t ->
            val Y = v * a
            val y1 = a * h1 + 0.08f * sin(u * f1 + p1)
            val y2 = a * h2 + 0.05f * sin(u * f2 + p2)
            val sway = sin(t * 1.4f + c * 0.5f) * 0.012f
            val blade = hash(c, 0, seed) > 0.3f && Y > y2 - 0.05f - 0.08f * hash(c, 1, seed) + sway * 3f
            // semillas que suben flotando
            val hs = hash(c, 7, seed)
            val py = a * (1f - ((t * (0.02f + 0.02f * hs) + hs) % 1f))
            when {
                Y > y2 || blade -> 0.9f
                Y > y1 -> 0.45f
                hs > 0.85f && abs(Y - py) < 0.02f -> 0.7f
                else -> 0f
            }
        }
    }

    private fun geometric(rnd: Random): F {
        val n = rnd.nextInt(3, 6)
        val kind = IntArray(n) { rnd.nextInt(4) }
        val cx = FloatArray(n) { rnd.f(0.1f, 0.9f) }; val cy = FloatArray(n) { rnd.f(0.5f, 0.92f) }
        val sz = FloatArray(n) { rnd.f(0.14f, 0.32f) }; val sp = FloatArray(n) { rnd.f(-0.4f, 0.4f) }
        val lv = FloatArray(n) { rnd.f(0.65f, 1f) }
        return { u, v, a, _, _, t ->
            var m = 0f
            for (i in 0 until n) {
                val x = u - cx[i]; val y = v * a - a * cy[i]
                val ang = t * sp[i]
                val rx = x * cos(ang) - y * sin(ang); val ry = x * sin(ang) + y * cos(ang)
                val d = hypot(x, y)
                val inside = when (kind[i]) {
                    0 -> d < sz[i]
                    1 -> abs(d - sz[i]) < 0.03f
                    2 -> maxOf(abs(rx), abs(ry)) < sz[i] * 0.8f && maxOf(abs(rx), abs(ry)) > sz[i] * 0.8f - 0.035f
                    else -> abs(rx) + abs(ry) < sz[i]
                }
                if (inside) m = maxOf(m, lv[i] * (0.85f + 0.15f * sin(t + i)))
            }
            m
        }
    }

    private fun love(rnd: Random): F {
        val cx = rnd.f(0.3f, 0.7f); val cyK = rnd.f(0.6f, 0.75f); val s = rnd.f(0.16f, 0.24f)
        val seed = rnd.nextInt()
        fun heart(x: Float, y: Float): Boolean { val q = x * x + y * y - 1f; return q * q * q - x * x * y * y * y <= 0f }
        return { u, v, a, c, _, t ->
            // latido: dos golpes rápidos y una pausa
            val ph = (t % 1.2f) / 1.2f
            val beat = 1f + 0.08f * (exp(-((ph - 0.1f) / 0.05f).pow(2)) + 0.7f * exp(-((ph - 0.3f) / 0.05f).pow(2)))
            val x = (u - cx) / (s * beat); val y = -(v * a - a * cyK) / (s * beat)
            // corazones pequeños que suben, cada uno en su carril
            val lane = floor(u * 7f).toInt()
            val hs = hash(lane, 5, seed)
            val py = a * (1.05f - ((t * (0.025f + 0.02f * hs) + hs) % 1.1f))
            val lx = (lane + 0.5f) / 7f
            when {
                heart(x, y) -> 0.95f
                hs > 0.55f && heart((u - lx) / 0.06f, -(v * a - py) / 0.06f) -> 0.5f
                else -> 0f
            }
        }
    }

    private fun computing(rnd: Random): F {
        val seed = rnd.nextInt()
        return when (rnd.nextInt(3)) {
            0 -> { // terminal: ventana con código que se va escribiendo y el cursor parpadeando
                val cx = rnd.f(0.4f, 0.6f); val w = rnd.f(0.62f, 0.78f); val h = rnd.f(0.36f, 0.46f)
                val cyK = rnd.f(0.62f, 0.72f)
                val n = ((h - 0.1f) / 0.045f).toInt()
                val ind = IntArray(n) { rnd.nextInt(0, 3) }
                val len = FloatArray(n) { rnd.f(0.2f, 0.85f) }
                val rate = rnd.f(0.6f, 1f)
                ; { u, v, a, _, _, t ->
                    val x0 = cx - w / 2; val y0 = a * cyK - h / 2
                    val X = u - x0; val Y = v * a - y0
                    if (X < 0f || X > w || Y < 0f || Y > h) 0f else {
                        val e = minOf(minOf(X, w - X), minOf(Y, h - Y))
                        val cur = (t * rate) % (n + 3f) // línea que se está escribiendo
                        when {
                            e < 0.02f -> 0.85f
                            Y < 0.055f -> if (hypot(X - 0.04f, Y - 0.028f) < 0.012f || hypot(X - 0.075f, Y - 0.028f) < 0.012f ||
                                hypot(X - 0.11f, Y - 0.028f) < 0.012f) 1f else 0.3f
                            else -> {
                                val i = ((Y - 0.08f) / 0.045f).toInt()
                                val inLine = i in 0 until n && abs(Y - (0.09f + i * 0.045f)) < 0.012f
                                val xs = 0.04f + ind.getOrElse(i) { 0 } * 0.05f
                                val full = (w - xs - 0.04f) * len.getOrElse(i) { 0f }
                                val shown = when { i < cur.toInt() -> full; i == cur.toInt() -> full * (cur % 1f); else -> -1f }
                                when {
                                    inLine && X >= xs && X <= xs + shown -> if (X < xs + 0.06f) 0.95f else 0.55f
                                    // cursor de bloque al final de la línea actual
                                    i == cur.toInt() && i < n && X > xs + shown && X < xs + shown + 0.03f &&
                                        abs(Y - (0.09f + i * 0.045f)) < 0.02f && sin(t * 6f) > 0f -> 1f
                                    else -> 0f
                                }
                            }
                        }
                    }
                }
            }
            1 -> { // placa: pistas en ángulo recto con pulsos de datos que viajan hasta un chip
                val g = 0.06f
                val chipX = rnd.f(0.35f, 0.65f); val chipY = rnd.f(0.66f, 0.76f); val chipS = rnd.f(0.1f, 0.14f)
                val paths = ArrayList<FloatArray>() // x0,y0,x1,y1 ...
                repeat(rnd.nextInt(5, 8)) {
                    // de un lado del chip hacia fuera con giros de 90°
                    val side = rnd.nextInt(4)
                    var x = chipX + when (side) { 0 -> -chipS; 1 -> chipS; else -> rnd.f(-chipS * 0.7f, chipS * 0.7f) }
                    // y relativa al centro del chip, en las mismas unidades que x
                    var y = when (side) { 2 -> -chipS; 3 -> chipS; else -> rnd.f(-chipS * 0.7f, chipS * 0.7f) }
                    val pts = ArrayList<Float>(); pts += x; pts += y
                    var dir = side
                    repeat(rnd.nextInt(3, 6)) {
                        val step = g * rnd.nextInt(1, 4)
                        when (dir) { 0 -> x -= step; 1 -> x += step; 2 -> y -= step; else -> y += step }
                        pts += x; pts += y
                        dir = if (dir < 2) rnd.nextInt(2, 4) else rnd.nextInt(0, 2)
                    }
                    paths += pts.toFloatArray()
                }
                val speed = FloatArray(paths.size) { rnd.f(0.15f, 0.35f) }
                ; { u, v, a, _, _, t ->
                    val Y = v * a
                    var m = 0f
                    val cxA = chipX; val cyA = chipY * a; val hs = chipS
                    val dx = abs(u - cxA); val dy = abs(Y - cyA)
                    if (dx < hs && dy < hs) m = if (dx > hs - 0.02f || dy > hs - 0.02f) 0.95f else if (hypot(u - cxA + hs * 0.6f, Y - cyA + hs * 0.6f) < 0.015f) 0.8f else 0.15f
                    else if ((dx < hs + 0.03f && dy < hs) || (dy < hs + 0.03f && dx < hs)) {
                        // patitas del chip
                        if (((if (dx < hs) u else Y) * 40f).toInt() % 2 == 0) m = 0.6f
                    }
                    paths.forEachIndexed { pi, p ->
                        var total = 0f
                        var k = 0
                        while (k + 3 < p.size) { total += abs(p[k + 2] - p[k]) + abs(p[k + 3] - p[k + 1]); k += 2 }
                        val pulse = ((t * speed[pi] + pi * 0.37f) % 1f) * total
                        var acc = 0f; k = 0
                        while (k + 3 < p.size) {
                            val x0 = p[k]; val y0 = cyA + p[k + 1]; val x1 = p[k + 2]; val y1 = cyA + p[k + 3]
                            val sl = abs(x1 - x0) + abs(y1 - y0)
                            val d = if (x0 == x1) { if (Y in minOf(y0, y1)..maxOf(y0, y1)) abs(u - x0) else 9f }
                                    else { if (u in minOf(x0, x1)..maxOf(x0, x1)) abs(Y - y0) else 9f }
                            if (d < 0.017f) {
                                val along = acc + abs(u - x0) + abs(Y - y0)
                                m = maxOf(m, if (abs(along - pulse) < 0.04f) 1f else 0.4f)
                            }
                            acc += sl; k += 2
                        }
                        // pad al final de la pista
                        val ex = p[p.size - 2]; val ey = cyA + p[p.size - 1]
                        val dd = hypot(u - ex, Y - ey)
                        if (dd < 0.026f) m = maxOf(m, if (dd > 0.013f) 0.9f else 0.2f)
                    }
                    m
                }
            }
            else -> { // lluvia de datos: columnas de bits que caen
                ; { _, v, a, c, r, t ->
                    val hc = hash(c, 3, seed)
                    if (hc < 0.45f) 0f else {
                        val sp = 0.12f + 0.2f * hash(c, 4, seed)
                        val head = ((t * sp + hc * 7f) % 1.4f) * 1.0f
                        val tail = 0.25f + 0.2f * hash(c, 5, seed)
                        val d = head - v
                        if (d < 0f || d > tail) 0f else {
                            val flick = if (hash(c, r + (t * 3f).toInt() * 131, seed) > 0.35f) 1f else 0.35f
                            (if (d < 0.012f) 1f else 0.85f * (1f - d / tail)) * flick
                        }
                    }
                }
            }
        }
    }

    private fun games(rnd: Random): F {
        val seed = rnd.nextInt()
        // sobre todo estética arcade: bloques que caen, rompeladrillos y laberinto; a veces bichos, mando o serpiente
        val kind = intArrayOf(3, 4, 5, 3, 4, 5, 3, 4, 5, 0, 1, 2).let { it[rnd.nextInt(it.size)] }
        when (kind) { 3 -> return fallingBlocks(rnd); 4 -> return brickBreaker(rnd); 5 -> return maze(rnd) }
        return when (kind) {
            0 -> { // bichos de píxeles inventados (simétricos, cada uno distinto) que avanzan a saltos
                val n = rnd.nextInt(2, 4)
                val spr = Array(n) { Array(2) { IntArray(7) } } // 2 fotogramas, 7 filas de 7 bits
                for (k in 0 until n) {
                    val half = IntArray(7) { row -> rnd.nextInt(16) or if (row in 2..4) 0b1000 else 0 }
                    for (fr in 0 until 2) for (row in 0 until 7) {
                        var hb = half[row]
                        if (row == 6) hb = if (fr == 0) 0b0101 else 0b1010 // patitas que alternan
                        // espejo: 4 bits izquierda (con el central) + 3 reflejados
                        var bits = 0
                        for (b in 0 until 4) if (hb and (1 shl b) != 0) { bits = bits or (1 shl (3 + b)) or (1 shl (3 - b)) }
                        spr[k][fr][row] = bits
                    }
                }
                val s = rnd.f(0.034f, 0.04f); val cyK = rnd.f(0.6f, 0.7f)
                val gapX = 7 * s * 1.35f
                ; { u, v, a, _, _, t ->
                    val step = (t * 1.5f).toInt()
                    val fr = step % 2
                    val off = ((step % 10) - 5).let { if (it < 0) -it else it } * s - 2.5f * s
                    val totalW = n * gapX - (gapX - 7 * s)
                    var m = 0f
                    for (k in 0 until n) {
                        val x0 = 0.5f - totalW / 2 + k * gapX + off
                        val y0 = a * cyK + (if ((k + step) % 2 == 0) 0f else s)
                        val px = floor((u - x0) / s).toInt(); val py = floor((v * a - y0) / s).toInt()
                        if (px in 0..6 && py in 0..6 && spr[k][fr][py] and (1 shl px) != 0) m = 0.95f
                    }
                    // suelo de píxeles y "disparo" que sube
                    val Y = v * a
                    if (abs(Y - a * (cyK + 0.2f)) < s / 2) m = maxOf(m, 0.35f)
                    val shotY = a * (cyK + 0.2f) - ((t * 0.25f) % 0.2f) * a
                    if (abs(u - 0.5f) < s / 2 && abs(Y - shotY) < s) m = maxOf(m, 1f)
                    m
                }
            }
            1 -> { // mando: contorno, cruceta y botones que se encienden por turnos
                val cx = rnd.f(0.42f, 0.58f); val cyK = rnd.f(0.64f, 0.72f); val w = rnd.f(0.62f, 0.74f); val h = w * 0.42f
                ; { u, v, a, _, _, t ->
                    val x = u - cx; val y = v * a - a * cyK
                    // cuerpo: rectángulo redondeado + dos asas abajo
                    val rr = h * 0.48f
                    val qx = abs(x) - (w / 2 - rr); val qy = abs(y) - (h / 2 - rr)
                    val body = hypot(maxOf(qx, 0f), maxOf(qy, 0f)) + minOf(maxOf(qx, qy), 0f) - rr
                    val grip = hypot(abs(x) - w * 0.3f, y - h * 0.38f) - h * 0.36f
                    val sdf = minOf(body, grip)
                    val dpx = x + w * 0.27f; val dpy = y + h * 0.02f
                    val bx = x - w * 0.27f; val by = y + h * 0.02f
                    val lit = (t * 2f).toInt() % 4
                    val bo = h * 0.2f
                    val btn = listOf(0f to -bo, bo to 0f, 0f to bo, -bo to 0f).indexOfFirst { (ox, oy) -> hypot(bx - ox, by - oy) < h * 0.09f }
                    when {
                        abs(sdf) < 0.018f -> 0.85f
                        sdf > 0f -> 0f
                        (abs(dpx) < h * 0.07f && abs(dpy) < h * 0.22f) || (abs(dpy) < h * 0.07f && abs(dpx) < h * 0.22f) -> 0.95f
                        btn >= 0 -> if (btn == lit) 1f else 0.45f
                        abs(y + h * 0.3f) < 0.01f && abs(x) < w * 0.08f -> 0.6f
                        else -> 0.08f
                    }
                }
            }
            else -> { // serpiente que recorre un tablero con un premio que parpadea
                val cols = 14; val rows = rnd.nextInt(9, 13)
                val cyK = rnd.f(0.62f, 0.72f)
                val wx = rnd.f(0.6f, 1.1f); val wy = rnd.f(0.7f, 1.3f); val ph = rnd.f(0f, 6f)
                val len = rnd.nextInt(8, 14)
                val fx = rnd.nextInt(1, cols - 1); val fy = rnd.nextInt(1, rows - 1)
                fun cellAt(tau: Float) = Pair(
                    ((cols - 1) / 2f + (cols - 2) / 2f * sin(tau * wx)).toInt(),
                    ((rows - 1) / 2f + (rows - 2) / 2f * sin(tau * wy + ph)).toInt())
                val snake: F = { u, v, a, _, _, t ->
                    val g = 0.8f / cols
                    val x0 = 0.1f; val y0 = a * cyK - rows * g / 2
                    val X = u - x0; val Y = v * a - y0
                    val W = cols * g; val H = rows * g
                    if (X < -0.026f || X > W + 0.026f || Y < -0.026f || Y > H + 0.026f) 0f
                    else if (X < 0f || X > W || Y < 0f || Y > H) 0.5f // marco
                    else {
                        val cc = (X / g).toInt(); val cr = (Y / g).toInt()
                        val tau = floor(t * 4f) / 4f
                        var m = 0f
                        for (k in 0 until len) {
                            val (sx, sy) = cellAt(tau - k * 0.12f)
                            if (sx == cc && sy == cr) { m = if (k == 0) 1f else 0.85f - 0.4f * k / len; break }
                        }
                        if (m == 0f && cc == fx && cr == fy && sin(t * 5f) > -0.2f) m = 0.9f
                        m
                    }
                }
                snake
            }
        }
    }

    /** Bloque de píxel: celda de lado [g] con un hueco fino entre celdas para que se vean los ladrillos. */
    private fun inCell(fx: Float, fy: Float) = fx > 0.12f && fx < 0.95f && fy > 0.12f && fy < 0.95f

    private fun fallingBlocks(rnd: Random): F {
        // tablero de 10×18; una IA sencilla coloca piezas de 4 casillas, completa líneas y las borra
        val W = 10; val H = 18
        val shapes = listOf(
            listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0), listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1),
            listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1), listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1),
            listOf(2 to 0, 0 to 1, 1 to 1, 2 to 1), listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1), listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1))
        fun rot(p: List<Pair<Int, Int>>, k: Int): List<Pair<Int, Int>> {
            var q = p
            repeat(k) { q = q.map { (x, y) -> -y to x } }
            val mx = q.minOf { it.first }; val my = q.minOf { it.second }
            return q.map { (x, y) -> x - mx to y - my }
        }
        class Drop(val board: BooleanArray, val cells: List<Pair<Int, Int>>, val x: Int, val y: Int, val cleared: List<Int>)
        val drops = ArrayList<Drop>()
        var board = BooleanArray(W * H)
        fun fits(b: BooleanArray, c: List<Pair<Int, Int>>, x: Int, y: Int) =
            c.all { (cx, cy) -> val X = x + cx; val Y = y + cy; X in 0 until W && Y < H && (Y < 0 || !b[Y * W + X]) }
        repeat(70) {
            val base = shapes[rnd.nextInt(shapes.size)]
            var best: Triple<List<Pair<Int, Int>>, Int, Int>? = null; var bestScore = Float.MAX_VALUE
            for (k in 0 until 4) {
                val c = rot(base, k)
                for (x in 0..W - c.maxOf { it.first } - 1) {
                    var y = -2
                    if (!fits(board, c, x, y)) continue
                    while (fits(board, c, x, y + 1)) y++
                    val b = board.copyOf(); c.forEach { (cx, cy) -> if (y + cy >= 0) b[(y + cy) * W + x + cx] = true }
                    var holes = 0; var agg = 0; var lines = 0; var bump = 0; var prevH = -1
                    for (col in 0 until W) {
                        var top = H; for (row in 0 until H) if (b[row * W + col]) { top = row; break }
                        val hgt = H - top; agg += hgt
                        if (prevH >= 0) bump += abs(hgt - prevH); prevH = hgt
                        for (row in top until H) if (!b[row * W + col]) holes++
                    }
                    for (row in 0 until H) if ((0 until W).all { b[row * W + it] }) lines++
                    val score = agg * 0.5f + holes * 3.5f + bump * 0.3f - lines * 6f + rnd.nextFloat() * 0.8f
                    if (score < bestScore) { bestScore = score; best = Triple(c, x, y) }
                }
            }
            val (c, x, y) = best ?: run { board = BooleanArray(W * H); return@repeat }
            val after = board.copyOf(); c.forEach { (cx, cy) -> if (y + cy >= 0) after[(y + cy) * W + x + cx] = true }
            val full = (0 until H).filter { row -> (0 until W).all { after[row * W + it] } }
            drops += Drop(board, c, x, y, full)
            // se quitan las líneas llenas y lo de arriba baja
            val nb = BooleanArray(W * H); var dst = H - 1
            for (row in H - 1 downTo 0) if (row !in full) { for (col in 0 until W) nb[dst * W + col] = after[row * W + col]; dst-- }
            board = nb
            if ((0 until W).any { board[2 * W + it] }) board = BooleanArray(W * H) // casi lleno: tablero nuevo
        }
        val D = 1.6f // segundos por pieza
        val cx = rnd.f(0.45f, 0.55f); val cyK = rnd.f(0.62f, 0.68f)
        val g = 0.052f
        return { u, v, a, _, _, t ->
            val bw = W * g; val bh = H * g
            val x0 = cx - bw / 2; val y0 = a * cyK - bh / 2
            val X = u - x0; val Y = v * a - y0
            if (X < -0.03f || X > bw + 0.03f || Y < -0.03f || Y > bh + 0.03f) 0f
            else if (X < 0f || X > bw || Y > bh) 0.35f // pozo (abierto por arriba)
            else if (Y < 0f) 0f
            else {
                val k = (((t / D).toInt() + 24) % drops.size) // empieza con la partida ya avanzada
                val fr = (t / D) % 1f
                val d = drops[k]
                val col = (X / g).toInt().coerceIn(0, W - 1); val row = (Y / g).toInt().coerceIn(0, H - 1)
                val fx = X / g - col; val fy = Y / g - row
                // la pieza cae (a saltos de una casilla) en el 80 % del tiempo y luego parpadean las líneas hechas
                val fall = (fr / 0.8f).coerceAtMost(1f)
                val py = (-2 + ((d.y + 2) * fall)).toInt()
                val inPiece = d.cells.any { (ccx, ccy) -> d.x + ccx == col && py + ccy == row }
                val landed = fr >= 0.8f
                val inBoard = d.board[row * W + col] || (landed && d.cells.any { (ccx, ccy) -> d.x + ccx == col && d.y + ccy == row })
                when {
                    !inCell(fx, fy) -> 0f
                    landed && row in d.cleared -> if (((t * 10f).toInt() % 2) == 0) 1f else 0.2f
                    inPiece && !landed -> 1f
                    inBoard -> 0.6f
                    else -> 0f
                }
            }
        }
    }

    private fun brickBreaker(rnd: Random): F {
        // muro de ladrillos, pala que sigue a la bola y bola que rebota rompiéndolos
        val C = 6; val R = 5
        val bw = rnd.f(0.72f, 0.82f); val cx = 0.5f
        val cyK = rnd.f(0.6f, 0.66f); val bh = 0.95f
        val bricks = BooleanArray(C * R) { true }
        var bx = 0.5f; var by = 0.8f; var vx = 0.33f * (if (rnd.nextBoolean()) 1 else -1); var vy = -0.42f
        var px = 0.5f
        var simT = -1f
        fun reset() { bricks.fill(true); bx = 0.5f; by = 0.8f; vx = abs(vx); vy = -0.42f }
        fun stepSim(dt: Float) {
            // coordenadas del campo: x 0..1, y 0..1 (alto de campo)
            val oy = by
            bx += vx * dt; by += vy * dt
            if (bx < 0.02f) { bx = 0.02f; vx = abs(vx) }; if (bx > 0.98f) { bx = 0.98f; vx = -abs(vx) }
            if (by < 0.02f) { by = 0.02f; vy = abs(vy) }
            // pala en y = 0.92 que va hacia la bola con algo de retraso
            px += ((bx - px) * 4f * dt).coerceIn(-0.6f * dt, 0.6f * dt)
            if (by > 0.9f && vy > 0f && abs(bx - px) < 0.12f) { vy = -abs(vy); vx = ((bx - px) / 0.12f * 0.45f).let { if (abs(it) < 0.12f) 0.12f * (if (vx < 0) -1 else 1) else it } }
            if (by > 1f) { by = 0.85f; vy = -abs(vy) } // por si acaso: nunca se pierde
            // ladrillos entre y = 0.08 y 0.38
            val cc = (bx * C).toInt(); val rr = ((by - 0.08f) / 0.3f * R).toInt()
            if (by in 0.08f..0.38f && cc in 0 until C && rr in 0 until R && bricks[rr * C + cc]) {
                bricks[rr * C + cc] = false; vy = -vy; by = oy // rebota sin meterse en el muro
                if (bricks.none { it }) reset()
            }
        }
        return { u, v, a, _, _, t ->
            if (t < simT) { reset(); simT = 0f }
            if (simT < 0f) simT = 0f
            var n = 0
            while (simT + 0.02f <= t && n < 400) { stepSim(0.02f); simT += 0.02f; n++ }
            if (n >= 400) simT = t
            val fh = bh
            val x0 = cx - bw / 2; val y0 = a * cyK - fh / 2
            val X = (u - x0) / bw; val Y = (v * a - y0) / fh
            when {
                X < -0.03f || X > 1.03f || Y < -0.03f || Y > 1.02f -> 0f
                X < 0f || X > 1f || Y < 0f -> 0.5f // paredes y techo
                Y in 0.08f..0.38f -> {
                    val cc = (X * C).toInt().coerceIn(0, C - 1); val rr = ((Y - 0.08f) / 0.3f * R).toInt().coerceIn(0, R - 1)
                    val fx = X * C - cc; val fy = (Y - 0.08f) / 0.3f * R - rr
                    if (bricks[rr * C + cc] && fx > 0.1f && fx < 0.9f && fy > 0.22f && fy < 0.85f) (if (rr % 2 == 0) 0.8f else 0.5f) else
                        if (hypot((X - bx) * bw, (Y - by) * fh) < 0.022f) 1f else 0f
                }
                abs(Y - 0.93f) < 0.012f && abs(X - px) < 0.12f -> 1f
                hypot((X - bx) * bw, (Y - by) * fh) < 0.022f -> 1f
                else -> 0f
            }
        }
    }

    private fun maze(rnd: Random): F {
        // laberinto con puntitos; un comecocos cuadrado (inventado) se los va comiendo y dos perseguidores rondan
        val C = 9; val R = 13
        val wallE = Array(R) { BooleanArray(C) { true } }; val wallS = Array(R) { BooleanArray(C) { true } }
        val seen = Array(R) { BooleanArray(C) }
        val route = ArrayList<Int>()
        fun carve(x: Int, y: Int) {
            seen[y][x] = true; route += y * C + x
            for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).shuffled(rnd)) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0 until C || ny !in 0 until R || seen[ny][nx]) continue
                when { dx == 1 -> wallE[y][x] = false; dx == -1 -> wallE[y][nx] = false; dy == 1 -> wallS[y][x] = false; else -> wallS[ny][x] = false }
                carve(nx, ny); route += y * C + x // vuelta atrás: el recorrido pasa por todas las casillas
            }
        }
        carve(C / 2, R / 2)
        // algunos atajos para que no sea un laberinto "perfecto" y se vea más de arcade
        repeat(C * R / 6) { val x = rnd.nextInt(C - 1); val y = rnd.nextInt(R - 1); if (rnd.nextBoolean()) wallE[y][x] = false else wallS[y][x] = false }
        val first = IntArray(C * R) { Int.MAX_VALUE }
        route.forEachIndexed { i, c -> if (first[c] == Int.MAX_VALUE) first[c] = i }
        // perseguidores: paseos al azar por pasillos abiertos
        fun walk(start: Int, n: Int): IntArray {
            val out = IntArray(n); var c = start; var prev = -1
            for (i in 0 until n) {
                out[i] = c
                val x = c % C; val y = c / C
                val opts = ArrayList<Int>()
                if (x < C - 1 && !wallE[y][x]) opts += c + 1
                if (x > 0 && !wallE[y][x - 1]) opts += c - 1
                if (y < R - 1 && !wallS[y][x]) opts += c + C
                if (y > 0 && !wallS[y - 1][x]) opts += c - C
                val good = opts.filter { it != prev }.ifEmpty { opts }
                prev = c; c = good[rnd.nextInt(good.size)]
            }
            return out
        }
        val ghosts = listOf(walk(0, 400), walk(C * R - 1, 400))
        val routeA = route.toIntArray()
        val stepT = 0.28f
        val loop = route.size + 6
        val cyK = rnd.f(0.6f, 0.66f)
        val g = 0.088f
        return { u, v, a, _, _, t ->
            val mw = C * g; val mh = R * g
            val x0 = 0.5f - mw / 2; val y0 = a * cyK - mh / 2
            val X = u - x0; val Y = v * a - y0
            if (X < -0.02f || X > mw + 0.02f || Y < -0.02f || Y > mh + 0.02f) 0f
            else {
                val col = (X / g).toInt().coerceIn(0, C - 1); val row = (Y / g).toInt().coerceIn(0, R - 1)
                val fx = X / g - col; val fy = Y / g - row
                val w = 0.2f
                val wall = X < 0.014f || Y < 0.014f || X > mw - 0.014f || Y > mh - 0.014f ||
                    (fx > 1f - w && wallE[row][col]) || (fx < w && col > 0 && wallE[row][col - 1]) ||
                    (fy > 1f - w && wallS[row][col]) || (fy < w && row > 0 && wallS[row - 1][col])
                if (wall) 0.45f else {
                    val step = t / stepT
                    val i = step.toInt() % loop; val fr = step % 1f
                    fun pos(path: IntArray, k: Int): Pair<Float, Float> {
                        val a0 = path[k.coerceAtMost(path.size - 1)]; val a1 = path[(k + 1).coerceAtMost(path.size - 1)]
                        return ((a0 % C) + ((a1 % C) - (a0 % C)) * fr + 0.5f) * g to ((a0 / C) + ((a1 / C) - (a0 / C)) * fr + 0.5f) * g
                    }
                    val (ex, ey) = pos(routeA, i)
                    val dE = maxOf(abs(X - ex), abs(Y - ey))
                    var m = 0f
                    // comecocos cuadrado con un "ojo" que parpadea
                    if (dE < g * 0.32f) m = if (abs(X - ex - g * 0.08f) < 0.012f && abs(Y - ey + g * 0.1f) < 0.012f && (t * 3f).toInt() % 3 != 0) 0.1f else 1f
                    for ((gi, gp) in ghosts.withIndex()) {
                        val gk = (step.toInt() + gi * 37) % (gp.size - 1)
                        val (gx, gy) = pos(gp, gk)
                        val dd = abs(X - gx) + abs(Y - gy)
                        if (dd < g * 0.36f && dd > g * 0.18f) m = maxOf(m, 0.85f) // rombo hueco
                    }
                    if (m == 0f && first[row * C + col] > i && hypot(fx - 0.5f, fy - 0.5f) < 0.16f) m = 0.5f // puntito por comer
                    m
                }
            }
        }
    }

    // ---------------------------------------------------------------- animales
    // Siluetas hechas con elipses, cápsulas y triángulos en coordenadas locales (-1..1); relleno tenue,
    // borde brillante y detalles (ojos, manchas) aparte.
    private fun ell(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float) =
        ((x - cx) / rx).let { it * it } + ((y - cy) / ry).let { it * it } <= 1f
    private fun cap(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float, r: Float): Boolean {
        val dx = x1 - x0; val dy = y1 - y0
        val k = (((x - x0) * dx + (y - y0) * dy) / (dx * dx + dy * dy + 1e-6f)).coerceIn(0f, 1f)
        return hypot(x - x0 - k * dx, y - y0 - k * dy) <= r
    }
    private fun tri(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Boolean {
        val d1 = (x - bx) * (ay - by) - (ax - bx) * (y - by)
        val d2 = (x - cx) * (by - cy) - (bx - cx) * (y - cy)
        val d3 = (x - ax) * (cy - ay) - (cx - ax) * (y - ay)
        return !(((d1 < 0) || (d2 < 0) || (d3 < 0)) && ((d1 > 0) || (d2 > 0) || (d3 > 0)))
    }

    /**
     * Figura de animal: [inside] dice si (x, y) locales caen dentro de la silueta en el instante t;
     * [detail] devuelve un brillo fijo para zonas especiales (ojos, pecho blanco…) o null.
     */
    private fun creature(cx: Float, cyK: Float, S: Float, flip: Boolean,
                         inside: (x: Float, y: Float, t: Float) -> Boolean,
                         detail: (x: Float, y: Float, t: Float) -> Float? = { _, _, _ -> null }): F =
        { u, v, a, _, _, t ->
            var x = (u - cx) / S; val y = (v * a - a * cyK) / S
            if (flip) x = -x
            if (abs(x) > 1.3f || abs(y) > 1.3f || !inside(x, y, t)) 0f else {
                val e = 0.03f / S
                val edge = !inside(x + e, y, t) || !inside(x - e, y, t) || !inside(x, y + e, t) || !inside(x, y - e, t)
                detail(x, y, t) ?: if (edge) 1f else 0.4f
            }
        }

    private fun blinking(t: Float, every: Float, ph: Float) = ((t + ph) % every) < 0.18f

    private fun cat(rnd: Random): F {
        val ph = rnd.f(0f, 5f)
        return creature(rnd.f(0.4f, 0.6f), rnd.f(0.62f, 0.7f), rnd.f(0.4f, 0.46f), rnd.nextBoolean(), { x, y, t ->
            // cola que se mece despacio
            var tail = false
            var px = -0.38f; var py = 0.78f
            for (k in 1..7) {
                val s = k / 7f
                val nx = -0.38f - 0.42f * s + 0.12f * sin(t * 1.3f + ph) * s * s
                val ny = 0.78f - 1.0f * s * s
                if (cap(x, y, px, py, nx, ny, 0.075f)) { tail = true; break }
                px = nx; py = ny
            }
            tail || ell(x, y, 0f, 0.38f, 0.45f, 0.52f) || ell(x, y, 0.28f, 0.18f, 0.24f, 0.42f) ||
                ell(x, y, 0.38f, -0.33f, 0.29f, 0.25f) ||
                tri(x, y, 0.16f, -0.45f, 0.24f, -0.82f, 0.38f, -0.52f) || tri(x, y, 0.44f, -0.54f, 0.58f, -0.8f, 0.62f, -0.42f) ||
                cap(x, y, 0.3f, 0.4f, 0.31f, 0.86f, 0.08f) || ell(x, y, 0f, 0.86f, 0.5f, 0.08f)
        }, { x, y, t ->
            when {
                ell(x, y, 0.5f, -0.36f, 0.06f, if (blinking(t, 5f, ph)) 0.015f else 0.06f) -> 0f
                ell(x, y, 0.67f, -0.27f, 0.035f, 0.03f) -> 1f
                cap(x, y, 0.62f, -0.22f, 0.86f, -0.27f, 0.012f) || cap(x, y, 0.62f, -0.2f, 0.85f, -0.13f, 0.012f) -> 1f
                else -> null
            }
        })
    }

    private fun dog(rnd: Random): F {
        // shiba inu sentado: orejas de punta, cola enroscada que se mueve, pecho y hocico blancos
        val ph = rnd.f(0f, 5f)
        return creature(rnd.f(0.4f, 0.6f), rnd.f(0.62f, 0.7f), rnd.f(0.4f, 0.46f), rnd.nextBoolean(), { x, y, t ->
            val wag = 0.06f * sin(t * 6f + ph)
            val tx = x + 0.45f; val ty = y + 0.02f - wag
            val dr = hypot(tx, ty)
            val tail = abs(dr - 0.19f) < 0.08f && !(tx > 0.05f && ty > 0f)
            tail || ell(x, y, -0.05f, 0.36f, 0.46f, 0.5f) || ell(x, y, 0.25f, 0.16f, 0.25f, 0.44f) ||
                ell(x, y, 0.35f, -0.38f, 0.28f, 0.25f) || ell(x, y, 0.62f, -0.29f, 0.17f, 0.11f) ||
                tri(x, y, 0.16f, -0.52f, 0.22f, -0.86f, 0.37f, -0.6f) || tri(x, y, 0.37f, -0.6f, 0.5f, -0.87f, 0.56f, -0.52f) ||
                cap(x, y, 0.3f, 0.4f, 0.32f, 0.86f, 0.08f) || ell(x, y, -0.05f, 0.86f, 0.5f, 0.08f)
        }, { x, y, t ->
            when {
                ell(x, y, 0.42f, -0.42f, 0.05f, if (blinking(t, 4f, ph)) 0.015f else 0.05f) -> 0f
                ell(x, y, 0.78f, -0.33f, 0.04f, 0.035f) -> 0f
                // marcas blancas (urajiro): hocico, mejilla y pecho
                ell(x, y, 0.62f, -0.25f, 0.14f, 0.07f) || ell(x, y, 0.3f, 0.12f, 0.15f, 0.35f) || ell(x, y, 0.4f, -0.27f, 0.1f, 0.07f) -> 0.9f
                // lengua fuera de vez en cuando
                ((t + ph) % 7f) < 2.5f && ell(x, y, 0.66f, -0.16f, 0.04f, 0.06f) -> 1f
                else -> null
            }
        })
    }

    private fun deer(rnd: Random): F {
        // ciervo de perfil: baja la cabeza a pastar de vez en cuando y mueve la cola
        val ph = rnd.f(0f, 9f)
        val pivX = 0.35f; val pivY = 0.02f
        return creature(rnd.f(0.45f, 0.55f), rnd.f(0.66f, 0.72f), rnd.f(0.42f, 0.46f), rnd.nextBoolean(), { x, y, t ->
            val cyc = (t + ph) % 12f
            val ang = when { cyc < 3f -> 0f; cyc < 4f -> (cyc - 3f); cyc < 8f -> 1f; cyc < 9f -> 1f - (cyc - 8f); else -> 0f } * 1.05f
            // la cabeza gira hacia abajo alrededor de la base del cuello
            val c = cos(ang); val s = sin(ang)
            val hx = pivX + (x - pivX) * c + (y - pivY) * s
            val hy = pivY - (x - pivX) * s + (y - pivY) * c
            val head = cap(hx, hy, 0.35f, 0.05f, 0.5f, -0.45f, 0.11f) || ell(hx, hy, 0.58f, -0.5f, 0.16f, 0.1f) ||
                ell(hx, hy, 0.72f, -0.45f, 0.1f, 0.07f) || ell(hx, hy, 0.44f, -0.63f, 0.09f, 0.04f) ||
                cap(hx, hy, 0.52f, -0.58f, 0.45f, -1.02f, 0.045f) || cap(hx, hy, 0.48f, -0.8f, 0.33f, -0.93f, 0.04f) ||
                cap(hx, hy, 0.46f, -0.93f, 0.57f, -1.08f, 0.04f) || cap(hx, hy, 0.5f, -0.7f, 0.64f, -0.84f, 0.04f)
            val tailUp = ((t + ph) % 5f) < 0.4f
            head || ell(x, y, 0f, 0.15f, 0.5f, 0.25f) ||
                cap(x, y, -0.36f, 0.3f, -0.38f, 0.86f, 0.05f) || cap(x, y, -0.22f, 0.3f, -0.18f, 0.86f, 0.05f) ||
                cap(x, y, 0.3f, 0.3f, 0.33f, 0.86f, 0.05f) || cap(x, y, 0.4f, 0.3f, 0.44f, 0.86f, 0.05f) ||
                ell(x, y, -0.52f, if (tailUp) -0.02f else 0.06f, 0.07f, 0.05f)
        }, { x, y, _ ->
            // manchas claras en el lomo
            if (ell(x, y, 0f, 0.15f, 0.42f, 0.18f) && ((x * 20f).toInt() + (y * 20f).toInt()) % 5 == 0 && y < 0.12f) 0.8f else null
        })
    }

    private fun birds(rnd: Random): F {
        val n = rnd.nextInt(4, 8)
        val bx = FloatArray(n) { rnd.f(0f, 1f) }; val by = FloatArray(n) { rnd.f(0.3f, 0.75f) }
        val sz = FloatArray(n) { rnd.f(0.06f, 0.11f) }; val sp = FloatArray(n) { rnd.f(0.025f, 0.045f) }
        val fl = FloatArray(n) { rnd.f(5f, 8f) }; val ph = FloatArray(n) { rnd.f(0f, 6f) }
        val dir = if (rnd.nextBoolean()) 1f else -1f
        return { u, v, a, _, _, t ->
            var m = 0f
            for (i in 0 until n) {
                // en bandada: avanzan juntos, cada uno a su ritmo, y dan la vuelta a la pantalla
                val x0 = ((bx[i] + dir * t * sp[i]) % 1.3f + 1.3f) % 1.3f - 0.15f
                val y0 = a * by[i] + 0.02f * sin(t * 0.8f + ph[i])
                val s = sz[i]
                val flap = sin(t * fl[i] + ph[i])
                val tipY = y0 - s * 0.6f * flap
                val X = u - x0; val Y = v * a - y0
                if (abs(X) > s * 1.2f || abs(Y) > s) continue
                val w = 0.017f
                if (cap(X, Y, 0f, 0f, -s, tipY - y0, w) || cap(X, Y, 0f, 0f, s, tipY - y0, w) || hypot(X, Y) < w * 1.4f) m = 1f
            }
            m
        }
    }

    private fun fishes(rnd: Random): F {
        val n = rnd.nextInt(4, 8)
        val fy = FloatArray(n) { rnd.f(0.5f, 0.9f) }; val fx = FloatArray(n) { rnd.f(0f, 1.3f) }
        val sz = FloatArray(n) { rnd.f(0.07f, 0.12f) }; val sp = FloatArray(n) { rnd.f(0.02f, 0.05f) }
        val d = FloatArray(n) { if (rnd.nextFloat() < 0.7f) 1f else -1f }; val ph = FloatArray(n) { rnd.f(0f, 6f) }
        val seed = rnd.nextInt()
        return { u, v, a, c, _, t ->
            var m = 0f
            val Y = v * a
            for (i in 0 until n) {
                val x0 = ((fx[i] + d[i] * t * sp[i]) % 1.4f + 1.4f) % 1.4f - 0.2f
                val y0 = a * fy[i] + 0.015f * sin(t * 1.2f + ph[i])
                val s = sz[i]
                val X = (u - x0) * d[i]; val YY = Y - y0
                if (abs(X) > s * 2f || abs(YY) > s) continue
                val wig = 0.25f * s * sin(t * 6f + ph[i])
                val body = ell(X, YY, 0f, 0f, s, s * 0.45f)
                val tail = tri(X, YY, -s * 0.8f, 0f, -s * 1.6f, -s * 0.5f + wig, -s * 1.6f, s * 0.5f + wig)
                if (body || tail) {
                    m = maxOf(m, if (body && hypot(X - s * 0.5f, YY + s * 0.1f) < s * 0.14f) 0.05f else if (body) 0.85f else 0.55f)
                }
            }
            // burbujas que suben
            val hs = hash(c, 9, seed)
            if (m == 0f && hs > 0.9f) {
                val py = a * (1f - ((t * 0.05f + hs * 3f) % 0.6f))
                if (abs(Y - py) < 0.012f) m = 0.6f
            }
            m
        }
    }

    private fun owl(rnd: Random): F {
        val ph = rnd.f(0f, 5f)
        return creature(rnd.f(0.42f, 0.58f), rnd.f(0.62f, 0.7f), rnd.f(0.38f, 0.42f), false, { x, y, _ ->
            ell(x, y, 0f, 0.1f, 0.55f, 0.72f) || tri(x, y, -0.48f, -0.4f, -0.5f, -0.82f, -0.22f, -0.55f) ||
                tri(x, y, 0.48f, -0.4f, 0.5f, -0.82f, 0.22f, -0.55f) || cap(x, y, -0.95f, 0.85f, 0.95f, 0.85f, 0.06f)
        }, { x, y, t ->
            val closed = blinking(t, 6f, ph)
            val e1 = hypot(x + 0.23f, y + 0.25f); val e2 = hypot(x - 0.23f, y + 0.25f)
            when {
                e1 < 0.2f || e2 < 0.2f -> when {
                    closed -> if (abs(y + 0.25f) < 0.035f) 1f else 0.15f
                    e1 < 0.07f || e2 < 0.07f -> 1f
                    e1 > 0.15f || e2 > 0.15f -> if (minOf(e1, e2) > 0.15f) 1f else 0.15f
                    else -> 0.15f
                }
                tri(x, y, -0.07f, -0.12f, 0.07f, -0.12f, 0f, 0.05f) -> 1f
                // plumas del pecho en uves
                ell(x, y, 0f, 0.35f, 0.33f, 0.38f) -> if (((y * 12f + abs(x) * 6f).toInt()) % 3 == 0) 0.8f else 0.3f
                cap(x, y, -0.15f, 0.7f, -0.15f, 0.85f, 0.04f) || cap(x, y, 0.15f, 0.7f, 0.15f, 0.85f, 0.04f) -> 1f
                else -> null
            }
        })
    }

    private fun whale(rnd: Random): F {
        val ph = rnd.f(0f, 8f)
        val flip = rnd.nextBoolean()
        val body = creature(rnd.f(0.45f, 0.55f), rnd.f(0.66f, 0.74f), rnd.f(0.46f, 0.5f), flip, { x, y0, t ->
            val y = y0 - 0.04f * sin(t * 0.7f + ph) // sube y baja despacio
            val fl = 0.08f * sin(t * 1.4f + ph)
            ell(x, y, 0.05f, 0f, 0.75f, 0.27f) || cap(x, y, -0.6f, 0.02f, -0.95f, -0.12f + fl, 0.08f) ||
                tri(x, y, -0.95f, -0.12f + fl, -1.2f, -0.3f + fl, -1.15f, 0.02f + fl) ||
                tri(x, y, 0.05f, 0.18f, 0.3f, 0.2f, 0.12f, 0.42f)
        }, { x, y0, t ->
            val y = y0 - 0.04f * sin(t * 0.7f + ph)
            when {
                hypot(x - 0.52f, y + 0.02f) < 0.045f -> 0f
                // pliegues de la garganta
                y > 0.1f && x > 0f && x < 0.6f && ((y * 40f).toInt() % 2 == 0) -> 0.75f
                else -> null
            }
        })
        return { u, v, a, c, r, t ->
            val m = body(u, v, a, c, r, t)
            if (m > 0f) m else {
                // chorro de agua cada pocos segundos, sobre la cabeza
                val cyc = (t + ph) % 9f
                if (cyc > 2f) 0f else {
                    val S = 0.48f
                    val hx = 0.5f + (if (flip) -0.45f else 0.45f) * S * 0.9f
                    val top = a * 0.7f - 0.1f * S
                    val h = 0.18f * sin(PI.toFloat() * cyc / 2f)
                    val Y = v * a
                    val dyy = top - Y
                    if (dyy < 0f || dyy > h) 0f else {
                        val spread = 0.01f + 0.05f * (dyy / (h + 1e-3f)).pow(2)
                        if (abs(abs(u - hx) - spread) < 0.012f || abs(u - hx) < 0.008f) 0.8f else 0f
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- fotos
    private const val COLS = 72

    private fun photoFile(n: String) = dir?.let { File(it, "fondo_foto_$n.bin") }

    private fun photo(id: String): Pattern? {
        val parts = id.removePrefix("foto-").split('-')
        val n = parts[0]; val invert = parts.getOrNull(1) == "i"
        val f = photoFile(n) ?: return null
        if (!f.exists()) return null
        val (w, h, px) = try {
            DataInputStream(f.inputStream().buffered()).use { s ->
                val w = s.readInt(); val h = s.readInt(); val b = ByteArray(w * h); s.readFully(b)
                Triple(w, h, b)
            }
        } catch (_: Exception) { return null }
        return Pattern(id, "FOTO") { u, v, _, _, _, t ->
            val x = (u * w).toInt().coerceIn(0, w - 1); val y = (v * h).toInt().coerceIn(0, h - 1)
            var i = (px[y * w + x].toInt() and 0xFF) / 255f
            if (invert) i = 1f - i
            // animación: respiración suave y un brillo que barre la foto en diagonal
            val sweep = ((t * 0.06f) % 1.8f) - 0.4f
            val glow = exp(-((u * 0.5f + v * 0.5f - sweep) / 0.06f).pow(2)) * 0.35f
            clamp(i * (0.9f + 0.1f * sin(t * 0.8f + (u + v) * 5f)) + glow * i)
        }
    }

    /** Lee una foto, la recorta a la proporción de la pantalla y la guarda como rejilla de brillo. Devuelve su número. */
    fun importPhoto(ctx: Context, uri: Uri): String {
        val dm = ctx.resources.displayMetrics
        val aspect = maxOf(dm.heightPixels, dm.widthPixels).toFloat() / minOf(dm.heightPixels, dm.widthPixels)
        val src: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
                d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                val s = maxOf(1, minOf(info.size.width, info.size.height) / 400)
                d.setTargetSampleSize(s)
            }
        } else {
            val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
            ctx.contentResolver.openInputStream(uri).use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                ?: throw IllegalArgumentException("no es una imagen")
        }
        // recorte centrado a la proporción del móvil
        val sw = src.width; val sh = src.height
        val cw: Int; val ch: Int
        if (sh.toFloat() / sw > aspect) { cw = sw; ch = (sw * aspect).toInt() } else { ch = sh; cw = (sh / aspect).toInt() }
        val rows = (COLS * aspect).toInt()
        val crop = Bitmap.createBitmap(src, (sw - cw) / 2, (sh - ch) / 2, cw, ch)
        val small = Bitmap.createScaledBitmap(crop, COLS, rows, true)
        val lum = FloatArray(COLS * rows)
        for (y in 0 until rows) for (x in 0 until COLS) {
            val p = small.getPixel(x, y)
            lum[y * COLS + x] = (0.299f * ((p shr 16) and 0xFF) + 0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)) / 255f
        }
        // contraste: se estira entre el 3 % y el 97 % de brillo, y se realzan un poco los bordes
        val sorted = lum.sortedArray()
        val lo = sorted[(sorted.size * 0.03f).toInt()]; val hi = sorted[(sorted.size * 0.97f).toInt().coerceAtMost(sorted.size - 1)]
        val out = ByteArray(COLS * rows)
        for (y in 0 until rows) for (x in 0 until COLS) {
            val i = y * COLS + x
            var b = ((lum[i] - lo) / (hi - lo + 1e-3f)).coerceIn(0f, 1f)
            val nb = (listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)
                .filter { (a, c) -> a in 0 until COLS && c in 0 until rows }
                .map { (a, c) -> ((lum[c * COLS + a] - lo) / (hi - lo + 1e-3f)).coerceIn(0f, 1f) }).average().toFloat()
            b = (b + 0.6f * (b - nb)).coerceIn(0f, 1f).pow(1.15f)
            out[i] = (b * 255).toInt().toByte()
        }
        val n = System.currentTimeMillis().toString()
        val f = File(ctx.filesDir, "fondo_foto_$n.bin")
        DataOutputStream(f.outputStream().buffered()).use { it.writeInt(COLS); it.writeInt(rows); it.write(out) }
        // solo se guarda la última foto creada (y la que esté en uso)
        val inUse = Config(ctx).wallpaper.substringAfter('/').removePrefix("foto-").substringBefore('-')
        ctx.filesDir.listFiles { file -> file.name.startsWith("fondo_foto_") }?.forEach {
            val k = it.name.removePrefix("fondo_foto_").removeSuffix(".bin")
            if (k != n && k != inUse) it.delete()
        }
        return n
    }
}
