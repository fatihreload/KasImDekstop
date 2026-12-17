package com.printerstruk.app.sales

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

}
