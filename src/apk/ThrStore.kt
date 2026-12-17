package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType
import java.io.File

/** Jenis THR, cukup diinput sekali. [amount] 0 berarti berupa barang (dijelaskan di [note]). */
data class ThrProgram(val id: Long, val title: String, val amount: Long, val note: String)

/**
 * Penerima yang perlu dicatat: pelanggan yang sudah diberi THR, atau penerima input manual
 * ([customerId] 0). [givenAt] 0 berarti belum diberikan.
 */
data class ThrRecipient(
    val programId: Long,
    val customerId: Long,
    val name: String,
    val phone: String,
    val givenAt: Long
)

/** Disimpan di folder aplikasi (terpisah per jenis toko), jadi ikut Backup & Restore. */
class ThrStore(private val dir: File) {
    private val programFile: File get() = StoreType.dataFile(dir, "thr_jenis.tsv")
    private val recipientFile: File get() = StoreType.dataFile(dir, "thr_penerima.tsv")

    // Error baca sengaja tidak ditelan agar data lama tidak tertimpa saat menyimpan.
    private fun rows(file: File, columns: Int): List<List<String>> =
        if (!file.exists()) emptyList()
        else file.readLines().map { it.split('\t') }.filter { it.size >= columns }

    fun programs(): List<ThrProgram> = rows(programFile, 4).map {
        ThrProgram(it[0].toLong(), it[1], it[2].toLong(), it[3])
    }

    fun recipients(): List<ThrRecipient> = rows(recipientFile, 5).map {
        ThrRecipient(it[0].toLong(), it[1].toLong(), it[2], it[3], it[4].toLong())
    }

    fun savePrograms(list: List<ThrProgram>) =
        write(programFile, list.map { listOf(it.id, it.title, it.amount, it.note) })

    fun saveRecipients(list: List<ThrRecipient>) =
        write(recipientFile, list.map { listOf(it.programId, it.customerId, it.name, it.phone, it.givenAt) })

    private fun write(file: File, rows: List<List<Any>>) {
        val text = rows.joinToString("") { row ->
            row.joinToString("\t") { it.toString().replace(Regex("[\\t\\r\\n]+"), " ").trim() } + "\n"
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }
}
