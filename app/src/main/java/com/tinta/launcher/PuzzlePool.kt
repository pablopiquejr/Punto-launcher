package com.tinta.launcher

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reserva de mates en 2 ya calculados, para que el reto salga al instante aunque el móvil
 * tarde en encontrar uno. Cada tablero se usa una sola vez y se repone en segundo plano.
 */
object PuzzlePool {
    private const val SIZE = 6
    private val running = AtomicBoolean(false)
    private val lock = Any()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("tinta_pool", Context.MODE_PRIVATE)
    private fun read(ctx: Context) = prefs(ctx).getString("mate2", "")!!.split(';').filter { it.length > 64 }

    fun size(ctx: Context) = synchronized(lock) { read(ctx).size }

    fun take(ctx: Context): Problem.Chess? = synchronized(lock) {
        val all = read(ctx)
        val first = all.firstOrNull() ?: return null
        prefs(ctx).edit().putString("mate2", all.drop(1).joinToString(";")).apply()
        decode(first)
    }

    private fun add(ctx: Context, p: Problem.Chess) = synchronized(lock) {
        val all = read(ctx) + encode(p)
        prefs(ctx).edit().putString("mate2", all.takeLast(SIZE).joinToString(";")).apply()
    }

    /** Rellena la reserva en un hilo de baja prioridad (si ya se está rellenando, no hace nada). */
    fun refill(ctx: Context) {
        val app = ctx.applicationContext
        if (size(app) >= SIZE || !running.compareAndSet(false, true)) return
        Thread {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                while (size(app) < SIZE) add(app, Problems.chess())
            } catch (_: Throwable) {
            } finally { running.set(false) }
        }.start()
    }

    fun encode(p: Problem.Chess) = String(p.board) + "," + p.solution.from + "," + p.solution.to
    fun decode(s: String): Problem.Chess? = try {
        val parts = s.split(',')
        val b = parts[0].toCharArray()
        if (b.size != 64) null
        else Problem.Chess(b, ChessEngine.Move(parts[1].toInt(), parts[2].toInt()), "MUEVE ESTA PIEZA", moves = 2)
    } catch (_: Exception) { null }
}
