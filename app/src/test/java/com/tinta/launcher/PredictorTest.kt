package com.tinta.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PredictorTest {
    private fun p(f: File? = null) = Predictor(f)

    @Test fun poneTildesQueFaltan() {
        val p = p()
        assertEquals("canción", p.autocorrect("cancion", null))
        assertEquals("también", p.autocorrect("tambien", null))
        assertEquals("mañana", p.autocorrect("manana", null))
        assertEquals("teléfono", p.autocorrect("telefono", null))
    }

    @Test fun noTocaPalabrasQueExistenConYSinTilde() {
        val p = p()
        for (w in listOf("esta", "como", "que", "paso", "el", "tu", "si", "mas", "solo", "ano", "hola", "Hola", "llego"))
            assertNull(w, p.autocorrect(w, null))
        assertNull("siglas", p.autocorrect("ONU", null))
    }

    @Test fun usaElCorrectorDelSistema() {
        val p = p()
        assertEquals("hola", p.autocorrect("holq", Predictor.Spell(false, true, listOf("hola", "hoja"))))
        assertNull("si el corrector dice que existe, se deja", p.autocorrect("whatsapear", Predictor.Spell(true, false, emptyList())))
        assertNull("sugerencia demasiado distinta", p.autocorrect("xyzzy", Predictor.Spell(false, true, listOf("casa"))))
        assertEquals("recomendada por Google", "mañana", p.autocorrect("mnaana", Predictor.Spell(false, false, listOf("mañana"), recommended = true)))
        assertNull("sin errata ni recomendada no toca", p.autocorrect("mnaana", Predictor.Spell(false, false, listOf("mañana"))))
    }

    @Test fun conGoogleLaTildeGanaYSiNoContestaNoSeToca() {
        val p = p()
        assertEquals("día", p.autocorrect("dia", Predictor.Spell(false, true, listOf("dio", "día"))))
        assertEquals("canción", p.autocorrect("cancion", Predictor.Spell(false, false, listOf("canciones", "canción"))))
        assertNull("Google aún no ha contestado: nada de adivinar", p.autocorrect("cancion", null, google = true))
        assertNull("Google dice que existe", p.autocorrect("esta", Predictor.Spell(true, false, emptyList())))
    }

    @Test fun sinGoogleNoCambiaUnaPalabraPorOtraParecidaSiSoloFaltaLaTilde() {
        val p = p()
        assertEquals("canción", p.autocorrect("cancion", null))
        assertEquals("también", p.autocorrect("tambien", null))
    }

    @Test fun cadaTeclaEsRapida() {
        val p = p()
        p.complete("a"); p.autocorrect("graciad", null)
        val t0 = System.nanoTime()
        repeat(500) { i -> p.complete(listOf("c", "ca", "can", "canc", "q", "qu", "tam", "graci")[i % 8], "la", 4); p.autocorrect("graciad", null) }
        val ms = (System.nanoTime() - t0) / 1e6 / 500
        assertTrue("una tecla tarda $ms ms", ms < 3.0)
    }

    @Test fun sinCorrectorSoloErroresDeUnaLetra() {
        val p = p()
        assertEquals("gracias", p.autocorrect("graciad", null))
        assertEquals("gracias", p.autocorrect("garcias", null)) // dos letras cambiadas de sitio
        assertNull(p.autocorrect("qwerty", null))
    }

    @Test fun completaYAprende() {
        val p = p()
        assertTrue(p.complete("hol").contains("hola"))
        assertEquals("canción", p.complete("cancion").first()) // la misma con tilde primero
        repeat(3) { p.learn("quedamos", "hola") }
        assertEquals("quedamos", p.next("hola").first())
        assertEquals("quedamos", p.complete("q", "hola").first())
        // una palabra tuya que escribes a menudo deja de corregirse
        repeat(2) { p.learn("punto", null) }
        assertNull(p.autocorrect("punto", null))
    }

    @Test fun deshacerUnaCorreccionLaRespeta() {
        val p = p()
        assertEquals("gracias", p.autocorrect("graciaz", null))
        p.accept("graciaz")
        assertNull(p.autocorrect("graciaz", null))
    }

    @Test fun mayusculas() {
        assertEquals("Canción", Predictor.matchCase("canción", "Cancion"))
        assertEquals("CANCIÓN", Predictor.matchCase("canción", "CANCION"))
        assertEquals("canción", Predictor.matchCase("canción", "cancion"))
    }

    @Test fun guardaYOlvida() {
        val f = File.createTempFile("teclado", ".txt")
        val a = p(f); repeat(3) { a.learn("zorionak", "kaixo") }; a.save()
        val b = p(f)
        assertEquals("zorionak", b.next("kaixo").first())
        Predictor.forget(f)
        assertTrue(b.next("kaixo").isEmpty())
        assertTrue(!f.exists())
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class KeyboardSuggestTest {
    private val ctx = org.robolectric.RuntimeEnvironment.getApplication()

    private fun setup(): Triple<DotKeyboardService, KeyboardView.Listener, android.widget.EditText> {
        File(ctx.filesDir, "teclado.txt").delete()
        val svc = org.robolectric.Robolectric.buildService(DotKeyboardService::class.java).create().get()
        val kv = svc.onCreateInputView() as KeyboardView
        val et = android.widget.EditText(ctx)
        val info = android.view.inputmethod.EditorInfo().apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        et.inputType = info.inputType
        svc.icForTest = et.onCreateInputConnection(info)
        svc.onStartInputView(info, false)
        return Triple(svc, kv.listener!!, et)
    }

    private fun KeyboardView.Listener.type(s: String) = s.forEach { if (it == '\b') backspace() else text(it.toString()) }

    @Test fun corrigeAlPulsarEspacioYSeDeshaceConBorrar() {
        val (_, l, et) = setup()
        l.type("la cancion ")
        assertEquals("la canción ", et.text.toString())
        l.type("\b")
        assertEquals("deshace la corrección", "la cancion", et.text.toString())
        l.type(" ")
        assertEquals("y ya no la vuelve a corregir", "la cancion ", et.text.toString())
        l.type("Tambien. ")
        assertEquals("mantiene la mayúscula y el punto", "la cancion También. ", et.text.toString())
    }

    @Test fun siGoogleContestaTardeCorrigeIgualmente() {
        val (svc, l, et) = setup()
        l.type("vamos al zine ")
        assertEquals("vamos al zine ", et.text.toString())
        val c = DotKeyboardService::class.java
        c.getDeclaredField("waiting").apply { isAccessible = true }.set(svc, Triple("zine", " ", "al"))
        @Suppress("UNCHECKED_CAST")
        (c.getDeclaredField("spellCache").apply { isAccessible = true }.get(svc) as MutableMap<String, Predictor.Spell>)["zine"] =
            Predictor.Spell(false, true, listOf("cine"))
        c.getDeclaredMethod("lateFix", String::class.java).apply { isAccessible = true }.invoke(svc, "zine")
        assertEquals("vamos al cine ", et.text.toString())
        l.type("\b")
        assertEquals("borrar lo deshace", "vamos al zine", et.text.toString())
    }

    @Test fun dictarPorVozEscribeLoQueOye() {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        // un servicio de reconocimiento de voz instalado (como el de Google)
        org.robolectric.Shadows.shadowOf(ctx.packageManager).addResolveInfoForIntent(
            android.content.Intent(android.speech.RecognitionService.SERVICE_INTERFACE),
            android.content.pm.ResolveInfo().apply {
                serviceInfo = android.content.pm.ServiceInfo().apply { packageName = "com.google.android.tts"; name = "Voz" }
            })
        val (_, l, et) = setup()
        l.type("Hola")
        l.voice()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val sr = org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        val shadow = org.robolectric.Shadows.shadowOf(sr)
        shadow.triggerOnReadyForSpeech(android.os.Bundle())
        shadow.triggerOnPartialResults(android.os.Bundle().apply {
            putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("qué tal"))
        })
        assertEquals("mientras hablas ya se ve", "Hola qué tal", et.text.toString())
        shadow.triggerOnResults(android.os.Bundle().apply {
            putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("qué tal estás"))
        })
        assertEquals("Hola qué tal estás ", et.text.toString())
    }

    @Test fun siUnReconocedorFallaPruebaOtro() {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        org.robolectric.Shadows.shadowOf(ctx.packageManager).addResolveInfoForIntent(
            android.content.Intent(android.speech.RecognitionService.SERVICE_INTERFACE),
            android.content.pm.ResolveInfo().apply {
                serviceInfo = android.content.pm.ServiceInfo().apply { packageName = "com.google.android.tts"; name = "Voz" }
            })
        val (_, l, et) = setup()
        l.voice()
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        looper.idle()
        val first = org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        // «idioma no disponible»: sin avisar, otro intento
        org.robolectric.Shadows.shadowOf(first).triggerOnError(13)
        looper.idle()
        val second = org.robolectric.shadows.ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        org.junit.Assert.assertNotSame(first, second)
        org.robolectric.Shadows.shadowOf(second).triggerOnResults(android.os.Bundle().apply {
            putStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("hola"))
        })
        assertEquals("hola ", et.text.toString().lowercase())
    }

    @Test fun sinPermisoPideElMicro() {
        val (svc, l, _) = setup()
        l.voice()
        val next = org.robolectric.Shadows.shadowOf(ctx).nextStartedActivity
        assertEquals(VoicePermissionActivity::class.java.name, next?.component?.className)
    }

    @Test fun tocarUnaSugerenciaLaEscribe() {
        val (svc, l, et) = setup()
        l.type("hol")
        val words = DotKeyboardService::class.java.getDeclaredField("slotWords").apply { isAccessible = true }.get(svc) as Array<*>
        val slot = words.indexOf("hola")
        assertTrue("hola entre las sugerencias: ${words.toList()}", slot >= 0)
        l.pick(slot)
        assertEquals("hola ", et.text.toString())
    }

    @Test fun nadaEnContrasenas() {
        File(ctx.filesDir, "teclado.txt").delete()
        val svc = org.robolectric.Robolectric.buildService(DotKeyboardService::class.java).create().get()
        val kv = svc.onCreateInputView() as KeyboardView
        val et = android.widget.EditText(ctx)
        val info = android.view.inputmethod.EditorInfo().apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        et.inputType = info.inputType
        svc.icForTest = et.onCreateInputConnection(info)
        svc.onStartInputView(info, false)
        kv.listener!!.type("cancion ")
        assertEquals("cancion ", et.text.toString())
        assertTrue(!kv.strip)
    }

    @Test fun laCaritaAbreLosEmojis() {
        File(ctx.filesDir, "teclado.txt").delete()
        val svc = org.robolectric.Robolectric.buildService(DotKeyboardService::class.java).create().get()
        val kv = svc.onCreateInputView() as KeyboardView
        val et = android.widget.EditText(ctx)
        val info = android.view.inputmethod.EditorInfo().apply { inputType = android.text.InputType.TYPE_CLASS_TEXT }
        et.inputType = info.inputType
        svc.icForTest = et.onCreateInputConnection(info)
        svc.onStartInputView(info, false)
        kv.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        kv.layout(0, 0, 1080, kv.measuredHeight)
        fun tap(label: String) {
            kv.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
            kv.layout(0, 0, 1080, kv.measuredHeight)
            val rows = KeyboardView::class.java.getDeclaredField("rows").apply { isAccessible = true }.get(kv) as List<*>
            val key = rows.flatMap { it as List<*> }.first { k -> k!!.javaClass.getDeclaredField("label").apply { isAccessible = true }.get(k) == label }!!
            val r = key.javaClass.getDeclaredField("rect").apply { isAccessible = true }.get(key) as android.graphics.RectF
            kv.onTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, r.centerX(), r.centerY(), 0))
            kv.onTouchEvent(android.view.MotionEvent.obtain(0, 50, android.view.MotionEvent.ACTION_UP, r.centerX(), r.centerY(), 0))
        }
        tap("☺"); tap("😀"); tap("1/3 >"); tap("❤️")
        assertEquals("😀❤️", et.text.toString())
        tap("2/3 >"); tap("3/3 >"); tap("⌫") // el corazón (❤ + variante) se borra entero
        assertEquals("😀", et.text.toString())
        tap("ABC"); tap("A")
        assertEquals("😀a", et.text.toString().lowercase())
    }
}
