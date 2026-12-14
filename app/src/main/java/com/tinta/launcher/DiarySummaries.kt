package com.tinta.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Resúmenes con IA del diario. Se escriben aquí y no en la pantalla, para que sigan aunque la cierres
 * (el inicio siempre está abierto). Al terminar se guardan y llega una notificación con el resumen:
 * tanto si lo pides con el botón como si se escribe solo al acabar la semana, el mes o el año.
 */
object DiarySummaries {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val running = HashSet<String>()
    /** Errores de la última vez, por huella del periodo (se ven en la pantalla). */
    val errors = HashMap<String, String>()
    /** La pantalla del diario se apunta aquí para repintarse al acabar. */
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    private const val CH = "diario_resumen"
    private const val NOTIF = 4500
    private const val JOB = 7100
    const val EXTRA_SPAN = "span"
    const val EXTRA_DAY = "spanDay"

    fun signature(ctx: Context, span: Diary.Span, day: LocalDate, en: Boolean = I18n.en) =
        DiaryAi.signature(Diary.summary(ctx, span, day), en, DiaryAi.author(ctx))

    fun isRunning(sig: String) = sig in running
    /** Qué está haciendo ahora con ese resumen (para enseñarlo en el botón). */
    val phase = HashMap<String, String>()

    /**
     * Escribe el resumen del periodo de [span] que contiene [day]. Devuelve false si no se puede
     * (sin IA, sin modelo, sin días apuntados o ya se está escribiendo). [done] se llama al acabar.
     */
    fun run(ctx: Context, span: Diary.Span, day: LocalDate, done: ((Boolean) -> Unit)? = null): Boolean {
        val app = ctx.applicationContext
        val en = I18n.en // el resumen siempre sale en el idioma de Punto
        val work = DiaryAi.workEn(app) // el idioma en que escribe mejor el modelo
        val s = Diary.summary(app, span, day)
        if (s.days == 0 || !DiaryAi.ready(app)) return false
        val gen = DiaryAi.generator(app, work) ?: return false
        val sig = DiaryAi.signature(s, en, DiaryAi.author(app))
        if (!running.add(sig)) return false
        errors.remove(sig)
        val prev = Diary.summary(app, span, Diary.shift(span, s.from, -1))
        val local = DiaryAi.mode(app) == DiaryAi.Mode.LOCAL
        changed()
        scope.launch {
            // al modelo pequeño del móvil se le da todo masticado (solo tiene que redactarlo); a Gemini, las notas enteras.
            // Si el modelo va mejor en el otro idioma: tus notas se traducen a ese idioma, escribe en él
            // y luego el resumen se traduce al idioma de Punto (todo con el mismo modelo, en el móvil).
            val other = local && work != en
            var translated = 0
            val notes = if (local) {
                val foreign = SummaryPrompt.foreign(s, work, en)
                translated = foreign.size
                if (foreign.isNotEmpty()) { phase[sig] = if (work) "TRADUCIENDO TUS NOTAS AL INGLES…" else "TRADUCIENDO TUS NOTAS AL ESPAÑOL…"; changed() }
                val tr = if (foreign.isEmpty()) emptyMap() else foreign.zip(gen.translate(foreign, work)).toMap()
                SummaryPrompt.draft(s, prev, work, en, tr)
            } else SummaryPrompt.notes(s, prev, en)
            phase[sig] = "ESCRIBIENDO EL RESUMEN…"; changed()
            var original = ""
            val r = gen.generateWeeklySummary(notes).map { text ->
                if (!other) text else {
                    original = text
                    phase[sig] = if (en) "TRADUCIENDO EL RESUMEN AL INGLES…" else "TRADUCIENDO EL RESUMEN AL ESPAÑOL…"; changed()
                    gen.translateText(text, en)
                }
            }
            running.remove(sig); phase.remove(sig)
            r.onSuccess { DiaryAi.store(app, sig, it, notes, translated, original); notify(app, s, it) }
            r.onFailure { errors[sig] = DiaryAi.errorText(it) }
            changed()
            done?.invoke(r.isSuccess)
        }
        return true
    }

    private fun changed() = listeners.forEach { it() }

    fun title(s: Diary.Summary): String {
        val what = when (s.span) { Diary.Span.WEEK -> "tu semana"; Diary.Span.MONTH -> "tu mes"; Diary.Span.YEAR -> "tu año" }
        val f = java.time.format.DateTimeFormatter.ofPattern("d/M")
        val dates = if (s.span == Diary.Span.YEAR) "${s.from.year}" else "${s.from.format(f)} – ${s.to.format(f)}"
        return I18n.tr("Resumen de $what") + " · " + dates
    }

    /** Notificación con el resumen entero; al tocarla se abre el diario en ese periodo. */
    fun notify(ctx: Context, s: Diary.Summary, text: String) {
        val app = ctx.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, I18n.tr("Resúmenes del diario"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(app, DiaryActivity::class.java)
            .putExtra(EXTRA_SPAN, s.span.name).putExtra(EXTRA_DAY, s.from.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val id = NOTIF + s.span.ordinal
        val pi = PendingIntent.getActivity(app, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(app, CH) else Notification.Builder(app)
        nb.setSmallIcon(R.drawable.ic_stat).setContentTitle(title(s)).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true)
        try { nm.notify(id, nb.build()) } catch (_: SecurityException) { } // sin permiso de notificaciones
    }

    /** Lo que hace el trabajo en segundo plano con los datos que se le guardaron al programarlo. */
    fun runJob(ctx: Context, extras: PersistableBundle, done: () -> Unit): Boolean {
        val span = try { Diary.Span.valueOf(extras.getString(EXTRA_SPAN) ?: "") } catch (_: Exception) { return false }
        val day = try { LocalDate.parse(extras.getString(EXTRA_DAY)) } catch (_: Exception) { return false }
        return run(ctx, span, day) { done() }
    }

    /** Qué periodos terminan con el día [yesterday] (domingo: la semana; último día del mes: el mes; 31 de diciembre: el año). */
    fun closed(yesterday: LocalDate): List<Diary.Span> = buildList {
        if (yesterday.dayOfWeek == java.time.DayOfWeek.SUNDAY) add(Diary.Span.WEEK)
        if (yesterday.plusDays(1).dayOfMonth == 1) add(Diary.Span.MONTH)
        if (yesterday.plusDays(1).dayOfYear == 1) add(Diary.Span.YEAR)
    }

    /**
     * Programa el resumen de los periodos que terminan el día [lastDay] (domingo: semana; último día del mes: mes;
     * 31 de diciembre: año), si tienen días apuntados y aún no está escrito. Se escribe en segundo plano
     * (JobScheduler: puede tardar más de un minuto) y llega la notificación.
     */
    fun scheduleFor(ctx: Context, lastDay: LocalDate) {
        val app = ctx.applicationContext
        if (!DiaryAi.ready(app)) return
        val js = app.getSystemService(JobScheduler::class.java) ?: return
        for (span in closed(lastDay)) {
            val s = Diary.summary(app, span, lastDay)
            if (s.days == 0 || DiaryAi.cached(app, DiaryAi.signature(s, I18n.en, DiaryAi.author(app))) != null) continue
            val extras = PersistableBundle().apply { putString(EXTRA_SPAN, span.name); putString(EXTRA_DAY, lastDay.toString()) }
            val job = JobInfo.Builder(JOB + span.ordinal, ComponentName(app, DiarySummaryJob::class.java))
                .setExtras(extras).setOverrideDeadline(15 * 60 * 1000L)
            try { js.schedule(job.build()) } catch (_: Exception) { }
        }
    }

    /**
     * Al completar el último día de un periodo (o en el aviso de esa noche si ya estaba completo) se escribe su resumen.
     * Si ese día no se llegó a completar, a la mañana siguiente se escribe igual con lo que haya ([scheduleClosed]).
     */
    fun onDayDone(ctx: Context, day: LocalDate, today: LocalDate = LocalDate.now()) {
        if (day.isBefore(today.minusDays(1)) || day.isAfter(today)) return // días viejos: no avisar de periodos pasados
        if (Diary.complete(Diary.get(ctx, day))) scheduleFor(ctx, day)
    }

    /** Por la mañana: si ayer terminó un periodo y su resumen no se escribió, se escribe ahora. */
    fun scheduleClosed(ctx: Context, today: LocalDate = LocalDate.now()) = scheduleFor(ctx, today.minusDays(1))

}

/** Escribe en segundo plano el resumen de un periodo que se acaba de cerrar. */
class DiarySummaryJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean =
        DiarySummaries.runJob(this, params.extras) { jobFinished(params, false) }

    override fun onStopJob(params: JobParameters) = false
}
