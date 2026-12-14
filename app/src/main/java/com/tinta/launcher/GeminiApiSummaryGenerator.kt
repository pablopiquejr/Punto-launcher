package com.tinta.launcher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Modo nube: Gemini con la clave del usuario. Solo se usa si se elige en ajustes;
 * entonces se envía a Google el texto del periodo que se resume.
 */
class GeminiApiSummaryGenerator(
    private val key: String,
    /** Modelo elegido a mano (vacío = el Flash más reciente). */
    private val model: String,
    private val en: Boolean,
    /** Último modelo que funcionó (para ir directo la próxima vez). */
    private val remembered: String?,
    private val remember: (String) -> Unit,
) : SummaryGenerator {

    override suspend fun generateWeeklySummary(notes: String): Result<String> = withContext(Dispatchers.IO) {
        try { Result.success(generate(notes)) } catch (e: Exception) { Result.failure(e) }
    }

    fun generate(notes: String): String {
        if (key.isBlank()) throw AiError(AiError.KEY, "sin clave")
        val tried = HashSet<String>()
        fun tryModel(m: String): String? {
            tried += m
            val (code, txt) = http("POST", "${BASE}models/$m:generateContent", body(notes))
            if (code in 200..299) { remember(m); return parse(txt).takeIf { it.isNotBlank() } }
            if (keyError(code, txt)) throw AiError(AiError.KEY, "clave no válida")
            if (model.isNotBlank()) throw AiError(code, txt.take(200)) // modelo elegido a mano: sin probar otros
            if (code == 404 || code == 400 || code == 429 || code >= 500) return null // probar con otro modelo
            throw AiError(code, txt.take(200))
        }
        if (model.isNotBlank()) return tryModel(model) ?: throw AiError(0, "sin respuesta")
        remembered?.let { m -> tryModel(m)?.let { return it } }
        if (ALIAS !in tried) tryModel(ALIAS)?.let { return it }
        val (lc, lt) = http("GET", "${BASE}models?pageSize=200", null)
        if (keyError(lc, lt)) throw AiError(AiError.KEY, "clave no válida")
        if (lc !in 200..299) throw AiError(lc, "sin conexión")
        val rest = pickModels(lt).filter { it !in tried }.take(4)
        for (m in rest) tryModel(m)?.let { return it }
        throw AiError(if (rest.isNotEmpty()) AiError.BUSY else 404, "ningún modelo disponible")
    }

    /** Petición con las instrucciones comunes como instrucciones de sistema y las notas como mensaje. */
    fun body(notes: String): String = JSONObject()
        .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SummaryPrompt.system(en)))))
        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", notes)))))
        .put("generationConfig", JSONObject().put("temperature", 0.7).put("maxOutputTokens", 4096))
        .toString()

    private fun keyError(code: Int, txt: String) =
        code == 401 || code == 403 || (code == 400 && ("API_KEY" in txt || "api key" in txt.lowercase()))

    private fun http(method: String, url: String, body: String?): Pair<Int, String> {
        transportForTests?.let { return it(method, url, body) }
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.requestMethod = method
            con.connectTimeout = 15000; con.readTimeout = 60000
            con.setRequestProperty("x-goog-api-key", key)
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

    companion object {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta/"
        /** Alias que Google mantiene apuntando al Flash más reciente; si falla, se busca en la lista de modelos. */
        const val ALIAS = "gemini-flash-latest"

        /** Solo para pruebas: sustituye la red. Recibe (método, url, cuerpo) y devuelve (código, respuesta). */
        @JvmStatic var transportForTests: ((String, String, String?) -> Pair<Int, String>)? = null

        /** Los Flash que tiene la clave, del más nuevo al más viejo (sin «lite» primero). */
        fun pickModels(listJson: String): List<String> {
            val arr = JSONObject(listJson).optJSONArray("models") ?: return emptyList()
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val name = m.optString("name").removePrefix("models/")
                val methods = m.optJSONArray("supportedGenerationMethods")
                val gen = methods == null || (0 until methods.length()).any { methods.optString(it) == "generateContent" }
                if (gen && name.startsWith("gemini") && "flash" in name && listOf("image", "tts", "audio", "live").none { it in name }) out += name
            }
            fun version(n: String) = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(n)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
            return out.sortedWith(compareBy<String> { "lite" in it }.thenByDescending { version(it) }
                .thenBy { "preview" in it || "exp" in it }.thenBy { it.length })
        }

        /** Texto de la respuesta (sin las partes de «pensamiento»), limpio de markdown. */
        fun parse(json: String): String {
            val o = JSONObject(json)
            val cand = o.optJSONArray("candidates")?.optJSONObject(0)
                ?: throw AiError(AiError.REFUSED, o.optJSONObject("promptFeedback")?.optString("blockReason") ?: "sin respuesta")
            val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.optBoolean("thought")) continue
                sb.append(p.optString("text"))
            }
            return SummaryPrompt.clean(sb.toString())
        }
    }
}
