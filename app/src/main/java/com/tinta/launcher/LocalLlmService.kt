package com.tinta.launcher

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig

/**
 * Ejecuta el modelo local (LiteRT-LM) en un proceso aparte («:ia», ver el manifiesto).
 * Así, si el modelo se queda sin memoria o falla el código nativo, se cierra ese proceso y no la pantalla de inicio.
 * Cada petición abre el modelo, escribe el resumen y lo cierra: no se quedan 1-3 GB ocupados en el móvil.
 * Cuando nadie está conectado, Android destruye el servicio.
 */
class LocalLlmService : Service() {
    private lateinit var worker: HandlerThread
    private lateinit var work: Handler

    private val messenger by lazy {
        Messenger(Handler(Looper.getMainLooper()) { msg -> onRequest(msg); true })
    }

    override fun onCreate() {
        super.onCreate()
        worker = HandlerThread("modelo-local").apply { start() }
        work = Handler(worker.looper)
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onDestroy() {
        worker.quitSafely()
        super.onDestroy()
    }

    private fun onRequest(msg: Message) {
        if (msg.what != GENERATE) return
        val data = Bundle(msg.data)
        val reply = msg.replyTo ?: return
        // el modelo tarda: se trabaja en un hilo propio, uno detrás de otro
        work.post {
            val answer = Message.obtain(null, RESULT)
            try {
                answer.data = Bundle().apply {
                    putString(TEXT, run(data.getString(MODEL)!!, data.getString(SYSTEM)!!, data.getString(NOTES)!!))
                }
            } catch (e: Throwable) { // incluye LiteRtLmJniException y OutOfMemoryError
                answer.what = ERROR
                answer.data = Bundle().apply { putString(TEXT, e.message ?: e.javaClass.simpleName) }
            }
            try { reply.send(answer) } catch (_: Exception) { } // quien preguntó ya no está
        }
    }

    private fun run(modelPath: String, system: String, notes: String): String =
        (runnerForTests ?: ::generate)(modelPath, cacheDir.path, system, notes)

    companion object {
        const val GENERATE = 1
        const val RESULT = 2
        const val ERROR = 3
        const val MODEL = "model"
        const val SYSTEM = "system"
        const val NOTES = "notes"
        const val TEXT = "text"

        /** Contexto total (notas + respuesta). Las notas se recortan para que quepan ([SummaryPrompt.notes]). */
        const val MAX_TOKENS = 4096
        const val MAX_OUTPUT = 400

        /** Solo para pruebas: sustituye al modelo real (Robolectric no puede cargar sus librerías nativas). */
        @JvmStatic var runnerForTests: ((String, String, String, String) -> String)? = null

        /** Abre el modelo, escribe la respuesta y lo cierra (los `use` liberan la memoria nativa aunque falle). */
        fun generate(modelPath: String, cacheDir: String, system: String, notes: String): String =
            try { generate(modelPath, cacheDir, system, notes, MAX_TOKENS) }
            // algunos modelos vienen preparados para otro tamaño de contexto: se usa el suyo
            catch (e: Exception) { generate(modelPath, cacheDir, system, notes, null) }

        private fun generate(modelPath: String, cacheDir: String, system: String, notes: String, tokens: Int?): String {
            val config = EngineConfig(
                modelPath = modelPath,
                backend = Backend.CPU(), // la CPU funciona en todos los móviles; la GPU depende del fabricante
                maxNumTokens = tokens,
                cacheDir = cacheDir,
            )
            return Engine(config).use { engine ->
                engine.initialize()
                engine.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(system),
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.7),
                        maxOutputToken = MAX_OUTPUT,
                    )
                ).use { conversation ->
                    val message = conversation.sendMessage(notes)
                    message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                }
            }
        }
    }
}
