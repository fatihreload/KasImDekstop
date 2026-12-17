import com.printerstruk.app.management.ExpenseStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import javax.swing.*

private class Line(val id: Long, val time: Long, val kind: String, val text: String, val amount: Long, val deletable: Boolean)

private fun csv(v: String): String {
    // Awalan ' mencegah teks dibaca sebagai rumus oleh Excel.
    val safe = if (v.firstOrNull() in listOf('=', '+', '-', '@')) "'$v" else v
    return "\"" + safe.replace("\"", "\"\"") + "\""
}

fun archivePage(): JPanel {
    val date = SimpleDateFormat("dd/MM/yyyy").apply { isLenient = false }
    val kind = JComboBox(arrayOf("Penjualan", "Pengeluaran"))
    val start = JTextField(date.format(Date(System.currentTimeMillis() - 6 * 86_400_000L)), 9)
    val end = JTextField(date.format(Date()), 9)
    val query = JTextField(12)
    val model = tableModel("Waktu", "Jenis", "Rincian", "Nominal")
    val table = JTable(model)
    var shown = emptyList<Line>()
    fun search() {
        val from = runCatching { date.parse(start.text.trim()).time }.getOrNull()
        val to = runCatching { date.parse(end.text.trim()).time + 86_399_999L }.getOrNull()
        if (from == null || to == null || from > to) return info(table, "Tanggal salah. Format: dd/MM/yyyy.")
        val rows = if (kind.selectedIndex == 0) sales.all().map { s ->
            Line(s.id, s.time, "Penjualan", "${s.receiptNo} ${s.customerName} " + s.items.joinToString(", ") { "${it.name} x${it.qty}" }, s.total,
                // Transaksi hutang dan berpoin tidak dihapus agar sisa hutang dan saldo poin tetap benar.
                s.paid != null && s.pointsUsed == 0 && s.pointsEarned == 0)
        } else ExpenseStore(dir).all().map { Line(it.id, it.time, "Pengeluaran", "${it.category} ${it.note}", it.amount, true) }
        shown = rows.filter { it.time in from..to && it.text.contains(query.text.trim(), true) }.sortedBy { it.time }
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(day(it.time), it.kind, it.text, rp(it.amount))) }
    }
    fun export(file: File) = file.writeText("Waktu,Jenis,Rincian,Nominal\n" +
        shown.joinToString("\n") { "${csv(day(it.time))},${csv(it.kind)},${csv(it.text)},${it.amount}" })
    kind.addActionListener { search() }
    search()
    return page(table, kind, start, JLabel("s/d"), end, query, button("Cari") { search() }, button("Ekspor CSV") {
        val chooser = JFileChooser().apply { selectedFile = File("arsip-kasim.csv") }
        if (chooser.showSaveDialog(table) == JFileChooser.APPROVE_OPTION)
            runCatching { export(chooser.selectedFile) }.onSuccess { info(table, "Arsip tersimpan.") }.onFailure { info(table, "Gagal: ${it.message}") }
    }, button("Hapus hasil") {
        val ids = shown.filter { it.deletable }.map { it.id }.toSet()
        if (ids.isEmpty()) return@button info(table, "Tidak ada yang bisa dihapus.")
        if (!owner(table) || !ask(table, "Hapus", "Hapus ${ids.size} data? ${shown.size - ids.size} transaksi hutang/poin dilewati.")) return@button
        try {
            writeBackup(File(dir, "sebelum-hapus-${System.currentTimeMillis()}.zip"))
            if (kind.selectedIndex == 0) sales.delete(ids) else ExpenseStore(dir).let { store -> ids.forEach { store.delete(it) } }
            info(table, "Data dihapus. Salinan sebelum dihapus disimpan di ${dir.absolutePath}")
        } catch (e: Exception) { info(table, "Gagal menghapus: ${e.message}") }
        search()
    })
}
