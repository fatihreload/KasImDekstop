import com.printerstruk.app.management.*
import com.printerstruk.app.product.Product
import java.awt.Component
import java.util.Calendar
import javax.swing.*

private fun ordersStore() = PendingOrderStore(dir)

fun ordersPage(): JPanel {
    val store = ordersStore()
    val model = tableModel("Waktu", "Pelanggan", "Barang", "Dibayar", "Status")
    val table = JTable(model)
    var shown = emptyList<PendingOrder>()
    fun refresh() {
        shown = store.all().sortedByDescending { it.time }
        model.rowCount = 0
        shown.forEach { o ->
            model.addRow(arrayOf(day(o.time), o.customer, o.items.joinToString(", ") { "${it.name} ${it.scanned}/${it.qty}" },
                rp(o.paid + o.downPayment), if (o.isDone) "Selesai" else "${o.completeCount}/${o.items.size} barang lengkap"))
        }
    }
    fun selected() = shown.getOrNull(table.selectedRow)
    refresh()
    return page(table, button("Buat Pesanan") {
        val who = JTextField(); val lines = JTextArea(6, 28); val down = JTextField()
        if (!ask(table, "Pesanan Nanti", "Pelanggan", who, "Barang, satu per baris: nama, jumlah (mis. Gula, 5)", JScrollPane(lines), "DP (opsional)", down)) return@button
        val items = lines.text.lines().filter { it.isNotBlank() }.map { line ->
            val name = line.substringBeforeLast(',').trim()
            val qty = line.substringAfterLast(',', "1").trim().toIntOrNull()
            if (name.isEmpty() || qty == null || qty < 1) return@button info(table, "Baris salah: \"$line\". Contoh: Gula, 5")
            val linked = PendingMatch.productForName(products, name)
            PendingItem(name, qty, linked?.id ?: 0L)
        }
        val dp = down.text.trim().ifEmpty { "0" }.toLongOrNull()?.takeIf { it >= 0 } ?: return@button info(table, "DP harus angka.")
        runCatching {
            val order = store.create(who.text, items)
            if (dp > 0) store.setDownPayment(order.id, dp, "DP")
        }.onFailure { info(table, it.message ?: "Gagal.") }
        refresh()
    }, button("Terima Barang") {
        val o = selected() ?: return@button info(table, "Pilih pesanan dulu.")
        val code = JOptionPane.showInputDialog(table, "Scan barcode atau ketik nama barang yang datang") ?: return@button
        val p: Product = products.firstOrNull { it.barcode == code.trim() } ?: PendingMatch.productForName(products, code)
            ?: return@button info(table, "Produk tidak ditemukan.")
        val i = PendingMatch.itemIndexFor(o.items, p)
        if (i < 0) return@button info(table, "${p.name} tidak ada di pesanan ini.")
        store.replaceItems(o.id, o.items.mapIndexed { k, it -> if (k == i) it.copy(scanned = (it.scanned + 1).coerceAtMost(it.qty)) else it })
        refresh()
    }, button("Bayar") {
        val o = selected() ?: return@button info(table, "Pilih pesanan dulu.")
        val amount = JTextField()
        if (!ask(table, "Pembayaran ${o.customer}", "Jumlah", amount)) return@button
        store.addPayment(o.id, amount.text.trim().toLongOrNull()?.takeIf { it > 0 } ?: return@button info(table, "Jumlah harus angka."))
        refresh()
    }, button("Selesai") {
        val o = selected() ?: return@button
        if (!o.isDone) { store.markDone(o.id, System.currentTimeMillis()); refresh() }
    }, button("Hapus") {
        val o = selected() ?: return@button
        if (owner(table) && ask(table, "Hapus", "Hapus pesanan ${o.customer}?")) { store.delete(o.id); refresh() }
    })
}

/** Stok masuk: scan barcode atau ketik nama, jumlah dalam satuan dasar. */
fun restockPage(): JPanel {
    val model = tableModel("Waktu", "Produk", "Tambah", "Stok sekarang")
    val input = JTextField(25); val qty = JTextField("1", 4)
    fun add() {
        val q = input.text.trim()
        if (q.isEmpty()) return
        val n = qty.text.trim().toIntOrNull()?.takeIf { it in 1..1_000_000 } ?: return info(input, "Jumlah harus angka positif.")
        val found = products.filter { it.barcode == q }.ifEmpty { products.filter { it.name.contains(q, true) } }
        val p = when (found.size) {
            0 -> return info(input, "Produk tidak ditemukan.")
            1 -> found[0]
            else -> JOptionPane.showInputDialog(input, "Pilih produk", "Produk", JOptionPane.PLAIN_MESSAGE, null,
                found.toTypedArray(), found[0]) as? Product ?: return
        }
        if (!p.trackStock) return info(input, "${p.name} stoknya tidak dihitung. Aktifkan lewat Produk > Ubah.")
        val after = p.stock + n
        runCatching { stockLog.add(p.id, p.name, "Stok masuk", n, p.stock, after, "Stok masuk desktop") }
        saveProducts(products.map { if (it.id == p.id) it.copy(stock = after) else it })
        model.insertRow(0, arrayOf(day(System.currentTimeMillis()), p.name, "+$n", after))
        input.text = ""; input.requestFocus()
    }
    input.addActionListener { add() }
    return page(JTable(model), JLabel("Scan / nama produk, lalu Enter"), input, JLabel("Jumlah (Pcs)"), qty, button("Tambah") { add() })
}

/** Jadwal buka-tutup; pengingat muncul selama aplikasi terbuka. */
fun scheduleDialog(parent: Component) {
    val on = JCheckBox("Aktifkan pengingat", settings.getProperty("sch-on") == "1")
    val open = JTextField(settings.getProperty("sch-open", "08:00"), 6)
    val close = JTextField(settings.getProperty("sch-close", "21:00"), 6)
    val lead = JTextField(settings.getProperty("sch-lead", "15"), 4)
    val names = listOf("Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab")
    val chosen = (settings.getProperty("sch-days") ?: "1,2,3,4,5,6,7").split(",").mapNotNull { it.toIntOrNull() }.toSet()
    val boxes = names.mapIndexed { i, n -> JCheckBox(n, (i + 1) in chosen) }
    if (!ask(parent, "Jadwal Toko & Pengingat", on, "Jam buka (JJ:MM)", open, "Jam tutup (JJ:MM)", close, "Ingatkan berapa menit sebelumnya", lead,
            JPanel().apply { boxes.forEach { add(it) } }, "Pengingat hanya muncul saat KasIm terbuka.")) return
    val ok = Regex("([01]\\d|2[0-3]):[0-5]\\d")
    val minutes = lead.text.trim().toIntOrNull()
    if (!ok.matches(open.text.trim()) || !ok.matches(close.text.trim()) || minutes == null || minutes !in 0..120)
        return info(parent, "Jam harus berformat JJ:MM, dan menit antara 0 sampai 120.")
    remember("sch-on", if (on.isSelected) "1" else "0"); remember("sch-open", open.text.trim()); remember("sch-close", close.text.trim())
    remember("sch-lead", minutes.toString())
    remember("sch-days", boxes.withIndex().filter { it.value.isSelected }.joinToString(",") { "${it.index + 1}" })
}

private val fired = mutableSetOf<String>()

fun startReminders(parent: Component) = Timer(30_000) {
    if (settings.getProperty("sch-on") != "1") return@Timer
    val now = Calendar.getInstance()
    val days = settings.getProperty("sch-days", "").split(",").mapNotNull { it.toIntOrNull() }
    if (now.get(Calendar.DAY_OF_WEEK) !in days) return@Timer
    val lead = settings.getProperty("sch-lead", "15").toIntOrNull() ?: 15
    val current = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
    listOf("open" to "Cek Buka Toko", "close" to "Cek Tutup Toko").forEach { (key, label) ->
        val (h, m) = settings.getProperty("sch-$key", "").split(":").map { it.toIntOrNull() ?: return@forEach }
        val target = h * 60 + m - lead
        val mark = today() + key
        // Muncul sekali per fase per hari, dalam rentang 10 menit agar tidak terlewat saat komputer sibuk.
        if (current in target..target + 10 && fired.add(mark)) {
            JOptionPane.showMessageDialog(parent, "Waktunya $label (${settings.getProperty("sch-$key")}).")
        }
    }
}.apply { start() }
