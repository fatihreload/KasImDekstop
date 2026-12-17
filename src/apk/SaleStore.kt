package com.printerstruk.app.sales

import com.printerstruk.app.store.StoreType

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Menyimpan riwayat penjualan di memori HP (file sales.txt di folder aplikasi).
 * Transaksi baru ditambahkan di akhir file, jadi menyimpan tetap cepat walaupun riwayat sudah banyak.
 * Panggil dari thread latar (Dispatchers.IO).
 */
class SaleStore(private val fileProvider: () -> File) {

    constructor(file: File) : this({ file })


    private val file: File get() = fileProvider()

    private var cache: MutableList<Sale>? = null
    private var cachePath: String? = null

    @Synchronized
    fun all(): List<Sale> = loaded().toList()

    /** Menyimpan transaksi baru dan mengembalikannya dengan id yang sudah diisi. */
    @Synchronized
    fun add(sale: Sale): Sale {
        val list = loaded()
        val maxId = list.maxOfOrNull { it.id } ?: 0L
        val wanted = if (sale.id > 0L) sale.id else sale.time
        val saved = sale.copy(id = if (wanted > maxId) wanted else maxId + 1)

        val prefix = StringBuilder()
        if (!file.exists() || file.length() == 0L) {
            prefix.append(SaleCodec.HEADER).append('\n')
        } else if (!endsWithNewline()) {
            prefix.append('\n')  // baris terakhir terpotong (misalnya HP mati saat menyimpan)
        }
        FileOutputStream(file, true).use { out ->
            out.write((prefix.toString() + SaleCodec.encode(saved)).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        list.add(saved)
        return saved
    }

    /**
     * Mengganti transaksi yang sudah tersimpan (id sama), misalnya struk dicetak ulang
     * setelah daftar barangnya diubah. Jika belum ada, transaksi ditambahkan.
     */
    @Synchronized
    fun update(sale: Sale): Sale {
        val list = loaded()
        val index = list.indexOfFirst { it.id == sale.id }
        if (sale.id <= 0L || index < 0) return add(sale)
        list[index] = sale
        writeOrReload(list)
        return sale
    }

    /** Menghapus transaksi dengan id tertentu. Mengembalikan jumlah yang terhapus. */
    @Synchronized
    fun delete(ids: Set<Long>): Int {
        val list = loaded()
        val before = list.size
        list.removeAll { it.id in ids }
        val removed = before - list.size
        if (removed > 0) writeOrReload(list)
        return removed
    }

    /** Jika gagal menulis, data di memori dibuang agar sama lagi dengan isi file. */
    private fun writeOrReload(list: List<Sale>) {
        try {
            write(list)
        } catch (e: Exception) {
            cache = null
            throw e
        }
    }

    private fun loaded(): MutableList<Sale> {
        if (cachePath != file.path) { cache = null; cachePath = file.path }
        cache?.let { return it }
        val list = if (file.exists()) SaleCodec.decode(file.readText(Charsets.UTF_8)).toMutableList() else mutableListOf()
        cache = list
        return list
    }

    private fun endsWithNewline(): Boolean = try {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() == 0L) true else {
                raf.seek(raf.length() - 1)
                raf.read() == '\n'.code
            }
        }
    } catch (e: Exception) {
        true
    }

    /** Ditulis ke file sementara dulu lalu diganti, agar data tidak rusak bila HP mati saat menyimpan. */
    private fun write(sales: List<Sale>) {
        val text = SaleCodec.encodeAll(sales)
        val tmp = File(file.parentFile, "sales.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
