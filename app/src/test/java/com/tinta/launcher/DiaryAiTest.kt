package com.tinta.launcher

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class DiaryAiTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val calls = ArrayList<String>()
    private val prefs get() = ctx.getSharedPreferences("tinta_diario", 0)

    @Before fun clean() {
        File(ctx.filesDir, "diario.txt").delete(); File(ctx.filesDir, "diario_ia.json").delete()
        prefs.edit().clear().putBoolean("autoModelTried", true).apply(); LocalModelStore(ctx).delete()
    }
    @After fun after() {
        GeminiApiSummaryGenerator.transportForTests = null; DiaryAi.generatorForTests = null; LocalLlmService.runnerForTests = null
        LocalModelStore.httpForTests = null; ModelJobs.cancel(); ModelJobs.error = null; ModelJobs.gated = null
        clean()
    }

    private fun ok(text: String) = """{"candidates":[{"content":{"parts":[{"text":"pensando...","thought":true},{"text":${org.json.JSONObject.quote(text)}}]}}]}"""

    private fun week(): Diary.Summary {
        val mon = LocalDate.of(2026, 3, 2)
        Diary.save(ctx, DiaryEntry(mon, 5, "Comida con mis padres", "Dormir antes", "Leer 20 páginas"))
        Diary.save(ctx, DiaryEntry(mon.plusDays(1), 2, "Un café con Laura", "", ""))
        return Diary.summary(ctx, Diary.Span.WEEK, mon)
    }

    private fun gemini(remembered: String? = null) =
        GeminiApiSummaryGenerator("clave", "", false, remembered) { prefs.edit().putString("aiModel_gemini", it).apply() }

    /** Un archivo grande sin escribir sus bytes (para que cuente como modelo). */
    private fun fakeModel(f: File) = f.also { it.parentFile?.mkdirs(); RandomAccessFile(it, "rw").use { r -> r.setLength(LocalModelStore.MIN_SIZE + 1024) } }

    // ------------------------------------------------------------ prompt
    @Test fun elMismoPromptParaLasDosIas() {
        val sys = SummaryPrompt.system(false)
        for (p in listOf("1.", "2.", "3.", "4.")) assertTrue(p, sys.contains(p))
        assertTrue(sys.contains("como máximo 3"))
        val notes = SummaryPrompt.notes(week(), null, false)
        assertTrue(notes.contains("Comida con mis padres")); assertTrue(notes.contains("Leer 20 páginas"))
        assertTrue(SummaryPrompt.system(true).isNotBlank())
        // Gemini manda las mismas instrucciones y las notas aparte
        val body = org.json.JSONObject(gemini().body(notes))
        assertEquals(sys, body.getJSONObject("system_instruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertTrue(body.toString().contains("Comida con mis padres"))
    }

    @Test fun alModeloDelMovilSeLeDaMenosTexto() {
        val mon = LocalDate.of(2026, 1, 1)
        for (i in 0 until 31) Diary.save(ctx, DiaryEntry(mon.plusDays(i.toLong()), 1 + i % 5, "Cosa buena ".repeat(40) + i, "Mejorar ".repeat(30), "Objetivo ".repeat(30)))
        val s = Diary.summary(ctx, Diary.Span.MONTH, mon)
        assertTrue(SummaryPrompt.notes(s, null, false).length > 7000)
        val short = SummaryPrompt.notes(s, null, false, 7000)
        assertTrue(short.length <= 7000)
        assertTrue(short.contains("2026-01-01") || short.contains("1"))
    }

    @Test fun alModeloPequenoSeLeDaTodoMasticado() {
        val mon = LocalDate.of(2026, 3, 2)
        Diary.save(ctx, DiaryEntry(mon.minusDays(7), 2, "", "", "")) // semana anterior, peor
        Diary.save(ctx, DiaryEntry(mon, 5, "Comida con mis padres", "Dormir antes", "Leer 20 páginas"))
        Diary.save(ctx, DiaryEntry(mon.plusDays(1), 4, "Un café con Laura", "dormir antes", "Correr"))
        Diary.save(ctx, DiaryEntry(mon.plusDays(2), 3, "Paseo al sol.", "", "Leer 20 páginas"))
        val s = Diary.summary(ctx, Diary.Span.WEEK, mon)
        val prev = Diary.summary(ctx, Diary.Span.WEEK, mon.minusDays(7))
        val d = SummaryPrompt.draft(s, prev, false)
        assertEquals("""
            Esta semana has apuntado 3 días y en general te has sentido bien, mejor que la anterior.
            Cosas buenas que pasaron: Comida con tus padres, Un café con Laura y Paseo al sol.
            Algo a mejorar, sin agobios: dormir antes.
            Objetivos para lo que viene: Leer 20 páginas y Correr.
            Cierre: agradece todo esto y sigue así.
        """.trimIndent(), d)
        // lo que se le pide al modelo: solo redactarlo, de tú y en español de España, sin añadir nada
        assertTrue(SummaryPrompt.rewrite(false).contains("No añadas nada"))
        assertTrue(SummaryPrompt.rewrite(false).contains("español de España") && SummaryPrompt.rewrite(false).contains("de tú"))
        assertTrue(SummaryPrompt.rewrite(true).contains("Write in English") && SummaryPrompt.rewrite(true).contains("\"you\""))
        assertTrue(SummaryPrompt.draft(s, null, true).startsWith("This week you wrote 3 days and overall you felt good."))
    }

    @Test fun lasNotasPasanASegundaPersona() {
        assertEquals("Comida con tus padres y TUS amigos", SummaryPrompt.toYou("Comida con mis padres y MIS amigos", false))
        assertEquals("Mi hermana", SummaryPrompt.toYou("Mi hermana", false).replace("Tu", "Mi"))
        assertEquals("You slept well", SummaryPrompt.toYou("I slept well", true))
        assertEquals("Cenar contigo y que te escuchen", SummaryPrompt.toYou("Cenar conmigo y que me escuchen", false))
        assertEquals("Lunch with your mum, you are happy and you've slept", SummaryPrompt.toYou("Lunch with my mum, I am happy and I've slept", true))
        assertEquals("Mimar al gato", SummaryPrompt.toYou("Mimar al gato", false)) // solo palabras enteras
    }

    @Test fun elModeloDelMovilRecibeElBorradorYGeminiLasNotas() {
        thisWeek()
        fakeModel(File(ctx.filesDir, "models/" + LocalModelStore.FILE))
        val seen = ArrayList<String>()
        DiaryAi.generatorForTests = fakeGenerator("Hola.", seen)
        assertTrue(DiarySummaries.run(ctx, Diary.Span.WEEK, LocalDate.now()))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(seen.single(), seen.single().startsWith("Esta semana has apuntado"))
        DiaryAi.setGemini(ctx, "clave", ""); DiaryAi.setMode(ctx, DiaryAi.Mode.CLOUD)
        DiaryAi.store(ctx, DiarySummaries.signature(ctx, Diary.Span.WEEK, LocalDate.now()), "")
        assertTrue(DiarySummaries.run(ctx, Diary.Span.WEEK, LocalDate.now()))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(seen.last(), seen.last().startsWith("Periodo: semana"))
    }

    // ------------------------------------------------------------ nube (Gemini)
    @Test fun geminiEligeElFlashMasNuevoSiElAliasNoExiste() {
        val list = """{"models":[
            {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-flash-lite","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-flash-image","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-pro","supportedGenerationMethods":["generateContent"]},
            {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}"""
        assertEquals(listOf("gemini-3.6-flash", "gemini-2.5-flash", "gemini-3.6-flash-lite"), GeminiApiSummaryGenerator.pickModels(list))
        GeminiApiSummaryGenerator.transportForTests = { m, url, _ ->
            calls += "$m ${url.substringAfter("v1beta/")}"
            when {
                "gemini-flash-latest" in url -> 404 to "{}"
                m == "GET" -> 200 to list
                "gemini-3.6-flash:" in url -> 200 to ok("Ha sido una **semana** bonita.\n\n\n\nGracias.")
                else -> 500 to ""
            }
        }
        assertEquals("Ha sido una semana bonita.\n\nGracias.", runBlocking { gemini().generateWeeklySummary("hola") }.getOrThrow())
        assertEquals(listOf("POST models/gemini-flash-latest:generateContent", "GET models?pageSize=200", "POST models/gemini-3.6-flash:generateContent"), calls)
        // la segunda vez va directo al modelo que funcionó
        calls.clear(); runBlocking { gemini(prefs.getString("aiModel_gemini", null)).generateWeeklySummary("otra") }
        assertEquals(listOf("POST models/gemini-3.6-flash:generateContent"), calls)
    }

    @Test fun claveMalaDaUnErrorClaro() {
        GeminiApiSummaryGenerator.transportForTests = { _, _, _ -> 400 to """{"error":{"code":400,"message":"API key not valid","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}""" }
        val r = runBlocking { gemini().generateWeeklySummary("x") }
        assertTrue(DiaryAi.errorText(r.exceptionOrNull()!!).contains("no es válida"))
    }

    // ------------------------------------------------------------ modo privado
    @Test fun porDefectoEsPrivadoYSinModeloNoSaleNada() {
        assertEquals(DiaryAi.Mode.LOCAL, DiaryAi.mode(ctx))
        assertFalse(DiaryAi.ready(ctx))
        GeminiApiSummaryGenerator.transportForTests = { _, _, _ -> fail("no debe salir nada a internet"); 500 to "" }
        val gen = DiaryAi.generator(ctx, false)
        assertTrue(gen is LocalLiteRtSummaryGenerator)
        val e = runBlocking { gen!!.generateWeeklySummary("hola") }.exceptionOrNull()
        assertEquals(AiError.NO_MODEL, (e as AiError).code)
        // la nube solo con clave y eligiéndola tú
        DiaryAi.setGemini(ctx, "clave", ""); assertEquals(DiaryAi.Mode.LOCAL, DiaryAi.mode(ctx))
        DiaryAi.setMode(ctx, DiaryAi.Mode.CLOUD)
        assertTrue(DiaryAi.generator(ctx, false) is GeminiApiSummaryGenerator)
        assertTrue(DiaryAi.ready(ctx))
        DiaryAi.setMode(ctx, DiaryAi.Mode.OFF); assertNull(DiaryAi.generator(ctx, false))
    }

    @Test fun lasClavesViejasSeLimpian() {
        prefs.edit().putString("aiProvider", "claude").putString("aiKey_claude", "sk-ant").putString("aiKey", "AIza").apply()
        assertEquals("AIza", DiaryAi.geminiKey(ctx))
        assertFalse(prefs.contains("aiKey_claude")); assertFalse(prefs.contains("aiProvider"))
        assertEquals(DiaryAi.Mode.LOCAL, DiaryAi.mode(ctx))
    }

    @Test fun elModeloDelMovilEscribeElResumenEnOtroProceso() {
        val store = LocalModelStore(ctx)
        fakeModel(File(ctx.filesDir, "models/" + LocalModelStore.FILE))
        assertNotNull(store.readyModel())
        val seen = ArrayList<String>()
        LocalLlmService.runnerForTests = { model, _, system, notes -> seen += model; seen += system; seen += notes; "**Una semana** con cosas buenas." }
        // Robolectric: el bindService llega al servicio de verdad
        val service = Robolectric.buildService(LocalLlmService::class.java).create().get()
        shadowOf(ctx).setComponentNameAndServiceForBindService(ComponentName(ctx, LocalLlmService::class.java), service.onBind(Intent()))
        val gen = LocalLiteRtSummaryGenerator(ctx, store, false)
        val job = CoroutineScope(Dispatchers.Unconfined).async { gen.generateWeeklySummary("notas de la semana") }
        val end = System.currentTimeMillis() + 10_000
        while (!job.isCompleted && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals("Una semana con cosas buenas.", job.getCompleted().getOrThrow())
        assertEquals(listOf(store.readyModel()!!.absolutePath, SummaryPrompt.rewrite(false), "notas de la semana"), seen)
        service.onDestroy()
    }

    @Test fun siElModeloFallaSeVeUnAvisoClaro() {
        val e = AiError(AiError.LOCAL, "OOM")
        assertTrue(DiaryAi.errorText(e).contains("memoria"))
        assertTrue(DiaryAi.errorText(AiError(AiError.NO_MODEL, "")).contains("descargar"))
    }

    @Test fun importarUnModelo() {
        ShadowStatFs.registerStats(ctx.filesDir, 2_000_000, 2_000_000, 2_000_000)
        val dir = File(ctx.cacheDir, "elegidos").apply { mkdirs() }
        val store = LocalModelStore(ctx)
        // otro tipo de archivo: no
        val txt = File(dir, "notas.txt").apply { writeText("hola") }
        assertTrue(runBlocking { store.import(Uri.fromFile(txt)) {} }.isFailure)
        // un .litertlm demasiado pequeño: no
        val small = File(dir, "roto.litertlm").apply { writeBytes(ByteArray(1000)) }
        assertTrue(runBlocking { store.import(Uri.fromFile(small)) {} }.isFailure)
        assertNull(store.readyModel())
        // el bueno: se copia con progreso y queda listo
        val good = fakeModel(File(dir, "gemma3-1b-it.litertlm"))
        val progress = ArrayList<Float>()
        val r = runBlocking { store.import(Uri.fromFile(good)) { progress += it } }
        assertTrue(r.exceptionOrNull()?.toString() ?: "", r.isSuccess)
        assertNotNull(store.readyModel())
        assertEquals("gemma3-1b-it.litertlm", store.name())
        assertTrue(progress.isNotEmpty())
        good.delete()
        // otro modelo cambia la firma: el resumen guardado ya no vale
        val s = week()
        val a = DiaryAi.signature(s, false, DiaryAi.author(ctx))
        store.delete(); assertNull(store.readyModel())
        assertNotEquals(a, DiaryAi.signature(s, false, DiaryAi.author(ctx)))
    }

    // ------------------------------------------------------------ pantalla
    private fun texts(v: View, out: MutableList<String> = ArrayList()): List<String> {
        when (v) {
            is DotParagraph -> out += v.text
            is DotTextView -> out += v.text
            is ViewGroup -> for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        }
        return out
    }

    private fun shot(act: DiaryActivity, name: String) {
        val sv = act.window.decorView.let { d -> generateSequence(listOf(d)) { l -> l.flatMap { (it as? ViewGroup)?.let { g -> (0 until g.childCount).map(g::getChildAt) } ?: emptyList() }.takeIf { it.isNotEmpty() } }
            .flatten().first { it is android.widget.ScrollView } as ViewGroup }
        val child = sv.getChildAt(0)
        val w = 1233
        child.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        child.layout(0, 0, w, child.measuredHeight)
        val bmp = Bitmap.createBitmap(w, child.measuredHeight, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(0xFF000000.toInt()); child.draw(this) }
        File("build/screens").apply { mkdirs() }.let { File(it, name) }.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun thisWeek() {
        val today = LocalDate.now()
        for (i in 0..3) Diary.save(ctx, DiaryEntry(today.minusDays(i.toLong()), 3 + i % 3, "Paseo con amigos $i", "Dormir antes", "Leer"))
    }

    @Test fun pantallaSinModeloPideImportarlo() {
        thisWeek()
        val act = Robolectric.buildActivity(DiaryActivity::class.java).setup().get()
        val t = texts(act.window.decorView)
        assertTrue(t.toString(), t.contains("PRIVADO") && t.contains("NO DESCARGADO"))
        assertTrue(t.toString(), t.contains("DESCARGAR >") && t.contains("PEGAR ENLACE >") && t.contains("IMPORTAR ARCHIVO >") && t.contains("DESCARGAR MODELO >"))
        shot(act, "62_diario_ia_sin_modelo.png")
    }

    private fun fakeGenerator(text: String, seen: MutableList<String> = ArrayList()) = object : SummaryGenerator {
        override suspend fun generateWeeklySummary(notes: String): Result<String> { seen += notes; return Result.success(text) }
    }

    private fun click(v: View, label: String): Boolean {
        fun find(v: View): View? = when {
            v is DotTextView && v.text == label -> v
            v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        var t = find(v) ?: return false
        // el texto va dentro del marco del botón: se pulsa el marco
        while (!t.hasOnClickListeners() && t.parent is View) t = t.parent as View
        return t.performClick()
    }

    @Test fun pantallaConElResumenDelMovil() {
        thisWeek()
        fakeModel(File(ctx.filesDir, "models/" + LocalModelStore.FILE))
        val asked = ArrayList<String>()
        DiaryAi.generatorForTests = fakeGenerator("Esta semana has sabido rodearte de gente que te hace bien. Dormir un poco antes te ayudaría a llegar con más energía. Para la próxima: acostarte antes de las doce dos días, leer diez minutos y repetir ese paseo. Vas por buen camino.", asked)
        val act = Robolectric.buildActivity(DiaryActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        // no se escribe solo al mirar: hay un botón grande
        assertTrue(asked.isEmpty())
        var t = texts(act.window.decorView)
        assertTrue(t.toString(), t.contains("GENERAR RESUMEN CON IA"))
        shot(act, "62b_diario_ia_boton.png")
        assertTrue(click(act.window.decorView, "GENERAR RESUMEN CON IA"))
        shadowOf(Looper.getMainLooper()).idle()
        t = texts(act.window.decorView)
        assertTrue(t.toString(), t.contains("MODELO LISTO") && t.contains("ESCRITO POR LA IA DEL MOVIL") && t.contains("REGENERAR RESUMEN CON IA"))
        assertTrue(t.any { it.startsWith("Esta semana has sabido") })
        assertTrue(asked.single().contains("Paseo con amigos"))
        // y llega la notificación con el resumen entero
        val n = shadowOf(ctx.getSystemService(android.app.NotificationManager::class.java)).allNotifications
            .single { it.extras.getString(android.app.Notification.EXTRA_TITLE)?.startsWith("Resumen de tu semana") == true }
        assertTrue(n.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString().startsWith("Esta semana has sabido"))
        shot(act, "63_diario_ia_local.png")
        // regenerar pide otro
        assertTrue(click(act.window.decorView, "REGENERAR RESUMEN CON IA"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, asked.size)
    }

    @Test fun alCerrarLaSemanaSeEscribeSoloYAvisa() {
        assertEquals(listOf(Diary.Span.WEEK), DiarySummaries.closed(LocalDate.of(2026, 3, 8)))
        assertEquals(listOf(Diary.Span.MONTH), DiarySummaries.closed(LocalDate.of(2026, 3, 31)))
        assertEquals(listOf(Diary.Span.WEEK, Diary.Span.MONTH, Diary.Span.YEAR), DiarySummaries.closed(LocalDate.of(2023, 12, 31)))
        assertTrue(DiarySummaries.closed(LocalDate.of(2026, 3, 4)).isEmpty())
        week() // lunes 2 y martes 3 de marzo de 2026
        val js = ctx.getSystemService(android.app.job.JobScheduler::class.java)
        // sin modelo no se programa nada
        DiarySummaries.scheduleClosed(ctx, LocalDate.of(2026, 3, 9)); assertTrue(js.allPendingJobs.isEmpty())
        DiaryAi.generatorForTests = fakeGenerator("Una semana con cariño.")
        DiarySummaries.scheduleClosed(ctx, LocalDate.of(2026, 3, 9))
        val job = js.allPendingJobs.single()
        assertEquals("WEEK", job.extras.getString(DiarySummaries.EXTRA_SPAN))
        assertEquals("2026-03-08", job.extras.getString(DiarySummaries.EXTRA_DAY))
        // el trabajo escribe el resumen, lo guarda y avisa
        var finished = false
        assertTrue(DiarySummaries.runJob(ctx, job.extras) { finished = true })
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(finished)
        assertEquals("Una semana con cariño.", DiaryAi.cached(ctx, DiarySummaries.signature(ctx, Diary.Span.WEEK, LocalDate.of(2026, 3, 8))))
        val n = shadowOf(ctx.getSystemService(android.app.NotificationManager::class.java)).allNotifications.single()
        assertEquals("Resumen de tu semana · 2/3 – 8/3", n.extras.getString(android.app.Notification.EXTRA_TITLE))
        // ya escrito: no se vuelve a programar
        js.cancelAll(); DiarySummaries.scheduleClosed(ctx, LocalDate.of(2026, 3, 9)); assertTrue(js.allPendingJobs.isEmpty())
    }

    // ------------------------------------------------------------ descargar con solo el enlace
    /** Un «archivo» de [n] bytes sin ocupar memoria. */
    private fun zeros(n: Long) = object : java.io.InputStream() {
        var left = n
        override fun read(): Int = if (left-- > 0) 0 else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val k = minOf(len.toLong(), left).toInt(); java.util.Arrays.fill(b, off, off + k, 0); left -= k; return k
        }
    }
    private fun json(t: String) = Triple(200, t.length.toLong(), t.byteInputStream() as java.io.InputStream)

    @Test fun entiendeLosEnlaces() {
        val page = LocalModelStore.parseLink("https://huggingface.co/litert-community/Gemma3-1B-IT")!!
        assertEquals("litert-community/Gemma3-1B-IT", page.repo); assertNull(page.file); assertEquals("main", page.rev)
        val tree = LocalModelStore.parseLink("https://huggingface.co/google/gemma-3n-E2B-it-litert-lm/tree/main")!!
        assertEquals("google/gemma-3n-E2B-it-litert-lm", tree.repo); assertNull(tree.file)
        val blob = LocalModelStore.parseLink("https://huggingface.co/a/b/blob/main/carpeta/m odelo.litertlm")!!
        assertEquals("carpeta/m odelo.litertlm", blob.file)
        assertEquals("https://huggingface.co/a/b/resolve/main/carpeta/m%20odelo.litertlm", blob.url)
        assertEquals("https://huggingface.co/a/b", blob.page)
        assertEquals("x.litertlm", LocalModelStore.parseLink("https://ejemplo.com/modelos/x.litertlm")!!.file)
        assertNull(LocalModelStore.parseLink("http://huggingface.co/a/b"))
        assertNull(LocalModelStore.parseLink("hola"))
    }

    @Test fun eligeElArchivoParaElMovil() {
        val sib = org.json.JSONArray("""[
            {"rfilename":"README.md","size":100},
            {"rfilename":"gemma3-1b-it-int4-web.litertlm","size":500},
            {"rfilename":"Gemma3-1B-IT_seq128_q8_ekv1280.litertlm","size":1000},
            {"rfilename":"Gemma3-1B-IT_multi-prefill-seq_q4_ekv1280.litertlm","size":550},
            {"rfilename":"Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm","size":560},
            {"rfilename":"gemma3-1b-it-int4.task","size":500}]""")
        assertEquals("Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm", LocalModelStore.pickFile(sib))
        assertNull(LocalModelStore.pickFile(org.json.JSONArray("""[{"rfilename":"a.task"}]""")))
    }

    @Test fun descargaConSoloElEnlaceDeLaPagina() {
        ShadowStatFs.registerStats(ctx.filesDir, 2_000_000, 2_000_000, 2_000_000)
        val size = LocalModelStore.MIN_SIZE + 4096
        LocalModelStore.httpForTests = { url, token ->
            calls += "$url $token"
            when {
                "/api/models/" in url -> json("""{"gated":false,"siblings":[{"rfilename":"m-web.litertlm","size":9},{"rfilename":"gemma3-1b-it-int4.litertlm","size":$size}]}""")
                url.endsWith("/resolve/main/gemma3-1b-it-int4.litertlm") -> Triple(200, size, zeros(size))
                else -> Triple(404, 0L, zeros(0))
            }
        }
        val store = LocalModelStore(ctx)
        val prog = ArrayList<Float>()
        val r = runBlocking { store.download(LocalModelStore.DEFAULT_LINK, "") { prog += it } }
        assertTrue(r.exceptionOrNull()?.toString() ?: "", r.isSuccess)
        assertEquals("gemma3-1b-it-int4.litertlm", store.name())
        assertEquals(LocalModelStore.DEFAULT_LINK, store.link())
        assertEquals(size, store.readyModel()!!.length())
        assertEquals(1f, prog.last())
        assertEquals(listOf("https://huggingface.co/api/models/litert-community/Gemma3-1B-IT?blobs=true ",
            "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.litertlm "), calls)
    }

    @Test fun siPideLicenciaLoDiceYConTokenDescarga() {
        ShadowStatFs.registerStats(ctx.filesDir, 2_000_000, 2_000_000, 2_000_000)
        val size = LocalModelStore.MIN_SIZE + 10
        LocalModelStore.httpForTests = { url, token ->
            when {
                "/api/models/" in url -> json("""{"gated":"manual","siblings":[{"rfilename":"g.litertlm","size":$size}]}""")
                token == "hf_bueno" -> Triple(200, size, zeros(size))
                else -> Triple(401, 0L, zeros(0))
            }
        }
        val store = LocalModelStore(ctx)
        val e = runBlocking { store.download(LocalModelStore.DEFAULT_LINK, "") {} }.exceptionOrNull()
        assertEquals("https://huggingface.co/litert-community/Gemma3-1B-IT", (e as ModelGatedException).page)
        // con un token que no vale (licencia sin aceptar): lo mismo
        assertTrue(runBlocking { store.download(LocalModelStore.DEFAULT_LINK, "hf_malo") {} }.exceptionOrNull() is ModelGatedException)
        assertTrue(runBlocking { store.download(LocalModelStore.DEFAULT_LINK, "hf_bueno") {} }.isSuccess)
        assertNotNull(store.readyModel())
    }

    @Test fun pantallaPideAceptarLaLicencia() {
        thisWeek()
        ModelJobs.gated = "https://huggingface.co/litert-community/Gemma3-1B-IT"
        val act = Robolectric.buildActivity(DiaryActivity::class.java).setup().get()
        val t = texts(act.window.decorView)
        assertTrue(t.toString(), t.contains("ACEPTAR LICENCIA >") && t.contains("PEGAR TOKEN >"))
        shot(act, "64_diario_ia_licencia.png")
    }
}
