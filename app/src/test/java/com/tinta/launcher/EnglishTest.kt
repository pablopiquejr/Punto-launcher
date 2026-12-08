package com.tinta.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import org.robolectric.annotation.Config as RoboConfig

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RoboConfig(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class EnglishTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val dir = File("build/screens/en").apply { mkdirs() }

    private fun english() {
        ctx.getSharedPreferences("tinta", 0).edit().clear().putString("lang", "en").putBoolean("nohint", true)
            .putBoolean("anim", false).commit()
        I18n.init(ctx)
    }

    @Test fun traduceFrasesConHuecosYTrozos() {
        english()
        assertEquals("ANIMATED WALLPAPER: YES", I18n.tr("FONDO ANIMADO: SI"))
        assertEquals("BREAK EVERY 15 MIN", I18n.tr("PAUSA CADA 15 MIN"))
        assertEquals("All apps: 5 min of 60 min · 55 min left", I18n.tr("Todas: 5 min de 60 min · quedan 55 min"))
        assertEquals("< SETTINGS", I18n.tr("< AJUSTES"))
        assertEquals("THEMES OR PHOTO >", I18n.tr("TEMAS O FOTO >"))
        assertEquals("Rename YouTube", I18n.tr("Renombrar YouTube"))
        assertEquals("MUSIC + SPACE", I18n.tr("MUSICA + ESPACIO"))
        assertEquals("YouTube", I18n.tr("YouTube"))
        assertEquals("USE AS WALLPAPER >", I18n.tr("USAR DE FONDO >"))
        assertEquals("1 H · ALL APPS COMBINED", I18n.tr("1 H · SUMA DE TODAS"))
        assertEquals("YouTube (free)", I18n.tr("YouTube (libre)"))
        assertEquals("+ GLIDER", I18n.tr("+ PLANEADOR"))
        ctx.getSharedPreferences("tinta", 0).edit().putString("lang", "es").commit()
        assertEquals("en español no se toca", "FONDO ANIMADO: SI", I18n.tr("FONDO ANIMADO: SI"))
    }

    private fun save(act: Activity, name: String) {
        val v = act.window.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(1233, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2673, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1233, 2673)
        val bmp = Bitmap.createBitmap(1233, 2673, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun <T : Activity> shot(cls: Class<T>, name: String, intent: android.content.Intent? = null, before: (T) -> Unit = {}) {
        val ctrl = if (intent != null) Robolectric.buildActivity(cls, intent) else Robolectric.buildActivity(cls)
        val act = ctrl.setup().get()
        before(act)
        save(act, name)
        ctrl.pause().stop().destroy()
    }

    /** Recorre las pantallas en inglés y apunta lo que se queda en español (build/screens/en/sin_traducir.txt). */
    @Test fun pantallasEnIngles() {
        english()
        val miss = sortedSetOf<String>()
        I18n.missing = miss
        try {
            shot(MainActivity::class.java, "inicio")
            for (page in listOf(null, "PANTALLA", "BUSCADOR", "TECLADO", "GESTOS", "ACTUALIZACIONES", "EMERGENCIA")) {
                shot(SettingsActivity::class.java, "ajustes_${page ?: "inicio"}") { a ->
                    SettingsActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.set(a, page)
                    SettingsActivity::class.java.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a)
                }
            }
            shot(BlockerSettingsActivity::class.java, "bienestar")
            shot(WallpaperMakerActivity::class.java, "crear_fondo")
            shot(WallpaperActivity::class.java, "fondos")
            shot(LifeActivity::class.java, "vida")
            ChallengeActivity.randomForTests = kotlin.random.Random(3)
            shot(ChallengeActivity::class.java, "reto", android.content.Intent(ctx, ChallengeActivity::class.java)
                .putExtra(ChallengeActivity.MODE, ChallengeActivity.LIMIT))
            ChallengeActivity.randomForTests = null
        } finally { I18n.missing = null }
        File(dir, "sin_traducir.txt").writeText(miss.joinToString("\n"))
    }
}
