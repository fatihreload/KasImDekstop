import com.printerstruk.app.debt.Debt
import com.printerstruk.app.loyalty.*
import com.printerstruk.app.printer.*
import com.printerstruk.app.product.*
import com.printerstruk.app.receipt.*
import com.printerstruk.app.sales.*
import com.printerstruk.app.store.StoreType
import java.awt.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Properties
import javax.print.*
import javax.swing.*
import javax.swing.table.DefaultTableModel

/** Aktivasi dimatikan selama pengembangan. Logikanya belum dipindahkan dari APK. */
const val ACTIVATION_ENABLED = false

val dir = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "KasIm").apply { mkdirs() }
val settings = Properties().apply { File(dir, "settings.txt").takeIf { it.exists() }?.reader()?.use { load(it) } }
val productFile get() = StoreType.dataFile(dir, "products.tsv") // format sama dengan APK
fun loadProducts() = if (productFile.exists()) ProductCodec.decode(productFile.readText()) else emptyList()
var products = run {
    StoreType.current = settings.getProperty("type", StoreType.GROSIR)
    loadProducts()
}
val bg = Color(0x24, 0x24, 0x3A)

fun saveProducts(list: List<Product>) {
    val tmp = File(dir, "products.tmp")
    tmp.writeText(ProductCodec.encode(list))
    tmp.copyTo(productFile, overwrite = true)
    tmp.delete()
    products = list
}
fun rp(v: Long) = "Rp " + ReceiptFormatter.rupiah(v)
fun info(parent: Component, text: String) = JOptionPane.showMessageDialog(parent, text)
fun button(text: String, action: () -> Unit) = JButton(text).apply { addActionListener { action() } }
fun row(vararg c: Component) = JPanel(FlowLayout()).apply { c.forEach { add(it) } }
fun tableModel(vararg cols: String) = object : DefaultTableModel(cols, 0) {
    override fun isCellEditable(r: Int, c: Int) = false
}

/** USB: printer yang terpasang di Windows. Bluetooth: port COM hasil pairing. */
fun send(data: ByteArray) {
    val target = settings.getProperty("target", "")
    require(target.isNotBlank()) { "Printer belum dipilih." }
    if (target.uppercase().matches(Regex("COM\\d+"))) {
        File("\\\\.\\$target").outputStream().use { it.write(data) }
    } else {
        val service = PrintServiceLookup.lookupPrintServices(null, null).firstOrNull { it.name == target }
            ?: error("Printer $target tidak ditemukan.")
        service.createPrintJob().print(SimpleDoc(data, DocFlavor.BYTE_ARRAY.AUTOSENSE, null), null)
    }
}

fun printerDialog(parent: Component) {
    val names = PrintServiceLookup.lookupPrintServices(null, null).map { it.name }
    val box = JComboBox(names.toTypedArray()).apply { isEditable = true; selectedItem = settings.getProperty("target", "") }
    val paper = JComboBox(Paper.values().map { it.label }.toTypedArray()).apply { selectedIndex = paper().ordinal }
    val store = JTextField(settings.getProperty("store", "Toko Saya"))
    val form = arrayOf<Any>("Nama toko", store, "Printer USB (pilih) atau Bluetooth (ketik port, mis. COM5)", box, "Kertas", paper)
    if (JOptionPane.showConfirmDialog(parent, form, "Printer & Toko", JOptionPane.OK_CANCEL_OPTION) != 0) return
    settings["target"] = box.selectedItem?.toString()?.trim() ?: ""
    settings["paper"] = paper.selectedIndex.toString()
    settings["store"] = store.text
    File(dir, "settings.txt").writer().use { settings.store(it, null) }
}
fun paper() = Paper.values()[settings.getProperty("paper", "0").toInt()]

fun printSafely(parent: Component, data: ByteArray) {
    try { send(data) } catch (e: Exception) { info(parent, "Gagal mencetak: ${e.message}") }
}
fun receipt(data: ReceiptData): ByteArray {
    val b = EscPosBuilder().init()
    ReceiptFormatter.format(data, paper().columns).forEach { b.align(it.align).bold(it.bold).size(it.size).line(it.text) }
    return b.feed(4).build()
}

fun productPage(): JPanel {
    val model = object : DefaultTableModel(arrayOf("Nama", "Harga", "Modal", "Barcode", "Stok", "Foto"), 0) {
        override fun isCellEditable(r: Int, c: Int) = false
        override fun getColumnClass(c: Int): Class<*> = if (c == 5) Icon::class.java else Any::class.java
    }
    val table = JTable(model).apply { rowHeight = 52 }
    val search = JTextField(25)
    var shown = emptyList<Product>()
    fun refresh() {
        shown = products.filter { it.name.contains(search.text, true) || it.barcode.contains(search.text) }
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(it.name, rp(it.price), rp(it.cost), it.barcode, if (it.trackStock) it.stock else "-", thumbnail(it.id))) }
    }
    fun edit(old: Product?) {
        val name = JTextField(old?.name ?: "")
        val price = JTextField(old?.price?.toString() ?: "")
        val cost = JTextField(old?.cost?.toString() ?: "")
        val code = JTextField(old?.barcode ?: "")
        val stock = JTextField(if (old?.trackStock == true) old.stock.toString() else "")
        val form = arrayOf<Any>("Nama", name, "Harga jual", price, "Modal", cost, "Barcode", code, "Stok (kosong = tidak dihitung)", stock)
        while (JOptionPane.showConfirmDialog(table, form, "Produk", JOptionPane.OK_CANCEL_OPTION) == 0) {
            val p = price.text.trim().toLongOrNull()
            val s = stock.text.trim()
            val c = cost.text.trim().ifEmpty { "0" }.toLongOrNull()
            if (name.text.isBlank() || p == null || c == null || (s.isNotEmpty() && s.toIntOrNull() == null)) {
                info(table, "Isi nama, dan gunakan angka saja untuk harga, modal, dan stok.")
                continue
            }
            val base = old ?: Product((products.maxOfOrNull { it.id } ?: 0L) + 1, "", 0L)
            val new = base.copy(name = name.text.trim(), price = p, cost = c, barcode = code.text.trim(),
                trackStock = s.isNotEmpty(), stock = s.toIntOrNull() ?: 0)
            saveProducts(products.filter { it.id != new.id } + new)
            refresh()
            break
        }
    }
    search.addCaretListener { refresh() }
    refresh()
    return JPanel(BorderLayout()).apply {
        add(row(JLabel("Cari"), search, button("Tambah") { if (owner(table)) edit(null) },
            button("Ubah") { shown.getOrNull(table.selectedRow)?.let { if (owner(table)) edit(it) } },
            button("Hapus") {
                val p = shown.getOrNull(table.selectedRow) ?: return@button
                if (!owner(table)) return@button
                if (JOptionPane.showConfirmDialog(table, "Hapus ${p.name}?", "Hapus", JOptionPane.YES_NO_OPTION) == 0) {
                    saveProducts(products.filter { it.id != p.id }); photoFile(p.id).delete(); refresh()
                }
            }, button("Pilih Foto") {
                val p = shown.getOrNull(table.selectedRow) ?: return@button info(table, "Pilih produk dulu.")
                if (owner(table)) { choosePhoto(table, p.id); refresh() }
            }, button("Putar Foto") {
                val p = shown.getOrNull(table.selectedRow) ?: return@button
                if (owner(table)) { runCatching { rotatePhoto(p.id) }.onFailure { info(table, "Gagal memutar foto.") }; refresh() }
            }, button("Hapus Foto") {
                val p = shown.getOrNull(table.selectedRow) ?: return@button
                if (owner(table) && ask(table, "Hapus Foto", "Hapus foto ${p.name}?")) { photoFile(p.id).delete(); refresh() }
            }), BorderLayout.NORTH)
        add(JScrollPane(table))
    }
}

fun salePage(): JPanel {
    val cart = mutableListOf<ReceiptItem>()
    val model = tableModel("Barang", "Jumlah", "Harga", "Subtotal")
    val table = JTable(model)
    val input = JTextField(30)
    val paid = JTextField(12)
    val total = JLabel("Total: Rp 0").apply { font = font.deriveFont(Font.BOLD, 24f) }
    var last: ByteArray? = null
    val loyalty = LoyaltyStore(dir)
    val rules = loyalty.load()
    val discount = JComboBox((listOf("Tanpa diskon") + rules.discounts.filter { rules.discountEnabled }.map { it.label(::rp) } +
        (if (rules.discountEnabled && rules.allowManualDiscount) listOf("Diskon manual...") else emptyList())).toTypedArray())
    val points = JTextField(5)
    val people = customers()
    val who = JComboBox((listOf("Umum") + people.map { it.name }).toTypedArray())
    val method = JComboBox(PayMethod.ALL.map { PayMethod.label(it) }.toTypedArray())
    fun refresh() {
        model.rowCount = 0
        cart.forEach { model.addRow(arrayOf(it.name, it.qty, rp(it.price), rp(it.subtotal))) }
        total.text = "Total: " + rp(cart.sumOf { it.subtotal })
    }
    fun add() {
        val q = input.text.trim()
        if (q.isEmpty()) return
        val found = products.filter { it.barcode == q }.ifEmpty { products.filter { it.name.contains(q, true) } }
        val p = when (found.size) {
            0 -> return info(table, "Produk tidak ditemukan.")
            1 -> found[0]
            else -> {
                val names = found.map { it.name }.toTypedArray()
                val pick = JOptionPane.showInputDialog(table, "Pilih produk", "Produk", JOptionPane.PLAIN_MESSAGE, null, names, names[0])
                found.getOrNull(names.indexOf(pick)) ?: return
            }
        }
        // Produk grosir: pilih Pcs / Pack / Dus seperti di APK.
        val units = p.sellUnits()
        val unit = if (units.size <= 1) units.firstOrNull() else {
            val labels = units.map { "${it.label} - ${rp(it.price)}" }.toTypedArray()
            val pick = JOptionPane.showInputDialog(table, "Pilih satuan", p.name, JOptionPane.PLAIN_MESSAGE, null, labels, labels[0])
            units.getOrNull(labels.indexOf(pick)) ?: return
        }
        val unitQty = unit?.unitQty ?: 1
        val label = if (units.size > 1) "${p.name} (${unit?.label})" else p.name
        val i = cart.indexOfFirst { it.productId == p.id && it.unitQty == unitQty }
        if (i >= 0) cart[i] = cart[i].copy(qty = cart[i].qty + 1)
        else cart.add(ReceiptItem(label, 1, unit?.price ?: p.price, unit?.cost ?: p.cost, p.id, unitQty,
            bundleQty = p.bandingQty, bundlePrice = p.bandingPrice))
        input.text = ""
        refresh()
    }
    fun pay(credit: Boolean = false) {
        if (cart.isEmpty()) return info(table, "Keranjang masih kosong.")
        val gross = cart.sumOf { it.subtotal }
        val member = people.getOrNull(who.selectedIndex - 1)
        val want = points.text.trim().ifEmpty { "0" }.toIntOrNull() ?: return info(table, "Poin harus angka.")
        val balance = LoyaltyCalc.balance(member?.id ?: 0L, sales.all(), loyalty.adjustments())
        var chosen = rules.discounts.filter { rules.discountEnabled }.getOrNull(discount.selectedIndex - 1)
        if (discount.selectedItem == "Diskon manual...") {
            if (!owner(table)) return
            val typed = JOptionPane.showInputDialog(table, "Potongan (Rp)") ?: return
            val number = typed.trim().toLongOrNull()?.takeIf { it in 1..gross } ?: return info(table, "Potongan harus angka, maksimal ${rp(gross)}.")
            chosen = Discount(0, "Diskon manual", DiscountType.NOMINAL, number)
        }
        val price = LoyaltyCalc.price(gross, chosen,
            want, balance, member != null, rules, ::rp)
        if (want > 0 && price.pointsUsed != want)
            return info(table, "Poin tidak bisa dipakai. Saldo $balance, minimal ${rules.minRedeem}, maksimal ${LoyaltyCalc.maxUsable(balance, gross - price.discount, rules)}.")
        val sum = price.total
        if (price.hasAdjustment && !ask(table, "Total", "Belanja ${rp(gross)}, potongan ${rp(gross - sum)}", "Total bayar: ${rp(sum)}")) return
        val money = paid.text.trim().ifEmpty { if (credit) "0" else sum.toString() }.toLongOrNull()
        val c = people.getOrNull(who.selectedIndex - 1)
        val due = JTextField()
        if (credit) {
            // Kolom Dibayar menjadi pembayaran awal (DP).
            if (c == null) return info(table, "Pilih pelanggan untuk transaksi hutang.")
            if (money == null || money < 0 || money >= sum) return info(table, "DP harus 0 sampai kurang dari total.")
            if (!ask(table, "Hutang / Cicilan", "${c.name} - total ${rp(sum)}, DP ${rp(money)}", "Jatuh tempo (opsional)", due)) return
        } else if (money == null || money < sum) return info(table, "Uang dibayar kurang atau bukan angka.")
        val now = Date()
        var sale = sales.add(Sale(now.time, now.time, SimpleDateFormat("yyMMddHHmmss").format(now), "", if (credit) null else money, cart.toList(),
            c?.id ?: 0L, c?.name ?: "", price.discount, price.discountLabel, price.pointsUsed, price.pointsValue, price.pointsEarned,
            method = PayMethod.ALL[method.selectedIndex]))
        saveProducts(products.map { p ->
            val sold = cart.filter { it.productId == p.id }.sumOf { it.qty * it.unitQty }
            if (p.trackStock && sold > 0) p.copy(stock = (p.stock - sold).coerceAtLeast(0)) else p
        })
        if (credit && c != null) try {
            val debt = debts.add(Debt(0, c.id, c.name, CreditSales.debtTitle(sale.receiptNo), sum, sale.time, due.text.trim(), customerPhone = c.phone))
            if (money > 0) debts.addPayment(debt.id, money, "${CreditSales.DP_NOTE_PREFIX} ${sale.receiptNo}", sale.method)
            sale = CreditSales.expand(listOf(sale), debts.all()).first()
        } catch (e: Exception) {
            info(table, "Penjualan tersimpan, tetapi hutang gagal dicatat: ${e.message}. Catat manual di menu Hutang.")
        }
        last = receiptBytes(sale)
        cart.clear(); paid.text = ""; points.text = ""; discount.selectedIndex = 0; refresh()
        info(table, if (credit) "Tersimpan. Sisa hutang: " + rp(sum - money) else "Transaksi tersimpan. Kembalian: " + rp(money - sum))
        printSafely(table, last!!)
    }
    input.addActionListener { add() }
    return JPanel(BorderLayout()).apply {
        add(row(JLabel("Scan barcode / nama produk, lalu Enter"), input, JLabel("Pelanggan"), who, JLabel("Cara bayar"), method), BorderLayout.NORTH)
        add(JScrollPane(table))
        add(JPanel(GridLayout(2, 1)).apply { add(row(total, JLabel("Diskon"), discount, JLabel("Pakai poin"), points, JLabel("Dibayar"), paid)); add(row( button("Bayar & Cetak") { pay() }, button("Hutang / Cicilan") { pay(true) },
            button("Ubah jumlah") {
                val i = table.selectedRow
                if (i >= 0) JOptionPane.showInputDialog(table, "Jumlah (0 = hapus)", cart[i].qty)?.toIntOrNull()?.let {
                    if (it <= 0) cart.removeAt(i) else cart[i] = cart[i].copy(qty = it)
                    refresh()
                }
            },
            button("Cetak ulang") { last?.let { printSafely(table, it) } })) }, BorderLayout.SOUTH)
    }
}

object App

fun main() = SwingUtilities.invokeLater {
    val frame = JFrame("KasIm Kasir Pintar")
    fun show(page: () -> JPanel) {
        val back = row(button("‹ Beranda") { home(frame, ::show) })
        frame.contentPane = JPanel(BorderLayout()).apply { add(back, BorderLayout.NORTH); add(page()) }
        frame.revalidate()
    }
    home(frame, ::show)
    frame.setSize(1000, 700)
    frame.setLocationRelativeTo(null)
    frame.defaultCloseOperation = JFrame.EXIT_ON_CLOSE
    frame.isVisible = true
}

fun home(frame: JFrame, show: (() -> JPanel) -> Unit) {
    val tiles = listOf("Transaksi" to "transaction", "Produk" to "product", "Pelanggan" to "customer", "Hutang" to "debt",
        "Scan Struk Pembelian" to "scan", "Arsip" to "archive_new", "Backup & Restore" to "backup", "Laporan" to "report",
        "Riwayat" to "history", "Cetak Teks" to "print", "THR" to "cash", "Cek Buka & Tutup Toko" to "check", "Cek Stok" to "product", "Stok Menipis" to "product", "Poin & Diskon" to "customer", "QR / Barcode" to "print", "Pengeluaran Toko" to "cash", "Jenis Toko" to "product", "Printer & Toko" to "print", "PIN Pemilik" to "customer")
    val grid = JPanel(GridLayout(0, 5, 12, 12)).apply { background = bg; border = BorderFactory.createEmptyBorder(20, 20, 20, 20) }
    tiles.forEach { (title, icon) ->
        val image = App::class.java.getResource(when (icon) { "cash" -> "/more3d_cash.png"; "check" -> "/btn3d_check.png"; else -> "/home3d_$icon.png" })?.let {
            ImageIcon(ImageIcon(it).image.getScaledInstance(72, 72, Image.SCALE_SMOOTH))
        }
        grid.add(JButton(title, image).apply {
            verticalTextPosition = SwingConstants.BOTTOM
            horizontalTextPosition = SwingConstants.CENTER
            background = Color(0x1C, 0x23, 0x31); foreground = Color.WHITE
            isContentAreaFilled = false; isOpaque = true
            border = BorderFactory.createLineBorder(Color(0x22, 0xA7, 0xC0), 2, true)
            addActionListener {
                when (title) {
                    "Transaksi" -> show(::salePage)
                    "Produk" -> show(::productPage)
                    "Pelanggan" -> show(::customerPage)
                    "Hutang" -> show(::debtPage)
                    "Riwayat" -> show(::historyPage)
                    "Laporan" -> if (owner(frame)) show(::reportPage)
                    "Printer & Toko" -> printerDialog(frame)
                    "THR" -> show(::thrPage)
                    "Cek Buka & Tutup Toko" -> { checklistDialog(frame); home(frame, show) }
                    "Arsip" -> if (owner(frame)) show(::archivePage)
                    "Cek Stok" -> show { stockPage(false) }
                    "Stok Menipis" -> show { stockPage(true) }
                    "Poin & Diskon" -> if (owner(frame)) loyaltyDialog(frame)
                    "QR / Barcode" -> codeDialog(frame)
                    "Pengeluaran Toko" -> show(::expensePage)
                    "Cetak Teks" -> show(::textPage)
                    "Backup & Restore" -> if (owner(frame)) backupDialog(frame)
                    "Jenis Toko" -> if (owner(frame)) storeTypeDialog(frame)
                    "PIN Pemilik" -> pinDialog(frame)
                    else -> info(frame, "$title belum tersedia di versi desktop.")
                }
            }
        })
    }
    val cash = runCatching { rp(cashInDrawer()) }.getOrDefault("tidak terbaca")
    frame.contentPane = JPanel(BorderLayout()).apply {
        add(JLabel("Kas Kasir: $cash  (perkiraan uang di laci)", SwingConstants.CENTER).apply {
            isOpaque = true; background = Color(0x17, 0x3A, 0x9E); foreground = Color.WHITE
            font = font.deriveFont(Font.BOLD, 22f); border = BorderFactory.createEmptyBorder(14, 14, 14, 14)
        }, BorderLayout.NORTH)
        add(grid)
    }
    frame.revalidate()
}
