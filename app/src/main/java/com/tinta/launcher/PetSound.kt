package com.tinta.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Sonidos de la mascota, sintetizados al momento (no hay grabaciones): una "voz" (diente de sierra o
 * seno con algo de ruido) pasada por filtros de formantes que imitan vocales, con tono y volumen que cambian.
 * Solo suenan con el móvil en modo sonido (nunca en silencio ni en vibración).
 */
object PetSound {
    private const val SR = 22050

    /** Onomatopeya de cada mascota (se muestra mientras suena). */
    val words = listOf("GUAU GUAU", "MIAU", "SNIF SNIF", "PIO PIO", "BEEE", "CUAAAC")

    fun play(ctx: Context, pet: Int) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        Thread {
            try {
                val pcm = synth(pet)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC).build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(pcm.size * 1000L / SR + 150)
                track.release()
            } catch (_: Exception) {}
        }.start()
    }

    /** Filtro paso banda (biquad) cuyo centro puede moverse con el tiempo. */
    private class Band(var q: Float) {
        private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f
        private var b0 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
        fun tune(f: Float) {
            val w = 2f * PI.toFloat() * f / SR
            val alpha = sin(w) / (2f * q)
            val a0 = 1f + alpha
            b0 = alpha / a0; b2 = -alpha / a0; a1 = -2f * cos(w) / a0; a2 = (1f - alpha) / a0
        }
        fun run(x: Float): Float {
            val y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    /** Interpolación lineal por tramos: pares (x, valor) con x de 0 a 1. */
    private fun curve(x: Float, vararg p: Pair<Float, Float>): Float {
        if (x <= p.first().first) return p.first().second
        for (i in 1 until p.size) if (x <= p[i].first) {
            val (x0, v0) = p[i - 1]; val (x1, v1) = p[i]
            return v0 + (v1 - v0) * (x - x0) / (x1 - x0)
        }
        return p.last().second
    }

    /**
     * Una sílaba: [dur] segundos, tono f(x), formantes F1(x) y F2(x) (x de 0 a 1), [noise] de aire y
     * envolvente de volumen env(x).
     */
    private fun syllable(out: FloatArray, start: Float, dur: Float, saw: Boolean, noise: Float,
                         f: (Float) -> Float, f1: (Float) -> Float, f2: (Float) -> Float, env: (Float) -> Float) {
        val n = (dur * SR).toInt(); val s0 = (start * SR).toInt()
        val b1 = Band(5f); val b2 = Band(7f)
        val rnd = Random(n)
        var ph = 0f
        for (i in 0 until n) {
            val x = i / n.toFloat()
            if (i % 64 == 0) { b1.tune(f1(x)); b2.tune(f2(x)) }
            ph += f(x) / SR; if (ph > 1f) ph -= 1f
            val src = (if (saw) 2f * ph - 1f else sin(2f * PI.toFloat() * ph)) * (1f - noise) + (rnd.nextFloat() * 2f - 1f) * noise
            val y = if (f1(x) <= 0f) src else b1.run(src) * 1.0f + b2.run(src) * 0.7f
            val k = s0 + i
            if (k in out.indices) out[k] += y * env(x)
        }
    }

    fun synth(pet: Int): ShortArray {
        val dur = when (pet) { 0 -> 0.62f; 1 -> 0.7f; 2 -> 0.5f; 3 -> 0.42f; 4 -> 0.6f; else -> 0.75f }
        val out = FloatArray((dur * SR).toInt())
        when (pet) {
            0 -> for (k in 0 until 2) // ladrido corto y seco, dos veces: "guau guau"
                syllable(out, k * 0.3f, 0.2f, true, 0.3f,
                    { x -> 560f - 230f * x }, { x -> curve(x, 0f to 450f, 0.25f to 850f, 1f to 650f) },
                    { x -> curve(x, 0f to 900f, 0.25f to 1350f, 1f to 1100f) },
                    { x -> (x / 0.04f).coerceAtMost(1f) * exp(-4f * x) })
            1 -> syllable(out, 0f, 0.7f, true, 0.06f, // maullido: sube y baja, de "i" a "a" a "u"
                { x -> 520f + 330f * sin(PI.toFloat() * (x / 0.75f).coerceAtMost(1f)) },
                { x -> curve(x, 0f to 350f, 0.35f to 850f, 1f to 420f) },
                { x -> curve(x, 0f to 2300f, 0.35f to 1350f, 1f to 850f) },
                { x -> (x / 0.1f).coerceAtMost(1f) * ((1f - x) / 0.25f).coerceAtMost(1f) })
            2 -> { // conejo: olfateo rápido y un chillido muy suave
                for (k in 0 until 3) syllable(out, k * 0.09f, 0.06f, false, 0.9f, { 900f }, { 3000f }, { 5000f },
                    { x -> sin(PI.toFloat() * x) * 0.6f })
                syllable(out, 0.3f, 0.16f, false, 0.15f, { x -> 1500f + 500f * x }, { 0f }, { 0f },
                    { x -> sin(PI.toFloat() * x) * 0.35f })
            }
            3 -> for (k in 0 until 2) // pollito: dos píos agudos
                syllable(out, k * 0.21f, 0.14f, false, 0f,
                    { x -> curve(x, 0f to 3000f, 0.3f to 4300f, 1f to 3100f) }, { 0f }, { 0f },
                    { x -> sin(PI.toFloat() * x).let { it * it } * 0.8f })
            4 -> syllable(out, 0f, 0.6f, true, 0.08f, // panda: balido tembloroso
                { x -> 640f + 45f * sin(2f * PI.toFloat() * 7.5f * x * 0.6f) - 80f * x },
                { 750f }, { x -> curve(x, 0f to 1900f, 1f to 1600f) },
                { x -> (x / 0.08f).coerceAtMost(1f) * ((1f - x) / 0.3f).coerceAtMost(1f) * (0.75f + 0.25f * sin(2f * PI.toFloat() * 7.5f * x * 0.6f)) })
            else -> syllable(out, 0f, 0.75f, true, 0.12f, // pingüino: graznido a golpes, como una trompetilla
                { x -> 280f + 90f * x }, { 650f }, { 1050f },
                { x -> (x / 0.05f).coerceAtMost(1f) * ((1f - x) / 0.2f).coerceAtMost(1f) *
                    (0.35f + 0.65f * abs(sin(PI.toFloat() * 9f * x))) })
        }
        // normalizar a un volumen moderado
        var peak = 1e-6f
        for (v in out) peak = maxOf(peak, abs(v))
        val g = 0.55f / peak
        return ShortArray(out.size) { (out[it] * g * 32767f).toInt().coerceIn(-32767, 32767).toShort() }
    }

    /** Solo para comprobar en pruebas que el sonido tiene contenido. */
    fun rms(pcm: ShortArray) = sqrt(pcm.fold(0.0) { a, s -> a + s * s.toDouble() } / pcm.size)
}
