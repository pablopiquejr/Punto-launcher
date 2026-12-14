package com.tinta.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Modo privado: el resumen lo escribe un modelo guardado en el propio móvil. No se conecta a internet.
 * Recibe el borrador ya masticado ([SummaryPrompt.draft]) y solo lo redacta en lenguaje natural.
 * El trabajo pesado se hace en [LocalLlmService], en otro proceso; aquí solo se le pide y se espera la respuesta.
 */
class LocalLiteRtSummaryGenerator(
    context: Context,
    private val store: LocalModelStore,
    private val en: Boolean,
) : SummaryGenerator {
    private val app = context.applicationContext

    override suspend fun generateWeeklySummary(notes: String): Result<String> {
        val model = store.readyModel() ?: return Result.failure(AiError(AiError.NO_MODEL, "sin modelo"))
        return try {
            val text = withTimeout(TIMEOUT_MS) { ask(model.absolutePath, SummaryPrompt.rewrite(en), notes) }
            val clean = SummaryPrompt.noGreeting(SummaryPrompt.clean(text))
            if (clean.isBlank()) Result.failure(AiError(AiError.LOCAL, "respuesta vacía")) else Result.success(clean)
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) Result.failure(AiError(AiError.LOCAL, "tardó demasiado")) else throw e
        } catch (e: Exception) {
            Result.failure(if (e is AiError) e else AiError(AiError.LOCAL, e.message ?: "fallo del modelo"))
        }
    }

    /** Traduce tus notas con el mismo modelo, antes de pedirle el resumen (para no darle una mezcla de idiomas). */
    override suspend fun translate(phrases: List<String>, toEn: Boolean): List<String> {
        if (phrases.isEmpty()) return phrases
        val model = store.readyModel() ?: return phrases
        return try {
            val text = withTimeout(TIMEOUT_MS) { ask(model.absolutePath, SummaryPrompt.translate(toEn), SummaryPrompt.numbered(phrases)) }
            SummaryPrompt.parseNumbered(text, phrases)
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) phrases else throw e
        } catch (_: Exception) { phrases }
    }

    /** Traduce el resumen ya escrito al idioma de Punto (si el modelo trabaja mejor en el otro). */
    override suspend fun translateText(text: String, toEn: Boolean): String {
        val model = store.readyModel() ?: return text
        return try {
            val t = withTimeout(TIMEOUT_MS) { ask(model.absolutePath, SummaryPrompt.translateText(toEn), text) }
            SummaryPrompt.noGreeting(SummaryPrompt.clean(t)).ifBlank { text }
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) text else throw e
        } catch (_: Exception) { text }
    }

    /** Se conecta al servicio, le manda las notas y espera la respuesta; al acabar se desconecta (y el modelo se libera). */
    private suspend fun ask(modelPath: String, system: String, notes: String): String = suspendCancellableCoroutine { cont ->
        val main = Handler(Looper.getMainLooper())
        var bound = false
        lateinit var conn: ServiceConnection
        fun unbind() { if (bound) { bound = false; try { app.unbindService(conn) } catch (_: Exception) { } } }
        conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                val reply = Messenger(Handler(Looper.getMainLooper()) { m ->
                    val text = m.data?.getString(LocalLlmService.TEXT) ?: ""
                    if (cont.isActive) {
                        if (m.what == LocalLlmService.RESULT) cont.resume(text)
                        else cont.resumeWithException(AiError(AiError.LOCAL, text))
                    }
                    unbind(); true
                })
                val req = Message.obtain(null, LocalLlmService.GENERATE).apply {
                    data = Bundle().apply {
                        putString(LocalLlmService.MODEL, modelPath)
                        putString(LocalLlmService.SYSTEM, system)
                        putString(LocalLlmService.NOTES, notes)
                    }
                    replyTo = reply
                }
                try { Messenger(binder).send(req) } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(AiError(AiError.LOCAL, e.message ?: "sin servicio")); unbind()
                }
            }
            // el proceso del modelo se cerró a mitad (casi siempre, falta de memoria)
            override fun onServiceDisconnected(name: ComponentName?) {
                if (cont.isActive) cont.resumeWithException(AiError(AiError.LOCAL, "el modelo se cerró (memoria)"))
                unbind()
            }
        }
        main.post {
            bound = app.bindService(Intent(app, LocalLlmService::class.java), conn, Context.BIND_AUTO_CREATE)
            if (!bound && cont.isActive) cont.resumeWithException(AiError(AiError.LOCAL, "no se pudo abrir el modelo"))
        }
        cont.invokeOnCancellation { main.post { unbind() } }
    }

    companion object {
        /** Un móvil de gama media puede tardar más de un minuto con un modelo de 2-4 GB. */
        const val TIMEOUT_MS = 6 * 60 * 1000L
    }
}
