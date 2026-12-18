package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType

import java.io.File

/**
 * Catatan retur barang (barang reject yang diambil sales untuk diganti).
 * [exchangedTime] 0 = produk BELUM ditukar; selain itu = waktu produk sudah ditukar sales.
 * [unitAmount] = nominal per barang; [value] = total nominal retur.
 */
data class ReturnItem(
    val id: Long,
    val time: Long,
    val productName: String,
    val qty: Int,
    val unitAmount: Long,
    val salesName: String = "",
    val exchangedTime: Long = 0L
) {
    val isExchanged: Boolean get() = exchangedTime > 0L
    val value: Long get() = qty.toLong() * unitAmount
}

/** Disimpan di folder aplikasi (return_items.tsv) sehingga ikut Backup & Restore. */
class ReturnItemStore(private val dir: File) {

    private val file: File get() = StoreType.dataFile(dir, "return_items.tsv")

    @Synchronized
    fun all(): List<ReturnItem> = runCatching {
        if (!file.exists()) emptyList() else file.readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 7) return@mapNotNull null
            ReturnItem(
                id = p[0].toLongOrNull() ?: return@mapNotNull null,
                time = p[1].toLongOrNull() ?: return@mapNotNull null,
                productName = p[2],
                qty = p[3].toIntOrNull() ?: return@mapNotNull null,
                unitAmount = p[4].toLongOrNull() ?: 0L,
                salesName = p[5],
                exchangedTime = p[6].toLongOrNull() ?: 0L
            )
        }.sortedByDescending { it.time }
    }.getOrDefault(emptyList())

    @Synchronized
    fun add(productName: String, qty: Int, unitAmount: Long, salesName: String): ReturnItem {
        require(qty > 0) { "Jumlah harus lebih dari 0." }
        require(unitAmount >= 0) { "Nominal tidak valid." }
        val now = System.currentTimeMillis()
        // id unik walau dua catatan disimpan dalam milidetik yang sama
        val used = all().map { it.id }.toSet()
        var id = now
        while (id in used) id++
        val item = ReturnItem(id, now, clean(productName), qty, unitAmount, clean(salesName))
        write(all() + item)
        return item
    }

    @Synchronized
    fun markExchanged(id: Long, exchangedTime: Long) {
        write(all().map { if (it.id == id) it.copy(exchangedTime = exchangedTime) else it })
    }

    @Synchronized
    fun delete(id: Long) {
        write(all().filter { it.id != id })
    }

    private fun write(items: List<ReturnItem>) {
        val text = items.sortedBy { it.time }.joinToString("\n") {
            listOf(it.id, it.time, clean(it.productName), it.qty, it.unitAmount, clean(it.salesName), it.exchangedTime)
                .joinToString("\t")
        }
        val tmp = File(file.parentFile, "return_items.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}
