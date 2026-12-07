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
 * - Cada [intervalMin] minutos seguidos en una app → 3 problemas para seguir.
 * - Al pasar el límite diario ([limitMin]) las apps quedan bloqueadas hasta mañana; solo se puede
 *   cambiar el límite desde los ajustes de Punto, resolviendo 5 problemas.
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
    /** Tiempo restante en el Glyph (Live Update con barra de progreso). Se activa tocando la notificación. */
    var glyph: Boolean
        get() = p.getBoolean("glyph", false)
        set(v) = p.edit().putBoolean("glyph", v).apply()
    /**
     * Bloqueo del móvil: tras apagar la pantalla, la primera app que abras pide problemas sencillos
     * (operaciones de dos cifras o mate en 1). Punto, el teléfono y los ajustes siguen siempre libres
     * para poder llamar en una emergencia.
     */
    var phoneLock: Boolean
        get() = p.getBoolean("phone", false)
        set(v) = p.edit().putBoolean("phone", v).putBoolean("needPhone", false).apply()
    var needPhone: Boolean
        get() = p.getBoolean("needPhone", false)
        set(v) = p.edit().putBoolean("needPhone", v).apply()
    /** Uso libre al día antes de que empiece el bloqueo del móvil (0 = desde el primer minuto). */
    var phoneFreeMin: Int
        get() = p.getInt("phoneFree", 120)
        set(v) = p.edit().putInt("phoneFree", v).apply()
    /** Tiempo de hoy con la pantalla encendida y desbloqueada (cualquier app, también Punto). */
    val phoneUsedMs: Long
        get() = if (p.getString("pday", "") == today()) p.getLong("pused", 0L) else 0L
    fun addPhoneUsage(ms: Long) {
        val d = today()
        val base = if (p.getString("pday", "") == d) p.getLong("pused", 0L) else 0L
        p.edit().putString("pday", d).putLong("pused", base + ms).apply()
    }
    /** ¿Ya se gastó el uso libre de hoy? A partir de ahí, cada vez que se enciende la pantalla pide problemas. */
    val phoneOverFree get() = phoneUsedMs >= phoneFreeMin * 60_000L
    fun phoneGate(pkg: String) = phoneLock && phoneOverFree && needPhone && !alwaysFree(pkg) && pkg !in exempt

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

    fun addUsage(pkg: String, ms: Long, now: Long) {
        val d = today()
        val e = p.edit()
        val base = if (p.getString("day", "") == d) p.getLong("used", 0L) else 0L
        val used = base + ms
        e.putString("day", d).putLong("used", used)
        if (used >= limitMin * 60_000L) e.putString("exceededDay", d)
        e.putLong("s_$pkg", session(pkg) + ms).putLong("seen_$pkg", now)
        e.apply()
        if (appLimits.containsKey(pkg)) addAppUsage(pkg, ms)
    }

    /** ¿Tiene que estar el servicio en marcha? */
    val active get() = enabled || phoneLock

    // ---- sesión por app ----
    fun session(pkg: String) = p.getLong("s_$pkg", 0L)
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
        if (pkg in ALWAYS_FREE) return true
        val dialer = try { app.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage } catch (_: Exception) { null }
        if (pkg == dialer) return true
        val ime = Settings.Secure.getString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        return ime != null && ComponentName.unflattenFromString(ime)?.packageName == pkg
    }

    fun controlled(pkg: String) = enabled && pkg !in exempt && !alwaysFree(pkg)

    companion object {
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
            if (b.phoneGate(pkg)) { sync(ctx); ChallengeActivity.phone(ctx, pkg, key); return true }
            if (b.appLimitReached(pkg)) { sync(ctx); ChallengeActivity.appLimit(ctx, pkg); return true }
            if (!b.controlled(pkg)) return false
            sync(ctx)
            return when {
                b.limitReached -> { ChallengeActivity.limit(ctx); true }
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
    private var lastNotified = -1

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
        override fun onReceive(c: Context, i: Intent) { if (b.phoneLock) b.needPhone = true }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!b.active) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == ACTION_GLYPH) {
            // tocar la notificación enciende/apaga la barra de tiempo en el Glyph
            b.glyph = !b.glyph
            lastNotified = -1
            updateNotification()
        }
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
        // uso total del móvil (para el bloqueo del móvil): cuenta todo, también Punto
        if (b.phoneLock) {
            val wasOver = b.phoneOverFree
            b.addPhoneUsage(dt)
            // justo al acabarse el tiempo libre, la app que esté abierta también pide problemas
            if (!wasOver && b.phoneOverFree) b.needPhone = true
        }
        val pkg = fg ?: return
        // Punto, teléfono y ajustes nunca se bloquean (hay que poder llamar en una emergencia)
        if (b.alwaysFree(pkg)) { updateNotification(); return }
        if (b.phoneGate(pkg)) { launch { ChallengeActivity.phone(this, pkg, null) }; return }
        if (!b.enabled) return
        // temporizador especial de esta app
        if (b.appLimitReached(pkg)) { launch { ChallengeActivity.appLimit(this, pkg) }; return }
        if (!b.controlled(pkg)) {
            if (b.appLimit(pkg) != null) {
                b.addAppUsage(pkg, dt)
                if (b.appLimitReached(pkg)) launch { ChallengeActivity.appLimit(this, pkg) }
            }
            updateNotification(); return
        }

        // tras más de 5 min fuera, la sesión empieza de cero (salvo que haya un reto pendiente)
        if (!b.isLocked(pkg) && now - b.lastSeen(pkg) > 5 * 60_000L + 5000) b.resetSession(pkg, now)

        when {
            b.limitReached -> launch { ChallengeActivity.limit(this) }
            b.isLocked(pkg) -> launch { ChallengeActivity.unlock(this, pkg, null) }
            else -> {
                b.addUsage(pkg, dt, now)
                if (b.limitReached) launch { ChallengeActivity.limit(this) }
                else if (b.appLimitReached(pkg)) launch { ChallengeActivity.appLimit(this, pkg) }
                else if (b.session(pkg) >= b.intervalMin * 60_000L) {
                    b.lock(pkg)
                    launch { ChallengeActivity.unlock(this, pkg, null) }
                }
            }
        }
        updateNotification()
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
        val ev = usm.queryEvents(lastQuery, now) ?: return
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
        val n = notification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun notification(): Notification {
        // tocar la notificación = encender/apagar el tiempo restante en el Glyph
        val pi = PendingIntent.getService(this, 0, Intent(this, BlockerService::class.java).setAction(ACTION_GLYPH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val used = b.usedMin.coerceAtMost(b.limitMin)
        val left = (b.limitMin - b.usedMin).coerceAtLeast(0)
        if (b.glyph) {
            ensureLiveChannel()
            @Suppress("DEPRECATION")
            val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_LIVE) else Notification.Builder(this)
            nb.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(if (left > 0) "Quedan $left min de uso" else "Tiempo de hoy agotado")
                .setContentText("Hoy $used de ${b.limitMin} min · toca para quitarlo del Glyph")
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(pi).setShowWhen(false)
                .setCategory(Notification.CATEGORY_PROGRESS)
            if (Build.VERSION.SDK_INT >= 36) {
                // Live Update de Android 16: Nothing OS lo muestra como Glyph Progress (la barra se llena con el uso)
                nb.setStyle(Notification.ProgressStyle()
                    .setStyledByProgress(true)
                    .setProgressSegments(listOf(Notification.ProgressStyle.Segment(b.limitMin.coerceAtLeast(1))))
                    .setProgress(used))
                nb.setShortCriticalText(if (left > 0) "$left min" else "0 min")
                nb.extras.putBoolean("android.requestPromotedOngoing", true)
            } else {
                nb.setProgress(b.limitMin.coerceAtLeast(1), used, false)
            }
            return nb.build()
        }
        @Suppress("DEPRECATION")
        val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        return nb.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Hoy ${b.usedMin} de ${b.limitMin} min · quedan $left")
            .setContentText("Toca para ver el tiempo restante en el Glyph")
            .setOngoing(true).setContentIntent(pi).setShowWhen(false)
            .build()
    }

    /** Canal propio: el de siempre es de importancia mínima, y Android no promociona esos a Live Update. */
    private fun ensureLiveChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH_LIVE) != null) return
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Tiempo restante (Glyph)", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
        })
    }

    private fun updateNotification() {
        if (b.usedMin == lastNotified) return
        lastNotified = b.usedMin
        try { getSystemService(NotificationManager::class.java).notify(1, notification()) } catch (_: Exception) { }
    }

    companion object {
        const val CH = "bloqueo"
        const val CH_LIVE = "tiempo_glyph"
        const val ACTION_GLYPH = "com.tinta.launcher.GLYPH"
    }
}

/** Vuelve a arrancar el bloqueador al encender el móvil o al actualizar Punto. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        // tras reiniciar, el bloqueo del móvil vuelve a pedir problemas
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Blocker(ctx).let { if (it.phoneLock) it.needPhone = true }
        Blocker.sync(ctx)
    }
}
