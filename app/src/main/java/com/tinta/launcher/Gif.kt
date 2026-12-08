package com.tinta.launcher

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * GIF animado sin librerías: una paleta común de hasta 256 colores (sacada de varios fotogramas, los fondos
 * de puntos usan pocos colores), fotogramas comprimidos con LZW y repetición infinita.
 */
class GifWriter(private val out: OutputStream, private val w: Int, private val h: Int, private val palette: IntArray) {
    private val lut = IntArray(32768) { -1 }
    private var started = false

    companion object {
        /** Los colores más usados en estos fotogramas (ARGB), como mucho 256. */
        fun paletteOf(frames: List<IntArray>): IntArray {
            val count = IntArray(32768)
            for (f in frames) for (p in f) count[key(p)]++
            val keys = (0 until 32768).filter { count[it] > 0 }.sortedByDescending { count[it] }.take(256)
            return IntArray(keys.size) { i ->
                val k = keys[i]
                (0xFF shl 24) or (((k shr 10) and 31) * 255 / 31 shl 16) or (((k shr 5) and 31) * 255 / 31 shl 8) or ((k and 31) * 255 / 31)
            }
        }

        private fun key(p: Int) = (((p shr 19) and 31) shl 10) or (((p shr 11) and 31) shl 5) or ((p shr 3) and 31)
    }

    private fun index(p: Int): Int {
        val k = key(p)
        val c = lut[k]
        if (c >= 0) return c
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        var best = 0; var bd = Int.MAX_VALUE
        for (i in palette.indices) {
            val q = palette[i]
            val dr = r - ((q shr 16) and 0xFF); val dg = g - ((q shr 8) and 0xFF); val db = b - (q and 0xFF)
            val d = 2 * dr * dr + 4 * dg * dg + 3 * db * db
            if (d < bd) { bd = d; best = i }
        }
        lut[k] = best
        return best
    }

    private fun short(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }

    private fun header() {
        out.write("GIF89a".toByteArray())
        short(w); short(h)
        out.write(0xF7) // tabla de color global de 256 entradas
        out.write(0); out.write(0)
        for (i in 0 until 256) {
            val c = if (i < palette.size) palette[i] else 0
            out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF)
        }
        // repetir siempre
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0))
    }

    /** Añade un fotograma (píxeles ARGB, w×h) que dura [delayCs] centésimas de segundo. */
    fun frame(px: IntArray, delayCs: Int) {
        if (!started) { header(); started = true }
        out.write(0x21); out.write(0xF9); out.write(4); out.write(0x04); short(delayCs); out.write(0); out.write(0)
        out.write(0x2C); short(0); short(0); short(w); short(h); out.write(0)
        val idx = ByteArray(px.size) { index(px[it]).toByte() }
        Lzw(idx).encode(out)
    }

    fun finish() { if (!started) header(); out.write(0x3B); out.flush() }

    /** Compresor LZW del formato GIF (códigos de 9 a 12 bits, tabla hash). */
    private class Lzw(private val pixels: ByteArray) {
        private val hsize = 5003
        private val htab = IntArray(hsize)
        private val codetab = IntArray(hsize)
        private val maxbits = 12
        private val maxmaxcode = 1 shl maxbits
        private val initBits = 9
        private var nBits = initBits
        private var maxcode = (1 shl nBits) - 1
        private val clearCode = 256
        private val eofCode = 257
        private var freeEnt = clearCode + 2
        private var clearFlg = false
        private var curAccum = 0
        private var curBits = 0
        private val block = ByteArray(256)
        private var aCount = 0
        private lateinit var os: OutputStream

        fun encode(o: OutputStream) {
            os = o
            o.write(8)
            compress()
            o.write(0)
        }

        private fun compress() {
            var hshift = 0
            var fc = hsize
            while (fc < 65536) { hshift++; fc *= 2 }
            hshift = 8 - hshift
            htab.fill(-1)
            output(clearCode)
            var ent = pixels[0].toInt() and 0xFF
            var p = 1
            outer@ while (p < pixels.size) {
                val c = pixels[p++].toInt() and 0xFF
                val fcode = (c shl maxbits) + ent
                var i = (c shl hshift) xor ent
                if (htab[i] == fcode) { ent = codetab[i]; continue }
                if (htab[i] >= 0) {
                    val disp = if (i == 0) 1 else hsize - i
                    do {
                        i -= disp
                        if (i < 0) i += hsize
                        if (htab[i] == fcode) { ent = codetab[i]; continue@outer }
                    } while (htab[i] >= 0)
                }
                output(ent)
                ent = c
                if (freeEnt < maxmaxcode) { codetab[i] = freeEnt++; htab[i] = fcode }
                else { htab.fill(-1); freeEnt = clearCode + 2; clearFlg = true; output(clearCode) }
            }
            output(ent)
            output(eofCode)
        }

        private fun output(code: Int) {
            curAccum = curAccum and ((1 shl curBits) - 1)
            curAccum = if (curBits > 0) curAccum or (code shl curBits) else code
            curBits += nBits
            while (curBits >= 8) { charOut(curAccum and 0xFF); curAccum = curAccum ushr 8; curBits -= 8 }
            if (freeEnt > maxcode || clearFlg) {
                if (clearFlg) { nBits = initBits; maxcode = (1 shl nBits) - 1; clearFlg = false }
                else { nBits++; maxcode = if (nBits == maxbits) maxmaxcode else (1 shl nBits) - 1 }
            }
            if (code == eofCode) {
                while (curBits > 0) { charOut(curAccum and 0xFF); curAccum = curAccum ushr 8; curBits -= 8 }
                flush()
            }
        }

        private fun charOut(b: Int) { block[aCount++] = b.toByte(); if (aCount >= 254) flush() }
        private fun flush() { if (aCount > 0) { os.write(aCount); os.write(block, 0, aCount); aCount = 0 } }
    }
}

object GifExport {
    const val SECONDS = 6
    const val FPS = 10

    /** GIF del fondo [id] en movimiento: [SECONDS] segundos a [FPS] fotogramas, a media resolución de la pantalla. */
    fun render(ctx: android.content.Context, id: String, width: Int, height: Int, progress: (Float) -> Unit = {}): ByteArray {
        val wall = Wallpapers.byId(id)
        val pitch = WallpaperDrawable.previewPitch(ctx, width)
        val n = SECONDS * FPS
        fun frameAt(d: WallpaperDrawable, i: Int): IntArray {
            val bmp = d.render(width, height, i.toFloat() / FPS)
            val px = IntArray(width * height); bmp.getPixels(px, 0, width, 0, 0, width, height); bmp.recycle()
            return px
        }
        // la paleta se saca de unos cuantos fotogramas repartidos (con un dibujo aparte: el juego de la vida lleva estado)
        val sampler = WallpaperDrawable(wall, pitch, cache = false)
        val palette = GifWriter.paletteOf(listOf(0, n / 3, 2 * n / 3, n - 1).map { frameAt(sampler, it) })
        val d = WallpaperDrawable(wall, pitch, cache = false)
        val bytes = ByteArrayOutputStream()
        val gif = GifWriter(bytes, width, height, palette)
        for (i in 0 until n) { gif.frame(frameAt(d, i), 100 / FPS); progress((i + 1f) / n) }
        gif.finish()
        return bytes.toByteArray()
    }
}
