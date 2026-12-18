package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType

import java.io.File
import java.util.Base64

/** Hutang pembelian kepada sales/distributor. Nilai pembayaran disimpan sebagai riwayat terpisah. */
data class SupplierPayment(val amount: Long, val time: Long, val note: String = "")
data class SupplierDebt(
    val id: Long, val supplier: String, val reference: String, val principal: Long,
    val createdAt: Long, val dueDate: String, val note: String = "",
    val payments: List<SupplierPayment> = emptyList()
) {
    val paid: Long get() = payments.sumOf { it.amount }
    val remaining: Long get() = (principal - paid).coerceAtLeast(0L)
    val isPaid: Boolean get() = remaining == 0L
    val isOverdue: Boolean get() = !isPaid && dueDate.isNotBlank() && dueDate < java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
}

/** Data lokal di supplier_debts.tsv; otomatis masuk backup karena berada di filesDir. */
class SupplierDebtStore(private val dir: File) {
    private val file: File get() = StoreType.dataFile(dir, "supplier_debts.tsv")
    private val lock = Any()
    private fun enc(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun dec(s: String) = runCatching { String(Base64.getUrlDecoder().decode(s), Charsets.UTF_8) }.getOrDefault("")

    fun all(): List<SupplierDebt> = synchronized(lock) {
        if (!file.exists()) return@synchronized emptyList()
        val debts = linkedMapOf<Long, SupplierDebt>()
        val payments = mutableListOf<Pair<Long, SupplierPayment>>()
        file.readLines().forEach { line ->
            val p = line.split('\t')
            when (p.firstOrNull()) {
                "D" -> if (p.size >= 8) runCatching {
                    val d = SupplierDebt(p[1].toLong(), dec(p[2]), dec(p[3]), p[4].toLong(), p[5].toLong(), dec(p[6]), dec(p[7]))
                    debts[d.id] = d
                }
                "P" -> if (p.size >= 5) runCatching {
                    payments += p[1].toLong() to SupplierPayment(p[2].toLong(), p[3].toLong(), dec(p[4]))
                }
            }
        }
        debts.values.map { d -> d.copy(payments = payments.filter { it.first == d.id }.map { it.second }.sortedBy { it.time }) }.sortedByDescending { it.createdAt }
    }

    fun add(supplier: String, reference: String, principal: Long, dueDate: String, note: String = ""): SupplierDebt = synchronized(lock) {
        require(supplier.isNotBlank()) { "Nama supplier wajib diisi" }
        require(principal > 0L) { "Nominal hutang harus lebih dari nol" }
        require(dueDate.isBlank() || Regex("\\d{4}-\\d{2}-\\d{2}").matches(dueDate)) { "Format jatuh tempo harus yyyy-MM-dd" }
        val list = all(); val id = maxOf(System.currentTimeMillis(), (list.maxOfOrNull { it.id } ?: 0L) + 1L)
        val saved = SupplierDebt(id, supplier.trim(), reference.trim(), principal, System.currentTimeMillis(), dueDate, note.trim())
        write(list + saved); saved
    }

    fun addPayment(id: Long, amount: Long, note: String = ""): SupplierDebt? = synchronized(lock) {
        if (amount <= 0L) return@synchronized null
        val list = all().toMutableList(); val i = list.indexOfFirst { it.id == id }
        if (i < 0 || amount > list[i].remaining) return@synchronized null
        list[i] = list[i].copy(payments = list[i].payments + SupplierPayment(amount, System.currentTimeMillis(), note.trim()))
        write(list); list[i]
    }

    fun deletePaid(id: Long): Boolean = synchronized(lock) {
        val list = all().toMutableList(); val i = list.indexOfFirst { it.id == id }
        if (i < 0 || !list[i].isPaid) return@synchronized false
        list.removeAt(i); write(list); true
    }

    private fun write(list: List<SupplierDebt>) {
        val lines = mutableListOf("#kasim-supplier-debt-v1")
        list.forEach { d ->
            lines += listOf("D", d.id, enc(d.supplier), enc(d.reference), d.principal, d.createdAt, enc(d.dueDate), enc(d.note)).joinToString("\t")
            d.payments.forEach { p -> lines += listOf("P", d.id, p.amount, p.time, enc(p.note)).joinToString("\t") }
        }
        val tmp = File(file.parentFile, "supplier_debts.tmp"); tmp.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }
}
