import com.printerstruk.app.management.*
import javax.swing.*

val stockLog get() = StockMovementStore(dir)

private fun money(text: String) = text.trim().toLongOrNull()?.takeIf { it in 0..999_999_999_999L }

fun lostPage(): JPanel {
    val store = LostItemStore(dir)
    val model = tableModel("Waktu", "Produk", "Jumlah", "Nilai", "Status")
    val table = JTable(model)
    var shown = emptyList<LostItem>()
    fun refresh() {
        shown = store.all()
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(day(it.time), it.productName, it.qty, rp(it.value), if (it.isFound) "Ketemu ${day(it.foundTime)}" else "Hilang")) }
    }
    refresh()
    return page(table, button("Catat Hilang") {
        val tracked = products.filter { it.trackStock }
        if (tracked.isEmpty()) return@button info(table, "Belum ada produk dengan stok dihitung.")
        val who = JComboBox(tracked.map { it.name }.toTypedArray())
        val qty = JTextField("1")
        if (!owner(table) || !ask(table, "Barang Hilang", "Produk", who, "Jumlah (satuan dasar)", qty)) return@button
        val p = tracked[who.selectedIndex]
        val n = qty.text.trim().toIntOrNull()?.takeIf { it in 1..p.stock }
            ?: return@button info(table, "Jumlah harus angka 1 sampai stok (${p.stock}).")
        val now = System.currentTimeMillis()
        runCatching {
            store.add(listOf(LostItem(now, now, p.id, p.name, n, p.price)))
            stockLog.add(p.id, p.name, "Barang hilang", -n, p.stock, p.stock - n, "Barang hilang")
            saveProducts(products.map { if (it.id == p.id) it.copy(stock = p.stock - n) else it })
        }.onFailure { info(table, "Gagal menyimpan: ${it.message}") }
        refresh()
    }, button("Tandai Ketemu") {
        val i = shown.getOrNull(table.selectedRow) ?: return@button info(table, "Pilih barangnya dulu.")
        if (i.isFound) return@button
        store.markFound(i.id, System.currentTimeMillis())
        info(table, "Ditandai ketemu. Stok tidak otomatis bertambah; ubah lewat Cek Stok bila barangnya sudah kembali.")
        refresh()
    }, button("Hapus") {
        val i = shown.getOrNull(table.selectedRow) ?: return@button
        if (owner(table) && ask(table, "Hapus", "Hapus catatan ${i.productName}?")) { store.delete(i.id); refresh() }
    })
}

fun returnPage(): JPanel {
    val store = ReturnItemStore(dir)
    val model = tableModel("Waktu", "Barang", "Jumlah", "Nilai", "Dari sales", "Status")
    val table = JTable(model)
    var shown = emptyList<ReturnItem>()
    fun refresh() {
        shown = store.all()
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(day(it.time), it.productName, it.qty, rp(it.value), it.salesName, if (it.isExchanged) "Sudah ditukar" else "Menunggu")) }
    }
    refresh()
    return page(table, button("Catat Retur") {
        val name = JTextField(); val qty = JTextField("1"); val amount = JTextField(); val sales = JTextField()
        if (!ask(table, "Retur Barang", "Nama barang", name, "Jumlah", qty, "Nilai per satuan (Rp)", amount, "Nama sales/supplier", sales)) return@button
        val n = qty.text.trim().toIntOrNull(); val a = money(amount.text)
        if (name.text.isBlank() || n == null || n <= 0 || a == null) return@button info(table, "Isi nama, jumlah, dan nilai dengan angka.")
        runCatching { store.add(name.text, n, a, sales.text) }.onFailure { info(table, it.message ?: "Gagal.") }
        refresh()
    }, button("Tandai Sudah Ditukar") {
        val i = shown.getOrNull(table.selectedRow) ?: return@button info(table, "Pilih barangnya dulu.")
        if (!i.isExchanged) { store.markExchanged(i.id, System.currentTimeMillis()); refresh() }
    }, button("Hapus") {
        val i = shown.getOrNull(table.selectedRow) ?: return@button
        if (owner(table) && ask(table, "Hapus", "Hapus catatan ${i.productName}?")) { store.delete(i.id); refresh() }
    })
}

fun supplierPage(): JPanel {
    val store = SupplierDebtStore(dir)
    val model = tableModel("Supplier", "Referensi", "Hutang", "Dibayar", "Sisa", "Jatuh tempo")
    val table = JTable(model)
    var shown = emptyList<SupplierDebt>()
    fun refresh() {
        shown = store.all()
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(it.supplier, it.reference, rp(it.principal), rp(it.paid),
            if (it.isPaid) "LUNAS" else rp(it.remaining), it.dueDate + if (it.isOverdue) " (lewat)" else "")) }
    }
    refresh()
    return page(table, button("Tambah Hutang") {
        val supplier = JTextField(); val ref = JTextField(); val amount = JTextField(); val due = JTextField(); val note = JTextField()
        if (!ask(table, "Hutang Supplier", "Supplier", supplier, "No. faktur/referensi", ref, "Jumlah", amount,
                "Jatuh tempo (hari/bulan/tahun, opsional)", due, "Catatan", note)) return@button
        val date = readDate(due.text) ?: return@button info(table, "Tanggal salah. Contoh: 31/12/2027.")
        val value = money(amount.text)?.takeIf { it > 0 } ?: return@button info(table, "Jumlah harus angka.")
        runCatching { store.add(supplier.text, ref.text, value, date, note.text) }.onFailure { info(table, it.message ?: "Gagal.") }
        refresh()
    }, button("Bayar") {
        val d = shown.getOrNull(table.selectedRow) ?: return@button info(table, "Pilih hutang dulu.")
        val amount = JTextField(d.remaining.toString()); val note = JTextField()
        if (!ask(table, "Bayar ${d.supplier}", "Jumlah", amount, "Catatan", note)) return@button
        if (store.addPayment(d.id, money(amount.text) ?: 0L, note.text) == null) info(table, "Jumlah tidak valid atau melebihi sisa.")
        refresh()
    }, button("Hapus Lunas") {
        val d = shown.getOrNull(table.selectedRow) ?: return@button
        if (!d.isPaid) return@button info(table, "Hanya hutang lunas yang bisa dihapus.")
        if (owner(table) && ask(table, "Hapus", "Hapus hutang lunas ${d.supplier}?")) { store.deletePaid(d.id); refresh() }
    })
}

fun stockHistoryPage(): JPanel {
    val model = tableModel("Waktu", "Produk", "Jenis", "Jumlah", "Sebelum", "Sesudah", "Catatan")
    stockLog.all().sortedByDescending { it.time }.take(2000).forEach {
        model.addRow(arrayOf(day(it.time), it.productName, it.type, it.quantity, it.before, it.after, it.note))
    }
    return page(JTable(model), JLabel("Perubahan stok (2000 terbaru)"))
}

fun activityPage(): JPanel {
    val model = tableModel("Waktu", "Siapa", "Aksi", "Rincian")
    ActivityLogStore(dir).all().sortedByDescending { it.time }.take(2000).forEach { model.addRow(arrayOf(day(it.time), it.who, it.action, it.detail)) }
    return page(JTable(model), JLabel("Catatan dari aplikasi HP (desktop belum mencatat aktivitas)"))
}
