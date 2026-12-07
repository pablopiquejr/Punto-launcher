package com.tinta.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView

/** Selector de fondos: una sección por tonalidad, con miniaturas de todos los patrones. */
class WallpaperActivity : Activity() {

    private val cfg by lazy { Config(this) }

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun px(v: Float) = dp(v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pal = Wallpapers.byId(cfg.wallpaper).palette
        SystemBars.apply(window, pal.isLight, pal.bg)

        val scroll = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(box)
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val s = insets.getInsets(WindowInsets.Type.systemBars()); top = s.top; bottom = s.bottom
            } else {
                @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
            }
            box.setPadding(px(20f), px(28f) + top, px(20f), px(28f) + bottom)
            insets
        }

        box.addView(DotTextView(this).apply {
            dot = dp(5f); color = pal.fg; accent = pal.accent; accentChars = setOf(0)
            text = "< FONDOS"
            setPadding(px(8f), 0, 0, px(8f))
            setOnClickListener { finish() }
        })
        box.addView(DotTextView(this).apply {
            dot = dp(3f); color = pal.accent
            text = "CREAR FONDO NUEVO >"
            setPadding(px(8f), px(14f), 0, px(14f))
            setOnClickListener { startActivity(android.content.Intent(this@WallpaperActivity, WallpaperMakerActivity::class.java)); finish() }
        })
        box.addView(DotTextView(this).apply {
            dot = dp(3f); color = pal.accent
            text = "JUEGO DE LA VIDA >"
            setPadding(px(8f), px(4f), 0, px(14f))
            setOnClickListener { startActivity(android.content.Intent(this@WallpaperActivity, LifeActivity::class.java)); finish() }
        })
        box.addView(DotTextView(this).apply {
            dot = dp(1.8f); color = pal.dim
            text = "${Wallpapers.all.size} FONDOS · ${Wallpapers.palettes.size} TONOS"
            setPadding(px(8f), 0, 0, px(8f))
        })

        val perRow = 3
        for (p in Wallpapers.palettes) {
            box.addView(DotTextView(this).apply {
                dot = dp(2.2f); color = pal.fg; accent = pal.accent
                text = p.name
                setPadding(px(8f), px(28f), 0, px(10f))
            })
            Wallpapers.patterns.chunked(perRow).forEach { chunk ->
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (i in 0 until perRow) {
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(px(6f), px(6f), px(6f), px(6f))
                    }
                    chunk.getOrNull(i)?.let { pat ->
                        val w = Wallpaper(p, pat)
                        val thumb = Thumb(this, w, selected = w.id == cfg.wallpaper, accent = pal.accent, edge = pal.dim)
                        thumb.setOnClickListener {
                            cfg.wallpaper = w.id
                            if (cfg.syncSystem) SystemWallpaper.apply(this)
                            finish()
                        }
                        cell.addView(thumb, LinearLayout.LayoutParams(-1, -2))
                        cell.addView(DotTextView(this).apply {
                            dot = dp(1.5f); color = pal.dim; text = pat.name
                            setPadding(0, px(6f), 0, 0)
                        })
                    }
                    line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
                }
                box.addView(line)
            }
        }
    }

    /** Miniatura con proporción de móvil; marco de acento si es el fondo actual. */
    private class Thumb(ctx: Context, private val w: Wallpaper, private val selected: Boolean, accent: Int, edge: Int) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        // mismos puntos que en la pantalla de inicio, a escala del ancho de la miniatura
        private var drawable: WallpaperDrawable? = null
        override fun onSizeChanged(nw: Int, nh: Int, ow: Int, oh: Int) {
            drawable = WallpaperDrawable(w, WallpaperDrawable.previewPitch(context, nw), cache = false)
        }
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = if (selected) 3f * d else 1f * d
            color = if (selected) accent else edge
            alpha = if (selected) 255 else 70
        }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val dm = resources.displayMetrics // proporción de la pantalla: mismas filas de puntos que en inicio
            setMeasuredDimension(w, (w * maxOf(dm.heightPixels, dm.widthPixels).toFloat() / minOf(dm.heightPixels, dm.widthPixels)).toInt())
        }

        override fun onDraw(c: Canvas) {
            val drawable = drawable ?: return
            drawable.setBounds(0, 0, width, height)
            drawable.draw(c)
            val h = frame.strokeWidth / 2
            c.drawRect(h, h, width - h, height - h, frame)
        }
    }
}
