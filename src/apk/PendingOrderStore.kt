package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType

import com.printerstruk.app.product.Product
import com.printerstruk.app.product.ProductSearch
import java.io.File

/**
 * Satu barang di pesanan nanti (dari bon titipan pelanggan).
 * [productId] 0 = belum terhubung ke produk toko (terhubung otomatis saat discan, atau dipilih manual).
 * [scanned] = jumlah yang sudah dicocokkan; barang dicentang bila [scanned] >= [qty].
 */
data class PendingItem(
    val name: String,
    val qty: Int,
    val productId: Long = 0L,
    val unitQty: Int = 1,
    val scanned: Int = 0
) {
    val isComplete: Boolean get() = scanned >= qty
    val isLinked: Boolean get() = productId > 0L
}

/** Pesanan titipan. [doneTime] 0 = masih menunggu diambil/dicocokkan; selain itu = sudah masuk transaksi. */
data class PendingOrder(
    val id: Long,
    val time: Long,
    val customer: String,
    val doneTime: Long,
    val items: List<PendingItem>,
    val downPayment: Long = 0L,
    val payments: List<PendingOrderPayment> = emptyList()
) {
    val paid: Long get() = payments.sumOf { it.amount }
    val isDone: Boolean get() = doneTime > 0L
    val completeCount: Int get() = items.count { it.isComplete }
}

data class PendingOrderPayment(val amount: Long, val time: Long, val note: String = "")

/**
 * Disimpan di folder aplikasi (pending_orders.tsv) sehingga ikut Backup & Restore.
 * Satu baris = satu barang: id, waktu, pelanggan, waktu selesai, nama, jumlah, productId, unitQty, scanned.
 */
class PendingOrderStore(private val dir: File) {

    private val file: File get() = StoreType.dataFile(dir, "pending_orders.tsv")

    @Synchronized
    fun all(): List<PendingOrder> = runCatching {
        if (!file.exists()) return@runCatching emptyList<PendingOrder>()
        val grouped = LinkedHashMap<Long, MutableList<List<String>>>()
        file.readLines().forEach { line ->
            val p = line.split('\t')
            if (p.size < 9) return@forEach
            val id = p[0].toLongOrNull() ?: return@forEach
            grouped.getOrPut(id) { mutableListOf() }.add(p)
        }
        grouped.mapNotNull { (id, rows) ->
            val first = rows.first()
            val items = rows.mapNotNull { p ->
                val qty = p[5].toIntOrNull() ?: return@mapNotNull null
                PendingItem(
                    name = p[4],
                    qty = qty,
                    productId = p[6].toLongOrNull() ?: 0L,
                    unitQty = (p[7].toIntOrNull() ?: 1).coerceAtLeast(1),
                    scanned = (p[8].toIntOrNull() ?: 0).coerceAtLeast(0)
                )
            }
            if (items.isEmpty()) null
            else {
                val payments = rows.firstOrNull()?.getOrNull(9).orEmpty().split(",").mapNotNull { token ->
                    val v = token.split(":"); val amount = v.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                    val time = v.getOrNull(1)?.toLongOrNull() ?: id
                    if (amount > 0) PendingOrderPayment(amount, time) else null
                }
                PendingOrder(id, first[1].toLongOrNull() ?: id, first[2], first[3].toLongOrNull() ?: 0L, items, payments.sumOf { it.amount }, payments)
            }
        }.sortedByDescending { it.time }
    }.getOrDefault(emptyList())

    @Synchronized
    fun get(id: Long): PendingOrder? = all().firstOrNull { it.id == id }

    @Synchronized
    fun create(customer: String, items: List<PendingItem>): PendingOrder {
        require(items.isNotEmpty()) { "Pesanan harus punya minimal 1 barang." }
        val now = System.currentTimeMillis()
        val used = all().map { it.id }.toSet()
        var id = now
        while (id in used) id++
        val order = PendingOrder(id, now, clean(customer), 0L, items.map { it.copy(name = clean(it.name)) })
        write(all() + order)
        return order
    }

    /** Mengganti seluruh barang pada pesanan. Daftar kosong menghapus pesanannya. */
    @Synchronized
    fun replaceItems(id: Long, items: List<PendingItem>) {
        write(all().mapNotNull {
            if (it.id != id) it
            else if (items.isEmpty()) null
            else it.copy(items = items.map { item -> item.copy(name = clean(item.name)) })
        })
    }

    @Synchronized
    fun addPayment(id: Long, amount: Long, note: String = ""): PendingOrder? {
        if (amount <= 0L) return null
        val list = all().toMutableList()
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return null
        val old = list[index]
        list[index] = old.copy(payments = old.payments + PendingOrderPayment(amount, System.currentTimeMillis(), clean(note)), downPayment = old.paid + amount)
        write(list)
        return list[index]
    }

    /** Mengganti total DP pesanan; tidak mengakumulasikan nominal lama. */
    @Synchronized
    fun setDownPayment(id: Long, amount: Long, note: String = ""): PendingOrder? {
        if (amount < 0L) return null
        val list = all().toMutableList()
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return null
        val old = list[index]
        val payments = if (amount > 0L) listOf(PendingOrderPayment(amount, System.currentTimeMillis(), clean(note))) else emptyList()
        list[index] = old.copy(payments = payments, downPayment = amount)
        write(list)
        return list[index]
    }

    @Synchronized
    fun markDone(id: Long, doneTime: Long) {
        write(all().map { if (it.id == id) it.copy(doneTime = doneTime) else it })
    }

    @Synchronized
    fun delete(id: Long) {
        write(all().filter { it.id != id })
    }

    private fun write(orders: List<PendingOrder>) {
        val text = orders.sortedBy { it.time }.joinToString("\n") { o ->
            o.items.joinToString("\n") { i ->
                listOf(o.id, o.time, clean(o.customer), o.doneTime, clean(i.name), i.qty, i.productId, i.unitQty, i.scanned, o.payments.joinToString(",") { "${it.amount}:${it.time}" })
                    .joinToString("\t")
            }
        }
        val tmp = File(file.parentFile, "pending_orders.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}

/** Pencocokan barang di bon dengan produk toko dan hasil scan. Tidak bergantung pada Android. */
object PendingMatch {

    private fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }

    /** Nama bon cocok dengan nama produk bila semua kata salah satunya ada di nama yang lain. */
    fun namesMatch(a: String, b: String): Boolean {
        val wa = words(a)
        val wb = words(b)
        if (wa.isEmpty() || wb.isEmpty()) return false
        val sa = wa.toSet()
        val sb = wb.toSet()
        return sa.all { it in sb } || sb.all { it in sa }
    }

    /** Produk toko untuk nama pada bon; hanya bila yakin (nama persis, atau satu-satunya yang cocok). */
    fun productForName(products: List<Product>, name: String): Product? {
        val q = name.trim()
        if (q.isEmpty()) return null
        products.firstOrNull { it.name.equals(q, ignoreCase = true) }?.let { return it }
        val found = ProductSearch.filter(products, q)
        if (found.size == 1) return found[0]
        val loose = products.filter { namesMatch(q, it.name) }
        return loose.singleOrNull()
    }

    /**
     * Barang pada pesanan yang cocok dengan [product] yang baru discan. Mengembalikan indeks, atau -1.
     * Urutan: barang yang sudah terhubung ke produk ini dan belum penuh, lalu satu-satunya
     * barang belum terhubung yang namanya cocok.
     */
    fun itemIndexFor(items: List<PendingItem>, product: Product): Int {
        val linked = items.indexOfFirst { it.productId == product.id && !it.isComplete }
        if (linked >= 0) return linked
        val candidates = items.withIndex().filter { (_, item) -> !item.isLinked && !item.isComplete && namesMatch(item.name, product.name) }
        return if (candidates.size == 1) candidates[0].index else -1
    }
}
