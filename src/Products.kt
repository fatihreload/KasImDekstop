import com.printerstruk.app.product.*
import com.printerstruk.app.store.StoreType
import java.awt.*
import java.io.File
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter
import javax.swing.table.DefaultTableModel

private fun showDate(iso: String) = ExpiryOps.display(iso)

/** dd/MM/yyyy menjadi yyyy-MM-dd; "" bila kosong, null bila salah. */
fun readDate(text: String): String? {
    if (text.isBlank()) return ""
    val m = Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").matchEntire(text.trim()) ?: return null
    val (d, mo, y) = m.destructured
    return ExpiryOps.format(y.toInt(), mo.toInt(), d.toInt()).takeIf { ExpiryOps.parse(it) != null }
}

fun productForm(parent: Component, old: Product?): Boolean {
    val grosir = StoreType.isGrosir
    val panel = JPanel(GridLayout(0, 2, 8, 4))
    fun <T : JComponent> line(label: String, c: T): T { panel.add(JLabel(label)); panel.add(c); return c }
    fun text(label: String, value: String) = line(label, JTextField(value, 14))
    fun number(label: String, value: Number?) = text(label, value?.takeIf { it.toLong() > 0 }?.toString() ?: "")

    val name = text("Nama produk", old?.name ?: "")
    val category = text("Kategori", old?.category ?: "")
    val barcode = text("Barcode", old?.barcode ?: "")
    val sellBase = JCheckBox("Jual satuan Pcs", old?.sellBase ?: true)
    if (grosir) line("Satuan", sellBase)
    val price = number("Harga jual ${StoreType.baseLabel}", old?.price)
    val cost = number("Modal ${StoreType.baseLabel}", old?.cost)
    val packQty = if (grosir) number("Pack: isi (Pcs)", old?.packQty) else null
    val packPrice = if (grosir) number("Pack: harga jual", old?.packPrice) else null
    val packCost = if (grosir) number("Pack: modal", old?.packCost) else null
    val dusQty = if (grosir) number("Dus: isi (Pcs)", old?.dusQty) else null
    val dusPackQty = if (grosir) number("Dus: isi Pack (bila Pcs tidak dijual)", old?.dusPackQty) else null
    val dusPrice = if (grosir) number("Dus: harga jual", old?.dusPrice) else null
    val dusCost = if (grosir) number("Dus: modal", old?.dusCost) else null
    val discount = if (grosir) number("Diskon Dus (%)", old?.discountPercent) else null
    val bandingQty = number("Banding: jumlah", old?.bandingQty)
    val bandingPrice = number("Banding: harga", old?.bandingPrice)
    val stock = text("Stok (kosong = tidak dihitung)", if (old?.trackStock == true) old.stock.toString() else "")
    val expiry = text("Kedaluwarsa (hari/bulan/tahun)", old?.let { showDate(it.expiry) } ?: "")

    var picked: File? = null
    var removePhoto = false
    val photo = JLabel(old?.let { thumbnail(it.id) })
    line("Foto", JPanel(FlowLayout(FlowLayout.LEFT)).apply {
        add(photo)
        add(button("Pilih") {
            val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter("Gambar (jpg, png)", "jpg", "jpeg", "png") }
            if (chooser.showOpenDialog(panel) == JFileChooser.APPROVE_OPTION) {
                picked = chooser.selectedFile; removePhoto = false
                photo.icon = null; photo.text = chooser.selectedFile.name
            }
        })
        if (old != null) add(button("Putar") { runCatching { rotatePhoto(old.id) }; photo.icon = thumbnail(old.id) })
        add(button("Hapus") { picked = null; removePhoto = true; photo.icon = null; photo.text = "" })
    })

    val scroll = JScrollPane(panel).apply { preferredSize = Dimension(620, 480); verticalScrollBar.unitIncrement = 16 }
    while (ask(parent, "Produk - Toko ${StoreType.displayName}", scroll)) {
        var bad = false
        fun read(f: JTextField?, keep: Long): Long {
            if (f == null) return keep
            val t = f.text.trim()
            if (t.isEmpty()) return 0
            return t.toLongOrNull()?.takeIf { it in 0..999_999_999_999L } ?: run { bad = true; 0L }
        }
        val date = readDate(expiry.text)
        val stockText = stock.text.trim()
        val base = old ?: Product((products.maxOfOrNull { it.id } ?: 0L) + 1, "", 0L)
        var p = base.copy(
            name = name.text.trim(), category = category.text.trim(), barcode = barcode.text.trim(),
            sellBase = if (grosir) sellBase.isSelected else base.sellBase,
            price = read(price, 0), cost = read(cost, 0),
            packQty = read(packQty, base.packQty.toLong()).toInt(), packPrice = read(packPrice, base.packPrice), packCost = read(packCost, base.packCost),
            dusQty = read(dusQty, base.dusQty.toLong()).toInt(), dusPackQty = read(dusPackQty, base.dusPackQty.toLong()).toInt(),
            dusPrice = read(dusPrice, base.dusPrice), dusCost = read(dusCost, base.dusCost),
            discountPercent = read(discount, base.discountPercent.toLong()).toInt(),
            bandingQty = read(bandingQty, 0).toInt(), bandingPrice = read(bandingPrice, 0),
            trackStock = stockText.isNotEmpty(), stock = stockText.toIntOrNull() ?: 0, expiry = date ?: ""
        )
        if (!p.sellsBase) p = p.copy(price = p.pricePerBase)
        val error = when {
            p.name.isEmpty() -> "Nama produk belum diisi."
            bad || (stockText.isNotEmpty() && (stockText.toIntOrNull() ?: -1) < 0) -> "Harga, isi, dan stok harus angka."
            date == null -> "Tanggal kedaluwarsa salah. Contoh: 31/12/2027."
            grosir && p.packPrice > 0 && !p.hasPack -> "Isi Pack belum benar."
            grosir && p.dusPrice > 0 && !p.hasDus -> "Isi Dus belum benar."
            grosir && !p.sellBase && !p.hasMultiUnit -> "Isi Pack atau Dus, atau centang Jual satuan Pcs."
            grosir && !p.sellsBase && p.hasPack && p.hasDus && p.dusPackQty < 1 -> "Isi jumlah Pack dalam 1 Dus."
            p.discountPercent !in 0..100 -> "Diskon Dus 0 sampai 100."
            p.price <= 0 -> "Harga jual belum diisi."
            (p.bandingQty > 0 || p.bandingPrice > 0) && !p.hasBanding -> "Banding: jumlah minimal 2 dan harganya harus lebih murah dari harga biasa."
            p.barcode.isNotEmpty() && products.any { it.id != p.id && it.barcode == p.barcode } -> "Barcode sudah dipakai produk lain."
            else -> null
        }
        if (error != null) { info(parent, error); continue }
        saveProducts(products.filter { it.id != p.id } + p)
        if (removePhoto) photoFile(p.id).delete()
        picked?.let { savePhoto(parent, it, p.id) }
        return true
    }
    return false
}

fun productPage(): JPanel {
    val model = object : DefaultTableModel(arrayOf("Foto", "Nama", "Satuan & harga", "Banding", "Stok", "Kedaluwarsa"), 0) {
        override fun isCellEditable(r: Int, c: Int) = false
        override fun getColumnClass(c: Int): Class<*> = if (c == 0) Icon::class.java else Any::class.java
    }
    val table = JTable(model).apply { rowHeight = 52 }
    listOf(60, 180, 380, 140, 60, 100).forEachIndexed { i, w -> table.columnModel.getColumn(i).preferredWidth = w }
    val search = JTextField(20)
    var shown = emptyList<Product>()
    fun refresh() {
        shown = products.filter { it.name.contains(search.text, true) || it.barcode.contains(search.text) }
        model.rowCount = 0
        shown.forEach { p ->
            model.addRow(arrayOf<Any?>(thumbnail(p.id), p.name, p.sellUnits().joinToString(" | ") { "${it.label} ${rp(it.price)}" },
                if (p.hasBanding) "${p.bandingQty} = ${rp(p.bandingPrice)}" else "-", if (p.trackStock) p.stock else "-", showDate(p.expiry)))
        }
    }
    fun selected() = shown.getOrNull(table.selectedRow)
    search.addCaretListener { refresh() }
    refresh()
    return page(table, JLabel("Cari"), search,
        button("Tambah") { if (owner(table) && productForm(table, null)) refresh() },
        button("Ubah") {
            val p = selected() ?: return@button info(table, "Pilih produk dulu.")
            if (owner(table)) { productForm(table, p); refresh() }
        },
        button("Hapus") {
            val p = selected() ?: return@button info(table, "Pilih produk dulu.")
            if (owner(table) && ask(table, "Hapus", "Hapus ${p.name}?")) {
                saveProducts(products.filter { it.id != p.id }); photoFile(p.id).delete(); refresh()
            }
        })
}
