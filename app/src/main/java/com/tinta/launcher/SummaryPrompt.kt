package com.tinta.launcher

/**
 * Instrucciones únicas para el resumen del diario: las reciben igual el modelo local (LiteRT-LM)
 * y Gemini en la nube, cada uno en su campo de «instrucciones de sistema».
 * LiteRT-LM aplica solo la plantilla de chat del modelo (p. ej. los turnos de Gemma), así que aquí no hay tokens especiales.
 */
object SummaryPrompt {

    fun system(en: Boolean): String = if (en) """
        You help someone look back on a period of their wellbeing diary. Reply in English, in the second person, speaking to them as "you".
        Their notes are written in the first person ("my parents"): when you mention them, switch to "you" ("your parents").
        Write a short summary (120 to 200 words) in exactly these four numbered parts:
        1. The good: specific good things that happened and why they matter.
        2. What to improve: kind and practical, without judging.
        3. Goals: at most 3, the most important ones, as concrete actions.
        4. Closing: encouraging but realistic, no empty praise.
        Use only what is in the notes; do not invent anything. No emojis, no markdown, no medical advice.
        Mood scale: 1 bad, 2 so-so, 3 okay, 4 good, 5 great.
    """.trimIndent() else """
        Ayudas a alguien a repasar un periodo de su diario de bienestar. Responde en español de España, en segunda persona, hablándole de tú (nunca de usted).
        Sus notas están escritas en primera persona («mis padres»): al contarlas, pásalas a tú («tus padres»).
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

    // ------------------------------------------------------------ modelo pequeño del móvil
    /*
     * Un modelo de 1B no sabe resumir bien un diario entero. Así que la app le da todo hecho:
     * elige lo que hay que decir (cómo ha ido, lo bueno, qué mejorar, objetivos y un cierre) y lo escribe en un borrador.
     * El modelo solo tiene que contarlo con palabras cálidas y naturales: no piensa, solo redacta.
     */

    /** Instrucciones para el modelo pequeño: reescribir el borrador, sin añadir nada. */
    fun rewrite(en: Boolean): String = if (en) """
        Rewrite the notes below as one short, warm message to a friend.
        Write in English, in the second person, speaking to them as "you". Never talk about yourself.
        One paragraph, 4 to 6 sentences. Keep the same order.
        Use only what the notes say. Do not add anything. No lists, no emojis, no titles.
    """.trimIndent() else """
        Reescribe las notas de abajo como un mensaje corto y cariñoso para un amigo.
        Escribe en español de España y en segunda persona, hablándole de tú (tú, tu, te, contigo). Nunca uses usted ni hables de ti.
        Un solo párrafo, de 4 a 6 frases. Mantén el mismo orden.
        Usa solo lo que dicen las notas. No añadas nada. Sin listas, sin emojis, sin títulos.
    """.trimIndent()

    private val ES_YOU = mapOf("mi" to "tu", "mis" to "tus", "me" to "te", "conmigo" to "contigo", "yo" to "tú",
        "mío" to "tuyo", "mía" to "tuya", "míos" to "tuyos", "mías" to "tuyas")
    private val EN_YOU = mapOf("i" to "you", "my" to "your", "me" to "you", "mine" to "yours", "myself" to "yourself",
        "i'm" to "you're", "i've" to "you've", "i'll" to "you'll", "i'd" to "you'd", "am" to "are")

    /**
     * Pasa una nota de primera a segunda persona en lo fácil (mis padres → tus padres, my mum → your mum),
     * para que el modelo pequeño no tenga que pensarlo. Los verbos los ajusta él.
     */
    fun toYou(t: String, en: Boolean): String {
        val map = if (en) EN_YOU else ES_YOU
        return Regex("[\\p{L}']+").replace(t) { m ->
            val w = m.value
            val r = map[w.lowercase()] ?: return@replace w
            // «am» solo cambia detrás de «I» (ya cambiado a «you»)
            if (en && w.lowercase() == "am" && !t.substring(0, m.range.first).trimEnd().lowercase().endsWith("i")) return@replace w
            // «I» siempre va en mayúscula en inglés: «you» solo la lleva al empezar una frase
            val start = t.substring(0, m.range.first).trimEnd().let { it.isEmpty() || it.last() in ".!?…" }
            when {
                en && w.lowercase().let { it == "i" || it.startsWith("i'") } -> if (start) r.replaceFirstChar { it.uppercase() } else r
                w.length > 1 && w.all { !it.isLetter() || it.isUpperCase() } -> r.uppercase()
                w[0].isUpperCase() -> r.replaceFirstChar { it.uppercase() }
                else -> r
            }
        }
    }

    /** El borrador ya masticado: frases cortas con lo que hay que decir, en orden. */
    fun draft(s: Diary.Summary, prev: Diary.Summary?, en: Boolean): String {
        fun c(t: String, n: Int = 70) = toYou(t.replace('\n', ' ').trim().trimEnd('.'), en).let { if (it.length > n) it.take(n).trimEnd() + "…" else it }
        fun join(xs: List<String>) = when (xs.size) {
            0 -> ""; 1 -> xs[0]
            else -> xs.dropLast(1).joinToString(", ") + (if (en) " and " else " y ") + xs.last()
        }
        fun distinct(es: List<String>) = es.map { c(it) }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        val fem = s.span == Diary.Span.WEEK
        val period = when (s.span) {
            Diary.Span.WEEK -> if (en) "this week" else "esta semana"
            Diary.Span.MONTH -> if (en) "this month" else "este mes"
            Diary.Span.YEAR -> if (en) "this year" else "este año"
        }
        val avg = s.average
        val mood = Diary.moodName(Math.round(avg).coerceIn(1, 5)).lowercase()
        val moodEn = mapOf("mal" to "bad", "regular" to "so-so", "normal" to "okay", "bien" to "good", "genial" to "great")[mood] ?: mood
        val many = if (s.span == Diary.Span.WEEK) 3 else 4
        val good = distinct(s.grateful.sortedWith(compareByDescending<DiaryEntry> { it.mood }.thenByDescending { it.date }).map { it.grateful }).take(many)
        val improve = distinct(s.improve.sortedByDescending { it.date }.map { it.improve }).take(2)
        val goals = distinct(s.goals.sortedByDescending { it.date }.map { it.goal }).take(3)
        val out = ArrayList<String>()
        // 1. cómo ha ido
        var how = if (en) "${period.replaceFirstChar { it.uppercase() }} you wrote ${s.days} ${if (s.days == 1) "day" else "days"} and overall you felt $moodEn"
            else "${period.replaceFirstChar { it.uppercase() }} has apuntado ${s.days} ${if (s.days == 1) "día" else "días"} y en general te has sentido $mood"
        if (prev != null && prev.days > 0) {
            val d = avg - prev.average
            val last = if (en) "the previous one" else if (fem) "la anterior" else "el anterior"
            if (d >= 0.5f) how += if (en) ", better than $last" else ", mejor que $last"
            else if (d <= -0.5f) how += if (en) ", a bit worse than $last" else ", algo peor que $last"
        }
        out += "$how."
        // 2. lo bueno
        if (good.isNotEmpty()) out += (if (en) "Good things that happened: " else "Cosas buenas que pasaron: ") + join(good) + "."
        // 3. qué mejorar, sin juzgar
        if (improve.isNotEmpty()) out += (if (en) "Something to improve, calmly: " else "Algo a mejorar, sin agobios: ") + join(improve) + "."
        // 4. objetivos
        if (goals.isNotEmpty()) out += (if (en) "Goals for what's next: " else "Objetivos para lo que viene: ") + join(goals) + "."
        // 5. cierre, según cómo ha ido
        out += when {
            avg >= 4f -> if (en) "Closing: be grateful for all this and keep going like this." else "Cierre: agradece todo esto y sigue así."
            avg >= 3f -> if (en) "Closing: ordinary days count too; step by step." else "Cierre: los días normales también cuentan; paso a paso."
            else -> if (en) "Closing: hard days pass, the good things are still there and what's next can be better."
                else "Cierre: los días difíciles pasan, lo bueno sigue ahí y lo que viene puede ser mejor."
        }
        return out.joinToString("\n")
    }

    /** Quita el markdown que a veces se cuela (la pantalla lo pinta en letra de puntos). */
    fun clean(t: String) = t.replace(Regex("[*_#`]+"), "").replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n{3,}"), "\n\n").lines().joinToString("\n") { it.trim() }.trim()
}
