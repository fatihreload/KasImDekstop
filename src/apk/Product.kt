package com.printerstruk.app.product

import com.printerstruk.app.store.StoreType

/**
 * Satu produk toko.
 * [price] = harga jual, [cost] = modal / harga beli (0 = belum diisi). [barcode] boleh kosong.
 */
data class Product(
    val id: Long,
    val name: String,
    val price: Long,
    val barcode: String = "",
    val cost: Long = 0L,
    /** true = stok produk ini dihitung otomatis (berkurang saat terjual). */
    val trackStock: Boolean = false,
    /** Sisa stok. Hanya berarti bila [trackStock] true. */
    val stock: Int = 0,
    /** Tanggal kedaluwarsa format yyyy-MM-dd. Kosong = produk tidak punya tanggal kedaluwarsa. */
    val expiry: String = "",
    /** Isi 1 pack dalam satuan dasar (0 = tidak dijual per pack). Stok selalu disimpan dalam satuan dasar terkecil. */
    val packQty: Int = 0,
    val packPrice: Long = 0L,
    val packCost: Long = 0L,
    /** Isi 1 dus dalam satuan dasar terkecil. Untuk format baru nilainya = packQty x dusPackQty. */
    val dusQty: Int = 0,
    val dusPrice: Long = 0L,
    val dusCost: Long = 0L,
    /** Banding: setiap kelipatan [bandingQty] satuan dasar harganya menjadi [bandingPrice] (0 = tidak aktif). */
    val bandingQty: Int = 0,
    val bandingPrice: Long = 0L,
    /** Persentase diskon khusus harga dus (0 = tidak ada diskon); harga renceng/pack tidak terpengaruh. */
    val discountPercent: Int = 0,
    /** false = produk tidak dijual per renceng/satuan (mis. mi instan hanya per dus). Hanya berlaku di toko grosir bila ada Pack/Dus. */
    val sellBase: Boolean = true,
    /** Jumlah Pack di dalam 1 Dus (0 = format lama / Dus dihitung langsung dalam satuan dasar). */
    val dusPackQty: Int = 0,
    /** Nama satuan dasar per produk, mis. Pcs atau Renceng. Kosong = bawaan jenis toko. */
    val baseUnitName: String = "",
    /** Kategori produk (mis. Minuman, Sembako). Kosong = belum dikategorikan. */
    val category: String = ""
) {
    val baseUnitLabel: String get() = baseUnitName.trim().let { if (it.equals("renceng", ignoreCase = true)) "Pcs" else it }.ifBlank { StoreType.baseLabel }
    val baseUnitWord: String get() = baseUnitLabel.lowercase()

    /** True bila satuan dasar tetap menjadi pilihan jual. */
    val sellsBase: Boolean get() = sellBase || !StoreType.isGrosir || !hasMultiUnit

    /** Harga per renceng (dasar). Bila renceng tidak dijual, dihitung dari harga dus/pack dibagi isinya. */
    val pricePerBase: Long
        get() = when {
            sellsBase -> price
            !sellsBase && hasPack -> packPrice
            !sellsBase && hasDus -> dusPrice
            else -> price
        }

    /** Harga tampilan di daftar: harga satuan jual pertama (renceng, atau pack/dus bila renceng tidak dijual). */
    val listPrice: Long get() = sellUnits().firstOrNull()?.price ?: price

    /** Diskon hanya berlaku untuk harga dus; renceng dan pack selalu memakai harga normal. */
    fun priceForUnit(unitQty: Int, basePrice: Long): Long {
        if (!hasDus || unitQty != dusQty) return basePrice
        val percent = discountPercent.coerceIn(0, 100)
        return if (percent == 0) basePrice else (((basePrice / 100L) * (100 - percent)) + ((basePrice % 100L) * (100 - percent)) / 100L).coerceAtLeast(0L)
    }
    val hasPack: Boolean get() = (if (!sellBase && StoreType.isGrosir) packQty >= 1 else packQty >= 2) && packPrice > 0L
    val hasDus: Boolean get() = (if (!sellBase && StoreType.isGrosir && !hasPack) dusQty >= 1 else dusQty >= 2) && dusPrice > 0L
    val hasMultiUnit: Boolean get() = hasPack || hasDus

    /** Banding aktif bila isi minimal 2 dan harganya memang lebih murah dari harga biasa. */
    val hasBanding: Boolean get() = bandingQty >= 2 && bandingPrice > 0L && bandingPrice < bandingQty * price

    /** Pilihan jual: setiap unit memakai jumlah satuan dasar yang benar untuk mengurangi stok gabungan. */
    fun sellUnits(): List<SellUnit> = buildList {
        if (sellsBase) add(SellUnit(baseUnitLabel, 1, price, cost))
        // Bila Renceng dimatikan, stok memakai Pack sebagai satuan dasar.
        // Satu Pack mengurangi 1 stok Pack; satu Dus mengurangi sejumlah Pack di dalamnya.
        if (StoreType.isGrosir && hasPack) add(SellUnit(SellUnit.PACK, if (!sellsBase) 1 else packQty, packPrice, packCost))
        if (StoreType.isGrosir && hasDus) {
            val dusStockQty = if (!sellsBase && hasPack) dusPackQty.coerceAtLeast(1) else if (!sellsBase) 1 else dusQty
            add(SellUnit(SellUnit.DUS, dusStockQty, dusPrice, dusCost))
        }
    }

    /** Nama jual untuk baris belanja yang isinya [unitQty] renceng. */
    fun unitLabelOf(unitQty: Int): String = when {
        !sellsBase && hasPack && unitQty == 1 -> SellUnit.PACK
        !sellsBase && hasDus && hasPack && unitQty == dusPackQty -> SellUnit.DUS
        !sellsBase && hasDus && !hasPack && unitQty == 1 -> SellUnit.DUS
        unitQty <= 1 -> baseUnitLabel
        hasPack && unitQty == packQty -> SellUnit.PACK
        hasDus && unitQty == dusQty -> SellUnit.DUS
        else -> "isi $unitQty"
    }

    val hasExpiry: Boolean get() = expiry.isNotEmpty()
    val hasCost: Boolean get() = cost > 0L
    val profitPerUnit: Long get() = price - cost
}

/**
 * Format penyimpanan daftar produk: satu produk per baris, kolom dipisah TAB
 * (id, nama, harga jual, barcode, modal, stok, hitung_stok 1/0, kedaluwarsa yyyy-MM-dd, isi_pack, harga_pack, modal_pack, isi_dus, harga_dus, modal_dus, kolom_grosir_lama, kolom_grosir_lama, diskon_dus_persen, jual_renceng 1/0, jumlah_pack_per_dus, nama_satuan_dasar, kategori). Kolom grosir lama diabaikan untuk kompatibilitas file lama.
 * File versi lama (tanpa kolom modal / stok) tetap terbaca; modal dianggap belum diisi dan stok tidak dihitung.
 */
object ProductCodec {

    private const val HEADER = "#printerstruk-produk v11"

    fun encode(products: List<Product>): String = buildString {
        append(HEADER).append('\n')
        for (p in products) {
            append(p.id).append('\t')
            append(clean(p.name)).append('\t')
            append(p.price).append('\t')
            append(clean(p.barcode)).append('\t')
            append(p.cost).append('\t')
            append(p.stock).append('\t')
            append(if (p.trackStock) "1" else "0").append('\t')
            append(if (ExpiryOps.parse(p.expiry) != null) p.expiry else "").append('\t')
            append(p.packQty).append('\t').append(p.packPrice).append('\t').append(p.packCost).append('\t')
            append(p.dusQty).append('\t').append(p.dusPrice).append('\t').append(p.dusCost).append('\t')
            // Kolom 14 dan 15 (dulu harga bertingkat yang tidak terpakai) kini dipakai untuk banding.
            append(p.bandingQty.coerceAtLeast(0)).append('\t').append(p.bandingPrice.coerceAtLeast(0L)).append('\t')
            append(p.discountPercent.coerceIn(0, 100)).append('\t')
            append(if (p.sellBase) "1" else "0").append('\t')
            append(p.dusPackQty.coerceAtLeast(0)).append('\t')
            append(clean(p.baseUnitName)).append('\t')
            append(clean(p.category).take(40)).append('\n')
        }
    }

    fun decode(text: String): List<Product> = text.lineSequence()
        .map { it.trimEnd('\r') }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 3) return@mapNotNull null
            val id = parts[0].trim().toLongOrNull() ?: return@mapNotNull null
            val name = parts[1].trim()
            val price = parts[2].trim().toLongOrNull() ?: return@mapNotNull null
            if (name.isEmpty()) return@mapNotNull null
            val cost = parts.getOrElse(4) { "" }.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val stock = parts.getOrElse(5) { "" }.trim().toIntOrNull() ?: 0
            val track = parts.getOrElse(6) { "" }.trim() == "1"
            val expiry = parts.getOrElse(7) { "" }.trim().takeIf { ExpiryOps.parse(it) != null } ?: ""
            fun num(i: Int) = parts.getOrElse(i) { "" }.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            var packQty = num(8).coerceAtMost(99_999L).toInt(); var packPrice = num(9); var packCost = num(10)
            var dusQty = num(11).coerceAtMost(99_999L).toInt(); var dusPrice = num(12); var dusCost = num(13)
            // Produk yang tidak dijual per renceng (hanya Pack/Dus) menyimpan isi 1: stoknya dihitung langsung
            // dalam Pack/Dus. Isi 1 itu sah dan tidak boleh dibuang, kalau tidak produk kembali jadi Pcs.
            val sellsBaseStored = parts.getOrElse(17) { "1" }.trim() != "0"
            val minPack = if (sellsBaseStored) 2 else 1
            val minDus = if (sellsBaseStored) 2 else 1
            if (packQty < minPack || packPrice <= 0L) { packQty = 0; packPrice = 0L; packCost = 0L }
            if (dusQty < minDus || dusPrice <= 0L) { dusQty = 0; dusPrice = 0L; dusCost = 0L }
            var bandingQty = num(14).coerceAtMost(99_999L).toInt(); var bandingPrice = num(15)
            if (bandingQty < 2 || bandingPrice <= 0L) { bandingQty = 0; bandingPrice = 0L }
            val storedDusPackQty = num(18).coerceAtMost(99_999L).toInt().let { stored ->
                if (stored > 0) stored
                else if (parts.size <= 18 && packQty > 0 && dusQty > 0 && dusQty % packQty == 0) dusQty / packQty
                else 0
            }
            Product(id, name, price, parts.getOrElse(3) { "" }.trim(), cost, track, stock, expiry,
                packQty, packPrice, packCost, dusQty, dusPrice, dusCost,
                bandingQty, bandingPrice, num(16).coerceIn(0L, 100L).toInt(),
                sellBase = sellsBaseStored,
                dusPackQty = storedDusPackQty,
                baseUnitName = parts.getOrElse(19) { "" }.trim().take(16),
                category = parts.getOrElse(20) { "" }.trim().take(40))
        }
        .toList()

    private fun clean(s: String): String = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
}

/** Operasi daftar produk (tanpa menyentuh penyimpanan). */
object ProductList {

    /** Menambah produk baru (id 0 → diberi id baru) atau mengganti produk dengan id yang sama. */
    fun upsert(products: List<Product>, product: Product): Pair<List<Product>, Product> {
        val saved = if (product.id <= 0L) product.copy(id = (products.maxOfOrNull { it.id } ?: 0L) + 1) else product
        val list = products.toMutableList()
        val index = list.indexOfFirst { it.id == saved.id }
        if (index >= 0) list[index] = saved else list.add(saved)
        return list to saved
    }

    fun remove(products: List<Product>, id: Long): List<Product> = products.filterNot { it.id == id }

    /** Produk lain yang sudah memakai barcode ini (untuk mencegah barcode ganda). */
    fun barcodeOwner(products: List<Product>, barcode: String, exceptId: Long?): Product? {
        val code = barcode.trim()
        if (code.isEmpty()) return null
        return products.firstOrNull { it.id != exceptId && sameBarcode(it.barcode, code) }
    }

    /**
     * Membandingkan barcode. Barcode UPC-A (12 digit) dan EAN-13 dengan awalan 0
     * adalah barcode yang sama, jadi nol di depan diabaikan untuk barcode angka.
     */
    fun sameBarcode(a: String, b: String): Boolean {
        val x = a.trim()
        val y = b.trim()
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        if (x.all { it.isDigit() } && y.all { it.isDigit() }) {
            return x.trimStart('0') == y.trimStart('0')
        }
        return false
    }
}

object ProductSearch {

    /** Mencari berdasarkan kata di nama (urutan bebas) atau angka barcode. Hasil urut abjad. */
    fun filter(products: List<Product>, query: String): List<Product> {
        val sorted = products.sortedBy { it.name.lowercase() }
        val q = query.trim().lowercase()
        if (q.isEmpty()) return sorted
        val words = q.split(Regex("\\s+"))
        return sorted.filter { p ->
            val name = p.name.lowercase()
            words.all { name.contains(it) } || (p.barcode.isNotEmpty() && p.barcode.contains(q))
        }
    }

    /** Pilihan filter "Tanpa kategori" (nilai khusus, bukan nama kategori sungguhan). */
    const val NO_CATEGORY = "\u0000none"

    /** Menyaring produk menurut kategori. null = semua produk; [NO_CATEGORY] = produk tanpa kategori. */
    fun byCategory(products: List<Product>, category: String?): List<Product> = when (category) {
        null -> products
        NO_CATEGORY -> products.filter { it.category.isBlank() }
        else -> products.filter { it.category.equals(category, ignoreCase = true) }
    }

    /** Pencarian nama/barcode yang digabung dengan filter kategori. */
    fun filter(products: List<Product>, query: String, category: String?): List<Product> =
        filter(byCategory(products, category), query)

    fun findByBarcode(products: List<Product>, code: String): Product? =
        products.firstOrNull { ProductList.sameBarcode(it.barcode, code) }
}

/** Perhitungan tanggal kedaluwarsa produk. */
object ExpiryOps {

    /** Produk dianggap segera kedaluwarsa bila sisa harinya sebesar ini atau kurang. */
    const val WARN_DAYS = 30

    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Tanggal yyyy-MM-dd menjadi awal hari (milidetik) di zona waktu HP; null bila tidak valid. */
    fun parse(text: String): Long? {
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(text)) return null
        return try {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            f.isLenient = false
            f.parse(text)?.time
        } catch (e: Exception) {
            null
        }
    }

    fun format(year: Int, month: Int, day: Int): String = "%04d-%02d-%02d".format(year, month, day)

    /** yyyy-MM-dd menjadi dd/MM/yyyy untuk ditampilkan. */
    fun display(text: String): String =
        if (parse(text) == null) "" else "${text.substring(8, 10)}/${text.substring(5, 7)}/${text.substring(0, 4)}"

    /** Sisa hari sampai kedaluwarsa (negatif = sudah lewat, 0 = hari ini); null bila tanpa tanggal. */
    fun daysLeft(p: Product, now: Long = System.currentTimeMillis()): Int? {
        val expiry = parse(p.expiry) ?: return null
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        return Math.round((expiry - cal.timeInMillis).toDouble() / DAY_MS).toInt()
    }

    /** Produk yang stoknya sudah habis tidak perlu diperingatkan kedaluwarsanya. */
    private fun hasStockLeft(p: Product) = !p.trackStock || p.stock > 0

    fun isExpired(p: Product, now: Long = System.currentTimeMillis()): Boolean =
        hasStockLeft(p) && (daysLeft(p, now) ?: 1) < 0

    fun isNear(p: Product, now: Long = System.currentTimeMillis()): Boolean {
        val d = daysLeft(p, now) ?: return false
        return hasStockLeft(p) && d in 0..WARN_DAYS
    }

    /** Teks kedaluwarsa untuk daftar produk (kosong bila tanpa tanggal). */
    fun label(p: Product, now: Long = System.currentTimeMillis()): String {
        val d = daysLeft(p, now) ?: return ""
        val date = display(p.expiry)
        return when {
            d < 0 -> "KEDALUWARSA $date (${-d} hari lalu)"
            d == 0 -> "Kedaluwarsa HARI INI ($date)"
            d <= WARN_DAYS -> "Segera kedaluwarsa: $date ($d hari lagi)"
            else -> "Kedaluwarsa: $date"
        }
    }
}

/**
 * Satu pilihan jual sebuah produk. [unitQty] = jumlah satuan dasar terkecil di dalam unit ini,
 * dipakai untuk mengurangi stok gabungan. [price]/[cost] = harga jual / modal per unit jual ini.
 */
data class SellUnit(val label: String, val unitQty: Int, val price: Long, val cost: Long) {

    /** Nama baris belanja: nama produk, ditambah "(Pack)" / "(Dus)" untuk jual grosir. */
    fun cartName(p: Product): String =
        if (unitQty <= 1 && p.sellsBase) p.name else "${p.name} ($label)"

    companion object {
        /** Satuan dasar: "Satuan" di toko eceran, "Renceng" di toko grosir. */
        val BASE: String get() = StoreType.baseLabel
        const val PACK = "Pack"
        const val DUS = "Dus"
    }
}
