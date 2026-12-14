package com.tinta.launcher

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Diario de bienestar: cada día cómo te has sentido (1 a 5), algo por lo que estar agradecido, algo que
 * podrías haber mejorado y algo que quieres conseguir. Se guarda solo en el móvil (diario.txt) y se resume
 * por semana, mes y año para ver de un vistazo cómo ha ido ese tiempo.
 */
data class DiaryEntry(val date: LocalDate, val mood: Int, val grateful: String, val improve: String, val goal: String)

object Diary {
    val MOODS = listOf("MAL", "REGULAR", "NORMAL", "BIEN", "GENIAL")
    fun moodName(m: Int) = MOODS.getOrElse(m - 1) { "" }

    /** Solo pruebas: carpeta en lugar de filesDir. */
    var dirForTests: File? = null
    private fun file(ctx: Context) = File(dirForTests ?: ctx.filesDir, "diario.txt")

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
    private fun unesc(s: String): String {
        val sb = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                sb.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] }); i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    /** Todas las entradas, de la más antigua a la más reciente (una por día). */
    fun all(ctx: Context): List<DiaryEntry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val map = sortedMapOf<LocalDate, DiaryEntry>()
        try {
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size < 5) return@forEachLine
                val d = try { LocalDate.parse(p[0]) } catch (_: Exception) { return@forEachLine }
                map[d] = DiaryEntry(d, p[1].toIntOrNull()?.coerceIn(1, 5) ?: 3, unesc(p[2]), unesc(p[3]), unesc(p[4]))
            }
        } catch (_: Exception) { }
        return map.values.toList()
    }

    fun get(ctx: Context, d: LocalDate) = all(ctx).firstOrNull { it.date == d }

    fun save(ctx: Context, e: DiaryEntry) {
        val list = all(ctx).filter { it.date != e.date } + e
        val f = file(ctx)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(list.sortedBy { it.date }.joinToString("") {
            "${it.date}\t${it.mood}\t${esc(it.grateful)}\t${esc(it.improve)}\t${esc(it.goal)}\n"
        })
        tmp.renameTo(f)
    }

    // ------------------------------------------------------------------ resúmenes
    enum class Span { WEEK, MONTH, YEAR }

    /** Primer y último día del periodo que contiene [d]. La semana va de lunes a domingo. */
    fun range(span: Span, d: LocalDate): Pair<LocalDate, LocalDate> = when (span) {
        Span.WEEK -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { it to it.plusDays(6) }
        Span.MONTH -> d.withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
        Span.YEAR -> d.withDayOfYear(1).let { it to it.plusYears(1).minusDays(1) }
    }

    fun shift(span: Span, d: LocalDate, n: Long): LocalDate = when (span) {
        Span.WEEK -> d.plusWeeks(n); Span.MONTH -> d.plusMonths(n); Span.YEAR -> d.plusYears(n)
    }

    class Summary(
        val span: Span, val from: LocalDate, val to: LocalDate, val entries: List<DiaryEntry>,
    ) {
        val days get() = entries.size
        /** Días que tiene el periodo hasta hoy (los que se podían escribir). */
        val possible get() = (minOf(to, LocalDate.now()).toEpochDay() - from.toEpochDay() + 1).coerceAtLeast(0).toInt()
        val average: Float get() = if (entries.isEmpty()) 0f else entries.map { it.mood }.average().toFloat()
        val best get() = entries.maxWithOrNull(compareBy<DiaryEntry> { it.mood }.thenBy { it.date })
        /** Días buenos (bien o genial). */
        val goodDays get() = entries.count { it.mood >= 4 }
        val grateful get() = entries.filter { it.grateful.isNotBlank() }
        val goals get() = entries.filter { it.goal.isNotBlank() }
        val improve get() = entries.filter { it.improve.isNotBlank() }
        /** Para la gráfica: (etiqueta, ánimo medio 0..5; 0 = sin escribir). Semana y mes por días, año por meses. */
        fun bars(): List<Pair<String, Float>> = when (span) {
            Span.YEAR -> (1..12).map { m ->
                val es = entries.filter { it.date.monthValue == m }
                "${m}" to (if (es.isEmpty()) 0f else es.map { it.mood }.average().toFloat())
            }
            else -> {
                val byDay = entries.associateBy { it.date }
                generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }
                    .map { "${it.dayOfMonth}" to (byDay[it]?.mood?.toFloat() ?: 0f) }.toList()
            }
        }
    }

    /**
     * Mensaje del resumen: no solo datos, sino unas palabras según cómo ha ido.
     * Si ha ido bien, agradecer lo bueno; si ha costado, ánimo y algo bueno a lo que agarrarse.
     * [prev] es el periodo anterior, para comparar. Ya sale en el idioma elegido (no pasa por el diccionario).
     */
    fun message(s: Summary, prev: Summary?, today: LocalDate = LocalDate.now()): String {
        val en = I18n.en
        val now = today in s.from..s.to
        val fem = s.span == Span.WEEK
        val period = if (en) when (s.span) { Span.WEEK -> "week"; Span.MONTH -> "month"; Span.YEAR -> "year" }
            else when (s.span) { Span.WEEK -> "semana"; Span.MONTH -> "mes"; Span.YEAR -> "año" }
        val thisP = if (en) (if (now) "this $period" else "that $period")
            else (if (now) (if (fem) "esta " else "este ") else (if (fem) "esa " else "ese ")) + period
        val aP = if (en) "a $period" else (if (fem) "una " else "un ") + period
        fun adj(es: String) = if (fem) es else es.dropLast(1) + "o" // buena -> bueno
        fun q(t: String): String { val c = t.trim().replace('\n', ' '); return "«" + (if (c.length > 60) c.take(57).trimEnd() + "…" else c) + "»" }
        // lo mejor que pasó: lo agradecido del mejor día (o del último con algo escrito)
        val highlight = (s.grateful.sortedWith(compareByDescending<DiaryEntry> { it.mood }.thenByDescending { it.date })).firstOrNull()?.grateful
        val goal = s.goals.lastOrNull()?.goal
        val improve = s.improve.lastOrNull()?.improve
        val out = ArrayList<String>()

        if (s.days == 0) return if (en) (if (now) "Nothing written yet. Tonight, take one minute: later you'll love seeing everything good that happened."
                else "Nothing was written in $thisP.")
            else (if (now) "Aún no hay nada apuntado. Esta noche, un minuto: luego te gustará ver todo lo bueno que pasó."
                else "No apuntaste nada en $thisP.")

        val avg = s.average
        when {
            avg >= 4f -> {
                out += if (en) "It's been a really good $period. Take a moment to be grateful for it."
                    else "Ha sido ${aP} muy ${adj("buena")}. Párate un momento a agradecerlo."
                if (highlight != null) out += if (en) "Remember ${q(highlight)}: moments like that are worth keeping."
                    else "Acuérdate de ${q(highlight)}: momentos así merecen guardarse."
            }
            avg >= 3f -> {
                out += if (en) "A calm $period, with ${s.goodDays} good ${if (s.goodDays == 1) "day" else "days"}. Ordinary days count too."
                    else "${aP.replaceFirstChar { it.uppercase() }} ${adj("tranquila")}, con ${s.goodDays} ${if (s.goodDays == 1) "día bueno" else "días buenos"}. Los días normales también cuentan."
                if (highlight != null) out += if (en) "Among the good things: ${q(highlight)}." else "Entre lo bueno: ${q(highlight)}."
            }
            else -> {
                out += if (en) "It's been a hard $period, and that's okay. Be kind to yourself."
                    else "Ha sido ${aP} difícil, y está bien que a veces sea así. Sé amable contigo."
                out += if (highlight != null) (if (en) "Even so, good things happened: ${q(highlight)}." else "Aun así pasaron cosas buenas: ${q(highlight)}.")
                    else (if (en) "Next time, try writing down one small good thing each day: there's always one." else "Prueba a apuntar cada día una cosa buena, por pequeña que sea: siempre hay alguna.")
                if (improve != null) out += if (en) "One step to feel better: ${q(improve)}." else "Un paso para estar mejor: ${q(improve)}."
            }
        }
        // comparado con el periodo anterior
        if (prev != null && prev.days > 0) {
            val diff = avg - prev.average
            if (diff >= 0.5f) out += if (en) "You're doing better than the previous $period. Keep it up!" else "Vas a mejor que ${if (fem) "la" else "el"} $period anterior. ¡Sigue así!"
            else if (diff <= -0.5f && avg < 4f) out += if (en) "It was tougher than the previous one; the next can be better." else "Ha costado más que ${if (fem) "la" else "el"} anterior; ${if (fem) "la" else "el"} siguiente puede ser mejor."
        }
        if (goal != null && avg >= 3f) out += if (en) "You're going for ${q(goal)}. One step at a time." else "Vas a por ${q(goal)}. Paso a paso."
        if (s.grateful.size >= 3) out += if (en) "${s.grateful.size} good things written down: there's a lot to be thankful for."
            else "${s.grateful.size} cosas buenas apuntadas: hay mucho que agradecer."
        if (s.possible >= 3 && s.days >= s.possible) out += if (en) "You wrote every single day. Well done." else "Has escrito todos los días. Muy bien hecho."
        return out.joinToString(" ")
    }

    fun summary(ctx: Context, span: Span, d: LocalDate): Summary {
        val (from, to) = range(span, d)
        return Summary(span, from, to, all(ctx).filter { !it.date.isBefore(from) && !it.date.isAfter(to) })
    }

    // ------------------------------------------------------------------ aviso al final del día
    private const val CH = "diario"
    private const val REQ = 41

    /** Programa el aviso de hoy (o de mañana si ya pasó la hora). Sin hora elegida, lo quita. */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(app, REQ, Intent(app, DiaryReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        val min = Config(app).diaryTime
        if (min < 0) return
        var at = LocalDateTime.now().withHour(min / 60).withMinute(min % 60).withSecond(0).withNano(0)
        if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
        val ms = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // no hace falta que sea exacto al minuto: Android lo agrupa con otros avisos y gasta menos batería
        try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi) } catch (_: Exception) { am.set(AlarmManager.RTC_WAKEUP, ms, pi) }
    }

    /** Texto del aviso de hoy: el del día y, si se cierra una semana, mes o año, también su resumen. */
    /** Apunta solo el ánimo del día (desde el Glyph), sin tocar lo que ya hubiera escrito. */
    fun setMood(ctx: Context, d: LocalDate, mood: Int) {
        if (mood !in 1..5) return
        val e = get(ctx, d)
        save(ctx, e?.copy(mood = mood) ?: DiaryEntry(d, mood, "", "", ""))
    }

    fun reminderText(ctx: Context, today: LocalDate = LocalDate.now()): Pair<String, String>? {
        val entry = get(ctx, today)
        val written = entry != null && (entry.grateful.isNotBlank() || entry.improve.isNotBlank() || entry.goal.isNotBlank())
        val closes = when {
            today.plusDays(1).dayOfYear == 1 -> Span.YEAR
            today.plusDays(1).dayOfMonth == 1 -> Span.MONTH
            today.dayOfWeek == DayOfWeek.SUNDAY -> Span.WEEK
            else -> null
        }
        val what = when (closes) { Span.YEAR -> "tu año"; Span.MONTH -> "tu mes"; Span.WEEK -> "tu semana"; null -> null }
        if (entry != null && !written) {
            // marcaste el ánimo en el Glyph: falta lo demás
            return (I18n.tr("Hoy te has sentido") + " " + I18n.tr(moodName(entry.mood)).lowercase()) to
                (I18n.tr("Añade algo por lo que estar agradecido, algo que podrías haber mejorado y algo que quieres conseguir.") +
                    (if (what != null) " " + I18n.tr("Apunta tu día y mira el resumen de $what.") else ""))
        }
        if (written && what == null) return null // ya lo escribiste hoy: nada que avisar
        val title = if (written) "Ya tienes el resumen de $what" else "¿Qué tal ha ido hoy?"
        val body = when {
            !written && what != null -> "Apunta tu día y mira el resumen de $what."
            !written -> "Cómo te has sentido, algo por lo que estar agradecido, algo a mejorar y algo que quieres conseguir."
            else -> summary(ctx, closes!!, today).let { s ->
                "${s.days} días apuntados · " + I18n.tr("media") + " " + moodName(Math.round(s.average)) +
                    (if (s.grateful.isNotEmpty()) " · ${s.grateful.size} cosas buenas" else "")
            }
        }
        return I18n.tr(title) to I18n.tr(body)
    }

    fun notify(ctx: Context) {
        val app = ctx.applicationContext
        val (title, body) = reminderText(app) ?: return
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, I18n.tr("Diario de bienestar"), NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(app, REQ, Intent(app, DiaryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(app, CH) else Notification.Builder(app)
        val n = nb.setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pi).setAutoCancel(true).build()
        try { nm.notify(REQ, n) } catch (_: SecurityException) { } // sin permiso de notificaciones
    }
}

/** Salta a la hora del aviso: avisa (si toca) y deja programado el de mañana. */
class DiaryReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Diary.notify(ctx)
        Diary.schedule(ctx)
    }
}
