package com.printerstruk.app.debt

import com.printerstruk.app.store.StoreType

import java.io.File
import java.util.Base64

/** Catatan piutang pelanggan beserta riwayat setiap pembayaran. */
data class DebtPayment(val id: Long, val debtId: Long, val amount: Long, val time: Long, val note: String = "", val method: String = com.printerstruk.app.sales.PayMethod.CASH)
data class Debt(val id: Long, val customerId: Long, val customerName: String, val title: String,
                val principal: Long, val createdAt: Long, val dueDate: String = "", val note: String = "",
                val payments: List<DebtPayment> = emptyList(),
                val facePhoto: String = "", val itemPhoto: String = "", val idPhoto: String = "",
                val customerPhone: String = "") {
    val paid: Long get() = payments.sumOf { it.amount }
    val remaining: Long get() = (principal - paid).coerceAtLeast(0L)
    val isPaid: Boolean get() = remaining == 0L
}

class DebtStore(private val dir: File) {
    private val file: File get() = StoreType.dataFile(dir, "debts.tsv")
    private val lock = Any()
    private fun enc(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun dec(s: String) = runCatching { String(Base64.getUrlDecoder().decode(s), Charsets.UTF_8) }.getOrDefault("")

    fun all(): List<Debt> = synchronized(lock) {
        if (!file.exists()) return@synchronized emptyList()
        val debts = linkedMapOf<Long, Debt>()
        val payments = mutableListOf<DebtPayment>()
        file.readLines().forEach { line ->
            val p = line.split('\t')
            when (p.firstOrNull()) {
                "D" -> if (p.size >= 9) runCatching {
                    val d = Debt(p[1].toLong(), p[2].toLong(), dec(p[3]), dec(p[4]), p[5].toLong(), p[6].toLong(), dec(p[7]), dec(p[8]), emptyList(), dec(p.getOrElse(9) { "" }), dec(p.getOrElse(10) { "" }), dec(p.getOrElse(11) { "" }), dec(p.getOrElse(12) { "" }))
                    debts[d.id] = d
                }
                "P" -> if (p.size >= 6) runCatching {
                    payments += DebtPayment(p[1].toLong(), p[2].toLong(), p[3].toLong(), p[4].toLong(), dec(p[5]), com.printerstruk.app.sales.PayMethod.normalize(dec(p.getOrElse(6) { "CASH" })))
                }
            }
        }
        debts.values.map { d -> d.copy(payments = payments.filter { it.debtId == d.id }.sortedBy { it.time }) }.sortedByDescending { it.createdAt }
    }

    fun add(debt: Debt): Debt = synchronized(lock) {
        val list = all().toMutableList()
        val id = maxOf(System.currentTimeMillis(), (list.maxOfOrNull { it.id } ?: 0L) + 1L)
        val saved = debt.copy(id = id)
        list.add(saved); write(list); saved
    }

    fun deletePaid(debtId: Long): Boolean = synchronized(lock) {
        val list = all().toMutableList()
        val index = list.indexOfFirst { it.id == debtId }
        if (index < 0 || !list[index].isPaid) return@synchronized false
        list.removeAt(index)
        write(list)
        true
    }

    fun addPayment(debtId: Long, amount: Long, note: String = "", method: String = com.printerstruk.app.sales.PayMethod.CASH): Debt? = synchronized(lock) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == debtId }
        if (i < 0 || amount <= 0 || amount > list[i].remaining) return@synchronized null
        val d = list[i]
        list[i] = d.copy(payments = d.payments + DebtPayment(System.currentTimeMillis(), debtId, amount, System.currentTimeMillis(), note, com.printerstruk.app.sales.PayMethod.normalize(method)))
        write(list); list[i]
    }

    private fun write(debts: List<Debt>) {
        val lines = mutableListOf("#kasim-debt-v1")
        debts.forEach { d ->
            lines += listOf("D", d.id, d.customerId, enc(d.customerName), enc(d.title), d.principal, d.createdAt, enc(d.dueDate), enc(d.note), enc(d.facePhoto), enc(d.itemPhoto), enc(d.idPhoto), enc(d.customerPhone)).joinToString("\t")
            d.payments.forEach { p -> lines += listOf("P", p.id, p.debtId, p.amount, p.time, enc(p.note), enc(com.printerstruk.app.sales.PayMethod.normalize(p.method))).joinToString("\t") }
        }
        val tmp = File(file.parentFile, "debts.tmp"); tmp.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) { file.writeText(lines.joinToString("\n", postfix = "\n")); tmp.delete() }
    }
}
