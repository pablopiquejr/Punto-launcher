package com.tinta.launcher

import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast

/**
 * Copia el fondo de Punto al fondo del sistema (pantalla de bloqueo y detrás de las apps).
 * Con el fondo animado encendido usa [PuntoWallpaperService], que se mueve igual que en Punto: Android pide
 * confirmarlo una vez y desde entonces cada fondo nuevo se ve al momento sin preguntar. Si no, imagen fija.
 */
object SystemWallpaper {
    private fun live(ctx: Context) = android.content.ComponentName(ctx, PuntoWallpaperService::class.java)

    /** El fondo animado de Punto ya es el fondo del sistema. */
    fun isLive(ctx: Context): Boolean = try {
        WallpaperManager.getInstance(ctx).wallpaperInfo?.component == live(ctx)
    } catch (_: Exception) { false }

    fun apply(ctx: Context, quiet: Boolean = false) {
        val app = ctx.applicationContext
        if (isLive(app)) {
            // el servicio ya escucha el cambio de fondo; si se apagó la animación, se queda quieto él solo
            if (!quiet) Toast.makeText(app, I18n.tr("Fondo puesto también en el sistema"), Toast.LENGTH_SHORT).show()
            return
        }
        if (Config(app).animate && ctx is android.app.Activity) {
            val i = android.content.Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, live(app))
            try {
                ctx.startActivity(i)
                Toast.makeText(app, I18n.tr("Pulsa «Establecer fondo» (inicio y bloqueo) para tenerlo animado"), Toast.LENGTH_LONG).show()
                return
            } catch (_: Exception) { } // sin selector de fondos animados: imagen fija
        }
        val wall = Wallpapers.byId(Config(app).wallpaper)
        val (w, h) = screenSize(app)
        val pitch = MainActivity.GRID_DP * app.resources.displayMetrics.density
        Thread {
            val ok = try {
                val bmp = WallpaperDrawable(wall, pitch).render(w, h, 0f)
                WallpaperManager.getInstance(app).setBitmap(bmp, null, true,
                    WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                true
            } catch (_: Exception) { false }
            if (!quiet || !ok) Handler(Looper.getMainLooper()).post {
                Toast.makeText(app, I18n.tr(if (ok) "Fondo aplicado también al sistema" else "No se pudo cambiar el fondo del sistema"),
                    Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    fun screenSize(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }
}
