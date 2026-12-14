package com.tinta.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Resumen del diario escrito por una IA (Gemini, con la clave gratuita del usuario).
 * Solo se envía el texto del periodo que se resume, y solo si hay clave puesta.
 * El resultado se guarda para no volver a pedirlo mientras el periodo no cambie.
 */
object DiaryAi {
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/"
    /** Alias que Google mantiene apuntando al Flash más reciente; si falla, se busca en la lista de modelos. */
    private const val ALIAS = "gemini-flash-latest"

    /** Solo para pruebas: sustituye la red. Recibe (método, url, cuerpo) y devuelve (código, respuesta). */
    var transportForTests: ((String, String, String?) -> Pair<Int, String>)? = null

    /** Proveedores de IA: cada uno con su clave y su modelo predeterminado (o uno que elijas). */
    enum class Provider(val id: String, val label: String, val company: String, val keyHint: String, val where: String) {
        GEMINI("gemini", "GEMINI", "Google", "AIza…", "aistudio.google.com > Get API key"),
        CLAUDE("claude", "CLAUDE", "Anthropic", "sk-ant-…", "platform.claude.com > API keys"),
        OPENAI("openai", "CHATGPT", "OpenAI", "sk-…", "platform.openai.com > API keys"),
        MISTRAL("mistral", "MISTRAL", "Mistral AI", "…", "console.mistral.ai > API keys");
        companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
    }
    /** Modelo predeterminado de cada proveedor (vacío = se elige solo el más reciente). */
    fun defaultModel(p: Provider) = when (p) {
        Provider.GEMINI -> ALIAS
        Provider.CLAUDE -> "claude-opus-5-5"
        Provider.OPENAI -> ""
        Provider.MISTRAL -> "mistral-large-latest"
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("tinta_diario", 0).also { p ->
        // la clave de la primera versión (solo Gemini) pasa a ser la de Gemini
        p.getString("aiKey", null)?.let { old ->
            p.edit().remove("aiKey").putString("aiKey_gemini", old).apply { if (old.isNotBlank()) putString("aiProvider", "gemini") }.apply()
        }
    }
    fun provider(ctx: Context): Provider? = Provider.of(prefs(ctx).getString("aiProvider", null))
    fun key(ctx: Context, p: Provider? = provider(ctx)): String = if (p == null) "" else prefs(ctx).getString("aiKey_${p.id}", "") ?: ""
    fun model(ctx: Context, p: Provider): String = prefs(ctx).getString("aiModelUser_${p.id}", "") ?: ""
    /** Elige proveedor, clave y modelo (vacío = el predeterminado). Proveedor null = sin IA. */
    fun configure(ctx: Context, p: Provider?, key: String = "", model: String = "") {
        val e = prefs(ctx).edit()
        if (p == null) e.remove("aiProvider") else {
            e.putString("aiProvider", p.id).putString("aiKey_${p.id}", key.trim()).putString("aiModelUser_${p.id}", model.trim())
                .remove("aiModel_${p.id}")
        }
        e.apply()
        cacheFile(ctx).delete()
    }
    /** Compatibilidad: poner una clave de Gemini (vacía = quitar la IA). */
    fun setKey(ctx: Context, k: String) = configure(ctx, if (k.isBlank()) null else Provider.GEMINI, k)
    fun enabled(ctx: Context) = provider(ctx) != null && key(ctx).isNotBlank()

    // ------------------------------------------------------------ texto que se envía
    /** Huella del contenido del periodo: si cambia algo, el resumen guardado deja de valer. */
    fun signature(s: Diary.Summary, en: Boolean, who: String = "") =
        "$who|${s.span}|${s.from}|$en|" + s.entries.joinToString("\u0001") { "${it.date}|${it.mood}|${it.grateful}|${it.improve}|${it.goal}" }.hashCode()

    fun prompt(s: Diary.Summary, prev: Diary.Summary?, en: Boolean): String {
        val period = when (s.span) {
            Diary.Span.WEEK -> if (en) "week" else "semana"
            Diary.Span.MONTH -> if (en) "month" else "mes"
            Diary.Span.YEAR -> if (en) "year" else "año"
        }
        val sb = StringBuilder()
        if (en) {
            sb.append("You are a warm, sensible friend helping someone look back on their $period through their wellbeing diary. ")
            sb.append("Write a short reflection in English (90 to 140 words), speaking directly to them (\"you\"), in natural flowing prose: one or two paragraphs, no lists, no headings, no markdown, no emojis.\n")
            sb.append("- If it went well, help them be grateful: mention the specific good things they wrote and why they matter.\n")
            sb.append("- If it was hard, be kind and encouraging without minimizing it; remind them of the good things that still happened and suggest one gentle, concrete step based on what they wanted to improve.\n")
            sb.append("- Mention what they were working towards and acknowledge progress or effort.\n")
            sb.append("- Notice patterns (better days, recurring things) if there are any.\n")
            sb.append("- Use only what is in the diary; do not invent facts. Do not give medical advice.\n\n")
            sb.append("Mood scale: 1 bad, 2 so-so, 3 okay, 4 good, 5 great.\n")
        } else {
            sb.append("Eres un amigo cercano y sensato que ayuda a alguien a repasar su $period a partir de su diario de bienestar. ")
            sb.append("Escribe una reflexión breve en español de España (90 a 140 palabras), hablándole de tú, en prosa natural: uno o dos párrafos, sin listas, sin títulos, sin markdown y sin emojis.\n")
            sb.append("- Si ha ido bien, ayúdale a agradecerlo: menciona las cosas buenas concretas que escribió y por qué importan.\n")
            sb.append("- Si ha costado, sé amable y anímale sin quitarle importancia; recuérdale lo bueno que pasó igualmente y propón un paso pequeño y concreto a partir de lo que quería mejorar.\n")
            sb.append("- Menciona lo que quería conseguir y reconoce el avance o el esfuerzo.\n")
            sb.append("- Si ves patrones (días mejores, cosas que se repiten), coméntalos.\n")
            sb.append("- Usa solo lo que hay en el diario; no inventes nada. No des consejos médicos.\n\n")
            sb.append("Escala de ánimo: 1 mal, 2 regular, 3 normal, 4 bien, 5 genial.\n")
        }
        sb.append(if (en) "Period: ${s.from} to ${s.to}. Days written: ${s.days}.\n" else "Periodo: del ${s.from} al ${s.to}. Días apuntados: ${s.days}.\n")
        if (prev != null && prev.days > 0)
            sb.append(if (en) "Average mood of the previous $period: %.1f; this $period: %.1f.\n".format(prev.average, s.average)
                else "Ánimo medio ${if (s.span == Diary.Span.WEEK) "de la semana anterior" else "del periodo anterior"}: %.1f; ahora: %.1f.\n".format(prev.average, s.average))
        sb.append(if (en) "\nDiary:\n" else "\nDiario:\n")
        // en un año caben muchas entradas: se recorta cada texto para no pasarse del límite
        val cut = if (s.entries.size > 120) 80 else if (s.entries.size > 40) 140 else 400
        fun c(t: String) = t.replace('\n', ' ').trim().let { if (it.length > cut) it.take(cut) + "…" else it }
        for (e in s.entries) {
            sb.append("${e.date} · ${if (en) "mood" else "ánimo"} ${e.mood}")
            if (e.grateful.isNotBlank()) sb.append(if (en) " · grateful for: " else " · agradecido por: ").append(c(e.grateful))
            if (e.improve.isNotBlank()) sb.append(if (en) " · could improve: " else " · podría mejorar: ").append(c(e.improve))
            if (e.goal.isNotBlank()) sb.append(if (en) " · wants to achieve: " else " · quiere conseguir: ").append(c(e.goal))
            sb.append('\n')
        }
        return sb.toString()
    }

    // ------------------------------------------------------------ red
    class AiError(val code: Int, msg: String) : Exception(msg)

    private fun http(method: String, url: String, key: String, body: String?): Pair<Int, String> =
        http(method, url, mapOf("x-goog-api-key" to key), body)

    private fun http(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String> {
        transportForTests?.let { return it(method, url, body) }
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.requestMethod = method
            con.connectTimeout = 15000; con.readTimeout = 60000
            headers.forEach { (k, v) -> con.setRequestProperty(k, v) }
            if (body != null) {
                con.doOutput = true
                con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                con.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = con.responseCode
            val txt = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to txt
        } finally { con.disconnect() }
    }

    /** Los Flash que tiene la clave, del más nuevo al más viejo (sin «lite» primero). */
    fun pickModels(listJson: String): List<String> {
        val arr = JSONObject(listJson).optJSONArray("models") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val name = m.optString("name").removePrefix("models/")
            val methods = m.optJSONArray("supportedGenerationMethods")
            val gen = methods == null || (0 until methods.length()).any { methods.optString(it) == "generateContent" }
            if (gen && name.startsWith("gemini") && "flash" in name && "image" !in name && "tts" !in name && "audio" !in name && "live" !in name) out += name
        }
        fun version(n: String) = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        return out.sortedWith(compareBy<String> { "lite" in it }.thenByDescending { version(it) }.thenBy { "preview" in it || "exp" in it }.thenBy { it.length })
    }

    private fun body(prompt: String): String = JSONObject()
        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        .put("generationConfig", JSONObject().put("temperature", 0.8).put("maxOutputTokens", 4096))
        .toString()

    /** Texto de la respuesta (sin las partes de «pensamiento»), limpio de markdown. */
    fun parse(json: String): String {
        val o = JSONObject(json)
        val cand = o.optJSONArray("candidates")?.optJSONObject(0) ?: throw AiError(0, o.optJSONObject("promptFeedback")?.optString("blockReason") ?: "sin respuesta")
        val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (p.optBoolean("thought")) continue
            sb.append(p.optString("text"))
        }
        return clean(sb.toString())
    }

    fun clean(t: String) = t.replace(Regex("[*_#`]+"), "").replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n{3,}"), "\n\n").lines().joinToString("\n") { it.trim() }.trim()

    /** Pide el resumen al proveedor elegido (en un hilo de fondo: hace red). */
    fun generate(ctx: Context, prompt: String): String {
        val p = provider(ctx) ?: throw AiError(401, "sin proveedor")
        val key = key(ctx, p)
        if (key.isBlank()) throw AiError(401, "sin clave")
        val chosen = model(ctx, p)
        return when (p) {
            Provider.GEMINI -> gemini(ctx, key, chosen, prompt)
            Provider.CLAUDE -> claude(key, chosen.ifBlank { defaultModel(p) }, prompt)
            Provider.OPENAI -> openAiLike(ctx, p, "https://api.openai.com/v1/", key, chosen, prompt)
            Provider.MISTRAL -> openAiLike(ctx, p, "https://api.mistral.ai/v1/", key, chosen.ifBlank { defaultModel(p) }, prompt)
        }
    }

    private fun keyError(code: Int, txt: String) =
        code == 401 || code == 403 || (code == 400 && ("API_KEY" in txt || "api key" in txt.lowercase()))

    // ---------- Gemini (Google)
    private fun gemini(ctx: Context, key: String, chosen: String, prompt: String): String {
        val p = prefs(ctx)
        val tried = HashSet<String>()
        fun tryModel(m: String): String? {
            tried += m
            val (code, txt) = http("POST", "${BASE}models/$m:generateContent", key, body(prompt))
            if (code in 200..299) { p.edit().putString("aiModel_gemini", m).apply(); return parse(txt).takeIf { it.isNotBlank() } }
            if (keyError(code, txt)) throw AiError(401, "clave no válida")
            if (chosen.isNotBlank()) throw AiError(code, txt.take(200)) // modelo elegido a mano: sin probar otros
            if (code == 404 || code == 400 || code == 429 || code >= 500) return null // probar con otro modelo
            throw AiError(code, txt.take(200))
        }
        if (chosen.isNotBlank()) return tryModel(chosen) ?: throw AiError(0, "sin respuesta")
        p.getString("aiModel_gemini", null)?.let { m -> tryModel(m)?.let { return it } }
        if (ALIAS !in tried) tryModel(ALIAS)?.let { return it }
        val (lc, lt) = http("GET", "${BASE}models?pageSize=200", key, null)
        if (keyError(lc, lt)) throw AiError(401, "clave no válida")
        if (lc !in 200..299) throw AiError(lc, "sin conexión")
        val rest = pickModels(lt).filter { it !in tried }.take(4)
        for (m in rest) tryModel(m)?.let { return it }
        throw AiError(if (rest.isNotEmpty()) 429 else 404, "ningún modelo disponible")
    }

    // ---------- Claude (Anthropic): Messages API
    /** Modelos con respaldo automático si la petición se rechaza por seguridad. */
    private val CLAUDE_FALLBACK = setOf("claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5", "claude-fable-5-1", "claude-fable-5-2")

    fun claudeBody(model: String, prompt: String): String = JSONObject()
        .put("model", model)
        .put("max_tokens", 16000)
        // un resumen corto no necesita pensar mucho
        .put("output_config", JSONObject().put("effort", "low"))
        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        .apply { if (model in CLAUDE_FALLBACK) put("fallbacks", "default") }
        .toString()

    private fun claude(key: String, model: String, prompt: String): String {
        val headers = mutableMapOf("x-api-key" to key, "anthropic-version" to "2026-10-21")
        if (model in CLAUDE_FALLBACK) headers["anthropic-beta"] = "server-side-fallback-2026-07-01"
        val (code, txt) = http("POST", "https://api.anthropic.com/v1/messages", headers, claudeBody(model, prompt))
        if (code == 401 || code == 403) throw AiError(401, "clave no válida")
        if (code == 429 || code == 529 || code >= 500) throw AiError(429, "ocupado")
        if (code !in 200..299) throw AiError(code, txt.take(200))
        return parseClaude(txt)
    }

    fun parseClaude(json: String): String {
        val o = JSONObject(json)
        if (o.optString("stop_reason") == "refusal") throw AiError(451, "rechazado")
        val content = o.optJSONArray("content") ?: JSONArray()
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            if (b.optString("type") == "text") sb.append(b.optString("text"))
        }
        return clean(sb.toString()).ifBlank { throw AiError(0, "sin respuesta") }
    }

    // ---------- ChatGPT (OpenAI) y Mistral: chat completions
    /** El GPT más nuevo de la lista (sin variantes de audio, imagen, búsqueda…). */
    fun pickOpenAi(listJson: String): String? {
        val arr = JSONObject(listJson).optJSONArray("data") ?: return null
        val ids = (0 until arr.length()).map { arr.getJSONObject(it).optString("id") }
            .filter { Regex("^gpt-\\d").containsMatchIn(it) && listOf("audio", "realtime", "search", "transcribe", "tts", "image", "codex", "instruct", "nano")
                .none { bad -> bad in it } && !Regex("-\\d{4}-\\d{2}-\\d{2}$").containsMatchIn(it) }
        fun version(n: String) = Regex("^gpt-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        return ids.sortedWith(compareByDescending<String> { version(it) }.thenBy { it.length }).firstOrNull()
    }

    private fun openAiLike(ctx: Context, p: Provider, base: String, key: String, chosen: String, prompt: String): String {
        val auth = mapOf("Authorization" to "Bearer $key")
        var model = chosen
        if (model.isBlank()) {
            model = prefs(ctx).getString("aiModel_${p.id}", null) ?: run {
                val (lc, lt) = http("GET", "${base}models", auth, null)
                if (lc == 401 || lc == 403) throw AiError(401, "clave no válida")
                (if (lc in 200..299) pickOpenAi(lt) else null) ?: "gpt-5-mini"
            }
        }
        val body = JSONObject().put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt))).toString()
        val (code, txt) = http("POST", "${base}chat/completions", auth, body)
        if (code == 401 || code == 403) throw AiError(401, "clave no válida")
        if (code == 429 || code >= 500) throw AiError(429, "ocupado")
        if (code == 404 && chosen.isBlank()) prefs(ctx).edit().remove("aiModel_${p.id}").apply()
        if (code !in 200..299) throw AiError(code, txt.take(200))
        if (chosen.isBlank()) prefs(ctx).edit().putString("aiModel_${p.id}", model).apply()
        val msg = JSONObject(txt).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        return clean(msg?.optString("content") ?: "").ifBlank { throw AiError(0, "sin respuesta") }
    }

    // ------------------------------------------------------------ resúmenes guardados
    private fun cacheFile(ctx: Context) = java.io.File(ctx.filesDir, "diario_ia.json")

    fun cached(ctx: Context, sig: String): String? = try {
        val f = cacheFile(ctx)
        if (!f.exists()) null else JSONObject(f.readText()).optJSONObject(sig)?.optString("t")?.takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    fun store(ctx: Context, sig: String, text: String) {
        try {
            val f = cacheFile(ctx)
            val o = if (f.exists()) try { JSONObject(f.readText()) } catch (_: Exception) { JSONObject() } else JSONObject()
            o.put(sig, JSONObject().put("t", text).put("at", System.currentTimeMillis()))
            // como mucho 60 resúmenes guardados: se quitan los más viejos
            if (o.length() > 60) {
                val keys = o.keys().asSequence().toList().sortedBy { o.optJSONObject(it)?.optLong("at") ?: 0L }
                keys.take(o.length() - 60).forEach { o.remove(it) }
            }
            f.writeText(o.toString())
        } catch (_: Exception) { }
    }

    /** Mensaje corto para cuando no se pudo pedir el resumen. */
    fun errorText(e: Throwable): String = when ((e as? AiError)?.code) {
        401, 403 -> "La clave no es válida. Revísala en el apartado RESUMEN CON IA."
        429 -> "La IA está saturada o has llegado a tu límite de hoy. Prueba más tarde."
        451 -> "La IA no ha querido hacer este resumen. Mientras, tienes el resumen sencillo."
        else -> "No se pudo conectar con la IA. Mientras, tienes el resumen sencillo."
    }
}
