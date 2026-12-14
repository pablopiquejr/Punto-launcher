package com.tinta.launcher

/**
 * Quien escribe el resumen del diario. Hay dos: el modelo local del móvil (por defecto, nada sale del teléfono)
 * y Gemini en la nube (solo si lo eliges en ajustes). Los dos reciben las mismas instrucciones ([SummaryPrompt]).
 */
interface SummaryGenerator {
    /** [notes]: las notas del periodo ya formateadas ([SummaryPrompt.notes]). */
    suspend fun generateWeeklySummary(notes: String): Result<String>

    /** Traduce frases cortas al inglés ([toEn]) o al español. Si no sabe o falla, las devuelve tal cual. */
    suspend fun translate(phrases: List<String>, toEn: Boolean): List<String> = phrases

    /** Traduce un texto entero (el resumen ya escrito). Si no sabe o falla, lo devuelve tal cual. */
    suspend fun translateText(text: String, toEn: Boolean): String = text
}

/** Errores del resumen con IA, con un código para elegir el mensaje que se muestra. */
class AiError(val code: Int, msg: String) : Exception(msg) {
    companion object {
        const val KEY = 401        // clave de Gemini no válida
        const val BUSY = 429       // saturado o límite del día
        const val REFUSED = 451    // no quiso responder
        const val NO_MODEL = 1001  // modo privado sin modelo importado
        const val LOCAL = 1002     // el modelo local falló (memoria, archivo dañado…)
    }
}
