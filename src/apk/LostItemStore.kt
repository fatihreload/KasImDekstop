package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType

import java.io.File

/**
 * Catatan barang hilang hasil Cek stok toko.
 * [foundTime] 0 = masih hilang; selain itu = waktu barang ditemukan.
 * [unitPrice] = harga jual per barang saat dicatat hilang.
 */
data class LostItem(
    val id: Long,
    val time: Long,
    val productId: Long,
    val productName: String,
    val qty: Int,
    val unitPrice: Long,
    val foundTime: Long = 0L
) {
    val isFound: Boolean get() = foundTime > 0L
    val value: Long get() = qty.toLong() * unitPrice
}

/** Disimpan di folder aplikasi (lost_items.tsv) sehingga ikut Backup & Restore. */
class LostItemStore(private val dir: File) {

    private val file: File get() = StoreType.dataFile(dir, "lost_items.tsv")

    @Synchronized
    fun all(): List<LostItem> = runCatching {
        if (!file.exists()) emptyList() else file.readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 7) return@mapNotNull null
            LostItem(
                id = p[0].toLongOrNull() ?: return@mapNotNull null,
                time = p[1].toLongOrNull() ?: return@mapNotNull null,
                productId = p[2].toLongOrNull() ?: 0L,
                productName = p[3],
                qty = p[4].toIntOrNull() ?: return@mapNotNull null,
                unitPrice = p[5].toLongOrNull() ?: 0L,
                foundTime = p[6].toLongOrNull() ?: 0L
            )
        }.sortedByDescending { it.time }
    }.getOrDefault(emptyList())

    @Synchronized
    fun add(items: List<LostItem>) {
        if (items.isEmpty()) return
        write(all() + items)
    }

    @Synchronized
    fun markFound(id: Long, foundTime: Long) {
        write(all().map { if (it.id == id) it.copy(foundTime = foundTime) else it })
    }

    @Synchronized
    fun delete(id: Long) {
        write(all().filter { it.id != id })
    }

    /** Hapus semua catatan yang sudah ketemu (stok sudah dikembalikan saat ditandai ketemu). */
    @Synchronized
    fun deleteFound() {
        write(all().filter { !it.isFound })
    }

    private fun write(items: List<LostItem>) {
        val text = items.sortedBy { it.time }.joinToString("\n") {
            listOf(it.id, it.time, it.productId, clean(it.productName), it.qty, it.unitPrice, it.foundTime).joinToString("\t")
        }
        val tmp = File(file.parentFile, "lost_items.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}
