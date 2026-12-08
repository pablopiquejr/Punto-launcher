package com.tinta.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import kotlin.random.Random

/**
 * Creador de fondos: eliges uno o dos temas (música, espacio, mar…) y unos colores, y Punto dibuja una
 * figura original con puntos; cada "OTRA VERSION" sale distinta. También puede pasar una foto a puntos.
 * Todos se animan si el fondo animado está activado.
 */
class WallpaperMakerActivity : Activity() {
    private val cfg by lazy { Config(this) }
    private lateinit var pal: Palette
    private lateinit var box: LinearLayout
    private var scroll: ScrollView? = null

    // lo que se está creando
    private var themes = mutableListOf("musica")
    private var seed = Random.nextInt(1, 999_999)
    private var palette = "negrorojo"
    private var photo: String? = null // número de foto
    private var invert = false
    private var preview: Preview? = null

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun px(v: Float) = dp(v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // se parte del fondo actual si ya era uno creado
        val cur = cfg.wallpaper
        palette = cur.substringBefore('/')
        val pid = cur.substringAfter('/', "")
        when {
            pid.startsWith("gen-") -> {
                val body = pid.removePrefix("gen-")
                themes = body.substringBeforeLast('-').split('+').map { t -> if (Generator.animals.any { it.id == t }) "animales" else t }.distinct()
                    .filter { t -> Generator.themes.any { it.id == t } }.toMutableList()
                    .ifEmpty { mutableListOf("musica") }
                seed = body.substringAfterLast('-').toIntOrNull() ?: seed
            }
            pid.startsWith("foto-") -> {
                photo = pid.removePrefix("foto-").substringBefore('-'); invert = pid.endsWith("-i")
            }
        }
        build()
    }

    private fun currentId(): String {
        val p = photo?.let { "foto-$it" + if (invert) "-i" else "" } ?: Generator.id(themes, seed)
        return "$palette/$p"
    }

    private fun dots(size: Float, color: Int) = DotTextView(this).apply { dot = dp(size); this.color = color; accent = pal.accent }

    private fun build() {
        pal = Wallpapers.byId(cfg.wallpaper).palette
        SystemBars.apply(window, pal.isLight, pal.bg)
        scroll?.let { sv ->
            val y = sv.scrollY
            box.removeAllViews(); fill(); sv.post { sv.scrollTo(0, y) }
            return
        }
        val sv = ScrollView(this).apply { setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = false }
        scroll = sv
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sv.addView(box)
        setContentView(sv)
        sv.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val s = insets.getInsets(WindowInsets.Type.systemBars()); top = s.top; bottom = s.bottom
            } else {
                @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
            }
            box.setPadding(px(28f), px(28f) + top, px(28f), px(28f) + bottom)
            insets
        }
        fill()
    }

    private fun fill() {
        box.addView(dots(5f, pal.fg).apply { text = "< CREAR FONDO"; fitWidth = true; accentChars = setOf(0); setOnClickListener { finish() } },
            LinearLayout.LayoutParams(-1, -2))
        box.addView(DotParagraph(this).apply {
            dot = dp(1.5f); color = pal.dim; setPadding(0, px(10f), 0, px(18f))
            text = "ELIGE UNO O DOS TEMAS Y LOS COLORES. CADA VEZ QUE PULSES OTRA VERSION SALE UNA FIGURA DISTINTA. " +
                "TAMBIEN PUEDES USAR UNA FOTO TUYA."
        }, LinearLayout.LayoutParams(-1, -2))

        // vista previa animada, centrada
        val w = Wallpapers.byId(currentId())
        val pv = Preview(this, w, pal.dim)
        preview = pv
        box.addView(LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            addView(pv, LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.5f).toInt(), -2))
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(dots(1.8f, pal.dim).apply {
            text = if (photo != null) "FOTO" + (if (invert) " · INVERTIDA" else "") else Generator.nameOf(Generator.id(themes, seed))
            align = 1; setPadding(0, px(10f), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))

        button(if (photo != null) "VOLVER A TEMAS >" else "OTRA VERSION >", accent = true) {
            if (photo != null) photo = null else seed = Random.nextInt(1, 999_999)
            build()
        }

        section("TEMAS · HASTA DOS")
        chips(Generator.themes.map { it.id to it.name }, selected = { photo == null && it in themes }) { id ->
            photo = null
            if (id in themes) { if (themes.size > 1) themes.remove(id) }
            else { if (themes.size >= 2) themes.removeAt(0); themes.add(id) }
            seed = Random.nextInt(1, 999_999)
            build()
        }

        section("COLORES")
        chips(Wallpapers.palettes.map { it.id to it.name }, selected = { it == palette }) { id -> palette = id; build() }

        section("FOTO")
        button(if (photo == null) "SUBIR UNA FOTO >" else "CAMBIAR FOTO >") { pickPhoto() }
        if (photo != null) button(if (invert) "INVERTIR: SI" else "INVERTIR: NO") { invert = !invert; build() }
        box.addView(DotParagraph(this).apply {
            dot = dp(1.5f); color = pal.dim; setPadding(0, px(4f), 0, 0)
            text = "SE RECORTA A LA PANTALLA Y SE CONVIERTE EN PUNTOS: LO CLARO SE ENCIENDE. INVERTIR HACE LO CONTRARIO."
        }, LinearLayout.LayoutParams(-1, -2))

        section("ESPECIAL")
        button("JUEGO DE LA VIDA >") { startActivity(Intent(this, LifeActivity::class.java)); finish() }
        box.addView(DotParagraph(this).apply {
            dot = dp(1.5f); color = pal.dim; setPadding(0, px(4f), 0, 0)
            text = "DIBUJAS LAS CASILLAS VIVAS Y EL FONDO LAS SIMULA EN TIEMPO REAL."
        }, LinearLayout.LayoutParams(-1, -2))

        section("MOVIMIENTO")
        button(if (cfg.animate) "FONDO ANIMADO: SI" else "FONDO ANIMADO: NO") { cfg.animate = !cfg.animate; build() }

        section("EXPORTAR")
        button("GUARDAR IMAGEN >") { export(false) }
        button("GUARDAR GIF ANIMADO >") { export(true) }
        box.addView(DotParagraph(this).apply {
            dot = dp(1.5f); color = pal.dim; setPadding(0, px(4f), 0, 0)
            text = "LO GUARDA EN TU GALERIA (CARPETA PUNTO) Y TE DEJA ENVIARLO PARA USARLO EN OTRO MOVIL, TABLET U ORDENADOR. " +
                "LA IMAGEN VA A LA MEDIDA DE TU PANTALLA; EL GIF SON ${GifExport.SECONDS} SEGUNDOS EN MOVIMIENTO QUE SE REPITEN."
        }, LinearLayout.LayoutParams(-1, -2))

        box.addView(View(this), LinearLayout.LayoutParams(-1, px(24f)))
        button("USAR ESTE FONDO >", accent = true, big = true) {
            cfg.wallpaper = currentId()
            if (cfg.syncSystem) SystemWallpaper.apply(this)
            Toast.makeText(this, I18n.tr("Fondo puesto"), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun section(t: String) {
        box.addView(dots(2f, pal.accent).apply { text = t; setPadding(0, px(26f), 0, px(8f)) })
    }

    private fun button(t: String, accent: Boolean = false, big: Boolean = false, onClick: () -> Unit) {
        box.addView(dots(if (big) 3.2f else 2.6f, if (accent) pal.accent else pal.fg).apply {
            text = t; fitWidth = true; setPadding(0, px(12f), 0, px(12f)); setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** Fila de opciones que se reparte en varias líneas; la elegida en el color de acento. */
    private fun chips(items: List<Pair<String, String>>, selected: (String) -> Boolean, onPick: (String) -> Unit) {
        val avail = resources.displayMetrics.widthPixels - px(56f)
        val dot = dp(2.2f); val charW = 6 * dot; val gap = px(18f)
        var line = LinearLayout(this); var used = 0
        fun flush() { if (line.childCount > 0) box.addView(line); line = LinearLayout(this); used = 0 }
        for ((id, name) in items) {
            val w = (DotFont.normalize(name).length * charW).toInt() + gap
            if (used + w > avail) flush()
            line.addView(DotTextView(this).apply {
                this.dot = dot; color = if (selected(id)) pal.accent else pal.dim; text = name; align = 0
                setPadding(0, px(9f), gap, px(9f)); setOnClickListener { onPick(id) }
            })
            used += w
        }
        flush()
    }

    /** Pinta el fondo que estás creando a la medida de la pantalla, lo guarda en la galería y abre «Compartir». */
    private var busy = false
    private var pendingGif = false

    private fun export(gif: Boolean) {
        if (busy) { Toast.makeText(this, I18n.tr("Espera, aún lo estoy guardando"), Toast.LENGTH_SHORT).show(); return }
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingGif = gif
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 7); return
        }
        val id = currentId()
        busy = true
        Toast.makeText(this, I18n.tr(if (gif) "Creando el GIF… tarda unos segundos" else "Guardando la imagen…"), Toast.LENGTH_SHORT).show()
        Thread {
            val uri = try { if (gif) saveGif(this, id) else saveImage(this, id) } catch (_: Throwable) { null }
            runOnUiThread {
                busy = false
                if (uri == null) { Toast.makeText(this, I18n.tr("No he podido guardarlo"), Toast.LENGTH_LONG).show(); return@runOnUiThread }
                Toast.makeText(this, I18n.tr("Guardado en la galería, carpeta Punto"), Toast.LENGTH_LONG).show()
                val send = Intent(Intent.ACTION_SEND).setType(if (gif) "image/gif" else "image/png").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try { startActivity(Intent.createChooser(send, "Enviar fondo")) } catch (_: Exception) { }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        @Suppress("DEPRECATION") super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) export(pendingGif)
    }

    companion object {
        private fun screen(ctx: Context): Pair<Int, Int> {
            val dm = ctx.resources.displayMetrics
            return SystemWallpaper.screenSize(ctx).let { (a, b) ->
                if (a > 0 && b > 0) a to b else minOf(dm.widthPixels, dm.heightPixels) to maxOf(dm.widthPixels, dm.heightPixels) }
        }

        private fun fileName(id: String, ext: String) = "punto_" + id.replace('/', '_').replace('+', '_') + "." + ext

        /** PNG del fondo [id] con los mismos puntos que en la pantalla de inicio, en Imágenes/Punto. */
        fun saveImage(ctx: Context, id: String): android.net.Uri? {
            val (w, h) = screen(ctx)
            val bmp = WallpaperDrawable(Wallpapers.byId(id), MainActivity.GRID_DP * ctx.resources.displayMetrics.density).render(w, h, 0f)
            return save(ctx, fileName(id, "png"), "image/png") { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }

        /** GIF animado del fondo [id] (mismos puntos que en el móvil, a media resolución para que pese poco). */
        fun saveGif(ctx: Context, id: String): android.net.Uri? {
            val (sw, sh) = screen(ctx)
            val w = minOf(540, sw); val h = (w.toLong() * sh / sw).toInt()
            val bytes = GifExport.render(ctx, id, w, h)
            return save(ctx, fileName(id, "gif"), "image/gif") { it.write(bytes) }
        }

        private fun save(ctx: Context, name: String, mime: String, write: (java.io.OutputStream) -> Unit): android.net.Uri? {
            val cr = ctx.contentResolver
            val values = android.content.ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Punto")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                } else {
                    val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "Punto")
                    dir.mkdirs()
                    @Suppress("DEPRECATION") put(MediaStore.Images.Media.DATA, java.io.File(dir, name).absolutePath)
                }
            }
            val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            try {
                cr.openOutputStream(uri)?.use { write(it) } ?: throw java.io.IOException()
            } catch (e: Exception) { cr.delete(uri, null, null); throw e }
            if (Build.VERSION.SDK_INT >= 29) cr.update(uri, android.content.ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return uri
        }
    }

    private fun pickPhoto() {
        val i = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        @Suppress("DEPRECATION")
        try { startActivityForResult(i, 5) } catch (_: Exception) {
            Toast.makeText(this, I18n.tr("No encuentro un selector de fotos"), Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 5 || resultCode != RESULT_OK) return
        Toast.makeText(this, I18n.tr("Pasando la foto a puntos…"), Toast.LENGTH_SHORT).show()
        Thread {
            val n = try { Generator.importPhoto(this, uri) } catch (e: Exception) { null }
            runOnUiThread {
                if (n == null) Toast.makeText(this, I18n.tr("No he podido leer esa foto"), Toast.LENGTH_LONG).show()
                else { photo = n; invert = Wallpapers.palettes.firstOrNull { it.id == palette }?.isLight == true; build() }
            }
        }.start()
    }

    /** Vista previa con proporción de móvil que se anima sola. */
    private class Preview(ctx: Context, private val w: Wallpaper, edge: Int) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val start = System.nanoTime()
        // mismos puntos que en la pantalla de inicio, a escala del ancho de la vista previa
        private var drawable: WallpaperDrawable? = null
        override fun onSizeChanged(nw: Int, nh: Int, ow: Int, oh: Int) {
            drawable = WallpaperDrawable(w, WallpaperDrawable.previewPitch(context, nw), cache = false)
        }
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = edge; alpha = 90 }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val dm = resources.displayMetrics
            setMeasuredDimension(w, (w * maxOf(dm.heightPixels, dm.widthPixels).toFloat() / minOf(dm.heightPixels, dm.widthPixels)).toInt())
        }

        override fun onDraw(c: Canvas) {
            val drawable = drawable ?: return
            drawable.time = (System.nanoTime() - start) / 1e9f
            drawable.setBounds(0, 0, width, height)
            drawable.draw(c)
            c.drawRect(d / 2, d / 2, width - d / 2, height - d / 2, frame)
            postInvalidateDelayed(50) // unos 20 fotogramas por segundo bastan para la vista previa
        }
    }
}
