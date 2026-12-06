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
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualización desde GitHub: lee la última "release" del repositorio, y si trae un número de versión
 * mayor que el instalado, descarga el APK y lo instala.
 * La primera vez Android pide confirmarlo; a partir de ahí (Android 12 o superior) se instala solo,
 * porque Punto pasa a ser quien instaló Punto.
 */
object Updater {
    private const val CHECK_EVERY = 3 * 60 * 60 * 1000L // cada 3 horas como mucho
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

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { }
    }

    /** Al volver a inicio: si toca, comprobar en segundo plano sin molestar. */
    fun maybeAutoCheck(ctx: Context) {
        val app = ctx.applicationContext
        if (!auto(app) || repo(app).isEmpty() || !canInstall(app)) return
        val last = prefs(app).getLong("lastCheck", 0L)
        if (System.currentTimeMillis() - last < CHECK_EVERY) return
        check(app, manual = false)
    }

    /** Comprueba y, si hay versión nueva, la descarga e instala. [manual] = avisar de todo con mensajes. */
    fun check(ctx: Context, manual: Boolean, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        fun say(s: String) { if (manual) main.post { Toast.makeText(app, s, Toast.LENGTH_LONG).show() } }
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
                val rel = JSONObject(get("https://api.github.com/repos/$repo/releases/latest"))
                val tag = rel.optString("tag_name")
                val code = Regex("(\\d+)$").find(tag)?.value?.toLongOrNull() ?: 0L
                val assets = rel.optJSONArray("assets")
                var url: String? = null
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { url = a.optString("browser_download_url"); break }
                }
                val mine = currentCode(app)
                when {
                    url == null -> { setStatus(app, "SIN APK EN GITHUB"); say("La última versión de GitHub no trae APK") }
                    code <= mine -> { setStatus(app, "AL DIA · VERSION $mine"); say("Ya tienes la última versión") }
                    else -> {
                        setStatus(app, "DESCARGANDO VERSION $code")
                        say("Descargando la versión $code…")
                        val apk = File(app.cacheDir, "punto-update.apk")
                        download(url, apk)
                        setStatus(app, "INSTALANDO VERSION $code")
                        install(app, apk)
                    }
                }
            } catch (e: Exception) {
                val msg = when {
                    e.message?.contains("404") == true -> "No encuentro versiones en $repo (¿es público y tiene releases?)"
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
        c.setRequestProperty("Accept", "application/vnd.github+json")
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
                Toast.makeText(ctx, "No se pudo instalar la actualización: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
