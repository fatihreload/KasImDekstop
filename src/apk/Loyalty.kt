package com.printerstruk.app.loyalty

import com.printerstruk.app.store.StoreType

import com.printerstruk.app.sales.Sale
import java.io.File

/** Jenis diskon: persen dari belanja, atau potongan nominal rupiah. */
enum class DiscountType { PERCENT, NOMINAL }

/**
 * Satu pilihan diskon yang dibuat pemilik toko. [id] 0 = diskon manual yang diketik kasir (wajib PIN pemilik).
 */
data class Discount(val id: Long, val name: String, val type: DiscountType, val value: Long) {

    /** Potongan dalam rupiah untuk belanja sebesar [subtotal] (tidak pernah melebihi subtotal). */
    fun amountOn(subtotal: Long): Long {
        val raw = when (type) {
            DiscountType.PERCENT -> subtotal * value / 100L
            DiscountType.NOMINAL -> value
        }
        return raw.coerceIn(0L, subtotal.coerceAtLeast(0L))
    }

    /** Tulisan singkat, mis. "Member 5%" atau "Promo Rp 2.000". */
    fun label(rupiah: (Long) -> String): String = when (type) {
        DiscountType.PERCENT -> "$name $value%"
        DiscountType.NOMINAL -> "$name Rp ${rupiah(value)}"
    }
}

/** Pengaturan poin & diskon. Semuanya hanya bisa diubah pemilik toko (dengan PIN). */
data class LoyaltySettings(
    val pointsEnabled: Boolean = false,
    /** Belanja berapa rupiah untuk mendapat 1 poin. */
    val earnPerPoint: Long = 10_000L,
    /** Nilai 1 poin saat ditukar, dalam rupiah. */
    val pointValue: Long = 100L,
    /** Poin minimal yang boleh ditukar sekali transaksi. */
    val minRedeem: Int = 10,
    /** Poin hanya boleh membayar sampai persen ini dari belanja (setelah diskon). */
    val maxRedeemPercent: Int = 50,
    val discountEnabled: Boolean = false,
    /** Kasir boleh mengetik diskon sendiri, tetapi wajib PIN pemilik. */
    val allowManualDiscount: Boolean = true,
    val discounts: List<Discount> = emptyList()
)

/** Penyesuaian poin manual oleh pemilik (tambah / kurangi) untuk satu pelanggan. */
data class PointAdjust(val id: Long, val time: Long, val customerId: Long, val delta: Int, val note: String)

/** Hasil hitung harga satu transaksi. [total] = yang harus dibayar pelanggan. */
data class Pricing(
    val subtotal: Long,
    val discount: Long,
    val discountLabel: String,
    val pointsUsed: Int,
    val pointsValue: Long,
    val total: Long,
    val pointsEarned: Int
) {
    val hasAdjustment: Boolean get() = discount > 0L || pointsUsed > 0
}

object LoyaltyCalc {

    const val MAX_POINTS = 1_000_000

    fun earned(netTotal: Long, s: LoyaltySettings): Int =
        if (!s.pointsEnabled || s.earnPerPoint <= 0L || netTotal <= 0L) 0
        else (netTotal / s.earnPerPoint).coerceIn(0L, MAX_POINTS.toLong()).toInt()

    /**
     * Saldo poin pelanggan = poin didapat − poin dipakai dari semua penjualannya + penyesuaian pemilik.
     * Dihitung dari riwayat, jadi menghapus / mengubah transaksi otomatis ikut mengubah saldo.
     * [excludeSaleId] dipakai saat transaksi yang sudah tersimpan diperbarui (agar tidak terhitung dua kali).
     */
    fun balance(customerId: Long, sales: List<Sale>, adjustments: List<PointAdjust>, excludeSaleId: Long = 0L): Int {
        if (customerId <= 0L) return 0
        var total = 0L
        for (s in sales) {
            if (s.customerId != customerId || (excludeSaleId > 0L && s.id == excludeSaleId)) continue
            total += s.pointsEarned - s.pointsUsed
        }
        for (a in adjustments) if (a.customerId == customerId) total += a.delta
        return total.coerceIn(0L, MAX_POINTS.toLong()).toInt()
    }

    /** Poin terbanyak yang boleh dipakai: dibatasi saldo, persen maksimal, dan sisa belanja. */
    fun maxUsable(balance: Int, afterDiscount: Long, s: LoyaltySettings): Int {
        if (!s.pointsEnabled || s.pointValue <= 0L || afterDiscount <= 0L || balance <= 0) return 0
        val byPercent = afterDiscount * s.maxRedeemPercent.coerceIn(0, 100) / 100L / s.pointValue
        val cap = minOf(balance.toLong(), byPercent).coerceAtLeast(0L).toInt()
        return if (cap < s.minRedeem.coerceAtLeast(1)) 0 else cap
    }

    fun price(
        subtotal: Long,
        discount: Discount?,
        wantPoints: Int,
        balance: Int,
        customerRegistered: Boolean,
        s: LoyaltySettings,
        rupiah: (Long) -> String
    ): Pricing {
        val disc = discount?.amountOn(subtotal) ?: 0L
        val afterDiscount = subtotal - disc
        val usable = if (customerRegistered) maxUsable(balance, afterDiscount, s) else 0
        val used = if (wantPoints >= s.minRedeem.coerceAtLeast(1) && usable > 0) minOf(wantPoints, usable) else 0
        val pointsValue = used.toLong() * s.pointValue
        val total = (afterDiscount - pointsValue).coerceAtLeast(0L)
        val earned = if (customerRegistered) earned(total, s) else 0
        return Pricing(
            subtotal = subtotal,
            discount = disc,
            discountLabel = if (disc > 0L) discount?.label(rupiah).orEmpty() else "",
            pointsUsed = used,
            pointsValue = pointsValue,
            total = total,
            pointsEarned = earned
        )
    }
}

/**
 * Penyimpanan di folder aplikasi (loyalty_settings.tsv & point_adjust.tsv), jadi ikut Backup & Restore.
 */
class LoyaltyStore(private val dir: File) {

    private val settingsFile: File get() = StoreType.dataFile(dir, "loyalty_settings.tsv")
    private val adjustFile: File get() = StoreType.dataFile(dir, "point_adjust.tsv")

    @Synchronized
    fun load(): LoyaltySettings = runCatching {
        if (!settingsFile.exists()) return@runCatching LoyaltySettings()
        var s = LoyaltySettings()
        val discounts = mutableListOf<Discount>()
        settingsFile.readLines().forEach { line ->
            val p = line.split('\t')
            when (p[0]) {
                "P" -> s = s.copy(
                    pointsEnabled = p.getOrNull(1) == "1",
                    earnPerPoint = p.getOrNull(2)?.toLongOrNull()?.coerceAtLeast(1L) ?: s.earnPerPoint,
                    pointValue = p.getOrNull(3)?.toLongOrNull()?.coerceAtLeast(1L) ?: s.pointValue,
                    minRedeem = p.getOrNull(4)?.toIntOrNull()?.coerceAtLeast(1) ?: s.minRedeem,
                    maxRedeemPercent = p.getOrNull(5)?.toIntOrNull()?.coerceIn(1, 100) ?: s.maxRedeemPercent
                )
                "S" -> s = s.copy(
                    discountEnabled = p.getOrNull(1) == "1",
                    allowManualDiscount = p.getOrNull(2) != "0"
                )
                "D" -> {
                    val id = p.getOrNull(1)?.toLongOrNull() ?: return@forEach
                    val type = runCatching { DiscountType.valueOf(p.getOrElse(3) { "" }) }.getOrNull() ?: return@forEach
                    val value = p.getOrNull(4)?.toLongOrNull() ?: return@forEach
                    val name = p.getOrElse(2) { "" }.trim()
                    if (id > 0L && name.isNotEmpty() && value > 0L) discounts += Discount(id, name, type, value)
                }
            }
        }
        s.copy(discounts = discounts)
    }.getOrDefault(LoyaltySettings())

    @Synchronized
    fun save(s: LoyaltySettings) {
        val text = buildString {
            append("P\t").append(if (s.pointsEnabled) "1" else "0").append('\t').append(s.earnPerPoint).append('\t')
                .append(s.pointValue).append('\t').append(s.minRedeem).append('\t').append(s.maxRedeemPercent).append('\n')
            append("S\t").append(if (s.discountEnabled) "1" else "0").append('\t')
                .append(if (s.allowManualDiscount) "1" else "0").append('\n')
            s.discounts.forEach { d ->
                append("D\t").append(d.id).append('\t').append(clean(d.name)).append('\t')
                    .append(d.type.name).append('\t').append(d.value).append('\n')
            }
        }
        writeAtomic(settingsFile, text)
    }

    fun nextDiscountId(s: LoyaltySettings): Long = (s.discounts.maxOfOrNull { it.id } ?: 0L) + 1L

    @Synchronized
    fun adjustments(): List<PointAdjust> = runCatching {
        if (!adjustFile.exists()) return@runCatching emptyList<PointAdjust>()
        adjustFile.readLines().mapNotNull { line ->
            val p = line.split('\t')
            val id = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val time = p.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
            val cid = p.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
            val delta = p.getOrNull(3)?.toIntOrNull() ?: return@mapNotNull null
            PointAdjust(id, time, cid, delta, p.getOrElse(4) { "" })
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun addAdjustment(customerId: Long, delta: Int, note: String): PointAdjust {
        val now = System.currentTimeMillis()
        val used = adjustments().map { it.id }.toSet()
        var id = now
        while (id in used) id++
        val adj = PointAdjust(id, now, customerId, delta, clean(note))
        val line = "$id\t$now\t$customerId\t$delta\t${adj.note}\n"
        writeAtomic(adjustFile, (if (adjustFile.exists()) adjustFile.readText() else "") + line)
        return adj
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
    }
}
