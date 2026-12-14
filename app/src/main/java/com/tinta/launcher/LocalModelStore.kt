package com.tinta.launcher

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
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
        prefs.edit().remove("modelName").apply()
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

    // ------------------------------------------------------------ descargar desde una URL
    /**
     * Empieza a descargar con el gestor de descargas de Android (sigue aunque cierres la app y reanuda si se corta).
     * [token]: solo si la página del modelo lo pide (p. ej. Hugging Face para Gemma).
     */
    fun startDownload(url: String, token: String): Long {
        val uri = Uri.parse(url.trim())
        if (uri.scheme != "https") throw IllegalArgumentException("La dirección tiene que empezar por https://")
        val dm = app.getSystemService(DownloadManager::class.java) ?: throw IllegalStateException("Sin gestor de descargas")
        cancelDownload()
        val name = uri.lastPathSegment?.takeIf { it.endsWith(".litertlm", ignoreCase = true) } ?: "modelo.litertlm"
        val req = DownloadManager.Request(uri)
            .setTitle(I18n.tr("Modelo del diario"))
            .setDescription(name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, "modelo-descarga.litertlm")
        if (token.isNotBlank()) req.addRequestHeader("Authorization", "Bearer ${token.trim()}")
        val id = dm.enqueue(req)
        prefs.edit().putLong("dlId", id).putString("dlName", name).apply()
        return id
    }

    class DownloadState(val status: Int, val done: Long, val total: Long, val reason: Int) {
        val progress get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
        val running get() = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
        val ok get() = status == DownloadManager.STATUS_SUCCESSFUL
        val failed get() = status == DownloadManager.STATUS_FAILED
    }

    /** Estado de la descarga en curso (null si no hay ninguna). */
    fun download(): DownloadState? {
        val id = prefs.getLong("dlId", -1L).takeIf { it >= 0 } ?: return null
        val dm = app.getSystemService(DownloadManager::class.java) ?: return null
        return try {
            dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (!c.moveToFirst()) return@use null
                DownloadState(
                    c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                )
            }
        } catch (_: Exception) { null }
    }

    /** Cuando la descarga ha terminado, pasa el archivo al almacenamiento privado y borra la copia descargada. */
    suspend fun finishDownload(onProgress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        try {
            val f = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "modelo-descarga.litertlm")
            if (!f.exists()) throw IllegalStateException("No se encuentra el archivo descargado")
            val name = prefs.getString("dlName", null) ?: FILE
            val r = save(f.inputStream(), f.length(), name, onProgress)
            f.delete()
            prefs.edit().remove("dlId").remove("dlName").apply()
            Result.success(r)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    fun cancelDownload() {
        val id = prefs.getLong("dlId", -1L)
        if (id >= 0) try { app.getSystemService(DownloadManager::class.java)?.remove(id) } catch (_: Exception) { }
        prefs.edit().remove("dlId").remove("dlName").apply()
        File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "modelo-descarga.litertlm").delete()
    }

    companion object {
        const val FILE = "modelo.litertlm"
        /** Un modelo de verdad ocupa cientos de MB: menos que esto es un archivo equivocado o a medias. */
        const val MIN_SIZE = 100L * 1024 * 1024
        /** Margen de espacio libre que se deja al copiar. */
        const val SPARE = 200L * 1024 * 1024
        fun mb(b: Long) = b / (1024 * 1024)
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
    /** Mensaje del último error (se muestra una vez). */
    @Volatile var error: String? = null

    val busy get() = job?.isActive == true

    fun run(block: suspend ((Float) -> Unit) -> Result<File>) {
        if (busy) return
        error = null; progress = 0f
        job = scope.launch {
            val r = block { progress = it }
            progress = null
            r.exceptionOrNull()?.let { error = it.message ?: it.javaClass.simpleName }
        }
    }

    fun cancel() { job?.cancel(); job = null; progress = null }
}
