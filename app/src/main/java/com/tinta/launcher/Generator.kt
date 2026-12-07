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
    )

    private val cache = HashMap<String, Pattern>()
    /** Carpeta de la app (la pone PuntoApp al arrancar) para leer las fotos guardadas. */
    @Volatile var dir: File? = null

    fun isCustom(id: String) = id.startsWith("gen-") || id.startsWith("foto-")

    fun id(themeIds: List<String>, seed: Int) = "gen-${themeIds.joinToString("+")}-$seed"

    fun pattern(id: String): Pattern? = synchronized(cache) {
        cache[id]?.let { return it }
        val p = when {
            id.startsWith("gen-") -> build(id)
            id.startsWith("foto-") -> photo(id)
            else -> null
        } ?: return null
        cache[id] = p
        p
    }

    fun nameOf(id: String): String = when {
        id.startsWith("foto-") -> "FOTO"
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
        return Pattern(id, nameOf(id)) { u, v, a, c, r, t ->
            var m = 0f
            for (l in layers) m = maxOf(m, l(u, v, a, c, r, t))
            m.coerceIn(0f, 1f)
        }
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
