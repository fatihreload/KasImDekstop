package com.printerstruk.app.receipt

import com.printerstruk.app.printer.Align
import com.printerstruk.app.printer.TextSize
import com.printerstruk.app.sales.PayMethod
import kotlin.math.abs

/**
 * Satu baris belanja. [cost] = modal per pcs (0 = tidak diketahui, tidak dicetak di struk).
 * [productId] = id produk di daftar produk (0 = barang manual), dipakai untuk mengurangi stok.
 */
data class ReceiptItem(
    val name: String,
    val qty: Int,
    val price: Long,
    val cost: Long = 0L,
    val productId: Long = 0L,
    /** Jumlah renceng dalam 1 baris ini: 1 = renceng, isi pack/dus untuk jual grosir. Stok berkurang qty x unitQty. */
    val unitQty: Int = 1,
    /** Aturan banding saat transaksi: tiap kelipatan [bundleQty] renceng/satuan harganya [bundlePrice] (0 = tidak ada). */
    val bundleQty: Int = 0,
    val bundlePrice: Long = 0L,
    /** Harga normal per satuan sebelum diskon produk (0 = barang ini tidak sedang diskon). [price] sudah harga setelah diskon. */
    val normalPrice: Long = 0L
) {
    /** True bila barang ini sedang diskon produk (harga normal lebih tinggi dari harga jual). */
    val hasProductDiscount: Boolean get() = normalPrice > price && price >= 0L

    /** Total potongan diskon produk untuk baris ini (rupiah). */
    val productDiscountTotal: Long get() = if (hasProductDiscount) qty * (normalPrice - price) else 0L

    /** Persentase diskon produk, mis. "20%" atau "12,5%"; kosong bila tidak diskon. */
    val productDiscountLabel: String
        get() {
            if (!hasProductDiscount) return ""
            val tenths = Math.round((normalPrice - price) * 1000.0 / normalPrice).toInt()
            return if (tenths % 10 == 0) "${tenths / 10}%" else "${tenths / 10},${tenths % 10}%"
        }

    /** Potongan banding: tiap kelipatan [bundleQty] dihitung [bundlePrice], sisanya harga biasa. Hanya untuk satuan dasar. */
    val bundleDiscount: Long
        get() = if (unitQty <= 1 && bundleQty >= 2 && bundlePrice > 0L && bundlePrice < bundleQty * price) {
            (qty / bundleQty).toLong() * (bundleQty * price - bundlePrice)
        } else 0L

    val subtotal: Long get() = qty * price - bundleDiscount
}

data class ReceiptData(
    val storeName: String,
    val storeInfo: String,
    val cashier: String,
    val items: List<ReceiptItem>,
    val paid: Long?,
    val footer: String,
    val dateTime: String,
    val receiptNo: String,
    /** Nama pelanggan (kosong = pelanggan umum, tidak dicetak). */
    val customer: String = "",
    /** Diskon (rupiah) dan namanya; poin yang dipakai (nilai rupiah) dan didapat; saldo poin setelah transaksi (-1 = tidak dicetak). */
    val discount: Long = 0L,
    val discountLabel: String = "",
    val pointsUsed: Int = 0,
    val pointsValue: Long = 0L,
    val pointsEarned: Int = 0,
    val pointsBalance: Int = -1,
    /** Cara bayar (lihat [PayMethod]); Transfer/QRIS dicetak sebagai baris "Bayar". */
    val method: String = PayMethod.CASH,
    /** Transaksi cicilan: uang yang dibayar saat belanja (DP, boleh 0). Null = bukan cicilan. */
    val creditPaid: Long? = null
) {
    val subtotal: Long get() = items.sumOf { it.subtotal }
    val total: Long get() = (subtotal - discount - pointsValue).coerceAtLeast(0L)
}

/** Satu baris yang akan dicetak beserta gayanya. */
data class PrintLine(
    val text: String,
    val align: Align = Align.LEFT,
    val bold: Boolean = false,
    val size: TextSize = TextSize.NORMAL
)

object ReceiptFormatter {

    fun format(data: ReceiptData, cols: Int): List<PrintLine> {
        val lines = mutableListOf<PrintLine>()
        val sep = PrintLine("-".repeat(cols))

        if (data.storeName.isNotBlank()) {
            wrap(data.storeName.trim(), cols).forEach {
                lines += PrintLine(it, Align.CENTER, bold = true, size = TextSize.TALL)
            }
        }
        if (data.storeInfo.isNotBlank()) {
            wrap(data.storeInfo.trim(), cols).forEach { lines += PrintLine(it, Align.CENTER) }
        }
        lines += sep
        lines += PrintLine("Tanggal : ${data.dateTime}")
        lines += PrintLine("No.     : ${data.receiptNo}")
        if (data.cashier.isNotBlank()) lines += PrintLine("Kasir   : ${data.cashier.trim()}")
        if (data.customer.isNotBlank()) {
            wrap("Pelanggan: ${data.customer.trim()}", cols).forEach { lines += PrintLine(it) }
        }
        lines += sep

        for (item in data.items) {
            wrap(item.name, cols).forEach { lines += PrintLine(it) }
            val bundle = item.bundleDiscount
            if (item.hasProductDiscount) {
                // Barang diskon: tampilkan harga normal, lalu potongan diskonnya.
                twoCol("  ${item.qty} x ${rupiah(item.normalPrice)}", rupiah(item.qty * item.normalPrice), cols)
                    .forEach { lines += PrintLine(it) }
                twoCol("  Diskon ${item.productDiscountLabel}", "-${rupiah(item.productDiscountTotal)}", cols)
                    .forEach { lines += PrintLine(it) }
            } else {
                twoCol("  ${item.qty} x ${rupiah(item.price)}", rupiah(item.qty * item.price), cols)
                    .forEach { lines += PrintLine(it) }
            }
            if (bundle > 0L) {
                twoCol("  Banding ${item.bundleQty} = ${rupiah(item.bundlePrice)}", "-${rupiah(bundle)}", cols)
                    .forEach { lines += PrintLine(it) }
            }
        }
        lines += sep

        if (data.discount > 0L || data.pointsValue > 0L) {
            twoCol("Subtotal", rupiah(data.subtotal), cols).forEach { lines += PrintLine(it) }
            if (data.discount > 0L) {
                val label = if (data.discountLabel.isNotBlank()) "Diskon ${data.discountLabel.trim()}" else "Diskon"
                twoCol(label, "-" + rupiah(data.discount), cols).forEach { lines += PrintLine(it) }
            }
            if (data.pointsValue > 0L) {
                twoCol("Poin ${data.pointsUsed}", "-" + rupiah(data.pointsValue), cols).forEach { lines += PrintLine(it) }
            }
        }
        twoCol("TOTAL", "Rp ${rupiah(data.total)}", cols)
            .forEach { lines += PrintLine(it, bold = true, size = TextSize.TALL) }
        val creditPaid = data.creditPaid
        if (creditPaid != null) {
            // Cicilan: tampilkan DP dan sisa hutang, jangan tulis Lunas.
            val remaining = (data.total - creditPaid).coerceAtLeast(0L)
            twoCol("Bayar (DP)", rupiah(creditPaid), cols).forEach { lines += PrintLine(it) }
            twoCol("Sisa hutang", rupiah(remaining), cols).forEach { lines += PrintLine(it, bold = true) }
            twoCol("Status", if (remaining == 0L) "Lunas" else "Belum lunas", cols).forEach { lines += PrintLine(it, bold = true) }
        } else if (!PayMethod.isCash(data.method)) {
            twoCol("Bayar", PayMethod.label(data.method), cols).forEach { lines += PrintLine(it) }
        } else data.paid?.let { paid ->
            twoCol("Bayar", rupiah(paid), cols).forEach { lines += PrintLine(it) }
            when {
                paid > data.total -> twoCol("Kembalian", rupiah(paid - data.total), cols).forEach { lines += PrintLine(it) }
                paid < data.total -> twoCol("Kurang bayar", rupiah(data.total - paid), cols).forEach { lines += PrintLine(it) }
                else -> twoCol("Status", "Lunas", cols).forEach { lines += PrintLine(it) }
            }
        }
        if (data.pointsEarned > 0 || data.pointsUsed > 0 || data.pointsBalance >= 0) {
            lines += sep
            if (data.pointsEarned > 0) lines += PrintLine("Poin didapat : ${data.pointsEarned}")
            if (data.pointsBalance >= 0) lines += PrintLine("Saldo poin   : ${data.pointsBalance}")
        }

        if (data.footer.isNotBlank()) {
            lines += sep
            wrap(data.footer.trim(), cols).forEach { lines += PrintLine(it, Align.CENTER) }
        }
        return lines
    }

    /** 1500000 → "1.500.000" */
    fun rupiah(value: Long): String {
        val digits = abs(value).toString().reversed().chunked(3).joinToString(".").reversed()
        return if (value < 0) "-$digits" else digits
    }

    /** Teks kiri dan kanan dalam satu baris; jika tidak muat, angka kanan pindah ke baris berikutnya. */
    fun twoCol(left: String, right: String, cols: Int): List<String> {
        val space = cols - left.length - right.length
        return if (space >= 1) {
            listOf(left + " ".repeat(space) + right)
        } else {
            wrap(left, cols) + right.padStart(cols)
        }
    }

    /** Memotong teks per kata agar tidak melebihi [cols] karakter per baris. */
    fun wrap(text: String, cols: Int): List<String> {
        if (cols <= 0) return listOf(text)
        val result = mutableListOf<String>()
        for (paragraph in text.replace("\r", "").split('\n')) {
            if (paragraph.length <= cols) {
                result += paragraph.trimEnd()
                continue
            }
            var line = StringBuilder()
            for (word in paragraph.split(' ')) {
                if (word.isEmpty()) continue
                var w = word
                while (w.length > cols) {
                    if (line.isNotEmpty()) {
                        result += line.toString()
                        line = StringBuilder()
                    }
                    result += w.substring(0, cols)
                    w = w.substring(cols)
                }
                if (w.isEmpty()) continue
                when {
                    line.isEmpty() -> line.append(w)
                    line.length + 1 + w.length <= cols -> line.append(' ').append(w)
                    else -> {
                        result += line.toString()
                        line = StringBuilder(w)
                    }
                }
            }
            if (line.isNotEmpty()) result += line.toString()
        }
        return result
    }

    /** Tampilan teks struk untuk pratinjau di layar. */
    fun toPreview(lines: List<PrintLine>, cols: Int): String = lines.joinToString("\n") { l ->
        val width = if (l.size.isWide) cols / 2 else cols
        val t = l.text.take(width)
        when (l.align) {
            Align.LEFT -> t
            Align.CENTER -> " ".repeat((width - t.length) / 2) + t
            Align.RIGHT -> t.padStart(width)
        }
    }
}
