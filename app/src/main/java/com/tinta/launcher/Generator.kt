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
        Theme("animales", "ANIMALES"),
    )

    /** Animales sueltos de versiones anteriores: ya no se ofrecen (están en ANIMALES), pero los fondos guardados siguen. */
    val animals = listOf(Theme("llama", "LLAMA"), Theme("gato", "GATO"), Theme("perro", "PERRO"), Theme("ciervo", "CIERVO"),
        Theme("pajaros", "PAJAROS"), Theme("peces", "PECES"), Theme("buho", "BUHO"), Theme("ballena", "BALLENA"),
        Theme("conejo", "CONEJO"), Theme("tortuga", "TORTUGA"))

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
            .mapNotNull { t -> (themes + animals).firstOrNull { it.id == t }?.name }.joinToString(" + ").ifEmpty { "CREADO" }
        else -> ""
    }

    // ---------------------------------------------------------------- temas
    private fun build(id: String): Pattern? {
        val body = id.removePrefix("gen-")
        val seed = body.substringAfterLast('-').toIntOrNull() ?: return null
        val ts = body.substringBeforeLast('-').split('+').filter { it.isNotEmpty() }
        if (ts.isEmpty()) return null
        val cells = Cells()
        val layers = ts.mapIndexed { i, t -> layer(t, Random(seed * 31 + i * 7919), second = i > 0, cells) }
        if (layers.size == 1) return Pattern(id, nameOf(id)) { u, v, a, c, r, t -> cells.see(u, c, r); layers[0](u, v, a, c, r, t).coerceIn(0f, 1f) }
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
            cells.see(u, c, r)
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
    /** Paso entre puntos de la rejilla (en unidades de ancho), medido en cada fotograma con los dos primeros puntos. */
    private class Cells {
        @Volatile var q = 1f / 33f
        private var u0 = 0f
        fun see(u: Float, c: Int, r: Int) {
            if (r != 0) return
            if (c == 0) u0 = u else if (c == 1 && u > u0) q = u - u0
        }
    }

    private fun layer(theme: String, rnd: Random, second: Boolean, cells: Cells): F {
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
            "videojuegos" -> games(rnd, cells)
            // uno al azar cada vez que se genera (la semilla decide cuál)
            "animales" -> creatureOf(animals[rnd.nextInt(animals.size)].id, rnd, cells)
            in SPRITES.keys -> creatureOf(theme, rnd, cells)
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

    // ---------------------------------------------------------------- rejilla
    // Los videojuegos y los animales se dibujan punto a punto: cada píxel del dibujo es un punto de la
    // rejilla del fondo (formas sencillas de "brocha gorda", que es lo que se ve bien en los puntos).
    // [Cells.q] es la distancia entre puntos en unidades de ancho; la mide el patrón con los dos primeros
    // puntos de cada fotograma. En coordenadas cuadradas (X = u, Y = v·a) un punto mide q en los dos ejes.

    /** Columna de punto con el 0 en el centro de la pantalla. */
    private fun gx(u: Float, q: Float) = floor((u - 0.5f) / q + 0.25f).toInt()
    /** Fila de punto (la misma para todos los puntos de una fila). */
    private fun gy(Y: Float, q: Float) = floor(Y / q + 0.5f).toInt()
    /** Columnas de puntos que caben a lo ancho. */
    private fun colsOf(q: Float) = (1f / q).toInt() + 1

    // ---------------------------------------------------------------- videojuegos
    private fun games(rnd: Random, cells: Cells): F {
        // juegos clásicos de ordenador, en grande y con pocos detalles
        return when (rnd.nextInt(6)) {
            0 -> fallingBlocks(rnd, cells)
            1 -> brickBreaker(rnd, cells)
            2 -> maze(rnd, cells)
            3 -> snake(rnd, cells)
            4 -> pong(rnd, cells)
            else -> invaders(rnd, cells)
        }
    }

    private fun fallingBlocks(rnd: Random, cells: Cells): F {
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
            val nb = BooleanArray(W * H); var dst = H - 1
            for (row in H - 1 downTo 0) if (row !in full) { for (col in 0 until W) nb[dst * W + col] = after[row * W + col]; dst-- }
            board = nb
            if ((0 until W).any { board[2 * W + it] }) board = BooleanArray(W * H)
        }
        val D = 1.6f // segundos por pieza
        val cyK = 0.5f // centrado en la pantalla
        return { u, v, a, _, _, t ->
            val q = cells.q
            // cada casilla son 2×2 puntos con un punto de hueco (3 de paso); si no cabe, 1 punto y hueco
            val P = if (colsOf(q) >= W * 3 + 3) 3 else 2
            // pozo de -2 a W·P: centrado en la pantalla
            val X = gx(u, q) + (W * P - 2) / 2
            val Y = gy(v * a, q) - (gy(a * cyK, q) - (H * P + 1) / 2)
            when {
                X < -2 || X > W * P || Y < 0 || Y > H * P + 1 -> 0f
                X == -2 || X == W * P || Y == H * P + 1 -> 0.4f // pozo
                X < 0 || Y >= H * P -> 0f
                X % P == P - 1 || Y % P == P - 1 -> 0f // hueco entre casillas
                else -> {
                    val col = X / P; val row = Y / P
                    val k = (((t / D).toInt() + 24) % drops.size)
                    val fr = (t / D) % 1f
                    val d = drops[k]
                    val fall = (fr / 0.8f).coerceAtMost(1f)
                    val py = (-2 + ((d.y + 2) * fall)).toInt()
                    val inPiece = d.cells.any { (ccx, ccy) -> d.x + ccx == col && py + ccy == row }
                    val landed = fr >= 0.8f
                    val inBoard = d.board[row * W + col] || (landed && d.cells.any { (ccx, ccy) -> d.x + ccx == col && d.y + ccy == row })
                    when {
                        landed && row in d.cleared -> if (((t * 10f).toInt() % 2) == 0) 1f else 0.2f
                        inPiece && !landed -> 1f
                        inBoard -> 0.65f
                        else -> 0f
                    }
                }
            }
        }
    }

    private fun brickBreaker(rnd: Random, cells: Cells): F {
        // muro de ladrillos, pala que sigue a la bola y bola que rebota rompiéndolos
        val C = 6; val R = 5
        val cyK = 0.5f // centrado en la pantalla
        val bricks = BooleanArray(C * R) { true }
        var bx = 0.5f; var by = 0.8f; var vx = 0.33f * (if (rnd.nextBoolean()) 1 else -1); var vy = -0.42f
        var px = 0.5f
        var simT = -1f
        fun reset() { bricks.fill(true); bx = 0.5f; by = 0.8f; vx = abs(vx); vy = -0.42f }
        fun stepSim(dt: Float) {
            val oy = by
            bx += vx * dt; by += vy * dt
            if (bx < 0.02f) { bx = 0.02f; vx = abs(vx) }; if (bx > 0.98f) { bx = 0.98f; vx = -abs(vx) }
            if (by < 0.02f) { by = 0.02f; vy = abs(vy) }
            px += ((bx - px) * 4f * dt).coerceIn(-0.6f * dt, 0.6f * dt)
            if (by > 0.9f && vy > 0f && abs(bx - px) < 0.12f) { vy = -abs(vy); vx = ((bx - px) / 0.12f * 0.45f).let { if (abs(it) < 0.12f) 0.12f * (if (vx < 0) -1 else 1) else it } }
            if (by > 1f) { by = 0.85f; vy = -abs(vy) }
            val cc = (bx * C).toInt(); val rr = ((by - 0.08f) / 0.3f * R).toInt()
            if (by in 0.08f..0.38f && cc in 0 until C && rr in 0 until R && bricks[rr * C + cc]) {
                bricks[rr * C + cc] = false; vy = -vy; by = oy
                if (bricks.none { it }) reset()
            }
        }
        return { u, v, a, _, _, t ->
            if (t < simT) { reset(); simT = 0f }
            if (simT < 0f) simT = 0f
            var n = 0
            while (simT + 0.02f <= t && n < 400) { stepSim(0.02f); simT += 0.02f; n++ }
            if (n >= 400) simT = t
            val q = cells.q
            val Wd = minOf(30, (colsOf(q) - 4) / C * C) // ladrillos de 4 puntos + 1 de hueco
            val Hd = 50
            val X = gx(u, q) + (Wd - 1) / 2
            val Y = gy(v * a, q) - (gy(a * cyK, q) - Hd / 2)
            val bw = Wd / C
            when {
                X < -2 || X > Wd + 1 || Y < -2 || Y >= Hd -> 0f
                X == -2 || X == Wd + 1 || Y == -2 -> 0.45f // paredes y techo
                X < 0 || X >= Wd || Y < 0 -> 0f
                else -> {
                    val ballX = floor(bx * Wd).toInt(); val ballY = floor(by * Hd).toInt()
                    val brickTop = 4; val bh = 3
                    when {
                        X in ballX - 1..ballX && Y in ballY - 1..ballY -> 1f
                        Y == Hd - 3 && abs(X + 0.5f - px * Wd) < 3.5f -> 1f // pala
                        Y in brickTop until brickTop + R * bh && (Y - brickTop) % bh < 2 && X % bw < bw - 1 -> {
                            val rr = (Y - brickTop) / bh; val cc = X / bw
                            if (cc < C && bricks[rr * C + cc]) (if (rr % 2 == 0) 0.85f else 0.55f) else 0f
                        }
                        else -> 0f
                    }
                }
            }
        }
    }

    private fun maze(rnd: Random, cells: Cells): F {
        // laberinto de pasillos de 2 puntos; un comecocos cuadrado (inventado) se come los puntitos y dos perseguidores rondan
        val C = 10; val R = 15
        val wallE = Array(R) { BooleanArray(C) { true } }; val wallS = Array(R) { BooleanArray(C) { true } }
        val seen = Array(R) { BooleanArray(C) }
        val route = ArrayList<Int>()
        fun carve(x: Int, y: Int) {
            seen[y][x] = true; route += y * C + x
            for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).shuffled(rnd)) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0 until C || ny !in 0 until R || seen[ny][nx]) continue
                when { dx == 1 -> wallE[y][x] = false; dx == -1 -> wallE[y][nx] = false; dy == 1 -> wallS[y][x] = false; else -> wallS[ny][x] = false }
                carve(nx, ny); route += y * C + x
            }
        }
        carve(C / 2, R / 2)
        repeat(C * R / 6) { val x = rnd.nextInt(C - 1); val y = rnd.nextInt(R - 1); if (rnd.nextBoolean()) wallE[y][x] = false else wallS[y][x] = false }
        val first = IntArray(C * R) { Int.MAX_VALUE }
        route.forEachIndexed { i, c -> if (first[c] == Int.MAX_VALUE) first[c] = i }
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
        val stepT = 0.3f
        val loop = route.size + 6
        val cyK = 0.5f // centrado en la pantalla
        return { u, v, a, _, _, t ->
            val q = cells.q
            val Wd = C * 3 + 1; val Hd = R * 3 + 1
            val X = gx(u, q) + Wd / 2
            val Y = gy(v * a, q) - (gy(a * cyK, q) - Hd / 2)
            if (X < 0 || X >= Wd || Y < 0 || Y >= Hd) 0f else {
                val col = (X / 3).coerceAtMost(C - 1); val row = (Y / 3).coerceAtMost(R - 1)
                val wx = X % 3 == 0; val wy = Y % 3 == 0
                val wall = when {
                    wx && wy -> true
                    wx -> X == 0 || X == Wd - 1 || wallE[row][X / 3 - 1]
                    wy -> Y == 0 || Y == Hd - 1 || wallS[Y / 3 - 1][col]
                    else -> false
                }
                if (wall) 0.7f else {
                    val step = t / stepT
                    val i = step.toInt() % loop; val fr = step % 1f
                    // posición en puntos (esquina de arriba a la izquierda del bloque de 2×2)
                    fun pos(path: IntArray, k: Int): Pair<Int, Int> {
                        val a0 = path[k.coerceAtMost(path.size - 1)]; val a1 = path[(k + 1).coerceAtMost(path.size - 1)]
                        val x = ((a0 % C) + ((a1 % C) - (a0 % C)) * fr) * 3 + 1
                        val y = ((a0 / C) + ((a1 / C) - (a0 / C)) * fr) * 3 + 1
                        return floor(x + 0.5f).toInt() to floor(y + 0.5f).toInt()
                    }
                    val (ex, ey) = pos(routeA, i)
                    var m = 0f
                    if (X in ex..ex + 1 && Y in ey..ey + 1) m = 1f
                    for ((gi, gp) in ghosts.withIndex()) {
                        val (gxp, gyp) = pos(gp, (step.toInt() + gi * 37) % (gp.size - 1))
                        if (X in gxp..gxp + 1 && Y in gyp..gyp + 1) m = maxOf(m, if ((t * 4f).toInt() % 2 == 0) 0.8f else 0.5f)
                    }
                    // puntito por comer (uno por casilla)
                    if (m == 0f && first[row * C + col] > i && X % 3 == 1 && Y % 3 == 1) m = 0.25f
                    m
                }
            }
        }
    }

    private fun snake(rnd: Random, cells: Cells): F {
        // serpiente gruesa (casillas de 2×2 puntos) que va a por el premio, crece al comérselo y vuelve a empezar
        val cols = 14; val rows = rnd.nextInt(20, 25) // 28 puntos + marco: cabe en cualquier pantalla
        val cyK = 0.5f // centrado en la pantalla
        val N = 1500
        val heads = IntArray(N); val lens = IntArray(N); val foods = IntArray(N)
        val body = ArrayDeque<Int>()
        fun restart() { body.clear(); val c = (rows / 2) * cols + cols / 2; for (k in 0 until 3) body.addLast(c - k) }
        restart()
        var food = rnd.nextInt(cols * rows)
        var len = 3
        for (i in 0 until N) {
            val h = body.first(); val hx = h % cols; val hy = h / cols
            val fx = food % cols; val fy = food / cols
            val opts = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).map { (dx, dy) -> hx + dx to hy + dy }
                .filter { (x, y) -> x in 0 until cols && y in 0 until rows && (y * cols + x) !in body }
            if (opts.isEmpty()) { restart(); len = 3 } else {
                // hacia el premio, con algún rodeo de vez en cuando
                val (nx, ny) = if (rnd.nextFloat() < 0.15f) opts[rnd.nextInt(opts.size)]
                    else opts.minByOrNull { (x, y) -> abs(x - fx) + abs(y - fy) }!!
                val n = ny * cols + nx
                body.addFirst(n)
                if (n == food) {
                    len = if (len >= 26) 3 else len + 3
                    do { food = rnd.nextInt(cols * rows) } while (food in body)
                }
                while (body.size > len) body.removeLast()
            }
            heads[i] = body.first(); lens[i] = len; foods[i] = food
        }
        return { u, v, a, _, _, t ->
            val q = cells.q
            val Wd = cols * 2; val Hd = rows * 2
            val X = gx(u, q) + (Wd - 1) / 2
            val Y = gy(v * a, q) - (gy(a * cyK, q) - Hd / 2)
            when {
                X < -2 || X > Wd + 1 || Y < -2 || Y > Hd + 1 -> 0f
                X == -2 || X == Wd + 1 || Y == -2 || Y == Hd + 1 -> 0.45f // marco
                X < 0 || X >= Wd || Y < 0 || Y >= Hd -> 0f
                else -> {
                    val cell = (Y / 2) * cols + X / 2
                    val i = ((t * 7f).toInt() % (N - 40)) + 40
                    var m = 0f
                    // el cuerpo son las últimas posiciones de la cabeza
                    for (k in 0 until lens[i]) if (heads[i - k] == cell) { m = if (k == 0) 1f else 0.75f; break }
                    if (m == 0f && cell == foods[i] && sin(t * 6f) > -0.3f) m = 1f
                    m
                }
            }
        }
    }

    private fun pong(rnd: Random, cells: Cells): F {
        // tenis de mesa visto desde arriba: dos palas, la bola y la red a rayas
        val Hd = 48
        val cyK = 0.5f // centrado en la pantalla
        val sx = rnd.f(0.5f, 0.8f); val sy = rnd.f(0.45f, 0.6f); val ph = rnd.f(0f, 1f)
        fun tri(x: Float) = abs(((x % 2f) + 2f) % 2f - 1f) // 0..1..0
        return { u, v, a, _, _, t ->
            val q = cells.q
            val Wd = minOf(30, colsOf(q) - 4)
            val X = gx(u, q) + (Wd - 1) / 2
            val Y = gy(v * a, q) - (gy(a * cyK, q) - Hd / 2)
            if (X < -1 || X > Wd || Y < 0 || Y >= Hd) 0f
            else if (X == -1 || X == Wd) 0.45f // bandas
            else {
                // la bola rebota en las bandas y en las palas; cada pala la persigue con algo de retraso
                fun ballX(tt: Float) = 1f + tri(tt * sx * 0.5f + ph) * (Wd - 3)
                val bX = floor(ballX(t)).toInt(); val bY = floor(2f + tri(t * sy * 0.5f) * (Hd - 6)).toInt()
                val p1 = floor(ballX(t - 0.3f).coerceIn(3f, Wd - 4f) + 0.5f).toInt()
                val p2 = floor(ballX(t - 0.5f).coerceIn(3f, Wd - 4f) + 0.5f).toInt()
                when {
                    X in bX..bX + 1 && Y in bY..bY + 1 -> 1f
                    Y == 0 && abs(X - p1) <= 3 -> 1f
                    Y == Hd - 1 && abs(X - p2) <= 3 -> 1f
                    Y == Hd / 2 && X % 3 != 2 -> 0.35f // red
                    else -> 0f
                }
            }
        }
    }

    private fun invaders(rnd: Random, cells: Cells): F {
        // bichos de píxeles inventados (simétricos, distintos en cada fila) que bajan a saltos y una nave que dispara
        val rowsN = 3; val colsN = 3
        val spr = Array(rowsN) { Array(2) { IntArray(7) } } // 2 fotogramas, 7 filas de 7 bits
        for (k in 0 until rowsN) {
            val half = IntArray(7) { row -> rnd.nextInt(16) or if (row in 2..4) 0b1000 else 0 }
            for (fr in 0 until 2) for (row in 0 until 7) {
                var hb = half[row]
                if (row == 6) hb = if (fr == 0) 0b0101 else 0b1010 // patitas que alternan
                var bits = 0
                for (b in 0 until 4) if (hb and (1 shl b) != 0) { bits = bits or (1 shl (3 + b)) or (1 shl (3 - b)) }
                spr[k][fr][row] = bits
            }
        }
        val cyK = 0.5f // centrado en la pantalla
        val Hd = 44
        return { u, v, a, _, _, t ->
            val q = cells.q
            val X = gx(u, q); val Y = gy(v * a, q) - (gy(a * cyK, q) - Hd / 2)
            if (Y < 0 || Y >= Hd) 0f else {
                val step = (t * 1.6f).toInt()
                val fr = step % 2
                val off = ((step % 8) - 4).let { if (it < 0) -it else it } - 2 // de lado a lado
                var m = 0f
                // enjambre: 3×3 bichos de 7 puntos con 3 de hueco
                val sx = X - off + 13; val sy = Y - 2 // 3 bichos de 7 + 2 huecos de 3 = 27 puntos, centrados
                if (sx >= 0 && sy >= 0) {
                    val ci = sx / 10; val ri = sy / 10; val px = sx % 10; val py = sy % 10
                    if (ci < colsN && ri < rowsN && px < 7 && py < 7 && spr[ri][fr][py] and (1 shl px) != 0) m = 0.95f
                }
                // nave abajo, que va y viene, y su disparo
                val shipX = floor(9f * sin(t * 0.7f) + 0.5f).toInt()
                val dy = Y - (Hd - 3)
                if (dy in 0..2) {
                    val dx = abs(X - shipX)
                    if ((dy == 0 && dx == 0) || (dy == 1 && dx <= 1) || (dy == 2 && dx <= 3)) m = 1f
                }
                val shotY = Hd - 5 - ((t * 30f) % (Hd - 6)).toInt()
                val shotX = floor(9f * sin((t - ((Hd - 5 - shotY) / 30f)) * 0.7f) + 0.5f).toInt()
                if (X == shotX && (Y == shotY || Y == shotY + 1)) m = maxOf(m, 0.8f)
                if (Y == Hd - 1 && abs(X) <= 16) m = maxOf(m, 0.35f) // suelo
                m
            }
        }
    }

    // ---------------------------------------------------------------- animales
    // Dibujos de puntos sencillos: "#" punto encendido, "o" ojo (apagado), "a" solo en el primer
    // fotograma y "b" solo en el segundo (cola, alas, patas…). Cada carácter es un punto de la rejilla.
    private val SPRITES: Map<String, List<String>> = mapOf(
        "llama" to listOf(
            ".....................#..#....",
            ".....................#..#....",
            "....................######...",
            "....................##o####..",
            "....................#########",
            "....................#########",
            "....................#####....",
            "....................####.....",
            "....................####.....",
            "....................####.....",
            "....................####.....",
            "....................####.....",
            "....................####.....",
            "....................####.....",
            "..a.................####.....",
            ".##b................####.....",
            ".########################....",
            "..#######################....",
            "..#######################....",
            "..#######################....",
            "..#######################....",
            "...#####################.....",
            "....##..##.........##..##....",
            "....##..##.........##..##....",
            "....##..##.........##..##....",
            "....##..##.........##..##....",
            "....##..##.........##..##....",
            "....##..##.........##..##....",
            "....##..##.........##..##....",
        ),
        "gato" to listOf(
            ".....#.......#.........",
            ".....##.....##.........",
            ".....###...###.........",
            ".....#########.........",
            "....###########........",
            "....##o###o####........",
            "....###########........",
            "....#####.#####........",
            ".....#########.........",
            "......#######..........",
            ".....#########......a..",
            "....###########....aa..",
            "...#############...aa..",
            "...#############...aa..",
            "..###############..aa..",
            "..###############..aa..",
            "..###############..aa..",
            "..###############..aa..",
            "..###############..aa..",
            "..###############..aa.b",
            "..###############..aa.b",
            "..################aaabb",
            "..##..#######..#######.",
            "..##..#######..######..",
            ".###..#######.####.....",
        ),
        "perro" to listOf(
            "....................######....",
            "...................########...",
            "..................##########..",
            "..................##.#######..",
            "..................##.##o####..",
            "..................##.#######..",
            "..................##.#########",
            "..................##.#########",
            "...................#.#####....",
            ".a.................#######....",
            ".aa..b..............#####.....",
            "..aa.b.............######.....",
            "...a.b###################.....",
            ".....b###################.....",
            "......###################.....",
            "......###################.....",
            "......###################.....",
            ".......#################......",
            ".......###.###....###.###.....",
            ".......###.###....###.###.....",
            ".......###.###....###.###.....",
            "......####.###...####.###.....",
        ),
        "ciervo" to listOf(
            "...............#..#...#..#.....",
            "...............####...####.....",
            ".................#.....#.......",
            ".................#.....#.......",
            ".............###.#######.###...",
            "..............##########ab#....",
            "................#########......",
            "................#o#####o#......",
            "................#########......",
            "................#########......",
            ".................#######.......",
            "..................##.##........",
            "...................###.........",
            "...................###.........",
            "..a................###.........",
            "..ab.#################.........",
            "...b##################.........",
            "....##.#####.######.##.........",
            "....##################.........",
            "....##################.........",
            ".....################..........",
            ".....##.##.......##.##.........",
            ".....##.##.......##.##.........",
            ".....##.##.......##.##.........",
            ".....##.##.......##.##.........",
            ".....##.##.......##.##.........",
            "....###.##......###.##.........",
        ),
        "buho" to listOf(
            "....##..............##.....",
            "....###............###.....",
            "....#################......",
            "...###################.....",
            "...####################....",
            "...###....######....###....",
            "...##..oo..####..oo..##....",
            "...##..aa..####..aa..##....",
            "...###....##.###....###....",
            "...#########..#########....",
            "...##########.#########....",
            "...####################....",
            "...####################....",
            "...####.##.####.##.####....",
            "...#####.##.####.##.###....",
            "...####################....",
            "...####.##.####.##.####....",
            "...#####.##.####.##.###....",
            "...####################....",
            "....##################.....",
            ".....################......",
            "......##..######..##.......",
            ".##########################",
            ".##########################",
        ),
        "conejo" to listOf(
            ".........##..##.......",
            ".........##..##.......",
            ".........##..##.......",
            ".........##..##.......",
            ".........##..##.......",
            ".........##..##.......",
            "........##########....",
            ".......############...",
            ".......###o###o####...",
            ".......############...",
            ".......#####..#####...",
            "........##########....",
            ".........########.....",
            "........##########....",
            ".......############...",
            "......##############..",
            ".....###############..",
            ".....################.",
            ".##..################.",
            ".###.################.",
            "..##.################.",
            ".....################.",
            "......##############..",
            ".....####......####...",
        ),
        "tortuga" to listOf(
            "..........########............",
            ".........##########...........",
            "........##.#####.###..........",
            ".......######.#######.........",
            "......####.#####.######.......",
            "......#################.####..",
            "......##################o###..",
            "......##################.###..",
            "....##########################",
            "...#########################..",
            ".......aa.....aa...aa..aa.....",
            ".......bbb...bbb..bbb..bbb....",
        ),
        "ballena" to listOf(
            ".........a...a...............",
            "..........a.a................",
            "...........a.................",
            "..........b.b................",
            ".........b...b...............",
            "..........b.b................",
            "..........#####..............",
            ".......############..........",
            ".....################........",
            "....###################......",
            "...######################...#",
            "..###o###################..##",
            "..########################.##",
            "..###########################",
            "...##########################",
            "....########.##############..",
            ".....#####....##########.....",
            "........##....###............",
        ),
        "pajaros" to listOf(
            "a.........a................",
            ".aa.....aa.................",
            "...aa.aa...................",
            ".bb..#..bb.................",
            "b..bb.bb..b................",
            "...........................",
            "...............a.........a.",
            "................aa.....aa..",
            "..................aa.aa....",
            "................bb..#..bb..",
            "...............b..bb.bb..b.",
        ),
        "peces" to listOf(
            "..........#####.......",
            "a.......#########.....",
            "aa....############....",
            "aab..#####o########...",
            ".abb################..",
            ".abb################..",
            "aab..##############...",
            "aa....############....",
            "a.......#########.....",
            "..........#####.......",
        ),    )

    private fun spriteHit(s: List<String>, x: Int, y: Int, frame: Int): Boolean {
        if (y < 0 || y >= s.size || x < 0 || x >= s[y].length) return false
        return when (s[y][x]) { '#' -> true; 'a' -> frame == 0; 'b' -> frame == 1; else -> false }
    }

    /** Un animal grande, quieto, abajo-centro, que cambia de fotograma (cola, orejas…) de vez en cuando. */
    private fun animal(name: String, rnd: Random, cells: Cells): F {
        val s = SPRITES.getValue(name)
        val w = s[0].length; val h = s.size
        val flip = rnd.nextBoolean()
        val cyK = rnd.f(0.72f, 0.78f) // línea de los pies
        val ph = rnd.f(0f, 4f); val rate = rnd.f(1.2f, 1.8f)
        return { u, v, a, _, _, t ->
            val q = cells.q
            var x = gx(u, q) + w / 2
            if (flip) x = w - 1 - x
            val y = gy(v * a, q) - (gy(a * cyK, q) - h)
            val frame = if (((t + ph) * rate).toInt() % 3 == 0) 1 else 0
            if (spriteHit(s, x, y, frame)) 1f else 0f
        }
    }

    /** Animalitos pequeños (pájaros, peces) que cruzan la pantalla en dos tandas. */
    private fun flock(name: String, rnd: Random, cells: Cells): F {
        val s = SPRITES.getValue(name)
        val w = s[0].length; val h = s.size
        val rtl = rnd.nextBoolean() // de derecha a izquierda (el dibujo se da la vuelta)
        val sp = rnd.f(1.5f, 2.5f) // puntos por segundo
        val cyK = rnd.f(0.55f, 0.62f)
        val ph = rnd.f(0f, 100f)
        return { u, v, a, _, _, t ->
            val q = cells.q
            val cols = colsOf(q)
            val span = cols + w + 4
            val X0 = if (rtl) -gx(u, q) else gx(u, q)
            val Y0 = gy(v * a, q) - gy(a * cyK, q)
            val frame = ((t * 3f).toInt()) % 2
            var m = 0f
            for (k in 0..1) {
                val shift = (((t + ph) * sp).toInt() + k * span / 2) % span
                val x = (((X0 + cols / 2 + w - shift) % span) + span) % span
                val y = Y0 + if (k == 0) h + 4 else -4 // una tanda arriba y otra abajo
                if (spriteHit(s, if (rtl) w - 1 - x else x, y, frame)) m = 1f
            }
            m
        }
    }

    private fun creatureOf(name: String, rnd: Random, cells: Cells): F = when (name) {
        "pajaros", "peces" -> flock(name, rnd, cells)
        else -> animal(name, rnd, cells)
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
