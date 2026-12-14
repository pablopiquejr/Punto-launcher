package com.tinta.launcher

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.text.Collator
import java.util.Locale

/** [label]: el nombre que se ve (el tuyo si la renombraste); [orig]: el del sistema; [tags]: tus etiquetas. */
data class App(val label: String, val component: ComponentName, val orig: String = label, val tags: List<String> = emptyList()) {
    val key: String get() = component.flattenToString()
}

/** Ajustes guardados, compartidos por todas las pantallas. */
class Config(ctx: Context) {
    private val p = ctx.getSharedPreferences("tinta", Context.MODE_PRIVATE)
    /** Para enterarse de cambios (el fondo animado del sistema escucha "wall" y "anim"). */
    val prefs: android.content.SharedPreferences get() = p

    var wallpaper: String
        get() = p.getString("wall", Wallpapers.DEFAULT)!!
        set(v) = edit { putString("wall", v) }
    var homeCount: Int
        get() = p.getInt("count", 5)
        set(v) = edit { putInt("count", v) }
    /** 0 izquierda, 1 centro, 2 derecha */
    var align: Int
        get() = p.getInt("align", 0)
        set(v) = edit { putInt("align", v) }
    var swipeLeft: String
        get() = p.getString("swipeL", "")!!
        set(v) = edit { putString("swipeL", v) }
    var swipeRight: String
        get() = p.getString("swipeR", "")!!
        set(v) = edit { putString("swipeR", v) }
    /** Vacío = detectar automáticamente la app del reloj */
    var clockApp: String
        get() = p.getString("clock", "")!!
        set(v) = edit { putString("clock", v) }
    var ghostDots: Boolean
        get() = p.getBoolean("ghost", true)
        set(v) = edit { putBoolean("ghost", v) }
    var autoKeyboard: Boolean
        get() = p.getBoolean("autokb", false)
        set(v) = edit { putBoolean("autokb", v) }
    /** Quitar los tres puntos de ajustes de inicio (se entra manteniendo pulsado el fondo). */
    /** Escala del tamaño de letra: 0.75 pequeña, 1 normal, 1.3 grande, 1.6 enorme. */
    var textScale: Float
        get() = p.getFloat("tscale", 1f)
        set(v) = edit { putFloat("tscale", v) }
    /** Matriz de puntos con juguetes en inicio. */
    var glyph: Boolean
        get() = p.getBoolean("glyph", true)
        set(v) = edit { putBoolean("glyph", v) }
    var glyphPet: Int
        get() = p.getInt("glyphPet", 0)
        set(v) = edit { putInt("glyphPet", v) }
    /** Sonido de la mascota: 0 nunca, 1 al tocarla, 2 al tocarla y al saludar. */
    var petSound: Int
        get() = p.getInt("petSound", 1)
        set(v) = edit { putInt("petSound", v) }
    var glyphToy: Int
        get() = p.getInt("glyphToy", 0)
        set(v) = edit { putInt("glyphToy", v) }
    var hideSettingsButton: Boolean
        get() = p.getBoolean("nosetbtn", false)
        set(v) = edit { putBoolean("nosetbtn", v) }
    var hideKeyboardHint: Boolean
        get() = p.getBoolean("nokbhint", false)
        set(v) = edit { putBoolean("nokbhint", v) }
    /** Se abrió la pantalla de teclados; al volver, ofrecer elegir el de Punto. */
    var keyboardPending: Boolean
        get() = p.getBoolean("kbPending", false)
        set(v) = p.edit().putBoolean("kbPending", v).apply()
    var hideDefaultHint: Boolean
        get() = p.getBoolean("nohint", false)
        set(v) = edit { putBoolean("nohint", v) }
    /** En el buscador, si solo hay una app que coincide, abrirla sola. */
    var autoOpen: Boolean
        get() = p.getBoolean("autoOpen", true)
        set(v) = edit { putBoolean("autoOpen", v) }
    /** Idioma de Punto: "es" o "en" (por defecto, el del móvil). */
    var lang: String
        get() = p.getString("lang", null) ?: I18n.systemDefault()
        set(v) = edit { putString("lang", v) }
    var animate: Boolean
        get() = p.getBoolean("anim", true)
        set(v) = edit { putBoolean("anim", v) }
    /** Copiar el fondo elegido al fondo del sistema (inicio y bloqueo). */
    var syncSystem: Boolean
        get() = p.getBoolean("sync", true)
        set(v) = edit { putBoolean("sync", v) }
    var weather: Boolean
        get() = p.getBoolean("weather", false)
        set(v) = edit { putBoolean("weather", v) }
    /** Teclado de puntos: barra de sugerencias encima de las teclas. */
    var kbSuggest: Boolean
        get() = p.getBoolean("kbSuggest", true)
        set(v) = edit { putBoolean("kbSuggest", v) }
    /** Teclado de puntos: corregir la palabra al pulsar espacio (y poner tildes que faltan). */
    /** Hora del aviso del diario (minutos desde las 00:00; -1 = sin aviso). */
    var diaryTime: Int
        get() = p.getInt("diaryTime", 21 * 60 + 30)
        set(v) = edit { putInt("diaryTime", v) }
    /** Ya se pidió el permiso de notificaciones para el diario. */
    var diaryAsked: Boolean
        get() = p.getBoolean("diaryAsked", false)
        set(v) = edit { putBoolean("diaryAsked", v) }
    /** Botón de micrófono para dictar en el teclado de puntos. */
    var kbVoice: Boolean
        get() = p.getBoolean("kbVoice", true)
        set(v) = edit { putBoolean("kbVoice", v) }
    var kbAutocorrect: Boolean
        get() = p.getBoolean("kbAutocorrect", true)
        set(v) = edit { putBoolean("kbAutocorrect", v) }
    /** Vacío = la app del tiempo del móvil, la que se encuentre */
    var weatherApp: String
        get() = p.getString("weatherApp", "")!!
        set(v) = edit { putString("weatherApp", v) }

    // Última lectura del tiempo (no cuenta como cambio de ajustes)
    var wxCode: Int
        get() = p.getInt("wxCode", -1)
        set(v) = p.edit().putInt("wxCode", v).apply()
    var wxTemp: Int
        get() = p.getInt("wxTemp", 0)
        set(v) = p.edit().putInt("wxTemp", v).apply()
    var wxDay: Boolean
        get() = p.getBoolean("wxDay", true)
        set(v) = p.edit().putBoolean("wxDay", v).apply()
    var wxTime: Long
        get() = p.getLong("wxTime", 0L)
        set(v) = p.edit().putLong("wxTime", v).apply()

    /** Orden del buscador (0 A-Z, 1 recientes, 2 tipo). No cuenta como cambio de ajustes. */
    var sortMode: Int
        get() = p.getInt("sort", 0)
        set(v) = p.edit().putInt("sort", v).apply()

    /** Nombres propios de apps (clave de app → nombre). */
    var names: Map<String, String>
        get() = readMap("names")
        set(v) = edit { putString("names", writeMap(v)) }
    /** Etiquetas para buscar (clave de app → "banco, dinero"). */
    var tags: Map<String, String>
        get() = readMap("tags")
        set(v) = edit { putString("tags", writeMap(v)) }

    private fun readMap(k: String): Map<String, String> = try {
        val o = org.json.JSONObject(p.getString(k, "{}")!!)
        o.keys().asSequence().associateWith { o.getString(it) }
    } catch (_: Exception) { emptyMap() }
    private fun writeMap(m: Map<String, String>) = org.json.JSONObject(m.filterValues { it.isNotBlank() }).toString()

    var pinned: List<String>
        get() = p.getString("favs", "")!!.split("\n").filter { it.isNotBlank() }
        set(v) = edit { putString("favs", v.joinToString("\n")) }

    /** Cambia con cada ajuste: la portada lo usa para saber si debe redibujarse entera. */
    val rev: Int get() = p.getInt("rev", 0)

    private fun edit(f: android.content.SharedPreferences.Editor.() -> Unit) =
        p.edit().apply(f).putInt("rev", rev + 1).apply()
}

object Apps {
    /** Solo para pruebas: sustituye la lista de apps instaladas. */
    @JvmStatic var sourceForTests: (() -> List<App>)? = null

    /** De Punto solo sale el diario (el launcher en sí no). */
    fun shown(ctx: Context, cn: ComponentName) = cn.packageName != ctx.packageName ||
        cn.className == DiaryActivity::class.java.name || cn.className == DiaryActivity.WRITE_TODAY

    fun load(ctx: Context): List<App> {
        val collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
        val src = sourceForTests?.invoke() ?: ctx.getSystemService(LauncherApps::class.java)
            .getActivityList(null, Process.myUserHandle())
            // de Punto solo sale el diario (el launcher en sí no)
            .filter { shown(ctx, it.componentName) }
            .map { App(it.label.toString(), it.componentName) }
        val cfg = Config(ctx)
        val names = cfg.names; val tags = cfg.tags
        val all = if (names.isEmpty() && tags.isEmpty()) src else src.map { a ->
            val t = tags[a.key]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
            a.copy(label = names[a.key]?.takeIf { it.isNotBlank() } ?: a.label, orig = a.label, tags = t)
        }
        return all.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    fun launch(ctx: Context, key: String): Boolean {
        val cn = ComponentName.unflattenFromString(key) ?: return false
        if (Blocker.gate(ctx, key)) return true // en pausa o límite diario: primero los problemas
        return try {
            ctx.getSystemService(LauncherApps::class.java).startMainActivity(cn, Process.myUserHandle(), null, null)
            AppIndex.recordLaunch(ctx, key)
            true
        } catch (e: Exception) {
            // la actividad pudo cambiar tras una actualización: abrir el paquete
            ctx.packageManager.getLaunchIntentForPackage(cn.packageName)?.let {
                ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
            } ?: false
        }
    }

    fun labelOf(ctx: Context, key: String): String? {
        if (key.isEmpty()) return null
        return load(ctx).firstOrNull { it.key == key }?.label
    }

    /** Abre la app del reloj elegida o la del móvil (ver [SystemApps]). */
    fun openClock(ctx: Context) { SystemApps.openClock(ctx) }
}

object HomeRole {
    fun isDefault(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = ctx.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) return rm.isRoleHeld(RoleManager.ROLE_HOME)
        }
        val ri = ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.packageName == ctx.packageName
    }

    /** Intent del diálogo del sistema "¿Usar Punto como app de inicio?" (o la pantalla de ajustes equivalente). */
    fun requestIntent(ctx: Context): Intent {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = ctx.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME))
                return rm.createRequestRoleIntent(RoleManager.ROLE_HOME)
        }
        return settingsIntent()
    }

    fun settingsIntent() = Intent(android.provider.Settings.ACTION_HOME_SETTINGS)

    /** Otros launchers instalados (para la salida de emergencia). */
    fun others(ctx: Context): List<Pair<String, ComponentName>> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_ALL)
            .map { it.activityInfo }
            .filter { it.packageName != ctx.packageName && !it.name.endsWith("FallbackHome") }
            .map { it.loadLabel(pm).toString() to ComponentName(it.packageName, it.name) }
            .distinctBy { it.second }
    }
}
