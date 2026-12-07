package com.tinta.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin

/** Tipos de tiempo que sabemos dibujar. */
enum class Sky(val label: String) {
    SUN("SOL"), MOON("DESPEJADO"), PARTLY("NUBES Y CLAROS"), PARTLY_NIGHT("NUBES Y CLAROS"),
    CLOUD("NUBLADO"), FOG("NIEBLA"), RAIN("LLUVIA"), STORM("TORMENTA"), SNOW("NIEVE");

    companion object {
        /** Códigos WMO de Open-Meteo → tipo. */
        fun from(code: Int, day: Boolean): Sky = when (code) {
            0 -> if (day) SUN else MOON
            1, 2 -> if (day) PARTLY else PARTLY_NIGHT
            3 -> CLOUD
            45, 48 -> FOG
            in 51..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> STORM
            else -> CLOUD
        }
    }
}

object WeatherRepo {
    private const val REFRESH_MS = 30 * 60 * 1000L
    const val NOTHING_WEATHER = "com.nothing.weather"

    fun hasPermission(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun isStale(ctx: Context) = System.currentTimeMillis() - Config(ctx).wxTime > REFRESH_MS

    /** Pide la ubicación aproximada y descarga el tiempo actual; avisa en el hilo principal. */
    @SuppressLint("MissingPermission")
    fun refresh(ctx: Context, done: () -> Unit) {
        if (!hasPermission(ctx)) return
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        val last = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
            .maxByOrNull { it.time }
        val main = Handler(Looper.getMainLooper())
        val fetch = { loc: Location? -> if (loc != null) Thread { download(ctx, loc); main.post(done) }.start() }
        if (last != null && System.currentTimeMillis() - last.time < 3 * 60 * 60 * 1000L) { fetch(last); return }
        val provider = if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) LocationManager.NETWORK_PROVIDER
        else if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else null
        if (provider == null) { fetch(last); return }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(provider, null, ctx.mainExecutor) { fetch(it ?: last) }
            } else {
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, { fetch(it) }, Looper.getMainLooper())
            }
        } catch (_: Exception) { fetch(last) }
    }

    private fun download(ctx: Context, loc: Location) {
        try {
            // Coordenadas redondeadas a ~1 km: suficiente para el tiempo y más privado
            val lat = String.format(Locale.US, "%.2f", loc.latitude)
            val lon = String.format(Locale.US, "%.2f", loc.longitude)
            val url = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,is_day&timezone=auto")
            val con = url.openConnection() as HttpURLConnection
            con.connectTimeout = 8000; con.readTimeout = 8000
            val body = con.inputStream.bufferedReader().use { it.readText() }
            con.disconnect()
            val cur = JSONObject(body).getJSONObject("current")
            val cfg = Config(ctx)
            cfg.wxTemp = Math.round(cur.getDouble("temperature_2m")).toInt()
            cfg.wxCode = cur.getInt("weather_code")
            cfg.wxDay = cur.optInt("is_day", 1) == 1
            cfg.wxTime = System.currentTimeMillis()
        } catch (_: Exception) { }
    }

    /** Abre la app del tiempo elegida, la de Nothing, u otra que parezca del tiempo. */
    fun openApp(ctx: Context): Boolean {
        val cfg = Config(ctx)
        if (cfg.weatherApp.isNotEmpty() && Apps.launch(ctx, cfg.weatherApp)) return true
        val pm = ctx.packageManager
        val candidates = listOf(NOTHING_WEATHER, "com.google.android.apps.weather", "com.sec.android.daemonapp",
            "com.miui.weather2", "com.oneplus.weather", "com.coloros.weather2", "com.huawei.android.totemweather")
        for (pkg in candidates) {
            pm.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true }
        }
        val any = Apps.load(ctx).firstOrNull { a ->
            DotFont.normalize(a.label).let { it.contains("TIEMPO") || it.contains("WEATHER") || it.contains("CLIMA") }
        }
        return any != null && Apps.launch(ctx, any.key)
    }
}

/**
 * Icono del tiempo dibujado con puntos (rejilla de [N]×[N]) y animado con [time],
 * con la temperatura y una etiqueta debajo.
 */
class WeatherView(ctx: Context) : View(ctx) {
    var sky: Sky? = null
        set(v) { field = v; invalidate() }
    var temp: Int = 0
    var time = 0f
    var fg = 0xFFF2F2F2.toInt()
    var accent = 0xFFD71921.toInt()
    var ghost = 0xFF1E1E1E.toInt()
    var dim = 0xFF6E6E6E.toInt()
    /** 0 izquierda, 1 centro, 2 derecha */
    var align = 2

    private val N = 25
    private val d = ctx.resources.displayMetrics.density
    // tamaños encajados en la cuadrícula de LEDs del fondo (divisiones exactas de su paso)
    // mismo tamaño que la matriz de la mascota (25 puntos de un tercio de la cuadrícula) y mismo texto
    private val pitch get() = if (LedGrid.active) LedGrid.pitch / 3f else 4f * d
    private val labelDot get() = LedGrid.snap(1.6f * d)
    private val label get() = sky?.let { "${temp}° ${it.label}" } ?: ""
    private val loc = IntArray(2)
    /** Desplazamiento para que los puntos de paso [step] caigan en la rejilla común. */
    private fun gx(x: Float, step: Float) = if (LedGrid.active) { getLocationInWindow(loc); LedGrid.shift(loc[0] + x, LedGrid.ox, step) } else 0f
    private fun gy(y: Float, step: Float) = if (LedGrid.active) { getLocationInWindow(loc); LedGrid.shift(loc[1] + y, LedGrid.oy, step) } else 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val claimed = HashSet<Long>()
    private val wloc = IntArray(2)
    private val vis = android.graphics.Rect()
    private var shown = false
    /** Bombilla del fondo que pisa un punto encendido: el fondo la deja libre para este color. */
    private fun claim(cx: Float, cy: Float, r: Float) {
        if (shown && LedGrid.active) LedGrid.claim(wloc[0] + cx, wloc[1] + cy, r, claimed, vis)
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); LedGrid.forget(this) }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) LedGrid.setMask(this, emptySet())
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        // ancho = lo que ocupe más: el icono, la temperatura o el texto (p. ej. "NUBES Y CLAROS")
        fun tw(t: String, dot: Float) = DotFont.normalize(t).length * (DotFont.W + 1) * dot
        val w = (maxOf(N * pitch, tw(label, labelDot), Sky.values().maxOf { tw("-88° " + it.label, labelDot) }) + 4 * d).toInt()
        val h = (N * pitch + 8 * d + DotFont.H * labelDot + 4 * d).toInt()
        setMeasuredDimension(resolveSize(w, wSpec), resolveSize(h, hSpec))
    }

    override fun onDraw(c: Canvas) {
        val s = sky ?: run { LedGrid.setMask(this, emptySet()); return }
        claimed.clear(); getLocationInWindow(wloc); shown = getGlobalVisibleRect(vis)
        val iconW = N * pitch
        var x0 = when (align) { 0 -> 0f; 1 -> (width - iconW) / 2f; else -> width - iconW - 2 * d }
        x0 += gx(x0 + pitch / 2, pitch)
        val y0 = 2 * d + gy(2 * d + pitch / 2, pitch)
        val r = pitch * 0.36f
        for (row in 0 until N) for (col in 0 until N) {
            // coordenadas -1..1, y hacia abajo
            val x = (col + 0.5f) / N * 2f - 1f
            val y = (row + 0.5f) / N * 2f - 1f
            // los dibujos se pensaron para 19×19: columnas y filas se pasan a esa escala
            val (i, hot) = shade(s, x, y, col * 19 / N, row * 19 / N, time)
            val cx = x0 + col * pitch + pitch / 2; val cy = y0 + row * pitch + pitch / 2
            // apagado: no se dibuja nada, se ve el fondo de pantalla tal cual (mismo color, mismos LEDs)
            if (i <= 0.02f) continue
            paint.color = if (hot) accent else fg
            paint.alpha = (90 + 165 * i).toInt().coerceAtMost(255)
            c.drawCircle(cx, cy, r * (0.6f + 0.4f * i), paint)
            claim(cx, cy, r * (0.6f + 0.4f * i))
        }
        // grados y estado en una sola línea gris, centrada bajo el icono (como el nombre de la mascota)
        dots(c, label, labelDot, y0 + iconW + 8 * d, dim, x0 + iconW / 2f)
        LedGrid.setMask(this, HashSet(claimed))
        if (LedGrid.active) LedGrid.drawn(this, wloc[0], wloc[1], if (shown) vis else null)
    }

    private fun dots(c: Canvas, text: String, dot: Float, top: Float, color: Int, center: Float) {
        val t = DotFont.normalize(text)
        val w = t.length * (DotFont.W + 1) * dot - dot
        var x = (center - w / 2f).coerceIn(0f, maxOf(0f, width - w))
        x += gx(x + dot / 2, dot)
        val top = top + gy(top + dot / 2, dot)
        paint.color = color
        for (ch in t) {
            val g = DotFont.glyph(ch)
            for (rr in 0 until DotFont.H) for (cc in 0 until DotFont.W) if (g[rr * DotFont.W + cc]) {
                c.drawCircle(x + cc * dot + dot / 2, top + rr * dot + dot / 2, dot * 0.4f, paint)
                claim(x + cc * dot + dot / 2, top + rr * dot + dot / 2, dot * 0.4f)
            }
            x += (DotFont.W + 1) * dot
        }
    }

    companion object {
        private fun clamp(v: Float) = v.coerceIn(0f, 1f)

        private fun cloud(x: Float, y: Float, dx: Float = 0f, dy: Float = 0f): Boolean {
            val X = x - dx; val Y = y - dy
            return hypot(X + 0.35f, Y - 0.05f) < 0.3f || hypot(X - 0.05f, Y + 0.15f) < 0.38f ||
                hypot(X - 0.42f, Y - 0.05f) < 0.28f || (Y in 0.05f..0.33f && X in -0.62f..0.68f)
        }

        private fun sun(x: Float, y: Float, t: Float, cx: Float = 0f, cy: Float = 0f, scale: Float = 1f): Float {
            val X = (x - cx) / scale; val Y = (y - cy) / scale
            val d = hypot(X, Y)
            if (d < 0.4f) return 1f
            // 8 rayos rectos (horizontales, verticales y diagonales) que crecen y menguan
            val len = 0.78f + 0.12f * sin(t * 2.2f)
            if (d < 0.56f || d > len) return 0f
            val ax = abs(X); val ay = abs(Y)
            val cell = 0.11f / scale
            val onAxis = ax < cell || ay < cell
            val onDiag = abs(ax - ay) < cell * 1.2f
            return if (onAxis || onDiag) 0.9f else 0f
        }

        /** Intensidad 0..1 y si va en color de acento, para cada punto del icono. */
        fun shade(s: Sky, x: Float, y: Float, col: Int, row: Int, t: Float): Pair<Float, Boolean> {
            val drift = 0.05f * sin(t * 0.7f)
            fun drops(speed: Float, every: Int, len: Int, flakes: Boolean = false): Float {
                if (y < 0.35f || col % every != 0) return 0f
                val phase = (col * 0.37f) % 1f
                val pos = ((t * speed + phase) % 1f) * 0.75f + 0.3f // de 0.3 a 1.05
                val dist = pos - y
                return if (flakes) (if (abs(dist) < 0.06f) 1f else 0f)
                else if (dist in 0f..(len * 0.1f)) 1f - dist / (len * 0.1f) * 0.6f else 0f
            }
            return when (s) {
                Sky.SUN -> sun(x, y, t).let { it to (it > 0f) }
                Sky.MOON -> {
                    val inA = hypot(x, y) < 0.66f
                    val inB = hypot(x - 0.34f, y + 0.22f) < 0.5f
                    val star = (col == 15 && row == 3) || (col == 13 && row == 13) || (col == 2 && row == 2)
                    when {
                        inA && !inB -> 1f to false
                        star -> clamp(0.5f + 0.5f * sin(t * 2.5f + col)) to false
                        else -> 0f to false
                    }
                }
                Sky.PARTLY, Sky.PARTLY_NIGHT -> {
                    if (cloud(x, y, -0.12f + drift, 0.22f)) 1f to false
                    else if (s == Sky.PARTLY) sun(x, y, t, 0.35f, -0.35f, 0.62f).let { it to (it > 0f) }
                    else ((if (hypot(x - 0.35f, y + 0.4f) < 0.34f && hypot(x - 0.5f, y + 0.5f) >= 0.28f) 1f else 0f) to false)
                }
                Sky.CLOUD -> (if (cloud(x, y, drift, 0.05f)) 1f else if (cloud(x, y, -0.45f - drift, -0.42f)) 0.45f else 0f) to false
                Sky.FOG -> {
                    val line = Math.floorMod(row, 3) == 0 && row in 3..16
                    val dir = if (row % 2 == 0) 1f else -1f
                    val gap = ((x * 2.5f + dir * t * 0.4f + row) % 1f + 1f) % 1f
                    (if (line && gap > 0.18f) 0.9f else 0f) to false
                }
                Sky.RAIN -> if (cloud(x, y, drift, -0.3f)) 1f to false else drops(0.6f, 3, 3) to false
                Sky.SNOW -> if (cloud(x, y, drift, -0.3f)) 1f to false else drops(0.18f, 3, 1, flakes = true) to false
                Sky.STORM -> {
                    if (cloud(x, y, drift, -0.35f)) return 1f to false
                    val flash = (t % 2.2f) < 0.35f
                    // rayo en zigzag
                    val bolt = (y in 0.0f..0.35f && abs(x - (0.1f - (y - 0.0f) * 0.6f)) < 0.09f) ||
                        (y in 0.33f..0.42f && x in -0.15f..0.2f) ||
                        (y in 0.4f..0.85f && abs(x - (0.12f - (y - 0.4f) * 0.6f)) < 0.09f)
                    if (bolt && y > 0f) (if (flash) 1f else 0.25f) to true else drops(0.7f, 4, 2) to false
                }
            }
        }
    }
}
