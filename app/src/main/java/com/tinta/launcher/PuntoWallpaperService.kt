package com.tinta.launcher

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder

/**
 * Fondo animado del sistema: el mismo fondo de Punto (de serie, creado, foto o juego de la vida) moviéndose
 * en la pantalla de bloqueo y detrás de las demás apps. Solo pinta mientras se ve, a unos 15 fotogramas
 * por segundo, y se queda quieto si el fondo animado está apagado en Punto.
 */
class PuntoWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = DotEngine()

    private inner class DotEngine : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {
        private val handler = Handler(Looper.getMainLooper())
        private val cfg by lazy { Config(this@PuntoWallpaperService) }
        private val start = SystemClock.elapsedRealtime()
        private var drawable: WallpaperDrawable? = null
        private var wallId = ""
        private var animate = true
        private var visible = false
        private var w = 0; private var h = 0
        private val tick = Runnable { frame() }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            Generator.dir = filesDir
            cfg.prefs.registerOnSharedPreferenceChangeListener(this)
        }

        override fun onDestroy() {
            handler.removeCallbacks(tick)
            cfg.prefs.unregisterOnSharedPreferenceChangeListener(this)
            super.onDestroy()
        }

        /** Cambias el fondo o la animación en Punto: aquí se ve al momento. */
        override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
            if (key != null && key != "wall" && key != "anim") return
            drawable = null
            if (visible) { handler.removeCallbacks(tick); frame() }
        }

        override fun onVisibilityChanged(v: Boolean) {
            visible = v
            handler.removeCallbacks(tick)
            if (v) frame()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            w = width; h = height; drawable = null
            handler.removeCallbacks(tick); frame()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            visible = false
            handler.removeCallbacks(tick)
            super.onSurfaceDestroyed(holder)
        }

        private fun frame() {
            if (w <= 0 || h <= 0) return
            if (drawable == null || wallId != cfg.wallpaper) {
                wallId = cfg.wallpaper; animate = cfg.animate
                drawable = WallpaperDrawable(Wallpapers.byId(wallId), MainActivity.GRID_DP * resources.displayMetrics.density,
                    animated = animate)
            }
            val d = drawable ?: return
            val holder = surfaceHolder
            val c = try { holder.lockCanvas() } catch (_: Exception) { null } ?: return
            try {
                d.time = (SystemClock.elapsedRealtime() - start) / 1000f
                d.setBounds(0, 0, w, h)
                d.draw(c)
            } finally {
                try { holder.unlockCanvasAndPost(c) } catch (_: Exception) { }
            }
            if (visible && animate) handler.postDelayed(tick, 66)
        }
    }
}
