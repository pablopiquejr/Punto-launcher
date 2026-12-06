package com.tinta.launcher

import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast

/** Copia el fondo de Punto (imagen fija) al fondo del sistema: pantalla de inicio y de bloqueo. */
object SystemWallpaper {
    fun apply(ctx: Context, quiet: Boolean = false) {
        val app = ctx.applicationContext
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
                Toast.makeText(app, if (ok) "Fondo aplicado también al sistema" else "No se pudo cambiar el fondo del sistema",
                    Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun screenSize(ctx: Context): Pair<Int, Int> {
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
