package com.tinta.launcher

import android.content.Context
import org.json.JSONObject

/**
 * Resumen del diario escrito por una IA. Dos modos:
 * - PRIVADO (por defecto): un modelo guardado en el móvil ([LocalLiteRtSummaryGenerator]). No sale nada del teléfono.
 * - NUBE: Gemini con tu clave ([GeminiApiSummaryGenerator]). Se envía a Google el texto del periodo.
 * Sin modelo (o sin IA), se ve el resumen sencillo de siempre.
 * Los resúmenes se guardan para no volver a pedirlos mientras el periodo no cambie.
 */
object DiaryAi {
    enum class Mode(val id: String) { LOCAL("local"), CLOUD("nube"), OFF("no") }

    /** Solo para pruebas: sustituye al generador (local o nube). */
    @JvmStatic var generatorForTests: SummaryGenerator? = null

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("tinta_diario", 0).also { p ->
        // claves de versiones anteriores: la de Gemini se conserva; Claude, ChatGPT y Mistral ya no se usan
        p.getString("aiKey", null)?.let { old -> p.edit().remove("aiKey").putString("aiKey_gemini", old).apply() }
        if (p.contains("aiProvider")) p.edit().remove("aiProvider")
            .remove("aiKey_claude").remove("aiKey_openai").remove("aiKey_mistral")
            .remove("aiModelUser_claude").remove("aiModelUser_openai").remove("aiModelUser_mistral")
            .remove("aiModel_openai").remove("aiModel_mistral").apply()
    }

    /** Modo elegido. Por defecto, el privado: nada sale del móvil hasta que tú eliges la nube. */
    fun mode(ctx: Context): Mode = Mode.entries.firstOrNull { it.id == prefs(ctx).getString("aiMode", null) } ?: Mode.LOCAL
    fun setMode(ctx: Context, m: Mode) { prefs(ctx).edit().putString("aiMode", m.id).apply() }

    /** Idioma en que escribe la IA: el de Punto, o siempre español o siempre inglés (algunos modelos pequeños van mejor en inglés). */
    /** En qué idioma escribe mejor el modelo del móvil. El resumen siempre sale en el idioma de Punto. */
    enum class Lang(val id: String) { ES("es"), EN("en") }
    fun lang(ctx: Context): Lang = Lang.entries.firstOrNull { it.id == prefs(ctx).getString("modelLang", null) } ?: Lang.ES
    fun setLang(ctx: Context, l: Lang) { prefs(ctx).edit().putString("modelLang", l.id).apply() }
    /** El modelo trabaja en inglés (solo el del móvil; Gemini escribe directamente en el idioma de Punto). */
    fun workEn(ctx: Context): Boolean = if (mode(ctx) == Mode.LOCAL) lang(ctx) == Lang.EN else I18n.en
    /** La IA responde en inglés. */
    fun answerEn(@Suppress("UNUSED_PARAMETER") ctx: Context): Boolean = I18n.en

    fun geminiKey(ctx: Context): String = prefs(ctx).getString("aiKey_gemini", "") ?: ""
    fun geminiModel(ctx: Context): String = prefs(ctx).getString("aiModelUser_gemini", "") ?: ""
    fun setGemini(ctx: Context, key: String, model: String) {
        prefs(ctx).edit().putString("aiKey_gemini", key.trim()).putString("aiModelUser_gemini", model.trim())
            .remove("aiModel_gemini").apply()
    }

    fun store(ctx: Context) = LocalModelStore(ctx)

    /** Hay con qué escribir el resumen ahora mismo (modelo importado, o nube con clave). */
    fun ready(ctx: Context): Boolean = generatorForTests != null && mode(ctx) != Mode.OFF || when (mode(ctx)) {
        Mode.LOCAL -> store(ctx).readyModel() != null
        Mode.CLOUD -> geminiKey(ctx).isNotBlank()
        Mode.OFF -> false
    }

    /** Quién escribe el resumen según el modo elegido (null = no hay IA). */
    fun generator(ctx: Context, en: Boolean): SummaryGenerator? {
        generatorForTests?.let { return it }
        val p = prefs(ctx)
        return when (mode(ctx)) {
            Mode.LOCAL -> LocalLiteRtSummaryGenerator(ctx, store(ctx), en)
            Mode.CLOUD -> GeminiApiSummaryGenerator(geminiKey(ctx), geminiModel(ctx), en,
                p.getString("aiModel_gemini", null)) { m -> p.edit().putString("aiModel_gemini", m).apply() }
            Mode.OFF -> null
        }
    }

    /** Quién firma el resumen (cambia la huella: otro modo u otro modelo, otro resumen). */
    fun author(ctx: Context): String = when (mode(ctx)) {
        Mode.LOCAL -> "local:" + store(ctx).name() + ":" + store(ctx).size() + ":" + lang(ctx).id
        Mode.CLOUD -> "gemini:" + geminiModel(ctx)
        Mode.OFF -> ""
    }

    /** Huella del contenido del periodo: si cambia algo, el resumen guardado deja de valer. */
    fun signature(s: Diary.Summary, en: Boolean, who: String = "") =
        "$who|${s.span}|${s.from}|$en|" + s.entries.joinToString("\u0001") { "${it.date}|${it.mood}|${it.grateful}|${it.improve}|${it.goal}" }.hashCode()

    // ------------------------------------------------------------ resúmenes guardados
    private fun cacheFile(ctx: Context) = java.io.File(ctx.filesDir, "diario_ia.json")

    fun cached(ctx: Context, sig: String): String? = try {
        val f = cacheFile(ctx)
        if (!f.exists()) null else JSONObject(f.readText()).optJSONObject(sig)?.optString("t")?.takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    /** Lo que se le envió a la IA para escribir ese resumen (para poder verlo) y cuántas notas se tradujeron antes. */
    class Sent(val draft: String, val translated: Boolean, val original: String)
    fun sent(ctx: Context, sig: String): Sent? = try {
        val f = cacheFile(ctx)
        if (!f.exists()) null else JSONObject(f.readText()).optJSONObject(sig)?.let { o ->
            o.optString("d").takeIf { it.isNotBlank() }?.let { Sent(it, o.optInt("tr", 0) > 0, o.optString("o")) } }
    } catch (_: Exception) { null }

    /** [sent]: lo que se le envió; [original]: lo que escribió el modelo antes de traducirlo al idioma de Punto. */
    fun store(ctx: Context, sig: String, text: String, sent: String? = null, translated: Int = 0, original: String = "") {
        try {
            val f = cacheFile(ctx)
            val o = if (f.exists()) try { JSONObject(f.readText()) } catch (_: Exception) { JSONObject() } else JSONObject()
            o.put(sig, JSONObject().put("t", text).put("at", System.currentTimeMillis())
                .apply { if (sent != null) put("d", sent).put("tr", translated).put("o", original) })
            // como mucho 60 resúmenes guardados: se quitan los más viejos
            if (o.length() > 60) {
                val keys = o.keys().asSequence().toList().sortedBy { o.optJSONObject(it)?.optLong("at") ?: 0L }
                keys.take(o.length() - 60).forEach { o.remove(it) }
            }
            f.writeText(o.toString())
        } catch (_: Exception) { }
    }

    /** Mensaje corto para cuando no se pudo escribir el resumen. */
    fun errorText(e: Throwable): String = when ((e as? AiError)?.code) {
        AiError.KEY, 403 -> "La clave de Gemini no es válida. Revísala en el apartado RESUMEN CON IA."
        AiError.BUSY -> "Gemini está saturado o has llegado a tu límite de hoy. Prueba más tarde."
        AiError.REFUSED -> "La IA no ha querido hacer este resumen. Mientras, tienes el resumen sencillo."
        AiError.NO_MODEL -> "Para el resumen privado hace falta descargar el modelo."
        AiError.LOCAL -> "El modelo del móvil no ha podido escribir el resumen (puede que le falte memoria). Mientras, tienes el resumen sencillo."
        else -> "No se pudo conectar con Gemini. Mientras, tienes el resumen sencillo."
    }
}
