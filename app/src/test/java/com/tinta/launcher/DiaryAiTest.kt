package com.tinta.launcher

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiaryAiTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val calls = ArrayList<String>()

    @Before fun clean() { File(ctx.filesDir, "diario.txt").delete(); DiaryAi.setKey(ctx, "") }
    @After fun after() { DiaryAi.transportForTests = null; DiaryAi.setKey(ctx, ""); File(ctx.filesDir, "diario.txt").delete() }

    private fun ok(text: String) = """{"candidates":[{"content":{"parts":[{"text":"pensando...","thought":true},{"text":${org.json.JSONObject.quote(text)}}]}}]}"""

    private fun week(): Diary.Summary {
        val mon = LocalDate.of(2026, 3, 2)
        Diary.save(ctx, DiaryEntry(mon, 5, "Comida con mis padres", "Dormir antes", "Leer 20 páginas"))
        Diary.save(ctx, DiaryEntry(mon.plusDays(1), 2, "Un café con Laura", "", ""))
        return Diary.summary(ctx, Diary.Span.WEEK, mon)
    }

    @Test fun elPromptLlevaElDiarioYLasInstrucciones() {
        val p = DiaryAi.prompt(week(), null, en = false)
        assertTrue(p, p.contains("semana") && p.contains("de tú"))
        assertTrue(p, p.contains("2026-03-02 · ánimo 5 · agradecido por: Comida con mis padres · podría mejorar: Dormir antes · quiere conseguir: Leer 20 páginas"))
        assertTrue(p, p.contains("2026-03-03 · ánimo 2 · agradecido por: Un café con Laura\n"))
        assertTrue(DiaryAi.prompt(week(), null, en = true).contains("Write a short reflection in English"))
    }

    @Test fun eligeElFlashMasNuevoSiElAliasNoExiste() {
        val list = """{"models":[
            {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-flash-lite","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-flash-image","supportedGenerationMethods":["generateContent"]},
            {"name":"models/gemini-3.6-pro","supportedGenerationMethods":["generateContent"]},
            {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}"""
        assertEquals(listOf("gemini-3.6-flash", "gemini-2.5-flash", "gemini-3.6-flash-lite"), DiaryAi.pickModels(list))
        DiaryAi.setKey(ctx, "clave")
        DiaryAi.transportForTests = { m, url, _ ->
            calls += "$m ${url.substringAfter("v1beta/")}"
            when {
                "gemini-flash-latest" in url -> 404 to "{}"
                m == "GET" -> 200 to list
                "gemini-3.6-flash:" in url -> 200 to ok("Ha sido una **semana** bonita.\n\n\n\nGracias.")
                else -> 500 to ""
            }
        }
        assertEquals("Ha sido una semana bonita.\n\nGracias.", DiaryAi.generate(ctx, "hola"))
        assertEquals(listOf("POST models/gemini-flash-latest:generateContent", "GET models?pageSize=200", "POST models/gemini-3.6-flash:generateContent"), calls)
        // la segunda vez va directo al modelo que funcionó
        calls.clear(); DiaryAi.generate(ctx, "otra")
        assertEquals(listOf("POST models/gemini-3.6-flash:generateContent"), calls)
    }

    @Test fun claveMalaDaUnErrorClaro() {
        DiaryAi.setKey(ctx, "mala")
        DiaryAi.transportForTests = { _, _, _ -> 400 to """{"error":{"code":400,"message":"API key not valid","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}""" }
        val e = try { DiaryAi.generate(ctx, "x"); null } catch (e: Exception) { e }
        assertTrue(DiaryAi.errorText(e!!).contains("no es válida"))
    }

    @Test fun claudeConSuClave() {
        DiaryAi.configure(ctx, DiaryAi.Provider.CLAUDE, "sk-ant-x")
        assertTrue(DiaryAi.enabled(ctx))
        var sent = ""
        DiaryAi.transportForTests = { m, url, body ->
            calls += "$m $url"; sent = body ?: ""
            200 to """{"content":[{"type":"thinking","thinking":""},{"type":"text","text":"Una semana con *mucho* cariño."}],"stop_reason":"end_turn"}"""
        }
        assertEquals("Una semana con mucho cariño.", DiaryAi.generate(ctx, "hola"))
        assertEquals(listOf("POST https://api.anthropic.com/v1/messages"), calls)
        val b = org.json.JSONObject(sent)
        assertEquals("claude-opus-5-5", b.getString("model"))
        assertEquals("default", b.getString("fallbacks"))
        assertEquals("low", b.getJSONObject("output_config").getString("effort"))
        assertFalse(b.has("temperature"))
        // con otro modelo elegido a mano (sin respaldo automático)
        DiaryAi.configure(ctx, DiaryAi.Provider.CLAUDE, "sk-ant-x", "claude-haiku-5-5")
        DiaryAi.generate(ctx, "hola")
        assertEquals("claude-haiku-5-5", org.json.JSONObject(sent).getString("model"))
        assertFalse(org.json.JSONObject(sent).has("fallbacks"))
        // si lo rechaza, error claro
        DiaryAi.transportForTests = { _, _, _ -> 200 to """{"content":[],"stop_reason":"refusal"}""" }
        val e = try { DiaryAi.generate(ctx, "x"); null } catch (e: Exception) { e }
        assertTrue(DiaryAi.errorText(e!!).contains("no ha querido"))
    }

    @Test fun chatGptEligeElModeloMasNuevo() {
        val list = """{"data":[{"id":"gpt-4o"},{"id":"gpt-5.2"},{"id":"gpt-5.2-mini"},{"id":"gpt-5.2-2026-03-01"},{"id":"gpt-5.2-realtime"},{"id":"o3"},{"id":"dall-e-3"}]}"""
        assertEquals("gpt-5.2", DiaryAi.pickOpenAi(list))
        DiaryAi.configure(ctx, DiaryAi.Provider.OPENAI, "sk-x")
        var sent = ""
        DiaryAi.transportForTests = { m, url, body ->
            calls += "$m $url"; if (body != null) sent = body
            if (m == "GET") 200 to list else 200 to """{"choices":[{"message":{"role":"assistant","content":"Bien hecho esta semana."}}]}"""
        }
        assertEquals("Bien hecho esta semana.", DiaryAi.generate(ctx, "hola"))
        assertEquals("gpt-5.2", org.json.JSONObject(sent).getString("model"))
        assertEquals(listOf("GET https://api.openai.com/v1/models", "POST https://api.openai.com/v1/chat/completions"), calls)
        // Mistral usa su modelo predeterminado
        DiaryAi.configure(ctx, DiaryAi.Provider.MISTRAL, "m-x"); calls.clear()
        DiaryAi.generate(ctx, "hola")
        assertEquals(listOf("POST https://api.mistral.ai/v1/chat/completions"), calls)
        assertEquals("mistral-large-latest", org.json.JSONObject(sent).getString("model"))
    }

    @Test fun laPantallaMuestraElResumenDeGemini() {
        val s = week()
        DiaryAi.setKey(ctx, "clave")
        DiaryAi.transportForTests = { _, _, _ -> 200 to ok("Qué semana tan tuya: la comida con tus padres fue un regalo.") }
        val prev = Diary.summary(ctx, Diary.Span.WEEK, s.from.minusDays(7))
        val sig = DiaryAi.signature(s, false)
        DiaryAi.store(ctx, sig, DiaryAi.generate(ctx, DiaryAi.prompt(s, prev, false)))
        assertEquals("Qué semana tan tuya: la comida con tus padres fue un regalo.", DiaryAi.cached(ctx, sig))
        // si cambias algo del periodo, el guardado ya no vale
        Diary.save(ctx, DiaryEntry(s.from.plusDays(2), 4, "Paseo", "", ""))
        assertNotEquals(sig, DiaryAi.signature(Diary.summary(ctx, Diary.Span.WEEK, s.from), false))
    }
}
