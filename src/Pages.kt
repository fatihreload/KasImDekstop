import com.printerstruk.app.customer.*
import com.printerstruk.app.debt.*
import com.printerstruk.app.management.ExpenseStore
import com.printerstruk.app.receipt.*
import com.printerstruk.app.sales.*
import com.printerstruk.app.store.StoreType
import java.awt.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import javax.swing.*

val customerFile get() = StoreType.dataFile(dir, "customers.tsv")
val sales get() = SaleStore { StoreType.dataFile(dir, "sales.txt") }
val debts = DebtStore(dir)
fun customers() = if (customerFile.exists()) CustomerCodec.decode(customerFile.readText()) else emptyList()
fun saveCustomers(list: List<Customer>) {
    val tmp = File(dir, "customers.tmp")
    tmp.writeText(CustomerCodec.encode(list))
    tmp.copyTo(customerFile, overwrite = true)
    tmp.delete()
}
fun day(time: Long): String = SimpleDateFormat("dd/MM/yyyy HH:mm").format(Date(time))
fun ask(parent: Component?, title: String, vararg form: Any) =
    JOptionPane.showConfirmDialog(parent, form, title, JOptionPane.OK_CANCEL_OPTION) == 0
fun page(table: JTable, vararg top: Component) = JPanel(BorderLayout()).apply {
    add(row(*top), BorderLayout.NORTH)
    add(JScrollPane(table))
}

fun customerPage(): JPanel {
    val model = tableModel("Nama", "No. HP", "Alamat", "Catatan")
    val table = JTable(model)
    val search = JTextField(20)
    var shown = emptyList<Customer>()
    fun refresh() {
        shown = customers().filter { it.name.contains(search.text, true) || it.phone.contains(search.text) }
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(it.name, it.phone, it.address, it.note)) }
    }
    fun edit(old: Customer?) {
        val name = JTextField(old?.name ?: "")
        val phone = JTextField(old?.phone ?: "")
        val address = JTextField(old?.address ?: "")
        val note = JTextField(old?.note ?: "")
        if (!ask(table, "Pelanggan", "Nama", name, "No. HP", phone, "Alamat", address, "Catatan", note)) return
        if (name.text.isBlank()) return info(table, "Nama belum diisi.")
        val all = customers()
        val base = old ?: Customer((all.maxOfOrNull { it.id } ?: 0L) + 1, "")
        val new = base.copy(name = name.text.trim(), phone = phone.text.trim(), address = address.text.trim(), note = note.text.trim())
        saveCustomers(all.filter { it.id != new.id } + new)
        refresh()
    }
    search.addCaretListener { refresh() }
    refresh()
    return page(table, JLabel("Cari"), search, button("Tambah") { edit(null) },
        button("Ubah") { shown.getOrNull(table.selectedRow)?.let { edit(it) } },
        button("Hapus") {
            val c = shown.getOrNull(table.selectedRow) ?: return@button
            if (!owner(table)) return@button
            if (ask(table, "Hapus", "Hapus ${c.name}?")) { saveCustomers(customers().filter { it.id != c.id }); refresh() }
        })
}

fun debtPage(): JPanel {
    val model = tableModel("Pelanggan", "Keterangan", "Hutang", "Dibayar", "Sisa", "Jatuh tempo")
    val table = JTable(model)
    var shown = emptyList<Debt>()
    fun refresh() {
        shown = debts.all()
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(it.customerName, it.title, rp(it.principal), rp(it.paid), if (it.isPaid) "LUNAS" else rp(it.remaining), it.dueDate)) }
    }
    refresh()
    return page(table, button("Tambah Hutang") {
        val people = customers()
        if (people.isEmpty()) return@button info(table, "Tambahkan pelanggan dulu.")
        val who = JComboBox(people.map { it.name }.toTypedArray())
        val title = JTextField("Belanja")
        val amount = JTextField()
        val due = JTextField()
        if (!ask(table, "Tambah Hutang", "Pelanggan", who, "Keterangan", title, "Jumlah", amount, "Jatuh tempo (opsional)", due)) return@button
        val value = amount.text.trim().toLongOrNull()?.takeIf { it > 0 } ?: return@button info(table, "Jumlah harus angka.")
        val c = people[who.selectedIndex]
        debts.add(Debt(0, c.id, c.name, title.text.trim(), value, System.currentTimeMillis(), due.text.trim(), customerPhone = c.phone))
        refresh()
    }, button("Bayar") {
        val d = shown.getOrNull(table.selectedRow) ?: return@button info(table, "Pilih hutang dulu.")
        val amount = JTextField(d.remaining.toString())
        val method = JComboBox(PayMethod.ALL.map { PayMethod.label(it) }.toTypedArray())
        if (!ask(table, "Bayar ${d.customerName}", "Jumlah", amount, "Cara bayar", method)) return@button
        if (debts.addPayment(d.id, amount.text.trim().toLongOrNull() ?: 0L, method = PayMethod.ALL[method.selectedIndex]) == null)
            info(table, "Jumlah tidak valid atau melebihi sisa hutang.")
        refresh()
    }, button("Hapus Lunas") {
        val d = shown.getOrNull(table.selectedRow) ?: return@button
        if (!d.isPaid) return@button info(table, "Hanya hutang lunas yang bisa dihapus.")
        if (!owner(table)) return@button
        if (ask(table, "Hapus", "Hapus hutang lunas ${d.customerName}?")) { debts.deletePaid(d.id); refresh() }
    })
}

fun historyPage(): JPanel {
    val model = tableModel("Waktu", "No. Struk", "Pelanggan", "Barang", "Total", "Bayar")
    val table = JTable(model)
    val shown = CreditSales.expand(sales.all(), debts.all()).sortedByDescending { it.time }
    shown.forEach { model.addRow(arrayOf(day(it.time), it.receiptNo, it.customerName, it.qty, rp(it.total), if (it.isInstallment) "Angsuran ${rp(it.cashIn)}" else if (it.isCredit) "Hutang, DP ${rp(it.cashIn)}" else PayMethod.label(it.method))) }
    fun selected() = shown.getOrNull(table.selectedRow)
    return page(table, button("Rincian") {
        val s = selected() ?: return@button
        info(table, s.items.joinToString("\n") { "${it.name}  ${it.qty} x ${rp(it.price)} = ${rp(it.subtotal)}" } + "\nTotal: ${rp(s.total)}")
    }, button("Cetak ulang") {
        val s = selected() ?: return@button
        printSafely(table, receiptBytes(s))
    })
}

fun reportPage(): JPanel {
    val period = JComboBox(arrayOf("Hari ini", "Bulan ini", "Semua"))
    val area = JTextArea().apply { isEditable = false; font = Font(Font.MONOSPACED, Font.PLAIN, 18) }
    fun refresh() {
        val format = SimpleDateFormat(listOf("yyyyMMdd", "yyyyMM", "")[period.selectedIndex])
        fun inPeriod(time: Long) = period.selectedIndex == 2 || format.format(Date(time)) == format.format(Date())
        val list = CreditSales.expand(sales.all(), debts.all()).filter { inPeriod(it.time) }
        val spent = ExpenseStore(dir).all().filter { inPeriod(it.time) }.sumOf { it.amount }
        val all = debts.all()
        area.text = """
            Transaksi        : ${list.count { !it.isInstallment }}
            Omzet            : ${rp(list.sumOf { it.salesRevenue })}
            Modal            : ${rp(list.sumOf { it.salesCost })}
            Laba             : ${rp(list.sumOf { it.salesProfit })}
            Pengeluaran      : ${rp(spent)}
            Laba bersih      : ${rp(list.sumOf { it.salesProfit } - spent)}
            Bayar hutang     : ${rp(all.flatMap { it.payments }.filter { inPeriod(it.time) }.sumOf { it.amount })}
            Sisa piutang     : ${rp(all.sumOf { it.remaining })}
        """.trimIndent() + if (list.any { it.hasUnknownCost }) "\n\nSebagian barang belum punya modal; laba hanya dari barang bermodal." else ""
    }
    period.addActionListener { refresh() }
    refresh()
    return JPanel(BorderLayout()).apply { add(row(period), BorderLayout.NORTH); add(JScrollPane(area)) }
}

fun receiptBytes(s: Sale): ByteArray = receipt(ReceiptData(settings.getProperty("store", "Toko Saya"), "", "", s.items, s.paid,
    "Terima kasih", day(s.time), s.receiptNo, customer = s.customerName, discount = s.discount, discountLabel = s.discountLabel,
    pointsUsed = s.pointsUsed, pointsValue = s.pointsValue, pointsEarned = s.pointsEarned, method = s.method, creditPaid = s.share?.takeIf { !it.installment }?.cashIn))

fun expensePage(): JPanel {
    val store = ExpenseStore(dir)
    val model = tableModel("Waktu", "Kategori", "Catatan", "Nominal")
    val table = JTable(model)
    var shown = store.all()
    fun refresh() {
        shown = store.all().sortedByDescending { it.time }
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(day(it.time), it.category, it.note, rp(it.amount))) }
    }
    refresh()
    return page(table, button("Tambah") {
        val category = JTextField("Operasional")
        val note = JTextField()
        val amount = JTextField()
        if (!ask(table, "Pengeluaran", "Kategori", category, "Catatan", note, "Nominal", amount)) return@button
        val value = amount.text.trim().toLongOrNull()?.takeIf { it > 0 } ?: return@button info(table, "Nominal harus angka.")
        store.add(category.text, note.text, value)
        refresh()
    }, button("Hapus") {
        val e = shown.getOrNull(table.selectedRow) ?: return@button
        if (!owner(table)) return@button
        if (ask(table, "Hapus", "Hapus pengeluaran ${rp(e.amount)}?")) { store.delete(e.id); refresh() }
    })
}
