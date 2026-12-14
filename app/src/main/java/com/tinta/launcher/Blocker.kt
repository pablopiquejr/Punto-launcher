package com.tinta.launcher

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import java.time.LocalDate

/**
 * Bloqueador por tiempo.
 * - Todas las apps cuentan, salvo las liberadas (liberar una cuesta 3 problemas) y las imprescindibles.
 * - Cada [intervalMin] minutos de uso de una app (sumando todos los ratos del día, aunque la cierres) → 3 problemas.
 * - Límite diario ([limitMin]) = suma de todas las apps. Al pasarlo no se cierra nada: cada vez que se
 *   enciende la pantalla, la primera app pide 3 problemas sencillos (cuentas de dos cifras o mate en 1).
 * - Temporizadores especiales por app: al acabarse, solo esa app queda cerrada hasta mañana.
 */
class Blocker(ctx: Context) {
    private val app = ctx.applicationContext
    private val p = app.getSharedPreferences("tinta_block", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = p.getBoolean("on", false)
        set(v) = p.edit().putBoolean("on", v).apply()
    var limitMin: Int
        get() = p.getInt("limit", 60)
        set(v) = p.edit().putInt("limit", v).apply()
    var intervalMin: Int
        get() = p.getInt("interval", 15)
        set(v) = p.edit().putInt("interval", v).apply()
    /** 0 mixto, 1 matemáticas, 2 ajedrez */
    var problemKind: Int
        get() = p.getInt("kind", 2) // de serie: ajedrez, mate en 2
        set(v) = p.edit().putInt("kind", v).apply()
    /** Hay que resolver problemas en la próxima app (se pone al apagar la pantalla o al llegar al límite). */
    var needPhone: Boolean
        get() = p.getBoolean("needPhone", false)
        set(v) = p.edit().putBoolean("needPhone", v).apply()
    /**
     * El límite diario es la suma de todas las apps (menos las libres). Al pasarlo NO se cierra el móvil:
     * desde entonces, cada vez que enciendes la pantalla, la primera app que abras pide 3 problemas sencillos.
     */
    fun phoneGate(pkg: String) = enabled && limitReached && needPhone && controlled(pkg)

    /** Temporizadores especiales: minutos al día para apps concretas (p. ej. YouTube 60, Google 5). */
    var appLimits: Map<String, Int>
        get() = p.getString("appLimits", "")!!.split(';').mapNotNull { e ->
            val k = e.substringBefore('=', ""); val v = e.substringAfter('=', "").toIntOrNull()
            if (k.isEmpty() || v == null) null else k to v
        }.toMap()
        set(v) = p.edit().putString("appLimits", v.entries.joinToString(";") { "${it.key}=${it.value}" }).apply()
    fun appLimit(pkg: String) = if (enabled && !alwaysFree(pkg)) appLimits[pkg] else null
    fun appUsedMs(pkg: String) = if (p.getString("aday", "") == today()) p.getLong("a_$pkg", 0L) else 0L
    fun appLimitReached(pkg: String) = appLimit(pkg)?.let { appUsedMs(pkg) >= it * 60_000L } ?: false
    fun addAppUsage(pkg: String, ms: Long) {
        val d = today()
        val e = p.edit()
        if (p.getString("aday", "") != d) { // día nuevo: los contadores por app vuelven a cero
            p.all.keys.filter { it.startsWith("a_") }.forEach { e.remove(it) }
            e.putString("aday", d)
            e.putLong("a_$pkg", ms)
        } else e.putLong("a_$pkg", p.getLong("a_$pkg", 0L) + ms)
        e.apply()
    }

    /** Paquetes liberados para siempre (p. ej. Maps, música). */
    var exempt: Set<String>
        get() = p.getStringSet("exempt", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("exempt", HashSet(v)).apply()

    // ---- uso de hoy ----
    private fun today() = LocalDate.now().toString()
    val usedMs: Long
        get() = if (p.getString("day", "") == today()) p.getLong("used", 0L) else 0L
    val usedMin get() = (usedMs / 60_000L).toInt()
    val limitReached get() = usedMs >= limitMin * 60_000L
    /** ¿Se pasó hoy del límite? (aunque luego lo subiera) → subir el límite cuesta 5. */
    val exceededToday get() = p.getString("exceededDay", "") == today()

    /** [total]: false si ese rato ya se sumó al total por otra app (mini reproductor encima de otra app). */
    fun addUsage(pkg: String, ms: Long, now: Long, total: Boolean = true) {
        val d = today()
        val e = p.edit()
        val base = if (p.getString("day", "") == d) p.getLong("used", 0L) else 0L
        val used = base + if (total) ms else 0L
        e.putString("day", d).putLong("used", used)
        if (used >= limitMin * 60_000L) {
            // justo al llegar al límite, la app abierta también pide los problemas
            if (base < limitMin * 60_000L) e.putBoolean("needPhone", true)
            e.putString("exceededDay", d)
        }
        // uso acumulado de la app desde su último reto: los ratos sueltos se suman; vuelve a cero al resolver
        // el reto y cada día nuevo
        if (p.getString("sday", "") != d) {
            p.all.keys.filter { it.startsWith("s_") }.forEach { e.remove(it) }
            e.putString("sday", d)
            e.putLong("s_$pkg", ms)
        } else e.putLong("s_$pkg", session(pkg) + ms)
        e.putLong("seen_$pkg", now)
        e.apply()
        addAppUsage(pkg, ms) // uso de hoy de cada app (para su temporizador y para la notificación)
    }

    /** ¿Tiene que estar el servicio en marcha? */
    val active get() = enabled

    // ---- uso acumulado por app desde el último reto (de hoy) ----
    fun session(pkg: String) = if (p.getString("sday", "") == today()) p.getLong("s_$pkg", 0L) else 0L
    fun lastSeen(pkg: String) = p.getLong("seen_$pkg", 0L)
    fun resetSession(pkg: String, now: Long = System.currentTimeMillis()) =
        p.edit().putLong("s_$pkg", 0L).putLong("seen_$pkg", now).apply()

    // ---- pausas pendientes: esperar no las quita ----
    fun isLocked(pkg: String) = pkg in p.getStringSet("locked", emptySet())!!
    fun lock(pkg: String) = p.edit().putStringSet("locked", HashSet(p.getStringSet("locked", emptySet())!!) + pkg).apply()
    fun unlock(pkg: String) {
        p.edit().putStringSet("locked", HashSet(p.getStringSet("locked", emptySet())!!) - pkg).apply()
        resetSession(pkg)
    }

    /** Apps que nunca se bloquean: Punto, teléfono, ajustes, teclados. */
    fun alwaysFree(pkg: String): Boolean {
        if (pkg == app.packageName) return true
        if (pkg in ALWAYS_FREE || pkg in DRIVING) return true
        if (isMaps(pkg)) return true
        val dialer = try { app.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage } catch (_: Exception) { null }
        if (pkg == dialer) return true
        val ime = Settings.Secure.getString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        return ime != null && ComponentName.unflattenFromString(ime)?.packageName == pkg
    }

    fun controlled(pkg: String) = enabled && pkg !in exempt && !alwaysFree(pkg)

    /** ¿La app se declara de mapas/navegación? (así se libran también las que no están en [DRIVING]) */
    private fun isMaps(pkg: String): Boolean = mapsCache.getOrPut(pkg) {
        try {
            app.packageManager.getApplicationInfo(pkg, 0).category == android.content.pm.ApplicationInfo.CATEGORY_MAPS
        } catch (_: Exception) { false }
    }

    companion object {
        private val mapsCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

        /**
         * Coche y navegación: nunca se bloquean ni cuentan (un reto en mitad de la ruta es peligroso).
         * Muchas no tienen icono en la lista de apps (Android Auto), así que no podrías liberarlas tú.
         */
        val DRIVING = setOf(
            "com.google.android.projection.gearhead",   // Android Auto
            "com.google.android.apps.automotive.templates.host", "com.google.android.apps.automotive.inputmethod",
            "com.google.android.apps.maps", "com.google.android.apps.navlite", // Google Maps y Maps Go
            "com.waze",
            "com.samsung.android.drivelink.stub", "com.samsung.android.app.mirrorlink",
            "com.huawei.hicar", "com.huawei.maps.app", "com.hihonor.hicar",
            "com.miui.carlink", "com.xiaomi.carlife", "com.baidu.carlife",
            "com.oplus.ocar", "com.coloros.ocar", "com.heytap.ocar",
            "com.sygic.aura", "com.here.app.maps", "com.tomtom.gplay.navapp", "com.tomtom.amigo.huawei",
            "net.osmand", "net.osmand.plus", "app.organicmaps", "com.generalmagic.magicearth",
            "ru.yandex.yandexnavi", "ru.yandex.yandexmaps", "cz.seznam.mapy", "com.mapfactor.navigator",
        )

        /** ¿Está el móvil en modo coche (Android Auto conectado, modo conducción…)? */
        fun driving(ctx: Context): Boolean =
            ctx.getSystemService(android.app.UiModeManager::class.java)?.currentModeType ==
                android.content.res.Configuration.UI_MODE_TYPE_CAR

        val ALWAYS_FREE = setOf(
            "com.android.settings", "com.android.systemui", "com.android.phone", "com.android.dialer",
            "com.google.android.dialer", "com.android.emergency", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.android.packageinstaller", "com.google.android.packageinstaller",
        )

        fun hasUsageAccess(ctx: Context): Boolean {
            val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return false
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29)
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun hasOverlay(ctx: Context) = Settings.canDrawOverlays(ctx)

        fun hasNotifications(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

        fun ready(ctx: Context) = hasUsageAccess(ctx) && hasOverlay(ctx)

        /** Arranca (o para) el servicio según la configuración. */
        fun sync(ctx: Context) {
            val b = Blocker(ctx)
            val i = Intent(ctx, BlockerService::class.java)
            try {
                if (b.active && hasUsageAccess(ctx)) {
                    if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
                } else ctx.stopService(i)
            } catch (_: Exception) { }
        }

        /**
         * Antes de abrir una app desde Punto: si está en pausa o se pasó el límite, mostrar el reto
         * (o el aviso de límite) en lugar de la app. Devuelve true si la app NO se debe abrir.
         */
        fun gate(ctx: Context, key: String): Boolean {
            val b = Blocker(ctx)
            val pkg = ComponentName.unflattenFromString(key)?.packageName ?: return false
            if (driving(ctx)) return false // en el coche nada de retos
            if (b.phoneGate(pkg)) { sync(ctx); ChallengeActivity.phone(ctx, pkg, key); return true }
            if (b.appLimitReached(pkg)) { sync(ctx); ChallengeActivity.appLimit(ctx, pkg); return true }
            if (!b.controlled(pkg)) return false
            sync(ctx)
            return when {
                b.isLocked(pkg) -> { ChallengeActivity.unlock(ctx, pkg, key); true }
                else -> false
            }
        }
    }
}

/**
 * Servicio en primer plano que mira cada 2 s qué app está delante (estadísticas de uso)
 * y suma su tiempo. Solo cuenta con la pantalla encendida y desbloqueada.
 */
class BlockerService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var b: Blocker
    private var fg: String? = null
    private var lastQuery = 0L
    private var lastTick = 0L
    private var lastLaunch = 0L
    /** App que empezó a sonar mientras estaba delante (p. ej. un vídeo): si pasa a mini reproductor, sigue contando. */
    private var audioOwner: String? = null
    private var audioWas = false
    private var lastNotified = ""
    /** Última app (no libre) que estuvo delante: la notificación muestra su tiempo de hoy. */
    private var shownApp: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        b = Blocker(this)
        startFg()
        lastQuery = System.currentTimeMillis() - 30 * 60_000L
        lastTick = System.currentTimeMillis()
        h.post(tick)
        PuzzlePool.refill(this)
        // al apagar la pantalla el móvil vuelve a quedar "bloqueado" para el bloqueo del móvil
        registerReceiver(screenOff, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { b.needPhone = true }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!b.active) { stopSelf(); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        h.removeCallbacks(tick)
        try { unregisterReceiver(screenOff) } catch (_: Exception) { }
        super.onDestroy()
    }

    private val tick = object : Runnable {
        override fun run() {
            try { step() } catch (_: Exception) { }
            if (b.active) h.postDelayed(this, 2000) else stopSelf()
        }
    }

    private fun step() {
        val now = System.currentTimeMillis()
        val dt = (now - lastTick).coerceIn(0, 5000)
        lastTick = now
        readEvents(now)

        val pm = getSystemService(PowerManager::class.java)
        val kg = getSystemService(KeyguardManager::class.java)
        if (!pm.isInteractive || kg.isKeyguardLocked) return
        // en el coche (Android Auto, modo conducción) no se cuenta ni salta ningún reto
        if (Blocker.driving(this)) return
        // mini reproductor: la app que empezó a sonar estando delante sigue contando mientras suene
        val am = getSystemService(android.media.AudioManager::class.java)
        val playing = am?.isMusicActive == true
        val front = fg
        if (playing && !audioWas && front != null && !b.alwaysFree(front)) audioOwner = front
        if (!playing) audioOwner = null
        audioWas = playing
        val pip = audioOwner?.takeIf { it != front }
        if (pip != null) background(pip, dt, now, total = front == null || !b.enabled || !b.controlled(front))
        val pkg = front ?: return
        if (!b.alwaysFree(pkg)) shownApp = pkg
        // Punto, teléfono y ajustes nunca se bloquean (hay que poder llamar en una emergencia)
        if (b.alwaysFree(pkg)) { updateNotification(); return }
        if (b.phoneGate(pkg)) { launch { ChallengeActivity.phone(this, pkg, null) }; return }
        if (!b.enabled) return
        // temporizador especial de esta app
        if (b.appLimitReached(pkg)) { launch { ChallengeActivity.appLimit(this, pkg) }; return }
        if (!b.controlled(pkg)) { // app libre: no suma al total, pero se apunta su tiempo
            b.addAppUsage(pkg, dt)
            if (b.appLimitReached(pkg)) launch { ChallengeActivity.appLimit(this, pkg) }
            updateNotification(); return
        }

        when {
            b.isLocked(pkg) -> launch { ChallengeActivity.unlock(this, pkg, null) }
            else -> {
                b.addUsage(pkg, dt, now)
                if (b.phoneGate(pkg)) launch { ChallengeActivity.phone(this, pkg, null) }
                else if (b.appLimitReached(pkg)) launch { ChallengeActivity.appLimit(this, pkg) }
                else if (b.session(pkg) >= b.intervalMin * 60_000L) {
                    b.lock(pkg)
                    launch { ChallengeActivity.unlock(this, pkg, null) }
                }
            }
        }
        updateNotification()
    }

    /** Cuenta una app que no está delante pero se sigue viendo/oyendo (mini reproductor). */
    private fun background(pkg: String, dt: Long, now: Long, total: Boolean) {
        if (!b.enabled || b.alwaysFree(pkg)) return
        when {
            b.appLimitReached(pkg) -> launch { ChallengeActivity.appLimit(this, pkg) }
            !b.controlled(pkg) -> b.addAppUsage(pkg, dt)
            b.isLocked(pkg) -> launch { ChallengeActivity.unlock(this, pkg, null) } // el reto corta el sonido
            else -> {
                b.addUsage(pkg, dt, now, total)
                if (b.appLimitReached(pkg)) launch { ChallengeActivity.appLimit(this, pkg) }
                else if (b.session(pkg) >= b.intervalMin * 60_000L) {
                    b.lock(pkg)
                    launch { ChallengeActivity.unlock(this, pkg, null) }
                }
            }
        }
    }

    private inline fun launch(f: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastLaunch < 1500) return
        lastLaunch = now
        f()
    }

    /** Sigue los eventos de primer plano para saber qué app está delante. */
    private fun readEvents(now: Long) {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return
        // Android a veces apunta un evento con unos segundos de retraso: si se lee solo "desde la última vez",
        // se pierde (p. ej. la vuelta a YouTube tras el reto) y la app deja de contar hasta reabrirla.
        // Se releen siempre los últimos 30 s; repetir eventos en orden deja el mismo resultado.
        val ev = usm.queryEvents(minOf(lastQuery, now - 30_000L), now) ?: return
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            @Suppress("DEPRECATION")
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> fg = e.packageName
                UsageEvents.Event.MOVE_TO_BACKGROUND -> if (e.packageName == fg) fg = null
            }
        }
        lastQuery = now
    }

    // ---- notificación (obligatoria para un servicio en primer plano) ----
    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "Bloqueo de apps", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            })
        if (Build.VERSION.SDK_INT >= 26) try { nm.deleteNotificationChannel(CH_LIVE) } catch (_: Exception) { }
        val n = notification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun label(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun fmtMin(m: Int) = if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"

    /** Línea de la app actual: "Instagram: 12 de 30 min" (o "12 min hoy" si no tiene temporizador). */
    private fun appLine(): String? {
        val pkg = shownApp ?: return null
        val used = (b.appUsedMs(pkg) / 60_000L).toInt()
        val lim = b.appLimit(pkg)
        val tail = if (!b.controlled(pkg) && lim == null) " (libre)" else ""
        return "${label(pkg)}: " + (if (lim != null) "${fmtMin(used)} de ${fmtMin(lim)}" else "${fmtMin(used)} hoy") + tail
    }

    private fun notification(): Notification {
        // tocar la notificación abre los ajustes de bienestar
        val pi = PendingIntent.getActivity(this, 0, Intent(this, BlockerSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val left = (b.limitMin - b.usedMin).coerceAtLeast(0)
        @Suppress("DEPRECATION")
        val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        return nb.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(I18n.tr("Todas: ${fmtMin(b.usedMin)} de ${fmtMin(b.limitMin)}" + if (left > 0) " · quedan ${fmtMin(left)}" else " · límite pasado"))
            .setContentText(I18n.tr(appLine() ?: "Ninguna app usada todavía hoy"))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(pi).setShowWhen(false)
            .build()
    }

    private fun updateNotification() {
        // se repinta solo si cambia algo que se ve: minutos totales, app delante o sus minutos
        val key = "${b.usedMin}|$shownApp|${shownApp?.let { b.appUsedMs(it) / 60_000L }}"
        if (key == lastNotified) return
        lastNotified = key
        try { getSystemService(NotificationManager::class.java).notify(1, notification()) } catch (_: Exception) { }
    }

    companion object {
        const val CH = "bloqueo"
        /** Canal de la antigua barra en el Glyph (quitada): se borra si existe. */
        const val CH_LIVE = "tiempo_glyph"
    }
}

/** Vuelve a arrancar el bloqueador al encender el móvil o al actualizar Punto. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // tras reiniciar, el bloqueo del móvil vuelve a pedir problemas
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Blocker(ctx).needPhone = true
        Blocker.sync(ctx)
        Diary.schedule(ctx) // el aviso del diario se pierde al reiniciar
    }
}
