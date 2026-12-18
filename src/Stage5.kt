import com.printerstruk.app.loyalty.*
import com.printerstruk.app.printer.*
import java.awt.Component
import com.printerstruk.app.product.Product
import javax.swing.*

fun loyaltyDialog(parent: Component) {
    val store = LoyaltyStore(dir)
    val s = store.load()
    val points = JCheckBox("Aktifkan poin", s.pointsEnabled)
    val earn = JTextField(s.earnPerPoint.toString())
    val value = JTextField(s.pointValue.toString())
    val min = JTextField(s.minRedeem.toString())
    val max = JTextField(s.maxRedeemPercent.toString())
    val discounts = JCheckBox("Aktifkan diskon", s.discountEnabled)
    val remove = JComboBox((listOf("-") + s.discounts.map { it.label(::rp) }).toTypedArray())
    val name = JTextField()
    val type = JComboBox(DiscountType.values())
    val amount = JTextField()
    if (!ask(parent, "Poin & Diskon", points, "Belanja per 1 poin", earn, "Nilai 1 poin (Rp)", value, "Minimal tukar (poin)", min,
            "Maksimal dibayar poin (%)", max, discounts, "Hapus diskon", remove, "Diskon baru: nama", name, type, "Besar diskon", amount)) return
    val list = s.discounts.filterIndexed { i, _ -> i != remove.selectedIndex - 1 }.toMutableList()
    val number = amount.text.trim().toLongOrNull()
    if (name.text.isNotBlank()) {
        if (number == null || number <= 0) return info(parent, "Besar diskon harus angka. Tidak ada yang disimpan.")
        list.add(Discount(store.nextDiscountId(s), name.text.trim(), type.selectedItem as DiscountType, number))
    }
    store.save(s.copy(
        pointsEnabled = points.isSelected,
        earnPerPoint = earn.text.trim().toLongOrNull()?.coerceAtLeast(1) ?: s.earnPerPoint,
        pointValue = value.text.trim().toLongOrNull()?.coerceAtLeast(1) ?: s.pointValue,
        minRedeem = min.text.trim().toIntOrNull()?.coerceAtLeast(1) ?: s.minRedeem,
        maxRedeemPercent = max.text.trim().toIntOrNull()?.coerceIn(1, 100) ?: s.maxRedeemPercent,
        discountEnabled = discounts.isSelected,
        discounts = list
    ))
}

/** Memakai perintah QR / Code128 bawaan printer (ESC/POS). */
fun codeDialog(parent: Component) {
    val type = JComboBox(arrayOf("QR", "Barcode (Code128)"))
    val text = JTextField(30)
    if (!ask(parent, "QR / Barcode", "Jenis", type, "Isi", text)) return
    val data = EscPosBuilder.encode(text.text.trim())
    if (data.isEmpty()) return
    fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    val body = if (type.selectedIndex == 0) {
        if (data.size > 500) return info(parent, "Isi QR terlalu panjang.")
        val length = data.size + 3
        bytes(0x1D, 0x28, 0x6B, 3, 0, 49, 67, 6) +
            bytes(0x1D, 0x28, 0x6B, length and 0xFF, length shr 8, 49, 80, 48) + data +
            bytes(0x1D, 0x28, 0x6B, 3, 0, 49, 81, 48)
    } else {
        if (data.size > 30) return info(parent, "Barcode maksimal 30 karakter.")
        val code = "{B".toByteArray() + text.text.trim().replace("{", "{{").let { EscPosBuilder.encode(it) }
        bytes(0x1D, 0x68, 80, 0x1D, 0x77, 2, 0x1D, 0x48, 2, 0x1D, 0x6B, 73, code.size) + code
    }
    printSafely(parent, bytes(0x1B, 0x40, 0x1B, 0x61, 1) + body + bytes(0x1B, 0x64, 4))
}

/** Hanya produk yang stoknya dihitung. Angka dalam satuan dasar. */
fun stockPage(onlyLow: Boolean): JPanel {
    val model = tableModel("Produk", "Stok", "Keterangan")
    val table = JTable(model)
    var shown = emptyList<Product>()
    fun refresh() {
        shown = products.filter { it.trackStock && (!onlyLow || it.stock <= 5) }.sortedBy { if (onlyLow) "%09d".format(it.stock) else it.name.lowercase() }
        model.rowCount = 0
        shown.forEach { model.addRow(arrayOf(it.name, it.stock, if (it.stock <= 0) "Habis" else if (it.stock <= 5) "Menipis" else "Aman")) }
    }
    refresh()
    return page(table, button("Isi stok fisik") {
        val p = shown.getOrNull(table.selectedRow) ?: return@button info(table, "Pilih produk dulu.")
        if (!owner(table)) return@button
        val typed = JOptionPane.showInputDialog(table, "Jumlah stok ${p.name} saat ini", p.stock) ?: return@button
        val count = typed.trim().toIntOrNull()?.takeIf { it >= 0 } ?: return@button info(table, "Stok harus angka 0 atau lebih.")
        runCatching { stockLog.add(p.id, p.name, "Cek stok", count - p.stock, p.stock, count, "Cek stok desktop") }
        saveProducts(products.map { if (it.id == p.id) it.copy(stock = count) else it })
        remember("stockCheck", today())
        refresh()
    })
}
