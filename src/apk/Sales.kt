package com.printerstruk.app.sales

import com.printerstruk.app.debt.Debt
import com.printerstruk.app.printer.Align
import com.printerstruk.app.printer.TextSize
import com.printerstruk.app.receipt.PrintLine
import com.printerstruk.app.receipt.ReceiptFormatter
import com.printerstruk.app.receipt.ReceiptItem
import java.util.Calendar
import java.util.TimeZone

/**
 * Satu transaksi penjualan yang sudah tersimpan.
 * Harga jual & modal disimpan apa adanya saat transaksi, jadi riwayat tidak berubah
 * walaupun harga produk diubah kemudian.
 */
data class Sale(
    val id: Long,
    val time: Long,
    val receiptNo: String,
    val cashier: String,
    val paid: Long?,
    val items: List<ReceiptItem>,
    /** Id pelanggan (0 = pelanggan umum). Nama disimpan juga supaya riwayat tidak berubah bila nama diganti. */
    val customerId: Long = 0L,
    val customerName: String = "",
    /** Potongan diskon (rupiah) dan namanya, mis. "Member 5%". */
    val discount: Long = 0L,
    val discountLabel: String = "",
    /** Poin yang dipakai membayar, nilainya dalam rupiah, dan poin yang didapat dari transaksi ini. */
    val pointsUsed: Int = 0,
    val pointsValue: Long = 0L,
    val pointsEarned: Int = 0,
    /** Cara bayar: CASH, TRANSFER, atau QRIS (lihat [PayMethod]). Data lama = CASH. */
    val method: String = PayMethod.CASH,
    /** DP pesanan yang sudah diterima sebelum transaksi akhir. */
    val prepaid: Long = 0L,
    /**
     * Hanya untuk tampilan Riwayat (TIDAK disimpan ke file): uang yang benar-benar diterima dari
     * transaksi cicilan. Null = transaksi biasa, seluruh [total] dianggap sudah diterima.
     */
    val share: CashShare? = null
) {
    /** Uang yang benar-benar masuk dari transaksi ini (cicilan: hanya DP / angsuran yang sudah dibayar). */
    val cashIn: Long get() = share?.cashIn ?: if (isNonCash) 0L else total

    /**
     * True bila dibayar lewat Transfer/QRIS (bukan cicilan). Uangnya masuk rekening, bukan laci, sehingga
     * nominalnya TIDAK dihitung di Riwayat/rekap; yang dicatat hanya produk, keuntungan, dan nama metodenya.
     */
    val isNonCash: Boolean get() = share == null && !PayMethod.isCash(method)

    /** Bagian modal dan keuntungan yang ikut terhitung sesuai uang yang sudah masuk. */
    val recognizedCost: Long get() = share?.cost ?: cost
    val recognizedProfit: Long get() = share?.profit ?: profit

    /**
     * Nilai untuk laporan penjualan berdasarkan tanggal barang dibeli, bukan tanggal uang diterima.
     * Transfer/QRIS tetap dihitung sebagai omzet. Transaksi cicilan dihitung sebesar nilai belanja penuh
     * (bukan hanya DP), sedangkan baris angsuran susulan tidak dihitung ulang sebagai omzet.
     */
    val salesRevenue: Long get() = when {
        isInstallment -> 0L
        isCredit -> share?.creditTotal ?: total
        else -> total
    }
    val salesCost: Long get() = if (isInstallment) 0L else cost
    val salesProfit: Long get() = if (isInstallment) 0L else profit

    /** True bila baris ini adalah angsuran yang dibayar belakangan, bukan transaksi belanjanya. */
    val isInstallment: Boolean get() = share?.installment == true
    val isCredit: Boolean get() = share != null

    /** Jumlah harga barang sebelum diskon & poin. */
    val gross: Long get() = items.sumOf { it.subtotal }

    /** Yang dibayar pelanggan: harga barang dikurangi diskon dan poin. */
    val total: Long get() = (gross - discount - pointsValue).coerceAtLeast(0L)
    val qty: Int get() = items.sumOf { it.qty }

    /** Modal dari barang yang modalnya diketahui. */
    val cost: Long get() = items.filter { it.cost > 0L }.sumOf { it.cost * it.qty }

    /** Keuntungan dari barang yang modalnya diketahui, sudah dikurangi diskon & poin yang ditukar. */
    val profit: Long get() = items.filter { it.cost > 0L }.sumOf { (it.price - it.cost) * it.qty - it.bundleDiscount } - discount - pointsValue

    val hasUnknownCost: Boolean get() = items.any { it.cost <= 0L }
}

/** Rincian uang masuk dari transaksi cicilan, dihitung saat Riwayat ditampilkan. */
data class CashShare(
    val cashIn: Long,
    val cost: Long,
    val profit: Long,
    /** True = baris angsuran susulan; false = transaksi belanja (uang masuk = DP). */
    val installment: Boolean,
    val debtId: Long,
    /** Total hutang transaksi ini dan sisanya setelah pembayaran pada baris ini. */
    val creditTotal: Long,
    val remainingAfter: Long
)

/**
 * Transaksi cicilan dicatat di Riwayat sebesar uang yang benar-benar diterima:
 * saat belanja hanya pembayaran awal (DP), lalu setiap angsuran muncul sebagai baris sendiri
 * pada tanggal dibayarnya. Dengan begitu total Riwayat sama dengan uang yang harus disetor kasir.
 * Data penjualan asli (barang, stok, poin) tidak diubah sama sekali.
 */
object CreditSales {

    const val DP_NOTE_PREFIX = "Pembayaran awal transaksi"

    fun debtTitle(receiptNo: String) = "Pembelian $receiptNo"

    private fun part(value: Long, paid: Long, principal: Long): Long =
        if (principal <= 0L) 0L else value * paid / principal

    /** Mengubah daftar penjualan mentah menjadi daftar uang masuk. Penjualan tanpa hutang tidak berubah. */
    fun expand(sales: List<Sale>, debts: List<Debt>): List<Sale> {
        if (debts.isEmpty()) return sales
        val byTitle = debts.groupBy { it.title }
        val out = ArrayList<Sale>(sales.size)
        for (sale in sales) {
            val debt = byTitle[debtTitle(sale.receiptNo)]?.minByOrNull { Math.abs(it.createdAt - sale.time) }
            if (debt == null) { out += sale; continue }

            val principal = debt.principal
            val dpPayments = debt.payments.filter { it.note.startsWith(DP_NOTE_PREFIX) }
            val dp = dpPayments.sumOf { it.amount }
            val dpMethod = dpPayments.lastOrNull()?.method ?: PayMethod.CASH
            out += sale.copy(
                method = PayMethod.normalize(dpMethod),
                share = CashShare(
                    cashIn = dp,
                    cost = part(sale.cost, dp, principal),
                    profit = part(sale.profit, dp, principal),
                    installment = false,
                    debtId = debt.id,
                    creditTotal = principal,
                    remainingAfter = (principal - dp).coerceAtLeast(0L)
                )
            )

            var cumulative = dp
            for (pay in debt.payments.filter { !it.note.startsWith(DP_NOTE_PREFIX) }.sortedBy { it.time }) {
                val next = cumulative + pay.amount
                out += sale.copy(
                    id = -pay.id,  // id negatif: baris turunan, tidak ada di file penjualan
                    time = pay.time,
                    method = PayMethod.normalize(pay.method),
                    share = CashShare(
                        cashIn = pay.amount,
                        cost = part(sale.cost, next, principal) - part(sale.cost, cumulative, principal),
                        profit = part(sale.profit, next, principal) - part(sale.profit, cumulative, principal),
                        installment = true,
                        debtId = debt.id,
                        creditTotal = principal,
                        remainingAfter = (principal - next).coerceAtLeast(0L)
                    )
                )
                cumulative = next
            }
        }
        return out
    }
}

/**
 * Format file riwayat (teks, kolom dipisah TAB):
 *   S  id  waktu  no_struk  uang_bayar  kasir  id_pelanggan  nama_pelanggan
 *      diskon  nama_diskon  poin_dipakai  nilai_poin  poin_didapat  metode_bayar
 *   I  nama  jumlah  harga_jual  modal  id_produk  isi  banding_isi  banding_harga  harga_normal   (satu baris per barang; harga_normal > 0 = barang diskon)
 * Kolom yang tidak ada di file versi lama dianggap kosong.
 * Baris yang rusak dilewati, jadi file yang terpotong tidak membuat seluruh riwayat hilang.
 */
object SaleCodec {

    const val HEADER = "#kasirpintar-penjualan v1"

    fun encode(sale: Sale): String = buildString {
        append("S\t").append(sale.id).append('\t').append(sale.time).append('\t')
        append(clean(sale.receiptNo)).append('\t')
        append(sale.paid?.toString() ?: "").append('\t')
        append(clean(sale.cashier)).append('\t')
        append(sale.customerId).append('\t')
        append(clean(sale.customerName)).append('\t')
        append(sale.discount).append('\t').append(clean(sale.discountLabel)).append('\t')
        append(sale.pointsUsed).append('\t').append(sale.pointsValue).append('\t').append(sale.pointsEarned).append('\t')
        append(PayMethod.normalize(sale.method)).append('\t').append(sale.prepaid.coerceAtLeast(0L)).append('\n')
        for (i in sale.items) {
            append("I\t").append(clean(i.name)).append('\t').append(i.qty).append('\t')
            append(i.price).append('\t').append(i.cost).append('\t').append(i.productId).append('\t').append(i.unitQty).append('\t')
            append(i.bundleQty).append('\t').append(i.bundlePrice).append('\t')
            append(if (i.hasProductDiscount) i.normalPrice else 0L).append('\n')
        }
    }

    fun encodeAll(sales: List<Sale>): String = buildString {
        append(HEADER).append('\n')
        sales.forEach { append(encode(it)) }
    }

    fun decode(text: String): List<Sale> {
        val result = mutableListOf<Sale>()
        var head: Sale? = null
        val items = mutableListOf<ReceiptItem>()

        fun flush() {
            val h = head
            if (h != null && items.isNotEmpty()) result += h.copy(items = items.toList())
            head = null
            items.clear()
        }

        for (raw in text.lineSequence()) {
            val line = raw.trimEnd('\r')
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split('\t')
            when (p[0]) {
                "S" -> {
                    flush()
                    val id = p.getOrNull(1)?.toLongOrNull()
                    val time = p.getOrNull(2)?.toLongOrNull()
                    if (id != null && time != null) {
                        head = Sale(
                            id = id,
                            time = time,
                            receiptNo = p.getOrElse(3) { "" },
                            cashier = p.getOrElse(5) { "" },
                            paid = p.getOrElse(4) { "" }.toLongOrNull(),
                            items = emptyList(),
                            customerId = p.getOrElse(6) { "" }.trim().toLongOrNull() ?: 0L,
                            customerName = p.getOrElse(7) { "" }.trim(),
                            discount = p.getOrElse(8) { "" }.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                            discountLabel = p.getOrElse(9) { "" }.trim(),
                            pointsUsed = p.getOrElse(10) { "" }.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0,
                            pointsValue = p.getOrElse(11) { "" }.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                            pointsEarned = p.getOrElse(12) { "" }.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0,
                            method = PayMethod.normalize(p.getOrElse(13) { "" }),
                            prepaid = p.getOrElse(14) { "" }.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        )
                    }
                }
                "I" -> {
                    if (head == null) continue
                    val name = p.getOrElse(1) { "" }.trim()
                    val qty = p.getOrNull(2)?.toIntOrNull()
                    val price = p.getOrNull(3)?.toLongOrNull()
                    val cost = p.getOrNull(4)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val productId = p.getOrNull(5)?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val unitQty = p.getOrNull(6)?.trim()?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    if (name.isNotEmpty() && qty != null && qty > 0 && price != null) {
                        val bundleQty = p.getOrNull(7)?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val bundlePrice = p.getOrNull(8)?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        val normalPrice = p.getOrNull(9)?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        items += ReceiptItem(name, qty, price, cost, productId, unitQty, bundleQty, bundlePrice,
                            if (normalPrice > price) normalPrice else 0L)
                    }
                }
            }
        }
        flush()
        return result
    }

    private fun clean(s: String): String = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}

enum class PeriodKind { TODAY, YESTERDAY, LAST_7_DAYS, THIS_MONTH, LAST_MONTH, ALL, CUSTOM }

/** Rentang waktu [from, to) dalam milidetik. */
data class Period(val kind: PeriodKind, val from: Long, val to: Long) {
    operator fun contains(time: Long): Boolean = time >= from && time < to
}

object Periods {

    fun startOfDay(time: Long, tz: TimeZone): Long = Calendar.getInstance(tz).run {
        timeInMillis = time
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        timeInMillis
    }

    private fun addDays(dayStart: Long, days: Int, tz: TimeZone): Long = Calendar.getInstance(tz).run {
        timeInMillis = dayStart
        add(Calendar.DAY_OF_MONTH, days)
        timeInMillis
    }

    private fun startOfMonth(time: Long, monthOffset: Int, tz: TimeZone): Long = Calendar.getInstance(tz).run {
        timeInMillis = startOfDay(time, tz)
        set(Calendar.DAY_OF_MONTH, 1)
        add(Calendar.MONTH, monthOffset)
        timeInMillis
    }

    fun of(kind: PeriodKind, now: Long, tz: TimeZone): Period {
        val today = startOfDay(now, tz)
        return when (kind) {
            PeriodKind.TODAY -> Period(kind, today, addDays(today, 1, tz))
            PeriodKind.YESTERDAY -> Period(kind, addDays(today, -1, tz), today)
            PeriodKind.LAST_7_DAYS -> Period(kind, addDays(today, -6, tz), addDays(today, 1, tz))
            PeriodKind.THIS_MONTH -> Period(kind, startOfMonth(now, 0, tz), startOfMonth(now, 1, tz))
            PeriodKind.LAST_MONTH -> Period(kind, startOfMonth(now, -1, tz), startOfMonth(now, 0, tz))
            PeriodKind.ALL, PeriodKind.CUSTOM -> Period(PeriodKind.ALL, Long.MIN_VALUE, Long.MAX_VALUE)
        }
    }

    /**
     * Rentang tanggal pilihan sendiri (kedua tanggal ikut dihitung).
     * Pemilih tanggal Material memberi tanggal dalam bentuk tengah malam UTC, jadi tanggalnya
     * dibaca dalam UTC lalu diubah ke awal hari di zona waktu HP.
     */
    fun custom(firstDayUtc: Long, lastDayUtc: Long, tz: TimeZone): Period {
        val a = minOf(firstDayUtc, lastDayUtc)
        val b = maxOf(firstDayUtc, lastDayUtc)
        val from = localDayFromUtc(a, tz)
        val to = addDays(localDayFromUtc(b, tz), 1, tz)
        return Period(PeriodKind.CUSTOM, from, to)
    }

    private fun localDayFromUtc(utcMillis: Long, tz: TimeZone): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMillis }
        return Calendar.getInstance(tz).run {
            clear()
            set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 0, 0, 0)
            timeInMillis
        }
    }
}

data class Recap(
    val transactions: Int,
    val qty: Int,
    val revenue: Long,
    val cost: Long,
    val profit: Long,
    /** Barang yang modalnya belum diisi: tidak ikut dihitung dalam modal & keuntungan. */
    val unknownCostQty: Int,
    val unknownCostRevenue: Long
)

data class ProductSales(
    val name: String,
    val qty: Int,
    val revenue: Long,
    val profit: Long,
    val unknownCostQty: Int
)

data class DaySummary(
    val dayStart: Long,
    val transactions: Int,
    val qty: Int,
    val revenue: Long,
    val profit: Long
)

object SalesRecap {

    /** Transaksi dalam periode, terbaru di atas. */
    fun filter(sales: List<Sale>, period: Period): List<Sale> =
        sales.filter { it.time in period }.sortedByDescending { it.time }

    fun summarize(sales: List<Sale>): Recap {
        var transactions = 0
        var qty = 0
        var revenue = 0L
        var cost = 0L
        var profit = 0L
        var unknownQty = 0
        var unknownRevenue = 0L
        for (s in sales) {
            // Rekap omzet memakai nilai barang terjual: Cash + Transfer/QRIS + nilai penuh transaksi cicilan.
            // Angsuran susulan hanya arus kas masuk, bukan penjualan baru, sehingga tidak dihitung ulang.
            if (!s.isInstallment) {
                revenue += s.salesRevenue
                cost += s.salesCost
                profit += s.salesProfit
                transactions++
                qty += s.qty
            }
            val unknown = s.items.filter { it.cost <= 0L }
            if (!s.isInstallment) {
                unknownQty += unknown.sumOf { it.qty }
                unknownRevenue += unknown.sumOf { it.subtotal }
            }
        }
        return Recap(transactions, qty, revenue, cost, profit, unknownQty, unknownRevenue)
    }

    /** Produk paling banyak terjual (berdasarkan jumlah, lalu omzet). */
    fun topProducts(sales: List<Sale>, limit: Int = 10): List<ProductSales> =
        sales.filter { !it.isInstallment }.flatMap { it.items }
            .groupBy { it.name }
            .map { (name, list) ->
                ProductSales(
                    name = name,
                    qty = list.sumOf { it.qty },
                    revenue = list.sumOf { it.subtotal },
                    profit = list.filter { it.cost > 0L }.sumOf { (it.price - it.cost) * it.qty - it.bundleDiscount },
                    unknownCostQty = list.filter { it.cost <= 0L }.sumOf { it.qty }
                )
            }
            .sortedWith(compareByDescending<ProductSales> { it.qty }.thenByDescending { it.revenue }.thenBy { it.name })
            .take(limit)

    /** Rekap per hari, hari terbaru di atas. */
    fun byDay(sales: List<Sale>, tz: TimeZone): List<DaySummary> =
        sales.groupBy { Periods.startOfDay(it.time, tz) }
            .map { (day, list) ->
                val real = list.filter { !it.isInstallment }
                DaySummary(
                    dayStart = day,
                    transactions = real.size,
                    qty = real.sumOf { it.qty },
                    revenue = real.sumOf { it.salesRevenue },
                    profit = real.sumOf { it.salesProfit }
                )
            }
            .sortedByDescending { it.dayStart }
}

/**
 * Trafik toko: banyaknya transaksi (pembeli yang membayar) pada tiap jam.
 * [perHour] berisi 24 angka, indeks 0 = jam 00.00-00.59.
 */
data class Traffic(
    val perHour: IntArray,
    val total: Int,
    /** Jam paling ramai (0-23), null bila belum ada transaksi. */
    val peakHour: Int?,
    /** Jam transaksi pertama hari itu, null bila belum ada. */
    val firstHour: Int?
)

object TrafficCalc {

    fun byHour(sales: List<Sale>, tz: TimeZone): Traffic {
        val counts = IntArray(24)
        val cal = Calendar.getInstance(tz)
        for (sale in sales) {
            if (sale.isInstallment) continue
            cal.timeInMillis = sale.time
            counts[cal.get(Calendar.HOUR_OF_DAY)]++
        }
        val max = counts.maxOrNull() ?: 0
        val peak = if (max > 0) counts.indexOfFirst { it == max } else null
        val first = counts.indexOfFirst { it > 0 }.takeIf { it >= 0 }
        return Traffic(counts, counts.sum(), peak, first)
    }

    /**
     * Transaksi kemarin sampai jam yang sama dengan sekarang, supaya perbandingan adil
     * (hari ini belum selesai, jadi dibandingkan dengan kemarin sampai jam yang sama).
     */
    fun yesterdaySoFar(all: List<Sale>, now: Long, tz: TimeZone): Int {
        val today = Periods.of(PeriodKind.TODAY, now, tz)
        val yesterday = Periods.of(PeriodKind.YESTERDAY, now, tz)
        val cutoff = yesterday.from + (now - today.from)
        return all.count { !it.isInstallment && it.time >= yesterday.from && it.time < minOf(cutoff, yesterday.to) }
    }

    /** Selisih dalam persen terhadap [before]; null bila [before] 0 (tidak bisa dibandingkan). */
    fun changePercent(now: Int, before: Int): Int? =
        if (before <= 0) null else ((now - before) * 100.0 / before).toInt()
}

/** Menyusun rekap penjualan untuk dicetak di printer thermal (hanya huruf ASCII). */
object RecapFormatter {

    fun format(
        storeName: String,
        periodLabel: String,
        recap: Recap,
        top: List<ProductSales>,
        days: List<DaySummary>,
        dayLabel: (Long) -> String,
        printedAt: String,
        cols: Int
    ): List<PrintLine> {
        val rp = ReceiptFormatter::rupiah
        val lines = mutableListOf<PrintLine>()
        val sep = PrintLine("-".repeat(cols))
        fun row(left: String, right: String, bold: Boolean = false) =
            ReceiptFormatter.twoCol(left, right, cols).forEach { lines += PrintLine(it, bold = bold) }

        if (storeName.isNotBlank()) {
            ReceiptFormatter.wrap(storeName.trim(), cols).forEach {
                lines += PrintLine(it, Align.CENTER, bold = true, size = TextSize.TALL)
            }
        }
        lines += PrintLine("REKAP PENJUALAN", Align.CENTER, bold = true)
        ReceiptFormatter.wrap(periodLabel, cols).forEach { lines += PrintLine(it, Align.CENTER) }
        lines += sep

        row("Transaksi", recap.transactions.toString())
        row("Barang terjual", recap.qty.toString())
        row("Penjualan", "Rp ${rp(recap.revenue)}")
        row("Modal", "Rp ${rp(recap.cost)}")
        row("KEUNTUNGAN", "Rp ${rp(recap.profit)}", bold = true)
        if (recap.unknownCostQty > 0) {
            ReceiptFormatter.wrap(
                "* ${recap.unknownCostQty} barang (Rp ${rp(recap.unknownCostRevenue)}) belum ada modalnya, " +
                    "tidak dihitung dalam keuntungan.",
                cols
            ).forEach { lines += PrintLine(it) }
        }

        if (top.isNotEmpty()) {
            lines += sep
            lines += PrintLine("PRODUK TERLARIS", bold = true)
            top.forEachIndexed { index, p ->
                ReceiptFormatter.wrap("${index + 1}. ${p.name}", cols).forEach { lines += PrintLine(it) }
                row("   ${p.qty} pcs", rp(p.revenue))
            }
        }

        if (days.size > 1) {
            lines += sep
            lines += PrintLine("PER HARI", bold = true)
            days.forEach { d -> row("${dayLabel(d.dayStart)} (${d.transactions}x)", rp(d.revenue)) }
        }

        lines += sep
        lines += PrintLine("Dicetak: $printedAt", Align.CENTER)
        return lines
    }
}
