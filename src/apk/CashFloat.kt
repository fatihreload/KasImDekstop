package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType

import com.printerstruk.app.debt.Debt
import com.printerstruk.app.sales.PayMethod
import com.printerstruk.app.sales.Sale
import java.io.File

/**
 * Modal kas harian: uang recehan yang disiapkan pemilik saat buka toko untuk kembalian.
 * [date] = yyyy-MM-dd. [counts] = jumlah lembar/keping per pecahan ("100:5,500:10") bila dihitung per pecahan.
 * [closing] = uang di laci yang dihitung saat tutup (-1 = belum), [expectedAtClose] = perkiraan aplikasi saat itu.
 */
data class CashFloatDay(
    val date: String,
    val opening: Long,
    val note: String = "",
    val counts: String = "",
    val closing: Long = -1L,
    val expectedAtClose: Long = 0L,
    val closingTime: Long = 0L
) {
    val isClosed: Boolean get() = closing >= 0L
    val difference: Long get() = closing - expectedAtClose
}

/** Penyimpanan di folder aplikasi (cash_float.tsv), jadi ikut Backup & Restore. */
class CashFloatStore(private val dir: File) {

    private val file: File get() = StoreType.dataFile(dir, "cash_float.tsv")

    @Synchronized
    fun all(): List<CashFloatDay> = runCatching {
        if (!file.exists()) return@runCatching emptyList<CashFloatDay>()
        file.readLines().mapNotNull { line ->
            val p = line.split('\t')
            val date = p.getOrNull(0)?.takeIf { it.length == 10 } ?: return@mapNotNull null
            val opening = p.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
            CashFloatDay(
                date = date,
                opening = opening,
                note = p.getOrElse(2) { "" },
                counts = p.getOrElse(3) { "" },
                closing = p.getOrElse(4) { "" }.toLongOrNull() ?: -1L,
                expectedAtClose = p.getOrElse(5) { "" }.toLongOrNull() ?: 0L,
                closingTime = p.getOrElse(6) { "" }.toLongOrNull() ?: 0L
            )
        }
    }.getOrDefault(emptyList())

    fun get(date: String): CashFloatDay? = all().firstOrNull { it.date == date }

    @Synchronized
    fun saveOpening(date: String, opening: Long, counts: String, note: String) {
        val old = get(date)
        upsert(CashFloatDay(date, opening, clean(note), counts, old?.closing ?: -1L, old?.expectedAtClose ?: 0L, old?.closingTime ?: 0L))
    }

    @Synchronized
    fun saveClosing(date: String, closing: Long, expected: Long, time: Long) {
        val old = get(date) ?: return
        upsert(old.copy(closing = closing, expectedAtClose = expected, closingTime = time))
    }

    private fun upsert(day: CashFloatDay) {
        writeAll(all().filterNot { it.date == day.date } + day)
    }

    /** Hapus catatan modal kas satu hari (tanggal yyyy-MM-dd). Penjualan & pengeluaran tidak ikut terhapus. */
    @Synchronized
    fun delete(date: String) = deleteMany(setOf(date))

    /** Hapus catatan modal kas untuk beberapa tanggal sekaligus. */
    @Synchronized
    fun deleteMany(dates: Set<String>) {
        if (dates.isEmpty()) return
        writeAll(all().filterNot { it.date in dates })
    }

    private fun writeAll(list: List<CashFloatDay>) {
        val text = list.sortedBy { it.date }.joinToString("\n") {
            "${it.date}\t${it.opening}\t${clean(it.note)}\t${it.counts}\t${it.closing}\t${it.expectedAtClose}\t${it.closingTime}"
        }
        val tmp = File(file.parentFile, "cash_float.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}

/** Ringkasan uang tunai yang masuk/keluar laci pada satu hari. */
data class CashSummary(
    val salesCash: Long,
    val salesCount: Int,
    val changeGiven: Long,
    val debtCash: Long,
    val expenses: Long,
    /** Penjualan hari itu yang dibayar lewat transfer/QRIS (tidak masuk laci). */
    val nonCashSales: Long = 0L
) {
    /** Perkiraan uang di laci = modal awal + penjualan tunai + cicilan diterima − pengeluaran. */
    fun expected(opening: Long): Long = opening + salesCash + debtCash - expenses
}

object CashCalc {

    /** Pecahan rupiah yang umum disiapkan untuk kembalian. */
    val DENOMINATIONS = listOf(100L, 200L, 500L, 1_000L, 2_000L, 5_000L, 10_000L, 20_000L, 50_000L, 100_000L)

    /**
     * [salesToday] = penjualan hari itu; [expenses] = pengeluaran hari itu (nominal).
     * Penjualan yang dicatat sebagai hutang/cicilan tidak dihitung sebagai tunai penuh; yang dihitung adalah
     * pembayaran hutang yang benar-benar diterima pada hari itu ([from] sampai sebelum [to]).
     */
    fun summarize(salesToday: List<Sale>, debts: List<Debt>, expenses: List<Long>, from: Long, to: Long, additionalCashIn: Long = 0L): CashSummary {
        val debtTitles = debts.map { it.title }.toSet()
        var cash = 0L
        var change = 0L
        var nonCash = 0L
        var count = 0
        salesToday.forEach { sale ->
            if ("Pembelian ${sale.receiptNo}" in debtTitles) return@forEach
            if (!PayMethod.isCash(sale.method)) {
                // Transfer/QRIS masuk rekening, bukan laci: dicatat terpisah, tidak menambah uang tunai.
                nonCash += (sale.total - sale.prepaid).coerceAtLeast(0L)
                count++
                return@forEach
            }
            val paid = sale.paid
            val total = sale.total
            val remaining = (total - sale.prepaid).coerceAtLeast(0L)
            cash += if (paid == null || paid >= remaining) remaining else paid.coerceAtLeast(0L)
            if (paid != null && paid > remaining) change += paid - remaining
            count++
        }
        // Pembayaran hutang/cicilan dipisahkan berdasarkan metode pembayaran.
        // Tunai menambah uang di laci, sedangkan Transfer/QRIS hanya dicatat sebagai non-tunai.
        val debtPaymentsToday = debts.flatMap { it.payments }.filter { it.time >= from && it.time < to }
        val debtCash = debtPaymentsToday
            .filter { PayMethod.isCash(it.method) }
            .sumOf { it.amount } + additionalCashIn
        val debtNonCash = debtPaymentsToday
            .filterNot { PayMethod.isCash(it.method) }
            .sumOf { it.amount }
        nonCash += debtNonCash
        return CashSummary(cash, count, change, debtCash, expenses.sum(), nonCash)
    }

    /** "100:5,500:10" -> peta pecahan ke jumlah. */
    fun parseCounts(text: String): Map<Long, Int> =
        text.split(',').mapNotNull { part ->
            val p = part.split(':')
            val v = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val c = p.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            if (c > 0) v to c else null
        }.toMap()

    fun encodeCounts(counts: Map<Long, Int>): String =
        counts.filterValues { it > 0 }.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" }
}

/** Penerimaan tunai DP pesanan nanti; disimpan terpisah agar masuk hitungan laci harian. */
data class CashInMovement(val id: Long, val time: Long, val amount: Long, val note: String)
