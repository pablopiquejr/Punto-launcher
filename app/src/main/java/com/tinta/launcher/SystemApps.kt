package com.tinta.launcher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import java.util.Locale

/**
 * Encuentra la app del reloj y la del tiempo de cada móvil (Nothing, Pixel, Samsung, Xiaomi, OPPO…),
 * para que tocar la hora o el tiempo funcione en cualquier Android sin configurar nada.
 * Si la elegida en Ajustes existe, manda esa.
 */
object SystemApps {
    /** Apps del tiempo de fábrica de cada marca (la primera instalada gana). */
    val WEATHER_PKGS = listOf(
        "com.nothing.weather",
        "com.google.android.apps.weather",          // Pixel
        "com.sec.android.daemonapp",                // Samsung
        "com.miui.weather2",                        // Xiaomi / Redmi / POCO
        "com.oplus.weather2", "com.coloros.weather2", "com.oplus.weather", // OPPO / realme / OnePlus nuevos
        "com.oneplus.weather", "net.oneplus.weather",
        "com.vivo.weather",
        "com.huawei.android.totemweather", "com.hihonor.android.totemweather",
        "com.motorola.timeweatherwidget",
        "com.asus.weathertime",
        "com.transsion.weather",                    // Tecno / Infinix / itel
        "com.meizu.flyme.weather",
        "com.zte.weather",
        "com.lge.sizechangable.weather",
        "com.sonymobile.weather"
    )

    /** Apps del reloj de fábrica de cada marca. */
    val CLOCK_PKGS = listOf(
        "com.nothing.deskclock",
        "com.google.android.deskclock",             // Pixel y muchas otras
        "com.sec.android.app.clockpackage",         // Samsung
        "com.android.deskclock",                    // Xiaomi y AOSP
        "com.coloros.alarmclock", "com.oplus.alarmclock", // OPPO / realme / OnePlus
        "com.oneplus.deskclock",
        "com.android.BBKClock",                     // vivo
        "com.huawei.deskclock", "com.hihonor.deskclock",
        "com.asus.deskclock",
        "com.transsion.deskclock",
        "com.sonymobile.alarmclock", "com.sonyericsson.organizer",
        "com.lge.clock",
        "com.motorola.blur.alarmclock"
    )

    private val WEATHER_WORDS = listOf("WEATHER", "TIEMPO", "CLIMA", "METEO", "WETTER", "POGODA", "WEER", "METEOROLOG")
    private val CLOCK_WORDS = listOf("RELOJ", "CLOCK", "ALARMA", "ALARM", "UHR", "HORLOGE", "OROLOGIO", "RELOGIO", "ZEGAR")

    private fun isSystem(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, 0).flags and
            (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    } catch (_: Exception) { false }

    private fun matches(label: String, words: List<String>): Boolean {
        val n = DotFont.normalize(label)
        return words.any { n.contains(it) }
    }

    /**
     * Elige entre las apps instaladas: primero una de fábrica conocida, luego la que se llame como
     * "tiempo/weather/clima…" (mejor si viene con el sistema). Devuelve su clave o null.
     */
    fun pick(ctx: Context, apps: List<App>, pkgs: List<String>, words: List<String>, preferred: String? = null): App? {
        if (preferred != null && preferred != "android") apps.firstOrNull { it.component.packageName == preferred }?.let { return it }
        for (p in pkgs) apps.firstOrNull { it.component.packageName == p }?.let { return it }
        // por nombre (el del sistema, no el que le hayas puesto tú)
        val named = apps.filter { matches(it.orig, words) }
        return named.firstOrNull { isSystem(ctx, it.component.packageName) } ?: named.firstOrNull()
    }

    fun weatherApp(ctx: Context, apps: List<App> = Apps.load(ctx)): App? =
        pick(ctx, apps, WEATHER_PKGS, WEATHER_WORDS)

    fun clockApp(ctx: Context, apps: List<App> = Apps.load(ctx)): App? {
        // la app que el sistema usa para las alarmas es la mejor pista (salvo que pregunte cuál, "android")
        val alarms = try {
            ctx.packageManager.resolveActivity(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS), 0)?.activityInfo?.packageName
        } catch (_: Exception) { null }
        return pick(ctx, apps, CLOCK_PKGS, CLOCK_WORDS, preferred = alarms)
    }

    /** Toca la hora: la app elegida, o el reloj del móvil. */
    fun openClock(ctx: Context): Boolean {
        val cfg = Config(ctx)
        if (cfg.clockApp.isNotEmpty() && Apps.launch(ctx, cfg.clockApp)) return true
        clockApp(ctx)?.let { if (Apps.launch(ctx, it.key)) return true }
        return start(ctx, Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))
    }

    /** Toca el tiempo: la app elegida, la del tiempo del móvil, o la previsión en el buscador de Google. */
    fun openWeather(ctx: Context): Boolean {
        val cfg = Config(ctx)
        if (cfg.weatherApp.isNotEmpty() && Apps.launch(ctx, cfg.weatherApp)) return true
        weatherApp(ctx)?.let { if (Apps.launch(ctx, it.key)) return true }
        // sin app del tiempo (p. ej. Pixel antiguos, que la llevan dentro de Google): buscar "tiempo"
        val q = if (Locale.getDefault().language == "es") "tiempo" else "weather"
        return start(ctx, Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)) ||
            start(ctx, Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=$q")))
    }

    private fun start(ctx: Context, i: Intent): Boolean = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }
}
