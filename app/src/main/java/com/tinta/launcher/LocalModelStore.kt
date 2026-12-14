package com.tinta.launcher

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/**
 * El archivo del modelo local (.litertlm, de 0,5 a 3 GB). No va dentro del APK:
 * se importa desde un archivo del móvil o se descarga desde una URL, y se guarda en el almacenamiento privado de la app.
 */
class LocalModelStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "models")
    private val model get() = File(dir, FILE)
    private val prefs get() = app.getSharedPreferences("tinta_diario", 0)

    /** El modelo, si ya está entero y listo para usar. */
    fun readyModel(): File? = model.takeIf { it.exists() && it.length() >= MIN_SIZE }
    /** Nombre con el que lo importaste o descargaste (para mostrarlo). */
    fun name(): String = prefs.getString("modelName", null) ?: FILE
    fun size(): Long = readyModel()?.length() ?: 0L

    fun delete() {
        model.delete(); File(dir, "$FILE.tmp").delete()
        prefs.edit().remove("modelName").remove("modelLink").apply()
    }

    // ------------------------------------------------------------ importar un archivo del móvil
    /** Nombre del archivo elegido con el selector (para comprobar que es un .litertlm). */
    fun displayName(uri: Uri): String? = try {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null } ?: uri.lastPathSegment

    /** Copia el archivo elegido (ACTION_OPEN_DOCUMENT) al almacenamiento privado, informando del progreso (0..1). */
    suspend fun import(uri: Uri, onProgress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        try {
            val name = displayName(uri) ?: ""
            if (!name.lowercase().endsWith(".litertlm")) throw IllegalArgumentException("El archivo tiene que ser un modelo .litertlm")
            val size = try { app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L } catch (_: Exception) { -1L }
            val input = app.contentResolver.openInputStream(uri) ?: throw IllegalStateException("No se pudo abrir el archivo")
            Result.success(save(input, size, name, onProgress))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Guarda el modelo: primero en un archivo temporal y, solo si llega entero, lo cambia por el bueno.
     * Así nunca queda un modelo a medias (que haría fallar al motor).
     */
    private suspend fun save(input: InputStream, size: Long, name: String, onProgress: (Float) -> Unit): File {
        dir.mkdirs()
        val free = StatFs(dir.path).availableBytes
        if (size > 0 && free < size + SPARE) throw IllegalStateException("No hay espacio: hacen falta ${mb(size + SPARE)} MB libres")
        val tmp = File(dir, "$FILE.tmp")
        try {
            input.use { inp ->
                tmp.outputStream().buffered(1 shl 20).use { out ->
                    val buf = ByteArray(1 shl 20)
                    var done = 0L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (size > 0) onProgress((done.toFloat() / size).coerceAtMost(1f))
                        coroutineContext.ensureActive() // se puede cancelar a mitad
                    }
                }
            }
            if (tmp.length() < MIN_SIZE) throw IllegalStateException("El archivo es demasiado pequeño para ser un modelo")
            if (size > 0 && tmp.length() != size) throw IllegalStateException("El archivo no se copió entero")
            model.delete()
            if (!tmp.renameTo(model)) throw IllegalStateException("No se pudo guardar el modelo")
            prefs.edit().putString("modelName", name).apply()
            return model
        } finally {
            tmp.delete()
        }
    }

    // ------------------------------------------------------------ descargar desde un enlace
    /** Enlace del modelo que hay ahora (para volver a bajarlo o enseñarlo). */
    fun link(): String = prefs.getString("modelLink", null) ?: ""
    /** Token de Hugging Face guardado (solo hace falta para modelos con licencia, como Gemma). */
    fun token(): String = prefs.getString("hfToken", null) ?: ""
    fun setToken(t: String) { prefs.edit().putString("hfToken", t.trim()).apply() }

    /**
     * Descarga el modelo con solo el enlace: vale la página del modelo en Hugging Face
     * (se elige el archivo .litertlm adecuado para el móvil) o el enlace directo a un archivo .litertlm.
     * Solo se descarga el modelo: no se envía nada del diario.
     */
    suspend fun download(link: String, token: String = token(), onProgress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        try {
            val target = resolve(link.trim(), token)
            val c = open(target.url, token)
            if (c.code == 401 || c.code == 403) { c.close(); throw ModelGatedException(target.page) }
            if (c.code !in 200..299) { c.close(); throw IllegalStateException("La descarga ha fallado (error ${c.code})") }
            val f = save(c.stream, c.length, target.file, onProgress)
            prefs.edit().putString("modelLink", link.trim()).apply()
            Result.success(f)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    class Target(val url: String, val file: String, val page: String)

    /** De un enlace (página o archivo) saca la dirección del archivo .litertlm que hay que bajar. */
    private fun resolve(link: String, token: String): Target {
        val l = parseLink(link) ?: throw IllegalArgumentException("El enlace tiene que empezar por https://")
        if (l.file != null) return Target(l.url, l.file.substringAfterLast('/'), l.page)
        // página de un modelo: se pregunta a Hugging Face qué archivos tiene
        val c = open("https://huggingface.co/api/models/${l.repo}?blobs=true", token)
        if (c.code == 401 || c.code == 403) { c.close(); throw ModelGatedException(l.page) }
        if (c.code !in 200..299) { c.close(); throw IllegalStateException("No se encuentra el modelo (error ${c.code})") }
        val json = JSONObject(c.stream.use { it.readBytes().toString(Charsets.UTF_8) })
        val gated = json.opt("gated").let { it != null && it != false && it.toString() != "false" }
        val file = pickFile(json.optJSONArray("siblings") ?: JSONArray())
            ?: throw IllegalStateException("Ese modelo no tiene ningún archivo .litertlm para el móvil")
        if (gated && token.isBlank()) throw ModelGatedException(l.page)
        return Target("https://huggingface.co/${l.repo}/resolve/${l.rev}/" + file.split('/').joinToString("/") { Uri.encode(it) },
            file.substringAfterLast('/'), l.page)
    }

    private class Conn(val code: Int, val length: Long, val stream: InputStream, val close: () -> Unit)

    private fun open(url: String, token: String): Conn {
        httpForTests?.let { h -> val (code, len, stream) = h(url, token); return Conn(code, len, stream) {} }
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        c.instanceFollowRedirects = true // al saltar a otro servidor, Android no reenvía el token
        if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else (c.errorStream ?: java.io.ByteArrayInputStream(ByteArray(0)))
        return Conn(code, c.contentLengthLong, stream) { try { stream.close() } catch (_: Exception) { }; c.disconnect() }
    }

    companion object {
        const val FILE = "modelo.litertlm"
        /** Un modelo de verdad ocupa cientos de MB: menos que esto es un archivo equivocado o a medias. */
        const val MIN_SIZE = 100L * 1024 * 1024
        /** Margen de espacio libre que se deja al copiar. */
        const val SPARE = 200L * 1024 * 1024
        fun mb(b: Long) = b / (1024 * 1024)

        /**
         * El modelo recomendado: Gemma 4 E2B (unos 2,6 GB, licencia Apache 2.0). Es multilingüe y escribe
         * mucho mejor en español que Gemma 3 1B. Se baja solo la primera vez, con WiFi.
         */
        const val DEFAULT_LINK = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
        const val DEFAULT_NAME = "Gemma 4 E2B"
        const val DEFAULT_SIZE = "2,6 GB"
        /** El recomendado de antes (flojo en español): si es el que tienes, se cambia por el nuevo una vez. */
        const val OLD_DEFAULT_LINK = "https://huggingface.co/litert-community/Gemma3-1B-IT"

        /** ¿Es el recomendado de antes? (descargado con su enlace o importado a mano con su archivo). */
        fun isOldDefault(link: String, name: String) =
            link.trim().startsWith(OLD_DEFAULT_LINK, ignoreCase = true) || name.lowercase().replace("_", "-").startsWith("gemma3-1b")

        /** Solo para pruebas: sustituye a internet (url, token) -> (código, tamaño, contenido). */
        @JvmStatic var httpForTests: ((String, String) -> Triple<Int, Long, InputStream>)? = null

        class Link(val repo: String, val rev: String, val file: String?, val url: String, val page: String)

        /** Entiende la página de un modelo, un enlace /blob/ o /resolve/ de Hugging Face, o un enlace directo a un .litertlm. */
        fun parseLink(link: String): Link? {
            val u = Uri.parse(link.trim())
            if (u.scheme != "https") return null
            val host = u.host?.lowercase() ?: return null
            if (host != "huggingface.co" && host != "hf.co" && host != "www.huggingface.co")
                return Link("", "", u.lastPathSegment ?: FILE, link.trim(), link.trim())
            val seg = u.pathSegments
            if (seg.size < 2) return null
            val repo = seg[0] + "/" + seg[1]
            val page = "https://huggingface.co/$repo"
            if (seg.size >= 5 && (seg[2] == "resolve" || seg[2] == "blob")) {
                val file = seg.drop(4).joinToString("/")
                return Link(repo, seg[3], file, "https://huggingface.co/$repo/resolve/${seg[3]}/" + seg.drop(4).joinToString("/") { Uri.encode(it) }, page)
            }
            val rev = if (seg.size >= 4 && seg[2] == "tree") seg[3] else "main"
            return Link(repo, rev, null, page, page)
        }

        /**
         * Entre los archivos del modelo, el que va mejor en un móvil: .litertlm, no el de navegador (web),
         * mejor cuantizado a 4 bits y con contexto de 4096; a igualdad, el más pequeño.
         */
        fun pickFile(siblings: JSONArray): String? {
            data class F(val name: String, val size: Long)
            val fs = (0 until siblings.length()).mapNotNull { i ->
                val o = siblings.optJSONObject(i) ?: return@mapNotNull null
                F(o.optString("rfilename"), o.optLong("size", Long.MAX_VALUE).takeIf { it > 0 } ?: Long.MAX_VALUE)
            }.filter { f -> f.name.endsWith(".litertlm", ignoreCase = true) &&
                // los que son para el navegador, la GPU o el chip de un móvil concreto no valen (la app usa la CPU)
                listOf("web", "gpu", "npu", "tensor", "g5", "qualcomm", "mediatek", "sm8").none { it in f.name.lowercase() } }
            fun score(f: F): Int { val n = f.name.lowercase()
                return (if ("int4" in n || "q4" in n) 2 else 0) + (if ("ekv4096" in n) 1 else 0) }
            return fs.sortedWith(compareByDescending<F> { score(it) }.thenBy { it.size }).firstOrNull()?.name
        }
    }
}

/**
 * Trabajos largos con el modelo (importar o terminar una descarga): siguen aunque cierres la pantalla del diario,
 * y la pantalla consulta su progreso al volver.
 */
object ModelJobs {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    /** Progreso (0..1) de la copia en curso, o null si no hay ninguna. */
    @Volatile var progress: Float? = null; private set
    /** Mensaje del último error. */
    @Volatile var error: String? = null
    /** Si el último intento falló porque el modelo pide aceptar su licencia: su página. */
    @Volatile var gated: String? = null
    /** Qué se está haciendo («DESCARGANDO EL MODELO…» o «GUARDANDO EL MODELO…»). */
    @Volatile var label: String = ""

    val busy get() = job?.isActive == true

    fun run(what: String = "GUARDANDO EL MODELO…", block: suspend ((Float) -> Unit) -> Result<File>) {
        if (busy) return
        error = null; gated = null; progress = 0f; label = what
        job = scope.launch {
            val r = block { progress = it }
            progress = null
            when (val e = r.exceptionOrNull()) {
                null -> {}
                is ModelGatedException -> gated = e.page
                else -> error = e.message ?: e.javaClass.simpleName
            }
        }
    }

    fun cancel() { job?.cancel(); job = null; progress = null }
}

/** El modelo pide aceptar su licencia en Hugging Face y un token (por ejemplo, Gemma). */
class ModelGatedException(val page: String) : Exception("Este modelo pide aceptar su licencia en Hugging Face")
