import com.printerstruk.app.management.*
import com.printerstruk.app.printer.*
import com.printerstruk.app.store.StoreType
import java.awt.*
import java.io.File
import java.util.Calendar
import java.util.zip.*
import javax.swing.*
import javax.swing.table.DefaultTableModel

val thr = ThrStore(dir)

fun thrSame(r: ThrRecipient, p: ThrRecipient): Boolean {
    val name = r.name.equals(p.name, true)
    val phone = p.phone.isNotBlank() && r.phone == p.phone
    return if (r.customerId == 0L) name && (r.phone.isBlank() || p.phone.isBlank() || phone)
    else r.customerId == p.customerId && (name || phone)
}

fun thrPage(): JPanel {
    val icon = App::class.java.getResource("/btn3d_check.png")?.let { ImageIcon(ImageIcon(it).image.getScaledInstance(24, 24, Image.SCALE_SMOOTH)) }
    val model = object : DefaultTableModel(arrayOf("Nama", "Status", "Ceklis"), 0) {
        override fun isCellEditable(r: Int, c: Int) = false
        override fun getColumnClass(c: Int): Class<*> = if (c == 2) Icon::class.java else String::class.java
    }
    val table = JTable(model).apply { rowHeight = 30 }
    var shown = emptyList<ThrRecipient>()
    fun refresh() {
        val saved = thr.recipients()
        val ids = thr.programs().map { it.id }.toSet()
        val people = customers().map { ThrRecipient(0, it.id, it.name, it.phone, 0) }.toMutableList()
        saved.forEach { r -> if (people.none { thrSame(r, it) }) people.add(r.copy(programId = 0, givenAt = 0)) }
        shown = people.sortedBy { it.name.lowercase() }
        model.rowCount = 0
        shown.forEach { p ->
            val n = saved.count { it.programId in ids && thrSame(it, p) }
            model.addRow(arrayOf<Any?>(p.name, if (n > 0) "Sudah diberikan ($n jenis)" else "Belum diberikan", if (n > 0) icon else null))
        }
    }
    fun selected() = shown.getOrNull(table.selectedRow)
    refresh()
    return page(table, button("Centang THR") {
        val person = selected() ?: return@button info(table, "Pilih nama dulu.")
        val types = thr.programs()
        if (types.isEmpty()) return@button info(table, "Buat jenis THR dulu.")
        val old = types.map { t -> thr.recipients().firstOrNull { it.programId == t.id && thrSame(it, person) } }
        val boxes = types.mapIndexed { i, t -> JCheckBox("${t.title} - ${t.note}", old[i] != null) }
        val all = JCheckBox("Pilih semua")
        all.addActionListener { boxes.forEach { it.isSelected = all.isSelected } }
        if (!ask(table, person.name, all, *boxes.toTypedArray())) return@button
        val list = thr.recipients().filterNot { r -> types.any { it.id == r.programId } && thrSame(r, person) }.toMutableList()
        boxes.forEachIndexed { i, b ->
            if (b.isSelected) list.add(person.copy(programId = types[i].id, givenAt = old[i]?.givenAt ?: System.currentTimeMillis()))
        }
        if (person.customerId == 0L && list.none { it.programId == 0L && thrSame(it, person) }) list.add(person)
        thr.saveRecipients(list)
        refresh()
    }, button("Tambah Jenis THR") {
        val type = JComboBox(arrayOf("Uang Tunai", "Sembako", "Parsel", "Voucher Belanja", "Pakaian", "Lainnya")).apply { isEditable = true }
        val notes = JTextArea(6, 25)
        if (!ask(table, "Jenis THR", "Jenis", type, "Keterangan (satu per baris)", JScrollPane(notes))) return@button
        val name = type.selectedItem?.toString()?.trim().orEmpty()
        if (name.isEmpty()) return@button
        val all = thr.programs()
        val base = "$name ${Calendar.getInstance().get(Calendar.YEAR)}"
        var title = base
        var n = 2
        while (all.any { it.title.equals(title, true) }) title = "$base (${n++})"
        thr.savePrograms(all + ThrProgram(System.currentTimeMillis(), title, 0, notes.text.lines().filter { it.isNotBlank() }.joinToString(", ")))
        refresh()
    }, button("Hapus Jenis") {
        val types = thr.programs()
        if (types.isEmpty()) return@button
        if (!owner(table)) return@button
        val box = JComboBox(types.map { it.title }.toTypedArray())
        if (!ask(table, "Hapus Jenis THR", "Jenis beserta ceklisnya akan dihapus", box)) return@button
        val id = types[box.selectedIndex].id
        thr.savePrograms(types.filter { it.id != id })
        thr.saveRecipients(thr.recipients().filter { it.programId != id })
        refresh()
    }, button("Tambah Manual") {
        val name = JTextField()
        val phone = JTextField()
        if (!ask(table, "Penerima manual", "Nama", name, "No. HP", phone) || name.text.isBlank()) return@button
        val p = ThrRecipient(0, 0, name.text.trim(), phone.text.trim(), 0)
        if (shown.any { thrSame(p, it) || (it.name.equals(p.name, true) && it.phone == p.phone) }) return@button info(table, "Nama sudah ada.")
        thr.saveRecipients(thr.recipients() + p)
        refresh()
    }, button("Hapus THR") {
        val person = selected() ?: return@button
        if (!owner(table)) return@button
        if (!ask(table, "Hapus", "Hapus catatan THR ${person.name}?")) return@button
        thr.saveRecipients(thr.recipients().filterNot { thrSame(it, person) })
        refresh()
    })
}

fun textPage(): JPanel {
    val area = JTextArea().apply { font = Font(Font.MONOSPACED, Font.PLAIN, 16) }
    return JPanel(BorderLayout()).apply {
        add(JScrollPane(area))
        add(button("Cetak") {
            if (area.text.isNotBlank()) printSafely(area, EscPosBuilder().init().line(area.text).feed(4).build())
        }, BorderLayout.SOUTH)
    }
}

private val photoName = Regex("\\d+\\.jpg")

private val dataNames = listOf("products.tsv", "customers.tsv", "sales.txt", "debts.tsv", "thr_jenis.tsv", "thr_penerima.tsv", "expenses.tsv", "loyalty_settings.tsv", "point_adjust.tsv", "cash_float.tsv", "lost_items.tsv", "return_items.tsv", "supplier_debts.tsv", "stock_history.tsv", "activity_log.tsv", "pending_orders.tsv", "logo.png", "app_background.jpg")
    .flatMap { listOf(it, "eceran_$it") }

fun writeBackup(target: File) = ZipOutputStream(target.outputStream()).use { zip ->
    dataNames.map { File(dir, it) }.filter { it.exists() }.forEach {
        zip.putNextEntry(ZipEntry("files/${it.name}"))
        it.inputStream().use { input -> input.copyTo(zip) }
    }
    imageDir.listFiles()?.filter { it.name.matches(photoName) }?.forEach {
        zip.putNextEntry(ZipEntry("files/product_images/${it.name}"))
        it.inputStream().use { input -> input.copyTo(zip) }
    }
}

/** Menerima backup APK maupun desktop. Hanya file data yang dikenal yang diambil. */
fun restoreBackup(source: File): Int {
    val found = mutableMapOf<String, ByteArray>()
    val photos = mutableMapOf<String, ByteArray>()
    ZipFile(source).use { zip ->
        // Hanya nama angka.jpg yang diterima, jadi isi ZIP tidak bisa menulis ke luar folder.
        zip.entries().asSequence().filter { it.name.startsWith("files/product_images/") }.forEach {
            val name = it.name.removePrefix("files/product_images/")
            if (name.matches(photoName)) photos[name] = zip.getInputStream(it).readBytes()
        }
        dataNames.forEach { name -> zip.getEntry("files/$name")?.let { found[name] = zip.getInputStream(it).readBytes() } }
    }
    require(found.isNotEmpty()) { "Tidak ada data KasIm di file ini." }
    writeBackup(File(dir, "sebelum-restore-${System.currentTimeMillis()}.zip"))
    dataNames.forEach { File(dir, it).delete() }
    found.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
    imageDir.listFiles()?.filter { it.name.matches(photoName) }?.forEach { it.delete() }
    photos.forEach { (name, bytes) -> File(imageDir, name).writeBytes(bytes) }
    products = loadProducts()
    return found.size
}

fun backupDialog(parent: Component) {
    val options = arrayOf("Backup", "Restore")
    val pick = JOptionPane.showOptionDialog(parent, "Backup & Restore data PC", "Backup & Restore", 0, 3, null, options, options[0])
    if (pick < 0) return
    val chooser = JFileChooser().apply { selectedFile = File("kasim-backup-pc.zip") }
    val result = if (pick == 0) chooser.showSaveDialog(parent) else chooser.showOpenDialog(parent)
    if (result != JFileChooser.APPROVE_OPTION) return
    try {
        if (pick == 0) { writeBackup(chooser.selectedFile); remember("backup", today()); info(parent, "Backup tersimpan.") }
        else if (ask(parent, "Restore", "Data di PC akan diganti dengan isi backup. Lanjutkan?"))
            info(parent, "${restoreBackup(chooser.selectedFile)} file data dipulihkan.")
    } catch (e: Exception) { info(parent, "Gagal: ${e.message}") }
}

fun storeTypeDialog(parent: Component) {
    val box = JComboBox(arrayOf("Grosir", "Eceran")).apply { selectedIndex = if (StoreType.isGrosir) 0 else 1 }
    if (!ask(parent, "Jenis Toko", "Sekarang: ${StoreType.displayName}. Data grosir dan eceran terpisah", box)) return
    StoreType.current = if (box.selectedIndex == 0) StoreType.GROSIR else StoreType.ECERAN
    settings["type"] = StoreType.current
    File(dir, "settings.txt").writer().use { settings.store(it, null) }
    products = loadProducts()
    info(parent, "Jenis toko sekarang: ${StoreType.displayName}")
}
