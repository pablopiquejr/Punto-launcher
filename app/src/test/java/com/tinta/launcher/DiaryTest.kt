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

    @Before fun clean() {
        File(ctx.filesDir, "diario.txt").delete()
        // que la pantalla no intente bajar el modelo de verdad durante las pruebas
        ctx.getSharedPreferences("tinta_diario", 0).edit().putBoolean("autoModelTried", true).apply()
    }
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
        // a medias: sigue pidiendo lo que falta y recuerda el resumen
        Diary.save(ctx, DiaryEntry(sun, 4, "sol", "", ""))
        val r = Diary.reminder(ctx, sun, sun)!!
        assertTrue(r.ongoing)
        assertTrue(r.body, r.body.contains("Te falta: algo a mejorar, algo que quieres conseguir") && r.body.contains("tu semana"))
        // completo: el resumen, que ya se puede quitar
        Diary.save(ctx, DiaryEntry(sun, 4, "sol", "dormir", "leer"))
        val r2 = Diary.reminder(ctx, sun, sun)!!
        assertFalse(r2.ongoing)
        assertTrue(r2.title, r2.title.contains("tu semana"))
        // un martes completo no molesta
        Diary.save(ctx, DiaryEntry(sun.plusDays(2), 3, "Un buen libro", "Comer mejor", "Correr"))
        assertNull(Diary.reminderText(ctx, sun.plusDays(2)))
        // fin de año gana a fin de mes
        Diary.save(ctx, DiaryEntry(LocalDate.of(2026, 12, 31), 3, "Familia", "a", "b"))
        assertTrue(Diary.reminderText(ctx, LocalDate.of(2026, 12, 31))!!.first.contains("tu año"))
    }

    @Test fun laNotificacionSigueHastaCompletarYAvisaPorLaMananaDelDiaAnterior() {
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val sh = org.robolectric.Shadows.shadowOf(nm)
        val today = LocalDate.now(); val yest = today.minusDays(1)
        Diary.evening(ctx)
        val n = sh.allNotifications.single()
        assertTrue((n.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0)
        assertNotNull(n.deleteIntent)
        assertEquals(today, Diary.pending(ctx))
        // guardar a medias no la quita
        Diary.save(ctx, DiaryEntry(today, 4, "Sol", "", "")); Diary.refresh(ctx)
        assertEquals(1, sh.allNotifications.size)
        assertTrue(sh.allNotifications.single().extras.getString("android.text")!!.contains("Te falta"))
        // completo: desaparece
        Diary.save(ctx, DiaryEntry(today, 4, "Sol", "Dormir", "Leer")); Diary.refresh(ctx)
        assertEquals(0, sh.allNotifications.size)
        assertNull(Diary.pending(ctx))
        // ayer quedó sin hacer: por la mañana lo recuerda y abre ese día
        Diary.morning(ctx)
        val m = sh.allNotifications.single()
        assertEquals("Te falta el diario de ayer", m.extras.getString("android.title"))
        assertEquals(yest, Diary.pending(ctx))
        val open = org.robolectric.Shadows.shadowOf(m.contentIntent).savedIntent
        assertEquals(yest.toString(), open.getStringExtra(Diary.EXTRA_DATE))
        // si la quitas sin hacerlo, vuelve
        nm.cancelAll()
        DiaryReceiver().onReceive(ctx, android.content.Intent(Diary.ACTION_REPOST))
        assertEquals(1, sh.allNotifications.size)
        Diary.save(ctx, DiaryEntry(yest, 3, "a", "b", "c")); Diary.refresh(ctx)
        assertEquals(0, sh.allNotifications.size)
    }

    @Test fun tocarEnMedioDelTextoMueveElCursor() {
        // corte por espacios conservando las posiciones
        val t = "Hola que tal\nadios"
        val ls = DotEditView.wrap(t, 6)
        assertEquals(listOf(listOf(0, 4), listOf(5, 8), listOf(9, 12), listOf(13, 18)), ls.map { it.toList() })
        val e = Diary.get(ctx, LocalDate.now())
        assertNull(e)
        val act = Robolectric.buildActivity(DiaryActivity::class.java).setup().get()
        val v = find(act.window.decorView) { it is DotEditView } as DotEditView
        v.text = "Comer con mi abuela"
        v.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, 1000, v.measuredHeight)
        val charW = (DotFont.W + 1) * v.dot
        assertEquals(6, v.indexAt(v.paddingLeft + 6 * charW + 1f, v.paddingTop + 2f))
        // al tocar, el campo real recibe el cursor en ese sitio
        val edit = find(act.window.decorView) { it is android.widget.EditText } as android.widget.EditText
        edit.setText("Comer con mi abuela")
        v.onTapAt!!(6)
        assertEquals(6, edit.selectionStart)
        edit.text.insert(edit.selectionStart, "X")
        assertEquals("Comer Xcon mi abuela", edit.text.toString())
    }

    @Test fun elResumenTraeUnMensaje() {
        val mon = LocalDate.of(2026, 3, 2)
        for (i in 0..6) Diary.save(ctx, DiaryEntry(mon.plusDays(i.toLong()), 5, "Cena con amigos $i", "", "Correr"))
        val good = Diary.message(Diary.summary(ctx, Diary.Span.WEEK, mon), null, mon.plusDays(20))
        assertTrue(good, good.startsWith("Ha sido una semana muy buena"))
        assertTrue(good, good.contains("agradecer"))
        assertTrue(good, good.contains("todos los días"))
        // semana difícil, peor que la anterior: ánimo y algo bueno
        val next = mon.plusDays(7)
        for (i in 0..2) Diary.save(ctx, DiaryEntry(next.plusDays(i.toLong()), 1, if (i == 0) "Un abrazo" else "", "Dormir más", ""))
        val bad = Diary.message(Diary.summary(ctx, Diary.Span.WEEK, next), Diary.summary(ctx, Diary.Span.WEEK, mon), next.plusDays(2))
        assertTrue(bad, bad.contains("difícil") && bad.contains("«Un abrazo»") && bad.contains("«Dormir más»"))
        assertTrue(bad, bad.contains("la siguiente puede ser mejor"))
        val month = Diary.message(Diary.summary(ctx, Diary.Span.MONTH, mon), null, mon)
        assertTrue(month, month.contains("este mes") || month.startsWith("Un mes"))
    }

    @Test fun elGlyphApuntaElAnimoYLuegoAvisa() {
        val g = GlyphView(ctx).apply { toy = 11 }
        assertEquals(0, g.moodForTests())
        repeat(4) { g.tap() } // mal, regular, normal, bien
        assertEquals(4, g.moodForTests())
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        val today = LocalDate.now()
        assertEquals(4, Diary.get(ctx, today)!!.mood)
        // por la noche pide el resto
        val (t, b) = Diary.reminderText(ctx, today)!!
        assertEquals("Hoy te has sentido bien", t)
        assertTrue(b, b.startsWith("Te falta: algo por lo que estar agradecido"))
        // si ya escribiste algo, conserva el texto al cambiar el ánimo
        Diary.save(ctx, Diary.get(ctx, today)!!.copy(grateful = "Un café al sol"))
        Diary.setMood(ctx, today, 5)
        assertEquals("Un café al sol", Diary.get(ctx, today)!!.grateful)
        assertEquals(5, Diary.get(ctx, today)!!.mood)
        g.tap(); g.tap() // bien -> genial -> vuelve a mal
        assertEquals(1, g.moodForTests())
        // captura del juguete
        for (k in listOf(0, 1, 2, 3, 4, 5)) {
            File(ctx.filesDir, "diario.txt").delete()
            if (k > 0) Diary.setMood(ctx, today, k)
            val v = GlyphView(ctx).apply { toy = 11 }
            v.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            val bmp = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp); c.drawColor(0xFF000000.toInt()); v.draw(c)
            File("build/screens").apply { mkdirs() }.let { File(it, "61_glyph_animo_$k.png") }.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun apareceEnLaListaDeApps() {
        assertTrue(Apps.shown(ctx, android.content.ComponentName(ctx, DiaryActivity::class.java)))
        assertTrue(Apps.shown(ctx, android.content.ComponentName(ctx, DiaryActivity.WRITE_TODAY)))
        assertFalse(Apps.shown(ctx, android.content.ComponentName(ctx, MainActivity::class.java)))
        assertTrue(Apps.shown(ctx, android.content.ComponentName("com.whatsapp", "com.whatsapp.Main")))
    }

    @Test fun escribirHoyAbreElDiaDeHoy() {
        val today = LocalDate.now()
        Diary.save(ctx, DiaryEntry(today, 4, "", "", ""))
        // aunque haya un aviso pendiente de ayer, «Escribir hoy» abre hoy
        val i = android.content.Intent().setComponent(android.content.ComponentName(ctx, DiaryActivity.WRITE_TODAY))
            .putExtra(Diary.EXTRA_DATE, today.minusDays(1).toString())
        val act = Robolectric.buildActivity(DiaryActivity::class.java, i).setup().get()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val sv = find(act.window.decorView)!!
        val texts = ArrayList<String>()
        fun walk(v: View) { if (v is DotTextView) texts += v.text; if (v is android.view.ViewGroup) for (k in 0 until v.childCount) walk(v.getChildAt(k)) }
        walk(sv)
        assertTrue(texts.toString(), texts.any { it.startsWith("HOY ·") })
        // con el ánimo ya puesto, el teclado va al primer campo vacío
        val edits = ArrayList<android.widget.EditText>()
        fun eds(v: View) { if (v is android.widget.EditText) edits += v; if (v is android.view.ViewGroup) for (k in 0 until v.childCount) eds(v.getChildAt(k)) }
        eds(sv)
        assertTrue(edits.first().isFocused)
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

    @Test fun cambiarDeDiaConFlechasYConLaGrafica() {
        val today = LocalDate.now()
        Diary.save(ctx, DiaryEntry(today, 4, "Hoy", "", ""))
        val act = Robolectric.buildActivity(DiaryActivity::class.java).setup().get()
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        fun texts(): List<String> { val out = ArrayList<String>(); fun walk(v: View) { if (v is DotTextView) out += v.text
            if (v is DotParagraph) out += v.text; if (v is android.view.ViewGroup) for (k in 0 until v.childCount) walk(v.getChildAt(k)) }
            walk(act.window.decorView); return out }
        fun dot(t: String) = find(act.window.decorView) { it is DotTextView && it.text == t } as DotTextView
        // ayer está sin escribir: un atajo claro
        assertTrue(texts().toString(), texts().any { it.startsWith("¿TE FALTA AYER?") })
        // flecha < : ayer
        dot("<").performClick(); looper.idle()
        assertTrue(texts().toString(), texts().any { it.startsWith("AYER ·") })
        assertFalse(texts().any { it.startsWith("¿TE FALTA AYER?") })
        // escribes algo sin ánimo, vas a hoy y vuelves: sigue ahí
        val edit = find(act.window.decorView) { it is android.widget.EditText } as android.widget.EditText
        edit.setText("Paseo largo"); looper.idle()
        dot(">").performClick(); looper.idle()
        assertTrue(texts().any { it.startsWith("HOY ·") })
        dot("<").performClick(); looper.idle()
        assertEquals("Paseo largo", (find(act.window.decorView) { it is android.widget.EditText } as android.widget.EditText).text.toString())
        // con el ánimo puesto, al cambiar de día se guarda solo
        (find(act.window.decorView) { it is MoodFace } as View).performClick(); looper.idle()
        dot("VOLVER A HOY >").performClick(); looper.idle()
        assertEquals("Paseo largo", Diary.get(ctx, today.minusDays(1))?.grateful)
        // tocar una columna de la gráfica abre ese día
        val chart = find(act.window.decorView) { it is MoodChart } as MoodChart
        chart.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY))
        chart.layout(0, 0, 700, 200)
        val monday = today.with(java.time.DayOfWeek.MONDAY)
        val mon = listOf("ENE","FEB","MAR","ABR","MAY","JUN","JUL","AGO","SEP","OCT","NOV","DIC")
        fun header() = texts().first { it.matches(Regex("(HOY · |AYER · )?[A-Z]+ \\d+ [A-Z]+")) }
        chart.onTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_UP, 50f, 100f, 0)); looper.idle()
        assertTrue(header(), header().endsWith(" ${monday.dayOfMonth} ${mon[monday.monthValue - 1]}"))
        // los días que aún no han llegado no se pueden tocar
        if (today.dayOfWeek != java.time.DayOfWeek.SUNDAY) {
            val h = header()
            (find(act.window.decorView) { it is MoodChart } as MoodChart).let { c ->
                c.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY))
                c.layout(0, 0, 700, 200)
                c.onTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_UP, 690f, 100f, 0)) }
            looper.idle()
            assertEquals(h, header())
        }
    }

    @Test fun mantenerPulsadoPegaLoCopiado() {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("w", "Comida con mis padres 😊"))
        val act = Robolectric.buildActivity(DiaryActivity::class.java).setup().get()
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        val shown = find(act.window.decorView) { it is DotEditView } as DotEditView
        shown.performLongClick(); looper.idle()
        val d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        val list = d.listView
        assertEquals("Pegar", list.adapter.getItem(0).toString())
        list.performItemClick(list.adapter.getView(0, null, list), 0, 0); looper.idle()
        val edit = find(act.window.decorView) { it is android.widget.EditText } as android.widget.EditText
        assertEquals("Comida con mis padres 😊", edit.text.toString())
        assertEquals("Comida con mis padres 😊", shown.text)
        // y ya con texto, también copiar y borrar
        shown.performLongClick(); looper.idle()
        val l2 = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().listView
        assertEquals(listOf("Pegar", "Copiar", "Borrar todo"), (0 until l2.adapter.count).map { l2.adapter.getItem(it).toString() })
    }

    private fun find(v: View, ok: (View) -> Boolean): View? = if (ok(v)) v else if (v is android.view.ViewGroup)
        (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it), ok) } else null

    private fun find(v: View): ScrollView? = when (v) {
        is ScrollView -> v
        is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
        else -> null
    }
}
