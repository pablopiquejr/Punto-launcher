package com.tinta.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.ScrollView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class DiaryTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun clean() { File(ctx.filesDir, "diario.txt").delete() }
    @After fun after() { File(ctx.filesDir, "diario.txt").delete() }

    @Test fun guardaYLeeConSaltosYTabuladores() {
        val d = LocalDate.of(2026, 3, 4)
        Diary.save(ctx, DiaryEntry(d, 4, "Comer con\tmi abuela\nen casa", "dormir \\ antes", "correr 5 km"))
        val e = Diary.get(ctx, d)!!
        assertEquals("Comer con\tmi abuela\nen casa", e.grateful)
        assertEquals("dormir \\ antes", e.improve)
        assertEquals(4, e.mood)
        // volver a guardar el mismo día lo sustituye
        Diary.save(ctx, e.copy(mood = 5))
        assertEquals(1, Diary.all(ctx).size)
        assertEquals(5, Diary.get(ctx, d)!!.mood)
    }

    @Test fun resumenDeLaSemana() {
        val mon = LocalDate.of(2026, 3, 2) // lunes
        listOf(5, 2, 4).forEachIndexed { i, m -> Diary.save(ctx, DiaryEntry(mon.plusDays(i.toLong()), m, if (i != 1) "algo $i" else "", "", "meta")) }
        Diary.save(ctx, DiaryEntry(mon.minusDays(1), 1, "fuera", "", "")) // domingo anterior: otra semana
        val s = Diary.summary(ctx, Diary.Span.WEEK, mon.plusDays(3))
        assertEquals(mon, s.from); assertEquals(mon.plusDays(6), s.to)
        assertEquals(3, s.days)
        assertEquals(11f / 3, s.average, 0.01f)
        assertEquals(2, s.goodDays)
        assertEquals(mon, s.best!!.date)
        assertEquals(2, s.grateful.size)
        assertEquals(7, s.bars().size)
        val y = Diary.summary(ctx, Diary.Span.YEAR, mon)
        assertEquals(12, y.bars().size)
        assertEquals(4, y.days)
    }

    @Test fun elDomingoAvisaDelResumen() {
        val sun = LocalDate.of(2026, 3, 8)
        val (t1, _) = Diary.reminderText(ctx, sun)!!
        assertEquals("¿Qué tal ha ido hoy?", t1)
        Diary.save(ctx, DiaryEntry(sun, 4, "sol", "", ""))
        val (t2, _) = Diary.reminderText(ctx, sun)!!
        assertTrue(t2, t2.contains("tu semana"))
        // un martes ya apuntado no molesta
        Diary.save(ctx, DiaryEntry(sun.plusDays(2), 3, "", "", ""))
        assertNull(Diary.reminderText(ctx, sun.plusDays(2)))
        // fin de año gana a fin de mes
        Diary.save(ctx, DiaryEntry(LocalDate.of(2026, 12, 31), 3, "", "", ""))
        assertTrue(Diary.reminderText(ctx, LocalDate.of(2026, 12, 31))!!.first.contains("tu año"))
    }

    @Test fun apareceEnLaListaDeApps() {
        assertTrue(Apps.shown(ctx, android.content.ComponentName(ctx, DiaryActivity::class.java)))
        assertFalse(Apps.shown(ctx, android.content.ComponentName(ctx, MainActivity::class.java)))
        assertTrue(Apps.shown(ctx, android.content.ComponentName("com.whatsapp", "com.whatsapp.Main")))
    }

    @Test fun pantallaDelDiario() {
        val today = LocalDate.now()
        val good = listOf("Comida con mis padres", "Terminé el proyecto", "Paseo al sol", "Llamada con Laura", "Buen entreno", "", "Cena con amigos")
        for (i in 1..20) Diary.save(ctx, DiaryEntry(today.minusDays(i.toLong()), listOf(4, 3, 5, 2, 4, 3, 5)[i % 7],
            good[i % 7], if (i % 3 == 0) "Acostarme antes" else "", if (i % 4 == 0) "Leer 20 páginas" else ""))
        val ctrl = Robolectric.buildActivity(DiaryActivity::class.java).setup()
        val act = ctrl.get()
        val sv = act.window.decorView.let { find(it) }!!
        val child = sv.getChildAt(0)
        val W = 1233
        child.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        child.layout(0, 0, W, child.measuredHeight)
        val bmp = Bitmap.createBitmap(W, child.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(0xFF000000.toInt()); child.draw(c)
        val dir = File(if (I18n.en) "build/screens/en" else "build/screens").apply { mkdirs() }
        File(dir, "60_diario.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ctrl.pause().stop().destroy()
    }

    private fun find(v: View): ScrollView? = when (v) {
        is ScrollView -> v
        is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
        else -> null
    }
}
