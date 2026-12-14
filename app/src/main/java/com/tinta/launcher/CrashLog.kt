package com.tinta.launcher

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/** Guarda cualquier cierre inesperado para poder verlo y enviarlo (no hace falta ADB). */
class PuntoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Generator.dir = filesDir
        I18n.init(this)
        try { Diary.schedule(this) } catch (_: Exception) { }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { CrashLog.save(this, e) } catch (_: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }
}

object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "cierre.txt")
    fun pending(ctx: Context) = file(ctx).exists()
    fun read(ctx: Context) = try { file(ctx).readText() } catch (_: Exception) { "" }
    fun clear(ctx: Context) { file(ctx).delete() }
    fun save(ctx: Context, e: Throwable) {
        val v = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
        file(ctx).writeText("Punto $v · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n\n" +
            android.util.Log.getStackTraceString(e))
    }
}

/** Pantalla sencilla (sin nada de Punto que pueda volver a fallar) que muestra el error. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = CrashLog.read(this)
        val d = resources.displayMetrics.density
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding((20 * d).toInt(), (48 * d).toInt(), (20 * d).toInt(), (32 * d).toInt())
        }
        col.addView(TextView(this).apply {
            setTextColor(Color.rgb(215, 25, 33)); textSize = 18f
            this.text = "Punto se cerró por un error.\nCópialo y pégalo en el chat para arreglarlo."
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (16 * d).toInt(), 0, (16 * d).toInt()) }
        row.addView(Button(this).apply {
            this.text = "Copiar error"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Error de Punto", text))
                android.widget.Toast.makeText(this@CrashActivity, I18n.tr("Copiado"), android.widget.Toast.LENGTH_SHORT).show()
            }
        })
        row.addView(Button(this).apply {
            this.text = "Volver a abrir Punto"
            setOnClickListener {
                CrashLog.clear(this@CrashActivity)
                startActivity(Intent(this@CrashActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
        })
        col.addView(row)
        val sv = ScrollView(this)
        sv.addView(TextView(this).apply {
            this.text = text; setTextColor(Color.rgb(220, 220, 220)); textSize = 11f
            typeface = Typeface.MONOSPACE; setTextIsSelectable(true)
        })
        col.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(col)
    }
}
