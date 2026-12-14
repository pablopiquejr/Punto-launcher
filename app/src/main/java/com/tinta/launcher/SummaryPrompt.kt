package com.tinta.launcher

/**
 * Instrucciones únicas para el resumen del diario: las reciben igual el modelo local (LiteRT-LM)
 * y Gemini en la nube, cada uno en su campo de «instrucciones de sistema».
 * LiteRT-LM aplica solo la plantilla de chat del modelo (p. ej. los turnos de Gemma), así que aquí no hay tokens especiales.
 */
object SummaryPrompt {

    fun system(en: Boolean): String = if (en) """
        You help someone look back on a period of their wellbeing diary. Reply in English, speaking to them as "you".
        Write a short summary (120 to 200 words) in exactly these four numbered parts:
        1. The good: specific good things that happened and why they matter.
        2. What to improve: kind and practical, without judging.
        3. Goals: at most 3, the most important ones, as concrete actions.
        4. Closing: encouraging but realistic, no empty praise.
        Use only what is in the notes; do not invent anything. No emojis, no markdown, no medical advice.
        Mood scale: 1 bad, 2 so-so, 3 okay, 4 good, 5 great.
    """.trimIndent() else """
        Ayudas a alguien a repasar un periodo de su diario de bienestar. Responde en español de España, hablándole de tú.
        Escribe un resumen breve (120 a 200 palabras) con exactamente estas cuatro partes numeradas:
        1. Lo bueno: cosas buenas concretas que pasaron y por qué importan.
        2. Qué mejorar: con amabilidad y de forma práctica, sin juzgar.
        3. Objetivos: como máximo 3, los más prioritarios, como acciones concretas.
        4. Cierre: motivador pero realista, sin halagos vacíos.
        Usa solo lo que hay en las notas; no inventes nada. Sin emojis, sin markdown y sin consejos médicos.
        Escala de ánimo: 1 mal, 2 regular, 3 normal, 4 bien, 5 genial.
    """.trimIndent()

    /**
     * Las notas del periodo, ya ordenadas, que se pasan como mensaje del usuario.
     * [maxChars]: el modelo local tiene poca memoria de contexto; si no cabe, se recortan los textos
     * y, en último caso, se toman días repartidos por todo el periodo.
     */
    fun notes(s: Diary.Summary, prev: Diary.Summary?, en: Boolean, maxChars: Int = Int.MAX_VALUE): String {
        val period = when (s.span) {
            Diary.Span.WEEK -> if (en) "week" else "semana"
            Diary.Span.MONTH -> if (en) "month" else "mes"
            Diary.Span.YEAR -> if (en) "year" else "año"
        }
        val head = StringBuilder()
        head.append(if (en) "Period: $period from ${s.from} to ${s.to}. Days written: ${s.days}.\n"
            else "Periodo: $period del ${s.from} al ${s.to}. Días apuntados: ${s.days}.\n")
        if (prev != null && prev.days > 0)
            head.append(if (en) "Average mood of the previous $period: %.1f; this one: %.1f.\n".format(java.util.Locale.ROOT, prev.average, s.average)
                else "Ánimo medio del periodo anterior: %.1f; de este: %.1f.\n".format(java.util.Locale.ROOT, prev.average, s.average))
        head.append(if (en) "\nNotes:\n" else "\nNotas:\n")

        fun line(e: DiaryEntry, cut: Int): String {
            fun c(t: String) = t.replace('\n', ' ').trim().let { if (it.length > cut) it.take(cut) + "…" else it }
            val sb = StringBuilder("${e.date} · ${if (en) "mood" else "ánimo"} ${e.mood}")
            if (e.grateful.isNotBlank()) sb.append(if (en) " · good: " else " · lo bueno: ").append(c(e.grateful))
            if (e.improve.isNotBlank()) sb.append(if (en) " · to improve: " else " · a mejorar: ").append(c(e.improve))
            if (e.goal.isNotBlank()) sb.append(if (en) " · goal: " else " · objetivo: ").append(c(e.goal))
            return sb.append('\n').toString()
        }
        val room = maxChars - head.length
        for (cut in intArrayOf(400, 200, 120, 60, 30)) {
            val body = s.entries.joinToString("") { line(it, cut) }
            if (body.length <= room) return head.toString() + body
        }
        // ni recortando cabe: días repartidos por todo el periodo (el primero y el último siempre)
        val lines = s.entries.map { line(it, 30) }
        val per = lines.sumOf { it.length }.toDouble() / lines.size
        val n = (room / per).toInt().coerceIn(1, lines.size)
        val pick = (0 until n).map { i -> if (n == 1) 0 else Math.round(i * (lines.size - 1).toDouble() / (n - 1)).toInt() }.distinct()
        return head.toString() + pick.joinToString("") { lines[it] }
    }

    /** Quita el markdown que a veces se cuela (la pantalla lo pinta en letra de puntos). */
    fun clean(t: String) = t.replace(Regex("[*_#`]+"), "").replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n{3,}"), "\n\n").lines().joinToString("\n") { it.trim() }.trim()
}
