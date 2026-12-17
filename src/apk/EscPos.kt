package com.printerstruk.app.printer

import java.io.ByteArrayOutputStream
import java.text.Normalizer

/**
 * Lebar kertas yang didukung. 58 mm = 32 karakter / 384 titik, 80 mm = 48 karakter / 576 titik.
 * [printableMm] = lebar area yang benar-benar bisa dicetak (203 dpi).
 */
enum class Paper(val label: String, val columns: Int, val dots: Int, val printableMm: Int) {
    MM58("58 mm", 32, 384, 48),
    MM80("80 mm", 48, 576, 72)
}

enum class Align(val code: Int) { LEFT(0), CENTER(1), RIGHT(2) }

/** Ukuran huruf ESC/POS (perintah GS !). */
enum class TextSize(val code: Int, val isWide: Boolean) {
    NORMAL(0x00, false),
    TALL(0x01, false),   // tinggi 2x
    WIDE(0x10, true),    // lebar 2x
    LARGE(0x11, true)    // tinggi & lebar 2x
}

/**
 * Penyusun perintah ESC/POS, bahasa standar printer thermal.
 * Semua method mengembalikan builder yang sama sehingga bisa dirangkai.
 */
class EscPosBuilder {
    private val out = ByteArrayOutputStream()

    fun init() = apply { bytes(0x1B, 0x40) }                       // ESC @
    fun align(a: Align) = apply { bytes(0x1B, 0x61, a.code) }       // ESC a n
    fun bold(on: Boolean) = apply { bytes(0x1B, 0x45, if (on) 1 else 0) } // ESC E n
    fun size(s: TextSize) = apply { bytes(0x1D, 0x21, s.code) }     // GS ! n
    fun text(t: String) = apply { out.write(encode(t)) }
    fun line(t: String = "") = apply { text(t); bytes(0x0A) }
    fun feed(lines: Int) = apply { bytes(0x1B, 0x64, lines.coerceIn(0, 255)) } // ESC d n

    /** Mencetak gambar hitam-putih dengan perintah raster GS v 0, dipecah per pita agar buffer printer tidak penuh. */
    fun image(img: MonoImage) = apply {
        val bytesPerRow = (img.width + 7) / 8
        var y = 0
        while (y < img.height) {
            val h = minOf(BAND_HEIGHT, img.height - y)
            bytes(
                0x1D, 0x76, 0x30, 0x00,
                bytesPerRow and 0xFF, (bytesPerRow shr 8) and 0xFF,
                h and 0xFF, (h shr 8) and 0xFF
            )
            for (row in y until y + h) {
                for (bx in 0 until bytesPerRow) {
                    var b = 0
                    for (bit in 0 until 8) {
                        val x = bx * 8 + bit
                        if (x < img.width && img.isBlack(x, row)) b = b or (0x80 shr bit)
                    }
                    out.write(b)
                }
            }
            y += h
        }
    }

    /**
     * Mode kompatibel: gambar dicetak dengan ESC * (24 titik per baris), format lama yang didukung
     * hampir semua printer thermal, termasuk yang tidak mengenal GS v 0.
     */
    fun imageEscStar(img: MonoImage) = apply {
        bytes(0x1B, 0x33, 24)                       // ESC 3 24: jarak baris = 24 titik
        var y = 0
        while (y < img.height) {
            bytes(0x1B, 0x2A, 33, img.width and 0xFF, (img.width shr 8) and 0xFF) // ESC * 33 nL nH
            for (x in 0 until img.width) {
                for (k in 0 until 3) {
                    var b = 0
                    for (bit in 0 until 8) {
                        val yy = y + k * 8 + bit
                        if (yy < img.height && img.isBlack(x, yy)) b = b or (0x80 shr bit)
                    }
                    out.write(b)
                }
            }
            bytes(0x0A)
            y += 24
        }
        bytes(0x1B, 0x32)                           // ESC 2: kembalikan jarak baris
    }

    fun build(): ByteArray = out.toByteArray()

    private fun bytes(vararg b: Int) {
        for (v in b) out.write(v)
    }

    companion object {
        private const val BAND_HEIGHT = 32

        private val REPLACEMENTS = mapOf(
            '‘' to '\'', '’' to '\'', '“' to '"', '”' to '"',
            '–' to '-', '—' to '-', '•' to '*', ' ' to ' '
        )

        /**
         * Printer thermal murah umumnya hanya andal untuk huruf ASCII.
         * Huruf beraksen diubah ke huruf dasarnya (é → e), karakter lain menjadi '?'.
         */
        fun encode(t: String): ByteArray {
            val plain = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            val result = ByteArray(plain.length)
            for (i in plain.indices) {
                val c = REPLACEMENTS[plain[i]] ?: plain[i]
                result[i] = when {
                    c == '\n' -> 0x0A
                    c.code in 0x20..0x7E -> c.code.toByte()
                    else -> '?'.code.toByte()
                }
            }
            return result
        }
    }
}
