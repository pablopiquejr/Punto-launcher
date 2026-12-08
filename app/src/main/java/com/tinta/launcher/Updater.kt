package com.tinta.launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualización desde GitHub: lee descargar/version.txt de la rama main del repositorio (número de
 * versión y nombre). Si es mayor que el instalado, avisa (aviso en inicio + notificación) y, al tocar,
 * descarga descargar/punto.apk y lo instala.
 * La primera vez Android pide confirmarlo; a partir de ahí (Android 12 o superior) se instala solo,
 * porque Punto pasa a ser quien instaló Punto.
 */
object Updater {
    private const val CHECK_EVERY = 60 * 60 * 1000L // cada hora como mucho
    private const val CH = "actualizaciones"
    /** Lo llama Updater (en el hilo principal) cuando cambia si hay versión nueva. */
    @Volatile var onAvailable: (() -> Unit)? = null
    @Volatile private var busy = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("tinta_update", Context.MODE_PRIVATE)

    /** "usuario/repositorio". De serie, el repositorio desde el que se compiló en GitHub. */
    fun repo(ctx: Context): String = prefs(ctx).getString("repo", null) ?: BuildConfig.UPDATE_REPO
    fun setRepo(ctx: Context, v: String) = prefs(ctx).edit().putString("repo", v.trim().trim('/')
        .removePrefix("https://").removePrefix("github.com/").removeSuffix(".git")).apply()

    fun auto(ctx: Context) = prefs(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("auto", v).apply()

    fun status(ctx: Context): String = prefs(ctx).getString("status", "") ?: ""
    private fun setStatus(ctx: Context, s: String) = prefs(ctx).edit().putString("status", s).apply()

    fun currentCode(ctx: Context): Long = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    } catch (_: Exception) { 0L }

    /** Versión nueva encontrada en GitHub (0 si no hay) y su nombre. */
    fun available(ctx: Context): Long = prefs(ctx).getLong("avail", 0L).takeIf { it > currentCode(ctx) } ?: 0L
    fun availableName(ctx: Context): String = prefs(ctx).getString("availName", "") ?: ""

    private fun base(repo: String) = "https://raw.githubusercontent.com/$repo/main/descargar/"

    /** (número, nombre) de la versión publicada en el repositorio. */
    private fun latest(repo: String): Pair<Long, String> {
        val lines = get(base(repo) + "version.txt?t=${System.currentTimeMillis() / 60000}").lines().map { it.trim() }
        val code = lines.firstOrNull()?.toLongOrNull() ?: throw RuntimeException("version.txt sin número")
        return code to (lines.getOrNull(1) ?: code.toString())
    }

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { }
    }

    /** Al volver a inicio: como mucho cada hora, mira en segundo plano si hay versión nueva y avisa. */
    fun maybeAutoCheck(ctx: Context) {
        val app = ctx.applicationContext
        val repo = repo(app)
        if (repo.isEmpty() || busy) return
        val last = prefs(app).getLong("lastCheck", 0L)
        if (System.currentTimeMillis() - last < CHECK_EVERY) return
        prefs(app).edit().putLong("lastCheck", System.currentTimeMillis()).apply()
        Thread {
            try {
                val (code, name) = latest(repo)
                found(app, code, name)
                // "Actualizar solo": si ya hay permiso, se instala sin preguntar
                if (code > currentCode(app) && auto(app) && canInstall(app)) check(app, manual = false)
            } catch (_: Exception) { }
        }.start()
    }

    /** Guarda la versión encontrada; si es nueva, notificación (una vez por versión) y aviso en inicio. */
    private fun found(app: Context, code: Long, name: String) {
        val p = prefs(app)
        p.edit().putLong("avail", code).putString("availName", name).apply()
        if (code > currentCode(app)) {
            setStatus(app, "NUEVA VERSION $name · TOCA")
            if (p.getLong("notified", 0L) != code) { p.edit().putLong("notified", code).apply(); notify(app, name) }
        }
        Handler(Looper.getMainLooper()).post { onAvailable?.invoke() }
    }

    private fun notify(app: Context, name: String) {
        try {
            val nm = app.getSystemService(android.app.NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(android.app.NotificationChannel(CH, "Actualizaciones",
                    android.app.NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(app, 7, Intent(app, MainActivity::class.java)
                .putExtra("update", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(app, CH)
                else @Suppress("DEPRECATION") android.app.Notification.Builder(app)
            nm.notify(2, b.setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(I18n.tr("Nueva versión de Punto: $name"))
                .setContentText(I18n.tr("Toca para actualizar"))
                .setContentIntent(open).setAutoCancel(true).build())
        } catch (_: Exception) { }
    }

    /** Comprueba y, si hay versión nueva, la descarga e instala. [manual] = avisar de todo con mensajes. */
    /**
     * [force]: instalar aunque sea la misma versión. Sirve para que Punto pase a estar "instalado por Punto"
     * (instalador de sesión, como una tienda) y Android deje de tratarlo como APK suelto: así permite
     * activar los ajustes restringidos (acceso a uso, mostrar encima…).
     */
    fun check(ctx: Context, manual: Boolean, force: Boolean = false, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        fun say(s: String) { if (manual) main.post { Toast.makeText(app, I18n.tr(s), Toast.LENGTH_LONG).show() } }
        val repo = repo(app)
        if (repo.isEmpty() || !repo.contains('/')) { say("Escribe primero el repositorio (usuario/repositorio)"); done?.invoke(); return }
        if (!canInstall(app)) {
            say("Permite a Punto instalar apps y vuelve a pulsar")
            if (manual) openInstallPermission(ctx)
            done?.invoke(); return
        }
        if (busy) { say("Ya estoy buscando…"); return }
        busy = true
        prefs(app).edit().putLong("lastCheck", System.currentTimeMillis()).apply()
        if (manual) say("Buscando en GitHub…")
        Thread {
            try {
                val (code, name) = latest(repo)
                found(app, code, name)
                val url = base(repo) + "punto.apk?v=$code"
                val mine = currentCode(app)
                when {
                    code < mine || (code == mine && !force) -> { setStatus(app, "AL DIA · VERSION ${BuildConfig.VERSION_NAME}"); say("Ya tienes la última versión") }
                    else -> {
                        setStatus(app, "DESCARGANDO VERSION $name")
                        say(if (code == mine) "Reinstalando Punto $name…" else "Descargando la versión $name…")
                        val apk = File(app.cacheDir, "punto-update.apk")
                        download(url, apk)
                        setStatus(app, "INSTALANDO VERSION $name")
                        install(app, apk)
                    }
                }
            } catch (e: Exception) {
                val msg = when {
                    e.message?.contains("404") == true -> "No encuentro descargar/version.txt en $repo (¿es público?)"
                    else -> "No pude actualizar: ${e.message ?: e.javaClass.simpleName}"
                }
                setStatus(app, "ERROR · ${msg.take(40).uppercase()}")
                say(msg)
            } finally {
                busy = false
                done?.let { main.post(it) }
            }
        }.start()
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Punto-launcher")
        if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
        return c
    }

    private fun get(url: String): String = open(url).inputStream.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun download(url: String, to: File) {
        // GitHub redirige el APK a otro dominio (https → https): HttpURLConnection lo sigue solo
        open(url).inputStream.use { inp -> to.outputStream().use { inp.copyTo(it) } }
    }

    private fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("punto.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val cb = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java), flags)
            s.commit(cb.intentSender)
        }
    }
}

/** Respuesta del instalador: si Android pide confirmación, se la mostramos. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> { /* Android reinicia Punto con la versión nueva */ }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error"
                ctx.getSharedPreferences("tinta_update", Context.MODE_PRIVATE).edit()
                    .putString("status", "NO SE INSTALO · ${msg.take(30).uppercase()}").apply()
                Toast.makeText(ctx, I18n.tr("No se pudo instalar la actualización: $msg"), Toast.LENGTH_LONG).show()
            }
        }
    }
}
