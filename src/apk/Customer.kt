package com.printerstruk.app.customer

import com.printerstruk.app.sales.Sale

/** Satu pelanggan toko. Hanya [name] yang wajib. */
data class Customer(
    val id: Long,
    val name: String,
    val phone: String = "",
    val address: String = "",
    val note: String = "",
    val facePhoto: String = "",
    val itemPhoto: String = "",
    val idPhoto: String = ""
)

/**
 * Format penyimpanan daftar pelanggan: satu pelanggan per baris, kolom dipisah TAB
 * (id, nama, telepon, alamat, catatan).
 */
object CustomerCodec {

    private const val HEADER = "#kaspin-pelanggan v1"

    fun encode(customers: List<Customer>): String = buildString {
        append(HEADER).append('\n')
        for (c in customers) {
            append(c.id).append('\t')
            append(clean(c.name)).append('\t')
            append(clean(c.phone)).append('\t')
            append(clean(c.address)).append('\t')
            append(clean(c.note)).append('\t')
            append(clean(c.facePhoto)).append('\t')
            append(clean(c.itemPhoto)).append('\t')
            append(clean(c.idPhoto)).append('\n')
        }
    }

    fun decode(text: String): List<Customer> = text.lineSequence()
        .map { it.trimEnd('\r') }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2) return@mapNotNull null
            val id = parts[0].trim().toLongOrNull() ?: return@mapNotNull null
            val name = parts[1].trim()
            if (name.isEmpty()) return@mapNotNull null
            Customer(
                id = id,
                name = name,
                phone = parts.getOrElse(2) { "" }.trim(),
                address = parts.getOrElse(3) { "" }.trim(),
                note = parts.getOrElse(4) { "" }.trim(),
                facePhoto = parts.getOrElse(5) { "" }.trim(),
                itemPhoto = parts.getOrElse(6) { "" }.trim(),
                idPhoto = parts.getOrElse(7) { "" }.trim()
            )
        }
        .toList()

    private fun clean(s: String): String = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}

/** Operasi daftar pelanggan (tanpa menyentuh penyimpanan). */
object CustomerList {

    /** Menambah pelanggan baru (id 0 → diberi id baru) atau mengganti pelanggan dengan id yang sama. */
    fun upsert(customers: List<Customer>, customer: Customer): Pair<List<Customer>, Customer> {
        val saved = if (customer.id <= 0L) customer.copy(id = (customers.maxOfOrNull { it.id } ?: 0L) + 1) else customer
        val list = customers.toMutableList()
        val index = list.indexOfFirst { it.id == saved.id }
        if (index >= 0) list[index] = saved else list.add(saved)
        return list to saved
    }

    fun remove(customers: List<Customer>, id: Long): List<Customer> = customers.filterNot { it.id == id }
}

object CustomerSearch {

    /** Mencari berdasarkan kata di nama (urutan bebas) atau potongan nomor telepon. Hasil urut abjad. */
    fun filter(customers: List<Customer>, query: String): List<Customer> {
        val sorted = customers.sortedBy { it.name.lowercase() }
        val q = query.trim().lowercase()
        if (q.isEmpty()) return sorted
        val words = q.split(Regex("\\s+"))
        return sorted.filter { c ->
            val name = c.name.lowercase()
            words.all { name.contains(it) } || (c.phone.isNotEmpty() && c.phone.replace(" ", "").contains(q.replace(" ", "")))
        }
    }
}

/** Ringkasan belanja satu pelanggan. */
data class CustomerStats(val transactions: Int, val total: Long, val lastTime: Long)

object CustomerStatsCalc {

    /** Ringkasan per id pelanggan. Transaksi pelanggan umum (id 0) tidak ikut. */
    fun of(sales: List<Sale>): Map<Long, CustomerStats> =
        sales.filter { it.customerId > 0L }
            .groupBy { it.customerId }
            .mapValues { (_, list) ->
                CustomerStats(
                    transactions = list.size,
                    total = list.sumOf { it.total },
                    lastTime = list.maxOf { it.time }
                )
            }
}
