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
fun info(parent: Component?, text: String) = JOptionPane.showMessageDialog(parent, text)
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
    logoForReceipt()?.let { b.align(Align.CENTER).image(it) }
    ReceiptFormatter.format(data, paper().columns).forEach { b.align(it.align).bold(it.bold).size(it.size).line(it.text) }
    return b.feed(4).build()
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
        if ((ExpiryOps.daysLeft(p) ?: 1) < 0) info(table, "Perhatian: ${p.name} sudah kedaluwarsa.")
        val label = if (units.size > 1) "${p.name} (${unit?.label})" else p.name
        val i = cart.indexOfFirst { it.productId == p.id && it.unitQty == unitQty }
        if (i >= 0) cart[i] = cart[i].copy(qty = cart[i].qty + 1)
        else cart.add(ReceiptItem(label, 1, p.priceForUnit(unitQty, unit?.price ?: p.price), unit?.cost ?: p.cost, p.id, unitQty,
            bundleQty = if (unitQty <= 1 && p.hasBanding) p.bandingQty else 0,
            bundlePrice = if (unitQty <= 1 && p.hasBanding) p.bandingPrice else 0L))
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
        var sale = sales.add(Sale(now.time, now.time, SimpleDateFormat("yyMMddHHmmss").format(now), settings.getProperty("cashier", ""), if (credit) null else money, cart.toList(),
            c?.id ?: 0L, c?.name ?: "", price.discount, price.discountLabel, price.pointsUsed, price.pointsValue, price.pointsEarned,
            method = PayMethod.ALL[method.selectedIndex]))
        products.forEach { p ->
            val sold = cart.filter { it.productId == p.id }.sumOf { it.qty * it.unitQty }
            if (p.trackStock && sold > 0) runCatching { stockLog.add(p.id, p.name, "Penjualan", -sold, p.stock, (p.stock - sold).coerceAtLeast(0), sale.receiptNo) }
        }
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
        speak(if (credit) "Total ${sum} rupiah. Sisa hutang ${sum - money} rupiah" else "Total ${sum} rupiah. Kembalian ${money - sum} rupiah")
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
    if (settings.getProperty("lock-start") == "1" && settings.getProperty("pin") != null) {
        var unlocked = false
        for (attempt in 1..3) if (!unlocked && owner(null)) unlocked = true
        if (!unlocked) System.exit(0)
    }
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
    startReminders(frame)
}

/** Ikon unik per menu (nama berkas di folder res). */
val menuIcons = linkedMapOf(
    "Transaksi" to "home3d_transaction", "Produk" to "home3d_product", "Pelanggan" to "home3d_customer", "Hutang" to "home3d_debt",
    "Laporan" to "home3d_report", "Riwayat" to "home3d_history", "Pengeluaran Toko" to "more3d_expense", "Cek Stok" to "btn3d_box",
    "Peringatan Stok" to "more3d_stock_alert", "Backup & Restore" to "home3d_backup", "Printer & Toko" to "more3d_printer",
    "Arsip" to "home3d_archive_new", "Cetak Teks" to "home3d_print", "Jenis Toko" to "more3d_store_mode", "QR / Barcode" to "btn3d_qr",
    "Barang Hilang" to "btn3d_box_add", "Retur Barang" to "more3d_return", "Cetak Gambar" to "btn3d_photo",
    "Cek Buka & Tutup Toko" to "btn3d_check", "Jadwal Toko & Pengingat" to "btn3d_calendar", "Hutang Supplier" to "more3d_supplier_debt",
    "Pesanan Nanti" to "more3d_pending", "Poin & Diskon" to "more3d_loyalty", "THR" to "more3d_cash", "Riwayat Stok" to "more3d_stock_history",
    "Catatan Aktivitas" to "more3d_activity_log", "Scan Barcode Stok Masuk" to "btn3d_barcode", "Nama Toko" to "more3d_store",
    "Logo Toko" to "btn3d_badge", "Latar Belakang" to "btn3d_sun", "PIN Pemilik" to "more3d_pin", "Keamanan & Kunci Menu" to "more3d_security",
    "Panduan Penggunaan" to "more3d_document", "Modal Kas Harian" to "btn3d_wallet", "Scan Struk Pembelian" to "home3d_scan",
    "Telegram" to "btn3d_send", "Upload Dokumen" to "btn3d_upload", "Cetak dari Chrome" to "more3d_web", "Asisten Suara Kasir" to "btn3d_phone",
    "Manajemen Kasir" to "btn3d_user", "Kode Aktivasi" to "btn3d_lock", "WhatsApp Fatih" to "more3d_whatsapp", "TikTok Fatih" to "more3d_tiktok"
)
val homeTiles = menuIcons.map { it.key to it.value }

/** 11 menu utama; sisanya ada di Semua Menu. */
val mainMenus = listOf("Transaksi", "Produk", "Pelanggan", "Hutang", "Laporan", "Riwayat", "Pengeluaran Toko", "Cek Stok",
    "Peringatan Stok", "Backup & Restore", "Printer & Toko")
const val ALL_MENUS = "Semua Menu"

private val tilePalette = listOf(0x22A7C0, 0xC03DA8, 0x7C5CD6, 0x2FB86B, 0xC9A23C, 0x3D6FD6).map { Color(it) }
private val iconCache = mutableMapOf<String, Image?>()

private fun loadIcon(name: String): Image? = iconCache.getOrPut(name) {
    App::class.java.getResource("/$name.png")?.let { javax.imageio.ImageIO.read(it) }
}

/** Kotak menu: ikon di atas, tulisan di bawah (maksimal 2 baris), digambar sendiri agar tidak terpotong. */
class Tile(private val label: String, private val icon: String, private val accent: Color, private val action: () -> Unit) : JComponent() {
    private var hover = false
    init {
        preferredSize = Dimension(190, 150)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        toolTipText = label
        addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) = action()
            override fun mouseEntered(e: java.awt.event.MouseEvent) { hover = true; repaint() }
            override fun mouseExited(e: java.awt.event.MouseEvent) { hover = false; repaint() }
        })
    }
    override fun paintComponent(g0: Graphics) {
        val g = g0.create() as Graphics2D
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = if (hover) Color(0x26, 0x30, 0x44) else Color(0x1C, 0x23, 0x31)
        g.fillRoundRect(1, 1, width - 3, height - 3, 28, 28)
        g.color = accent; g.stroke = BasicStroke(2.5f)
        g.drawRoundRect(1, 1, width - 3, height - 3, 28, 28)
        val size = 64
        g.font = font.deriveFont(Font.BOLD, 14f); g.color = Color.WHITE
        val fm = g.fontMetrics
        val words = label.split(" ")
        val lines = mutableListOf(""); words.forEach { w ->
            val next = if (lines.last().isEmpty()) w else lines.last() + " " + w
            if (fm.stringWidth(next) <= width - 16 || lines.last().isEmpty()) lines[lines.lastIndex] = next else lines.add(w)
        }
        val shownLines = lines.take(2).mapIndexed { i, t -> if (i == 1 && lines.size > 2) t.dropLast(1) + "…" else t }
        val shown = shownLines
        val block = size + 12 + shown.size * fm.height
        val top = ((height - block) / 2).coerceAtLeast(8)
        loadIcon(icon)?.let { g.drawImage(it, (width - size) / 2, top, size, size, null) }
        var y = top + size + 12 + fm.ascent
        shown.forEach { g.drawString(it, (width - fm.stringWidth(it)) / 2, y); y += fm.height }
        g.dispose()
    }
}

fun open(frame: JFrame, show: (() -> JPanel) -> Unit, title: String) {
    if (title in lockedMenus() && !owner(frame)) return
    when (title) {
                    "Transaksi" -> show(::salePage)
                    "Produk" -> show(::productPage)
                    "Pelanggan" -> show(::customerPage)
                    "Hutang" -> show(::debtPage)
                    "Riwayat" -> show(::historyPage)
                    "Laporan" -> if (owner(frame)) show(::reportPage)
                    "Printer & Toko" -> printerDialog(frame)
                    "THR" -> show(::thrPage)
                    "Keamanan & Kunci Menu" -> securityDialog(frame)
                    "Logo Toko" -> logoDialog(frame)
                    "Latar Belakang" -> { backgroundDialog(frame); home(frame, show) }
                    "Pesanan Nanti" -> show(::ordersPage)
                    "Scan Barcode Stok Masuk" -> show(::restockPage)
                    "Jadwal Toko & Pengingat" -> scheduleDialog(frame)
                    "Barang Hilang" -> show(::lostPage)
                    "Retur Barang" -> show(::returnPage)
                    "Hutang Supplier" -> show(::supplierPage)
                    "Riwayat Stok" -> show(::stockHistoryPage)
                    "Catatan Aktivitas" -> if (owner(frame)) show(::activityPage)
                    "Cetak Gambar" -> imagePrintDialog(frame)
                    "Nama Toko" -> storeNameDialog(frame)
                    "Panduan Penggunaan" -> guideDialog(frame)
                    "WhatsApp Fatih" -> openLink(frame, "https://wa.me/6289643667444")
                    "TikTok Fatih" -> openLink(frame, "https://www.tiktok.com/@fatihreload")
                    "Cek Buka & Tutup Toko" -> { checklistDialog(frame); home(frame, show) }
                    "Arsip" -> if (owner(frame)) show(::archivePage)
                    "Cek Stok" -> show { stockPage(false) }
                    "Peringatan Stok" -> show { stockPage(true) }
                    "Poin & Diskon" -> if (owner(frame)) loyaltyDialog(frame)
                    "QR / Barcode" -> codeDialog(frame)
                    "Pengeluaran Toko" -> show(::expensePage)
                    "Cetak Teks" -> show(::textPage)
                    "Backup & Restore" -> if (owner(frame)) backupDialog(frame)
                    "Jenis Toko" -> if (owner(frame)) { storeTypeDialog(frame); home(frame, show) }
                    "PIN Pemilik" -> pinDialog(frame)
        "Modal Kas Harian" -> { cashDialog(frame); home(frame, show) }
        "Scan Struk Pembelian" -> purchaseDialog(frame)
        "Telegram" -> telegramDialog(frame)
        "Upload Dokumen" -> documentDialog(frame)
        "Cetak dari Chrome" -> chromeDialog(frame)
        "Asisten Suara Kasir" -> voiceDialog(frame)
        "Manajemen Kasir" -> cashierDialog(frame)
        "Kode Aktivasi" -> activationInfo(frame)
        else -> info(frame, "$title belum tersedia di versi desktop.")
    }
}

private fun gridOf(frame: JFrame, show: (() -> JPanel) -> Unit, titles: List<String>, columns: Int, rows: Int = 0): JPanel =
    JPanel(GridLayout(rows, columns, 14, 14)).apply {
        background = bg; isOpaque = !backgroundFile.exists(); border = BorderFactory.createEmptyBorder(20, 20, 20, 20)
        titles.forEachIndexed { i, title ->
            val label = if (title == "Jenis Toko") "Toko ${StoreType.displayName}" else title
            // Seperti di APK: tombol Jenis Toko menampilkan jenis toko yang sedang aktif.
            val icon = if (title == ALL_MENUS) "btn3d_more" else menuIcons[title] ?: "btn3d_more"
            add(Tile(label, icon, tilePalette[i % tilePalette.size]) {
                if (title == ALL_MENUS) show { allMenusPage(frame, show) } else open(frame, show, title)
            })
        }
    }

fun allMenusPage(frame: JFrame, show: (() -> JPanel) -> Unit): JPanel {
    val others = menuIcons.keys.filter { it !in mainMenus }
    return JPanel(BorderLayout()).apply {
        isOpaque = false
        add(JScrollPane(gridOf(frame, show, others, 5)).apply { border = null; verticalScrollBar.unitIncrement = 24 })
    }
}

fun home(frame: JFrame, show: (() -> JPanel) -> Unit) {
    val grid = gridOf(frame, show, mainMenus + ALL_MENUS, 4, 3)
    val cash = runCatching { rp(cashInDrawer()) }.getOrDefault("tidak terbaca")
    frame.contentPane = BackgroundPanel().apply {
        add(JLabel("Kas Kasir: $cash  (perkiraan uang di laci)", SwingConstants.CENTER).apply {
            isOpaque = true; background = Color(0x17, 0x3A, 0x9E); foreground = Color.WHITE
            font = font.deriveFont(Font.BOLD, 22f); border = BorderFactory.createEmptyBorder(14, 14, 14, 14)
        }, BorderLayout.NORTH)
        add(grid)
    }
    frame.revalidate()
}
