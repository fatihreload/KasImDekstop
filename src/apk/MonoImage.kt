package com.printerstruk.app.printer

/** Gambar 1-bit (hitam/putih) yang siap dicetak. `true` = titik hitam. */
class MonoImage(val width: Int, val height: Int, val pixels: BooleanArray) {

    init {
        require(width > 0 && height > 0) { "Ukuran gambar tidak valid" }
        require(pixels.size == width * height) { "Jumlah piksel tidak sesuai ukuran" }
    }

    fun isBlack(x: Int, y: Int): Boolean = pixels[y * width + x]

    /** Menambah ruang putih di kiri/kanan sampai selebar [targetWidth] (untuk menengahkan gambar). */
    fun padded(targetWidth: Int, align: Align = Align.CENTER): MonoImage {
        if (width >= targetWidth) return this
        val offset = when (align) {
            Align.LEFT -> 0
            Align.CENTER -> (targetWidth - width) / 2
            Align.RIGHT -> targetWidth - width
        }
        val out = BooleanArray(targetWidth * height)
        for (y in 0 until height) {
            System.arraycopy(pixels, y * width, out, y * targetWidth + offset, width)
        }
        return MonoImage(targetWidth, height, out)
    }

    /** Memperkecil gambar (nearest neighbour) bila lebih lebar dari [maxWidth]. */
    fun scaledToMaxWidth(maxWidth: Int): MonoImage {
        if (width <= maxWidth) return this
        val newW = maxWidth
        val newH = maxOf(1, (height.toLong() * newW / width).toInt())
        val out = BooleanArray(newW * newH)
        for (y in 0 until newH) {
            val sy = (y.toLong() * height / newH).toInt()
            for (x in 0 until newW) {
                val sx = (x.toLong() * width / newW).toInt()
                out[y * newW + x] = pixels[sy * width + sx]
            }
        }
        return MonoImage(newW, newH, out)
    }

    /** Jumlah titik hitam (untuk pengujian). */
    fun countBlack(): Int = pixels.count { it }

    companion object {
        /**
         * Mengubah piksel warna (ARGB) menjadi hitam-putih.
         * @param dither true = Floyd–Steinberg (bagus untuk foto), false = ambang batas biasa (bagus untuk logo/teks).
         * @param brightness -100 (lebih gelap) sampai 100 (lebih terang).
         */
        fun fromArgb(argb: IntArray, width: Int, height: Int, dither: Boolean, brightness: Int = 0): MonoImage {
            require(argb.size == width * height) { "Jumlah piksel tidak sesuai ukuran" }
            val shift = brightness.coerceIn(-100, 100) * 1.28f
            val gray = FloatArray(argb.size)
            for (i in argb.indices) {
                gray[i] = (luminance(argb[i]) + shift).coerceIn(0f, 255f)
            }
            return fromGray(gray, width, height, dither)
        }

        /** Kecerahan satu piksel ARGB (0 = hitam, 255 = putih). Bagian transparan dianggap putih. */
        fun luminance(c: Int): Float {
            val a = (c ushr 24) and 0xFF
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val l = 0.299f * r + 0.587f * g + 0.114f * b
            return (l * a + 255f * (255 - a)) / 255f
        }

        /**
         * Mengubah nilai abu-abu (0–255) menjadi hitam-putih.
         * Isi [gray] akan diubah saat dithering.
         * @param threshold batas gelap untuk mode tanpa dithering (lebih tinggi = garis tipis lebih tebal).
         */
        fun fromGray(gray: FloatArray, width: Int, height: Int, dither: Boolean, threshold: Float = 128f): MonoImage {
            require(gray.size == width * height) { "Jumlah piksel tidak sesuai ukuran" }
            val px = BooleanArray(gray.size)
            if (!dither) {
                for (i in gray.indices) px[i] = gray[i] < threshold
            } else {
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val i = y * width + x
                        val old = gray[i]
                        val black = old < 128f
                        px[i] = black
                        val err = old - (if (black) 0f else 255f)
                        if (x + 1 < width) gray[i + 1] += err * 7f / 16f
                        if (y + 1 < height) {
                            if (x > 0) gray[i + width - 1] += err * 3f / 16f
                            gray[i + width] += err * 5f / 16f
                            if (x + 1 < width) gray[i + width + 1] += err * 1f / 16f
                        }
                    }
                }
            }
            return MonoImage(width, height, px)
        }
    }
}
