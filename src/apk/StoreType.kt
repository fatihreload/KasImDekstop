package com.printerstruk.app.store

/**
 * Jenis toko: Eceran (hanya satuan) atau Grosir (renceng, pack, dus).
 * Nilainya disimpan di Prefs dan dimuat ke sini saat aplikasi dibuka, supaya model produk
 * (yang tidak punya Context) bisa ikut menyesuaikan daftar satuan jual dan labelnya.
 */
object StoreType {
    const val ECERAN = "eceran"
    const val GROSIR = "grosir"

    @Volatile
    var current: String = GROSIR

    val isGrosir: Boolean get() = current == GROSIR

    /** Nama satuan dasar: "Pcs" untuk grosir, "Satuan" untuk eceran. */
    val baseLabel: String get() = if (isGrosir) "Pcs" else "Satuan"
    val baseWord: String get() = baseLabel.lowercase()

    /**
     * File data sesuai jenis toko. Grosir tetap memakai nama lama (data lama aman),
     * eceran memakai awalan "eceran_" sehingga datanya benar-benar terpisah.
     */
    fun dataFile(dir: java.io.File, name: String, type: String = current): java.io.File =
        java.io.File(dir, if (type == GROSIR) name else "eceran_$name")

    val displayName: String get() = if (isGrosir) "Grosir" else "Eceran"

    /** Mengganti kata renceng/Renceng pada teks tampilan sesuai jenis toko saat ini. */
    fun localize(text: String): String =
        if (isGrosir) text.replace("Renceng", "Pcs").replace("renceng", "pcs").replace("RENCENG", "PCS")
        else text.replace("Renceng", "Satuan").replace("renceng", "satuan")
}
