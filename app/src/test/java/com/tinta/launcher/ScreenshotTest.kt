package com.tinta.launcher

import android.app.Activity
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Genera capturas PNG en build/screens/ (no es una prueba funcional). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    private val pkgs = mapOf("Teléfono" to "com.google.android.dialer", "Mensajes" to "com.google.android.apps.messaging",
        "Cámara" to "com.nothing.camera", "Spotify" to "com.spotify.music", "WhatsApp" to "com.whatsapp",
        "Mapas" to "com.google.android.apps.maps", "Calendario" to "com.google.android.calendar", "Gmail" to "com.google.android.gm",
        "Ajustes" to "com.android.settings", "Fotos" to "com.google.android.apps.photos", "Reloj" to "com.google.android.deskclock",
        "Chrome" to "com.android.chrome", "Notas" to "com.google.android.keep", "Wallapop" to "com.wallapop",
        "Telegram" to "org.telegram.messenger", "YouTube Music" to "com.google.android.apps.youtube.music",
        "YouTube" to "com.google.android.youtube", "Deezer" to "deezer.android.app", "Netflix" to "com.netflix.mediaclient",
        "Instagram" to "com.instagram.android", "Clash Royale" to "com.supercell.clashroyale", "Candy Crush Saga" to "com.king.candycrushsaga",
        "Uber" to "com.ubercab", "BBVA" to "com.bbva.bbvacontigo", "Strava" to "com.strava", "Amazon" to "com.amazon.mShop.android.shopping",
        "Shazam" to "com.shazam.android", "Nothing Weather" to "com.nothing.weather", "Claude" to "com.anthropic.claude",
        "Pocket Casts" to "au.com.shiftyjelly.pocketcasts", "Glovo" to "com.glovo")
    private val fake = pkgs.map { (l, p) -> App(l, ComponentName(p, "$p.Main")) }
    private val W = 1233; private val H = 2673
    private val dir = File("build/screens").apply { mkdirs() }

    private fun prefs(wall: String, align: Int = 0, count: Int = 5, pins: List<String> = listOf("Teléfono", "Mensajes", "Cámara", "Spotify", "Mapas"),
                      weatherCode: Int = -1) {
        Apps.sourceForTests = { fake }
        AppIndex.kindForTests = mapOf("com.supercell.clashroyale" to Kind.GAMES, "com.king.candycrushsaga" to Kind.GAMES,
            "com.spotify.music" to Kind.MUSIC, "com.google.android.apps.youtube.music" to Kind.MUSIC, "com.netflix.mediaclient" to Kind.VIDEO)
        RuntimeEnvironment.getApplication().getSharedPreferences("tinta", 0).edit().clear()
            .putString("wall", wall).putInt("align", align).putInt("count", count).putBoolean("nohint", true).putBoolean("anim", false)
            .putBoolean("weather", weatherCode >= 0).putInt("wxCode", weatherCode).putInt("wxTemp", 18)
            .putBoolean("wxDay", true).putLong("wxTime", System.currentTimeMillis())
            .putString("swipeL", fake[4].key)
            .putString("favs", pins.map { p -> fake.first { it.label == p }.key }.joinToString("\n")).commit()
    }

    private fun save(act: Activity, name: String) {
        val v = act.window.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, W, H)
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp)); v.draw(Canvas(bmp)) // 2ª pasada: el fondo ya sabe qué bombillas ocupa cada capa
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun <T : Activity> shot(cls: Class<T>, name: String, before: (T) -> Unit = {}) {
        val ctrl = Robolectric.buildActivity(cls)
        val act = ctrl.setup().get()
        before(act)
        save(act, name)
        ctrl.pause().stop().destroy()
    }

    private fun findEdit(v: View): android.widget.EditText? = when (v) {
        is android.widget.EditText -> v
        is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findEdit(v.getChildAt(it)) }
        else -> null
    }

    @Test fun a10_mascota_disposiciones() {
        GlyphView.hourForTests = 12
        for ((al, n) in listOf(0 to "izq", 1 to "centro", 2 to "der")) for (wx in listOf(0, -1)) {
            prefs("negro/rejilla", align = al, weatherCode = wx)
            RuntimeEnvironment.getApplication().getSharedPreferences("tinta", 0).edit().putInt("glyphToy", 10).commit()
            shot(MainActivity::class.java, "40_mascota_${n}${if (wx < 0) "_sin_tiempo" else ""}") { act ->
                val inp = MainActivity::class.java.getDeclaredField("input").apply { isAccessible = true }.get(act) as View
                inp.isFocusable = false; inp.clearFocus()
                MainActivity::class.java.getDeclaredMethod("render").apply { isAccessible = true }.invoke(act)
            }
        }
        GlyphView.hourForTests = null
    }
    @Test fun a_inicio() { prefs("negro/rejilla"); shot(MainActivity::class.java, "01_negro_rejilla") }
    @Test fun a2_actualizacion() {
        prefs("negro/rejilla")
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("tinta_update", 0).edit()
            .putLong("avail", 9999).putString("availName", "7.12").putLong("lastCheck", System.currentTimeMillis()).commit()
        shot(MainActivity::class.java, "27_aviso_actualizacion")
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("tinta_update", 0).edit().clear().commit()
    }
    @Test fun a3_nombres_y_etiquetas() {
        prefs("negro/rejilla")
        val ctx = RuntimeEnvironment.getApplication()
        val bbva = fake.first { it.label == "BBVA" }.key
        Config(ctx).names = mapOf(bbva to "Mi banco")
        Config(ctx).tags = mapOf(bbva to "dinero, nómina")
        val apps = Apps.load(ctx)
        val a = apps.first { it.key == bbva }
        org.junit.Assert.assertEquals("Mi banco", a.label)
        org.junit.Assert.assertNotNull(AppIndex.score(ctx, a, "nomina"))   // por etiqueta (sin tilde)
        org.junit.Assert.assertNotNull(AppIndex.score(ctx, a, "bbva"))     // por nombre original
        org.junit.Assert.assertNotNull(AppIndex.score(ctx, a, "mi ban"))   // por nombre nuevo
        shot(MainActivity::class.java, "28_etiqueta") { findEdit(it.window.decorView)!!.setText("dinero") }
    }
    @Test fun a4_creados() {
        // muestrario de fondos creados: cada tema con dos semillas, más una mezcla
        val ids = Generator.themes.flatMap { th -> listOf(1, 2).map { Generator.id(listOf(th.id), it * 101) } } +
            Generator.id(listOf("musica", "espacio"), 7) + Generator.id(listOf("mar", "amor"), 8) +
            Generator.id(listOf("montana", "ciudad"), 9) + Generator.id(listOf("videojuegos", "espacio"), 10) +
            Generator.id(listOf("naturaleza", "informatica"), 11) + Generator.id(listOf("informatica", "videojuegos"), 12)
        val tw = 300; val th = 650; val gap = 10; val perRow = 6
        val rowsN = (ids.size + perRow - 1) / perRow
        val out = Bitmap.createBitmap(perRow * (tw + gap) + gap, rowsN * (th + gap) + gap, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(0xFF444444.toInt())
        ids.forEachIndexed { i, id ->
            val d = WallpaperDrawable(Wallpapers.byId("negrorojo/$id"), tw / 30f, cache = false)
            d.time = 3f
            val x = gap + (i % perRow) * (tw + gap); val y = gap + (i / perRow) * (th + gap)
            d.setBounds(x, y, x + tw, y + th); d.draw(c)
        }
        File(dir, "29_fondos_creados.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        prefs("negrorojo/" + Generator.id(listOf("musica"), 3))
        shot(WallpaperMakerActivity::class.java, "30_crear_fondo")
    }
    @Test fun a4b_temas_nuevos() {
        val ids = Generator.animals.map { Generator.id(listOf(it.id), 13) } +
            Generator.id(listOf("animales", "montana"), 4) + Generator.id(listOf("animales", "naturaleza"), 6) + Generator.id(listOf("animales", "mar"), 3) +
            (1..12).map { k -> Generator.id(listOf("videojuegos"), k * 17) } +
            Generator.id(listOf("montana", "ciudad"), 9) + Generator.id(listOf("videojuegos", "espacio"), 10) +
            Generator.id(listOf("naturaleza", "informatica"), 11) + Generator.id(listOf("informatica", "videojuegos"), 12) +
            Generator.id(listOf("mar", "amor"), 8) + Generator.id(listOf("musica", "geometrico"), 5)
        val tw = 300; val th = 650; val gap = 10; val perRow = 6
        val rowsN = (ids.size + perRow - 1) / perRow
        val out = Bitmap.createBitmap(perRow * (tw + gap) + gap, rowsN * (th + gap) + gap, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(0xFF444444.toInt())
        ids.forEachIndexed { i, id ->
            val d = WallpaperDrawable(Wallpapers.byId("negro/$id"), tw / 30f, cache = false)
            d.time = 5f
            val x = gap + (i % perRow) * (tw + gap); val y = gap + (i / perRow) * (th + gap)
            d.setBounds(x, y, x + tw, y + th); d.draw(c)
        }
        File(dir, "35_temas_nuevos.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun a5_hueco_mas() {
        prefs("negro/rejilla", pins = listOf("Teléfono", "Mensajes", "Cámara"))
        shot(MainActivity::class.java, "31_hueco_mas") {
            val e = findEdit(it.window.decorView)!!
            e.isFocusable = false; e.isFocusableInTouchMode = false; e.clearFocus()
            MainActivity::class.java.getDeclaredMethod("reset").apply { isAccessible = true }.invoke(it)
            MainActivity::class.java.getDeclaredMethod("render").apply { isAccessible = true }.invoke(it)
        }
    }
    @Test fun a8_juguetes() {
        // todos los juguetes de la matriz: en reposo y tras tocar (con el reloj avanzado hasta el resultado)
        val ctx = RuntimeEnvironment.getApplication()
        val n = Glyph.toys.size
        val cw = 300; val ch = 330
        val out = Bitmap.createBitmap(cw * n, ch * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(0xFF000000.toInt())
        for (i in 0 until n) for (k in 0 until 2) {
            val v = GlyphView(ctx).apply { toy = i; align = 1 }
            if (k == 1) { v.tap(); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(3500)) }
            v.measure(View.MeasureSpec.makeMeasureSpec(cw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, cw, ch)
            c.save(); c.translate((i * cw).toFloat(), (k * ch).toFloat()); v.draw(c); c.restore()
        }
        File(dir, "34_juguetes.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun a9_mascotas() {
        val ctx = RuntimeEnvironment.getApplication()
        val n = Glyph.pets.size
        val cw = 300; val ch = 330
        val out = Bitmap.createBitmap(cw * n, ch * 3, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(0xFF000000.toInt())
        for (i in 0 until n) for (k in 0 until 3) {
            GlyphView.hourForTests = if (k == 2) 2 else 12
            val v = GlyphView(ctx).apply { toy = 10; pet = i; align = 1 }
            if (k == 1) { v.tap(); org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(220)) }
            v.measure(View.MeasureSpec.makeMeasureSpec(cw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, cw, ch)
            c.save(); c.translate((i * cw).toFloat(), (k * ch).toFloat()); v.draw(c); c.restore()
        }
        File(dir, "36_mascotas.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun a9b_emociones() {
        val ctx = RuntimeEnvironment.getApplication()
        GlyphView.hourForTests = 12
        val cw = 300; val ch = 330
        val moods = 11
        val out = Bitmap.createBitmap(cw * moods, ch * 6, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(0xFF000000.toInt())
        for (p in 0 until 6) for (k in 0 until moods) {
            val v = GlyphView(ctx).apply { toy = 10; pet = p; align = 1; soundMode = 0 }
            val f = GlyphView::class.java.getDeclaredField("petMood").apply { isAccessible = true }
            when (k) {
                0 -> {}
                7 -> v.greet()
                8 -> GlyphView.hourForTests = 2
                9, 10 -> GlyphView.hourForTests = if (k == 10) 13 else 17
                else -> { v.tap(); f.setInt(v, k) }
            }
            if (k >= 8) { // inactiva un buen rato
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(if (k == 9) 905 else 61))
                val now = android.os.SystemClock.uptimeMillis()
                // que caiga en la ventana de la emoción
                val period = if (k == 9) 30_000L else 45_000L
                org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(period - now % period + 500))
            } else org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(300))
            v.measure(View.MeasureSpec.makeMeasureSpec(cw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, cw, ch)
            c.save(); c.translate((k * cw).toFloat(), (p * ch).toFloat()); v.draw(c); c.restore()
            GlyphView.hourForTests = 12
        }
        File(dir, "39_emociones.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // los sonidos tienen contenido
        for (p in 0 until 6) check(PetSound.rms(PetSound.synth(p)) > 1000) { "sonido $p vacío" }
        // y se guardan como wav para escucharlos
        for (p in 0 until 6) {
            val pcm = PetSound.synth(p)
            val bb = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bb.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(22050).putInt(44100).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
            pcm.forEach { bb.putShort(it) }
            File(dir, "sonido_${Glyph.pets[p].lowercase()}.wav").writeBytes(bb.array())
        }
    }
    @Test fun b2_vida() {
        // planeador: a las 4 generaciones está igual pero movido una casilla en diagonal
        val w = 10; val h = 10
        val cells = BooleanArray(w * h)
        for ((x, y) in Life.figures[0].second) cells[(y + 1) * w + x + 1] = true
        val sim = Life.Sim(Life.Seed(w, h, cells))
        repeat(4) { sim.step() }
        for ((x, y) in Life.figures[0].second) check(sim.alive(x + 2, y + 2)) { "planeador mal en $x,$y" }
        check((0 until w * h).count { sim.alive(it % w, it / w) } == 5)
        // un punto solo muere; al rato vuelve a empezar desde el dibujo
        val one = BooleanArray(w * h).also { it[55] = true }
        val s2 = Life.Sim(Life.Seed(w, h, one))
        s2.step(); check(!s2.alive(5, 5))
        repeat(20) { s2.step() }
        // tras reiniciar vuelve a tener la casilla (o ya ha muerto otra vez): solo se comprueba que no explota
        // editor y fondo en inicio
        val n = Life.save(RuntimeEnvironment.getApplication(), Life.Seed(w, h, cells))
        prefs("negro/vida-$n")
        shot(LifeActivity::class.java, "37_vida_editor") { a ->
            val b = LifeActivity::class.java.getDeclaredField("board").apply { isAccessible = true }.get(a)
            b.javaClass.getMethod("stamp", List::class.java).invoke(b, Life.figures[2].second)
            b.javaClass.getMethod("stamp", List::class.java).invoke(b, Life.figures[3].second)
        }
        shot(MainActivity::class.java, "38_vida_inicio")
    }
    @Test fun a6_letra_grande() {
        prefs("negro/rejilla")
        RuntimeEnvironment.getApplication().getSharedPreferences("tinta", 0).edit().putFloat("tscale", 1.3f).commit()
        shot(MainActivity::class.java, "32_letra_grande") {
            val e = findEdit(it.window.decorView)!!
            e.isFocusable = false; e.isFocusableInTouchMode = false; e.clearFocus()
            MainActivity::class.java.getDeclaredMethod("reset").apply { isAccessible = true }.invoke(it)
            MainActivity::class.java.getDeclaredMethod("render").apply { isAccessible = true }.invoke(it)
        }
    }
    @Test fun a7_cursor() {
        prefs("negro/rejilla")
        shot(MainActivity::class.java, "33_cursor") {
            val m = MainActivity::class.java.getDeclaredField("query").apply { isAccessible = true }
            (m.get(it) as DotTextView).cursorOn = true
        }
    }
    @Test fun b_busqueda() {
        prefs("negro/rejilla")
        shot(MainActivity::class.java, "02_busqueda") { findEdit(it.window.decorView)!!.setText("ma") }
    }
    @Test fun c_sol() { prefs("negrorojo/sol", align = 1, count = 4); shot(MainActivity::class.java, "03_negrorojo_sol_centro") }
    @Test fun d_planeta() { prefs("grafitorojo/planeta", align = 2); shot(MainActivity::class.java, "04_grafitorojo_planeta_derecha") }
    @Test fun e_lluvia() { prefs("carbon/lluvia", count = 3); shot(MainActivity::class.java, "05_carbon_lluvia") }
    @Test fun f_dunas() { prefs("nieblarojo/dunas"); shot(MainActivity::class.java, "06_nieblarojo_dunas") }
    @Test fun g_luna() { prefs("acero/luna", align = 1); shot(MainActivity::class.java, "07_acero_luna") }
    @Test fun h_ondas() { prefs("blancorojo/orbe"); shot(MainActivity::class.java, "08_blancorojo_orbe") }
    @Test fun i_ajustes() { prefs("negro/rejilla"); shot(SettingsActivity::class.java, "09_ajustes") }
    @Test fun j_fondos() { prefs("negro/rejilla"); shot(WallpaperActivity::class.java, "10_selector_fondos") }

    /** Muestrario de todos los fondos. */
    @Test fun k_muestrario() {
        val tw = 120; val th = 260; val gap = 8
        val pats = Wallpapers.patterns.size
        val out = Bitmap.createBitmap(pats * (tw + gap) + gap, Wallpapers.palettes.size * (th + gap) + gap, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(0xFF555555.toInt())
        Wallpapers.palettes.forEachIndexed { pi, p ->
            Wallpapers.patterns.forEachIndexed { ti, t ->
                val d = WallpaperDrawable(Wallpaper(p, t), 4.2f, cache = false)
                val x = gap + ti * (tw + gap); val y = gap + pi * (th + gap)
                d.setBounds(x, y, x + tw, y + th); d.draw(c)
            }
        }
        File(dir, "00_muestrario.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun l_tiempo() { prefs("negro/rejilla", weatherCode = 0); shot(MainActivity::class.java, "11_tiempo_sol") }
    @Test fun m2_tiempo_nubes() { prefs("negro/rejilla", weatherCode = 2); shot(MainActivity::class.java, "12b_tiempo_nubes") {
        MainActivity::class.java.getDeclaredMethod("reset").apply { isAccessible = true }.invoke(it)
        MainActivity::class.java.getDeclaredMethod("render").apply { isAccessible = true }.invoke(it)
    } }
    @Test fun m_tiempo_lluvia() { prefs("grafitorojo/liso", align = 2, weatherCode = 63); shot(MainActivity::class.java, "12_tiempo_lluvia") }

    private fun keyboardShot(name: String, wall: String, sym: Boolean, page: Int = -1, popupOn: String? = null) {
        prefs(wall)
        val kv = KeyboardView(RuntimeEnvironment.getApplication())
        kv.symbols = sym
        if (name == "13_teclado") { kv.strip = true; kv.mic = true; kv.setSlots(arrayOf("\"qe\"", "que", "quien"), 1) }
        if (name == "13b_teclado_voz") { kv.strip = true; kv.mic = true; kv.voice(1, "HABLA AHORA"); kv.voiceLevel = 0.8f }
        if (page >= 0) KeyboardView::class.java.getDeclaredMethod("setPage", Int::class.java).apply { isAccessible = true }.invoke(kv, page)
        kv.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        kv.layout(0, 0, W, kv.measuredHeight)
        if (popupOn != null) {
            val rows = KeyboardView::class.java.getDeclaredField("rows").apply { isAccessible = true }.get(kv) as List<*>
            val key = rows.flatMap { it as List<*> }.first { k -> k!!.javaClass.getDeclaredField("label").apply { isAccessible = true }.get(k) == popupOn }
            KeyboardView::class.java.declaredMethods.first { it.name == "openPopup" }.apply { isAccessible = true }.invoke(kv, key)
            KeyboardView::class.java.getDeclaredField("popupSel").apply { isAccessible = true }.setInt(kv, 1)
        }
        val bmp = Bitmap.createBitmap(W, kv.measuredHeight, Bitmap.Config.ARGB_8888)
        kv.draw(Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun n_teclado() { keyboardShot("13_teclado", "negro/rejilla", false) }
    @Test fun n2_teclado_voz() { keyboardShot("13b_teclado_voz", "negro/rejilla", false) }
    @Test fun o_teclado_sim() { keyboardShot("14_teclado_simbolos", "negro/rejilla", true) }
    @Test fun p2_teclado_mas() { keyboardShot("15b_teclado_simbolos2", "negro/rejilla", false, page = 2) }
    @Test fun p4_teclado_emojis() { keyboardShot("15d_teclado_emojis", "negro/rejilla", false, page = 3) }
    @Test fun p3_teclado_tildes() { keyboardShot("15c_teclado_tildes", "negro/rejilla", false, popupOn = "E") }
    @Test fun p_teclado_claro() { keyboardShot("15_teclado_claro", "blanco/rejilla", false) }

    /** Fotogramas de la animación de varios fondos y de los iconos del tiempo. */
    @Test fun q_animacion() {
        val anim = File(dir, "anim").apply { mkdirs() }
        val walls = listOf("negrorojo/sol", "negro/ondas", "grafito/lluvia", "negro/planeta", "blancorojo/anillos", "negro/pulso")
            .map { WallpaperDrawable(Wallpapers.byId(it), 14f, cache = false) }
        val skies = listOf(Sky.SUN, Sky.MOON, Sky.PARTLY, Sky.CLOUD, Sky.RAIN, Sky.STORM, Sky.SNOW, Sky.FOG)
        val ctx = RuntimeEnvironment.getApplication()
        val wv = skies.map { s -> WeatherView(ctx).apply { sky = s; temp = 18; align = 1 } }
        val tw = 300; val th = 650
        for (f in 0 until 36) {
            val t = f / 12f * 1.5f // 3 s de animación a cámara algo rápida
            val bmp = Bitmap.createBitmap(walls.size * (tw + 10), th, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp); c.drawColor(0xFF444444.toInt())
            walls.forEachIndexed { i, d -> d.time = t; d.setBounds(i * (tw + 10), 0, i * (tw + 10) + tw, th); d.draw(c) }
            File(anim, "w_%02d.png".format(f)).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

            val cw = 420; val ch = 520
            val b2 = Bitmap.createBitmap(skies.size / 2 * cw, 2 * ch, Bitmap.Config.ARGB_8888)
            val c2 = Canvas(b2); c2.drawColor(0xFF000000.toInt())
            wv.forEachIndexed { i, v ->
                v.time = t
                v.measure(View.MeasureSpec.makeMeasureSpec(cw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.EXACTLY))
                v.layout(0, 0, cw, ch)
                c2.save(); c2.translate(((i % 4) * cw).toFloat(), ((i / 4) * ch).toFloat() + 20f); v.draw(c2); c2.restore()
            }
            File(anim, "s_%02d.png".format(f)).outputStream().use { b2.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun r_busqueda_concepto() {
        prefs("negro/rejilla")
        val ctx = RuntimeEnvironment.getApplication()
        val apps = Apps.load(ctx)
        val out = StringBuilder()
        for (q in listOf("music", "música", "muisc", "spotfy", "whatsap", "juegos", "games", "fotos", "chat", "banco", "correr",
                "comida", "series", "taxi", "podcast", "tiempo", "ia", "yt", "comprar")) {
            val r = apps.mapNotNull { a -> AppIndex.score(ctx, a, q)?.let { a.label to it } }.sortedBy { it.second }
            out.append("$q -> ${r.joinToString { "${it.first}(${it.second})" }}\n")
        }
        File(dir, "busqueda.txt").writeText(out.toString())
    }
    @Test fun s_buscador_tipo() {
        prefs("negro/rejilla")
        RuntimeEnvironment.getApplication().getSharedPreferences("tinta", 0).edit().putInt("sort", 2).commit()
        shot(MainActivity::class.java, "16_buscador_tipo") {
            // abierto con el botón ">" → aparece el filtro de orden
            MainActivity::class.java.getDeclaredField("viaButton").apply { isAccessible = true }.setBoolean(it, true)
            findEdit(it.window.decorView)!!.requestFocus()
            MainActivity::class.java.getDeclaredMethod("render").apply { isAccessible = true }.invoke(it)
        }
    }
    @Test fun t_buscador_music() {
        prefs("negro/rejilla")
        shot(MainActivity::class.java, "17_buscar_music") { findEdit(it.window.decorView)!!.apply { requestFocus(); setText("music") } }
    }

    // ---------- Bloqueo ----------
    private fun block(kind: Int, usedMin: Int = 23, exempt: Set<String> = setOf("com.google.android.apps.maps", "com.spotify.music")) {
        RuntimeEnvironment.getApplication().getSharedPreferences("tinta_block", 0).edit().clear()
            .putBoolean("on", true).putInt("kind", kind).putStringSet("exempt", exempt)
            .putString("day", java.time.LocalDate.now().toString()).putLong("used", usedMin * 60_000L).commit()
    }

    private fun challenge(name: String, intent: android.content.Intent, seed: Int, after: (ChallengeActivity) -> Unit = {}) {
        ChallengeActivity.randomForTests = kotlin.random.Random(seed)
        val ctrl = Robolectric.buildActivity(ChallengeActivity::class.java, intent)
        val act = ctrl.setup().get()
        after(act)
        save(act, name)
        ctrl.pause().stop().destroy()
        ChallengeActivity.randomForTests = null
    }

    private fun unlockIntent() = android.content.Intent(RuntimeEnvironment.getApplication(), ChallengeActivity::class.java)
        .putExtra(ChallengeActivity.MODE, ChallengeActivity.UNLOCK).putExtra(ChallengeActivity.PKG, "com.instagram.android")

    private fun find(v: View, cls: Class<*>): View? = when {
        cls.isInstance(v) -> v
        v is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it), cls) }
        else -> null
    }

    @Test fun u_reto_mates() {
        prefs("negro/rejilla"); block(1)
        challenge("18_reto_mates", unlockIntent(), 3)
    }
    @Test fun v_reto_ajedrez() {
        prefs("negro/rejilla"); block(2)
        challenge("19_reto_ajedrez", unlockIntent(), 5) { a ->
            // simulamos un problema ya resuelto y que se ha pedido la pista
            val f = ChallengeActivity::class.java.getDeclaredField("solved").apply { isAccessible = true }
            f.setInt(a, 1)
            (find(a.window.decorView, ProgressDots::class.java) as ProgressDots).done = 1
            ChallengeActivity::class.java.getDeclaredMethod("hint").apply { isAccessible = true }.invoke(a)
        }
    }
    @Test fun v2_reto_ajedrez_segunda() {
        prefs("negro/rejilla"); block(2)
        challenge("19b_reto_ajedrez_jugada2", unlockIntent(), 5) { a ->
            val p = ChallengeActivity::class.java.getDeclaredField("problem").apply { isAccessible = true }.get(a) as Problem.Chess
            ChallengeActivity::class.java.getDeclaredMethod("checkChess", ChessEngine.Move::class.java)
                .apply { isAccessible = true }.invoke(a, p.solution)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        }
    }
    @Test fun v3_reto_ajedrez_otra_jugada() {
        // una jugada que no es la calculada: se juega, responde el rival y se comprueba si aún hay mate
        prefs("negro/rejilla"); block(2)
        challenge("19c_reto_ajedrez_otra_jugada", unlockIntent(), 5) { a ->
            val p = ChallengeActivity::class.java.getDeclaredField("problem").apply { isAccessible = true }.get(a) as Problem.Chess
            val other = ChessEngine.legal(p.board, true).first { it != p.solution && !ChessEngine.givesMate(p.board, it) }
            ChallengeActivity::class.java.getDeclaredMethod("checkChess", ChessEngine.Move::class.java)
                .apply { isAccessible = true }.invoke(a, other)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        }
    }
    @Test fun w_reto_claro() {
        prefs("blancorojo/rejilla"); block(2)
        challenge("20_reto_ajedrez_claro", unlockIntent(), 9)
    }
    @Test fun x_limite() {
        prefs("negro/rejilla"); block(0, usedMin = 61)
        challenge("21_limite_diario", android.content.Intent(RuntimeEnvironment.getApplication(), ChallengeActivity::class.java)
            .putExtra(ChallengeActivity.MODE, ChallengeActivity.LIMIT), 1)
    }
    @Test fun y_confirmar() {
        prefs("grafitorojo/liso"); block(1)
        challenge("22_confirmar_cambio", ChallengeActivity.confirmIntent(RuntimeEnvironment.getApplication(), 5, "SUBIR EL LIMITE A 90 MIN"), 21)
    }
    @Test fun z_ajustes_bloqueo() {
        prefs("negro/rejilla"); block(0)
        shot(BlockerSettingsActivity::class.java, "23_ajustes_bloqueo")
    }

    @Test fun z2_bloqueo_movil() {
        prefs("negro/rejilla"); block(1)
        challenge("41_bloqueo_movil", android.content.Intent(RuntimeEnvironment.getApplication(), ChallengeActivity::class.java)
            .putExtra(ChallengeActivity.MODE, ChallengeActivity.PHONE).putExtra(ChallengeActivity.PKG, "com.instagram.android"), 5)
        block(2)
        challenge("41b_bloqueo_movil_mate1", android.content.Intent(RuntimeEnvironment.getApplication(), ChallengeActivity::class.java)
            .putExtra(ChallengeActivity.MODE, ChallengeActivity.PHONE).putExtra(ChallengeActivity.PKG, "com.instagram.android"), 6)
    }
    @Test fun z3_especiales() {
        prefs("negro/rejilla"); block(0)
        val b = Blocker(RuntimeEnvironment.getApplication())
        b.appLimits = mapOf("com.google.android.youtube" to 60, "com.instagram.android" to 5)
        shot(BlockerSettingsActivity::class.java, "42_ajustes_bloqueo2") { a ->
            a.window.decorView.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
            ((a.window.decorView as android.view.ViewGroup).getChildAt(0)) // nada: captura arriba
            val sv = findScroll(a.window.decorView); sv?.scrollTo(0, 1600)
        }
        shot(BlockerSettingsActivity::class.java, "43_bloqueos_especiales") { a ->
            BlockerSettingsActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.set(a, "ESPECIALES")
            BlockerSettingsActivity::class.java.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a)
        }
        challenge("44_limite_app", android.content.Intent(RuntimeEnvironment.getApplication(), ChallengeActivity::class.java)
            .putExtra(ChallengeActivity.MODE, ChallengeActivity.APP_LIMIT).putExtra(ChallengeActivity.PKG, "com.instagram.android"), 1)
        shot(SettingsActivity::class.java, "45_ajustes_menu")
        shot(SettingsActivity::class.java, "46_ajustes_pantalla") { a ->
            SettingsActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.set(a, "PANTALLA")
            SettingsActivity::class.java.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a)
        }
    }
    private fun findScroll(v: View): android.widget.ScrollView? = when (v) {
        is android.widget.ScrollView -> v
        is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findScroll(v.getChildAt(it)) }
        else -> null
    }

    @Test fun zz_piezas() {
        prefs("negro/rejilla")
        val ctx = RuntimeEnvironment.getApplication()
        val pal = Wallpapers.byId("negro/rejilla").palette
        val b = CharArray(64) { '.' }
        "KQRBNP".forEachIndexed { i, c -> b[48 + i] = c; b[32 + i] = c.lowercaseChar() }
        val v = ChessView(ctx, pal, b) {}
        v.measure(View.MeasureSpec.makeMeasureSpec(1065, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1065, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1065, 1065)
        val bmp = Bitmap.createBitmap(1065, 1065, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(pal.bg); v.draw(c)
        File(dir, "24_piezas.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun zz_una_coincidencia() {
        prefs("negro/rejilla")
        shot(MainActivity::class.java, "25_una_coincidencia") { findEdit(it.window.decorView)!!.apply { requestFocus(); setText("whats") } }
    }

    private fun swipeUp(a: Activity, fromY: Float, toY: Float) {
        val t = android.os.SystemClock.uptimeMillis()
        val x = 600f
        a.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, 0, x, fromY, 0))
        for (i in 1..5) a.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + i * 10, 2, x, fromY + (toY - fromY) * i / 5f, 0))
        a.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 60, 1, x, toY, 0))
    }
    @Test fun zz_deslizar_arriba() {
        prefs("negro/rejilla")
        val ctrl = Robolectric.buildActivity(MainActivity::class.java)
        val a = ctrl.setup().get()
        save(a, "x"); // fuerza tamaño real
        // en Robolectric el campo oculto arranca con el foco: lo quitamos, como en un móvil
        MainActivity::class.java.getDeclaredMethod("reset").apply { isAccessible = true }.invoke(a)
        swipeUp(a, 2673f - 30f, 1800f) // desde el borde: no debe abrir
        org.junit.Assert.assertFalse(findEdit(a.window.decorView)!!.hasFocus())
        swipeUp(a, 1600f, 700f) // desde el centro: abre el buscador
        org.junit.Assert.assertTrue(findEdit(a.window.decorView)!!.hasFocus())
        save(a, "26_deslizar_arriba")
        ctrl.pause().stop().destroy()
    }

    @Test fun zz_scroll_en_buscador_no_cierra() {
        prefs("negro/rejilla")
        val ctrl = Robolectric.buildActivity(MainActivity::class.java)
        val a = ctrl.setup().get()
        save(a, "x")
        MainActivity::class.java.getDeclaredMethod("reset").apply { isAccessible = true }.invoke(a)
        swipeUp(a, 1600f, 700f) // abre el buscador (lista de apps)
        val edit = findEdit(a.window.decorView)!!
        org.junit.Assert.assertTrue(edit.hasFocus())
        a.keyboardOpenForTest = true // deslizar hacia abajo oculta el teclado → sin texto, se cerraba el buscador
        val sv = MainActivity::class.java.getDeclaredField("scroll").apply { isAccessible = true }.get(a) as android.widget.ScrollView
        sv.measure(View.MeasureSpec.makeMeasureSpec(sv.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(sv.height, View.MeasureSpec.EXACTLY))
        org.junit.Assert.assertTrue("la lista debe poder desplazarse", sv.canScrollVertically(1))
        sv.scrollTo(0, 400)
        swipeUp(a, 900f, 1900f) // dedo hacia abajo con la lista a media altura: es scroll
        org.junit.Assert.assertTrue("deslizar hacia abajo dentro de la lista no cierra", edit.hasFocus())
        swipeUp(a, 1900f, 900f) // y hacia arriba tampoco
        org.junit.Assert.assertTrue(edit.hasFocus())
        sv.scrollTo(0, 0)
        swipeUp(a, 900f, 1900f) // ya arriba del todo: ahora sí cierra
        org.junit.Assert.assertFalse(edit.hasFocus())
        ctrl.pause().stop().destroy()
    }

    @Test fun a9_vida_elegir_figura() {
        prefs("negro/rejilla")
        val ctrl = Robolectric.buildActivity(LifeActivity::class.java).setup()
        val a = ctrl.get()
        val cls = LifeActivity::class.java
        val btn = cls.getDeclaredField("figBtn").apply { isAccessible = true }.get(a) as DotTextView
        org.junit.Assert.assertEquals("+ PLANEADOR", btn.text.toString())
        // elegir la última de la lista (como si se tocara en el desplegable)
        val last = Life.figures.size - 1
        cls.getDeclaredField("figIdx").apply { isAccessible = true }.setInt(a, last)
        btn.text = "+ " + Life.figures[last].first
        val board = cls.getDeclaredField("board").apply { isAccessible = true }.get(a)
        val cells = board.javaClass.getDeclaredField("cells").apply { isAccessible = true }.get(board) as BooleanArray
        // "+" saca la figura para colocarla; volver a pulsar la deja. Dos veces = dos copias que no se tocan
        btn.performClick(); org.junit.Assert.assertEquals("PONER AQUÍ", btn.text.toString()); btn.performClick()
        btn.performClick(); btn.performClick()
        val n = Life.figures[last].second.size
        org.junit.Assert.assertEquals("sin solaparse", n * 2, cells.count { it })
        org.junit.Assert.assertEquals("+ PENTADECATLON", btn.text.toString())
        // arrastrar y soltar: la figura queda donde sueltas el dedo
        val bv = board as View
        val cols = board.javaClass.getDeclaredField("cols").apply { isAccessible = true }.getInt(board)
        val pitch = board.javaClass.getDeclaredField("pitch").apply { isAccessible = true }.getFloat(board)
        val offX = board.javaClass.getDeclaredField("offX").apply { isAccessible = true }.getFloat(board)
        val offY = board.javaClass.getDeclaredField("offY").apply { isAccessible = true }.getFloat(board)
        java.util.Arrays.fill(cells, false)
        fun touch(act: Int, c: Int, r: Int) {
            val ev = android.view.MotionEvent.obtain(0, 0, act, offX + c * pitch, offY + r * pitch, 0)
            bv.dispatchTouchEvent(ev); ev.recycle()
        }
        val glider = Life.figures[0].second
        cls.getDeclaredField("figIdx").apply { isAccessible = true }.setInt(a, 0)
        btn.performClick()
        touch(0, 5, 10); touch(2, 8, 12)
        save(a, "37c_vida_colocando")
        touch(1, 9, 14) // dedo abajo, mueve, suelta en (9,14)
        // el centro de la figura de 3×3 queda bajo el dedo: esquina en (8,13)
        for ((x, y) in glider) org.junit.Assert.assertTrue("planeador en su sitio", cells[(13 + y) * cols + 8 + x])
        // soltar otra justo encima: se aparta al hueco libre más cercano, sin tocar la primera
        btn.performClick(); touch(0, 9, 14); touch(1, 9, 14)
        org.junit.Assert.assertEquals(glider.size * 2, cells.count { it })
        save(a, "37b_vida_figura")
        ctrl.pause().stop().destroy()
    }
}
