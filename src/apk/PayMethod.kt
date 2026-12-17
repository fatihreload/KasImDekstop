package com.printerstruk.app.sales

/** Cara pelanggan membayar. Disimpan di transaksi sebagai teks (CASH / TRANSFER / QRIS). */
object PayMethod {
    const val CASH = "CASH"
    const val TRANSFER = "TRANSFER"
    const val QRIS = "QRIS"

    val ALL = listOf(CASH, TRANSFER, QRIS)

    /** Nilai yang tidak dikenal (atau kosong, dari data lama) dianggap tunai. */
    fun normalize(value: String?): String = value?.trim()?.uppercase().takeIf { it in ALL } ?: CASH

    fun label(value: String): String = when (normalize(value)) {
        TRANSFER -> "Transfer"
        QRIS -> "QRIS"
        else -> "Tunai"
    }

    fun isCash(value: String?): Boolean = normalize(value) == CASH

    /** Jumlah uang yang masuk lewat tiap jalur (urutan Tunai, Transfer, QRIS). Hanya jalur yang terpakai. */
    fun breakdown(sales: List<Sale>): List<Pair<String, Long>> =
        ALL.map { m -> m to sales.filter { normalize(it.method) == m }.sumOf { it.cashIn } }
            .filter { (m, v) -> v != 0L || m == CASH }
}
