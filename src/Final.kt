import com.printerstruk.app.printer.*
import com.printerstruk.app.management.ExpenseStore
import com.printerstruk.app.sales.CreditSales
import java.awt.Component
import java.awt.Desktop
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.*
import javax.imageio.ImageIO
import javax.swing.*

// ---------- Modal Kas Harian ----------
fun cashDialog(parent: Component) {
    val opening = cashFloats.get(today())?.opening
    val input = JTextField(opening?.toString() ?: "")
    if (!owner(parent) || !ask(parent, "Modal Kas Harian", "Perkiraan uang di laci sekarang: ${rp(cashInDrawer())}", "Modal awal hari ini (Rp)", input)) return
    val value = input.text.trim().toLongOrNull()?.takeIf { it in 0..999_999_999_999L } ?: return info(parent, "Modal harus angka.")
    cashFloats.saveOpening(today(), value, "", "")
}

// ---------- Manajemen Kasir (mode akun tunggal, seperti APK) ----------
fun cashierDialog(parent: Component) {
    val name = JTextField(settings.getProperty("cashier", ""), 18)
    val actions = arrayOf("Simpan nama", "Kelola PIN", "Tutup")
    if (!owner(parent)) return
    when (JOptionPane.showOptionDialog(parent, arrayOf<Any>("Mode akun tunggal. Pengaturan penting dilindungi PIN pemilik.", "Nama kasir/pemilik", name),
        "Manajemen Kasir", 0, JOptionPane.PLAIN_MESSAGE, null, actions, actions[0])) {
        0 -> remember("cashier", name.text.trim())
        1 -> pinDialog(parent)
    }
}

// ---------- Asisten Suara Kasir (suara bawaan Windows) ----------
fun speak(text: String) {
    if (settings.getProperty("voice") != "1") return
    val safe = text.filter { it.isLetterOrDigit() || it == ' ' || it == '.' || it == ',' }
    Thread {
        runCatching {
            ProcessBuilder("powershell", "-NoProfile", "-Command",
                "Add-Type -AssemblyName System.Speech; (New-Object System.Speech.Synthesis.SpeechSynthesizer).Speak('$safe')")
                .redirectErrorStream(true).start().waitFor()
        }
    }.apply { isDaemon = true; start() }
}

fun voiceDialog(parent: Component) {
    val on = JCheckBox("Ucapkan total dan kembalian setelah pembayaran", settings.getProperty("voice") == "1")
    if (!ask(parent, "Asisten Suara Kasir", on, "Memakai suara bawaan Windows.")) return
    remember("voice", if (on.isSelected) "1" else "0")
    if (on.isSelected) speak("Asisten suara kasir aktif")
}

// ---------- Telegram: kirim laporan ke bot ----------
private fun todayReport(): String {
    val list = CreditSales.expand(sales.all(), debts.all()).filter { today() == java.text.SimpleDateFormat("yyyy-MM-dd").format(java.util.Date(it.time)) }
    val low = products.filter { it.trackStock && it.stock <= 5 }
    return buildString {
        append("Laporan ${settings.getProperty("store", "Toko")} ${today()}\n")
        append("Transaksi: ${list.count { !it.isInstallment }}\nOmzet: ${rp(list.sumOf { it.salesRevenue })}\nLaba: ${rp(list.sumOf { it.salesProfit })}\n")
        append("Kas laci: ${rp(cashInDrawer())}\nSisa piutang: ${rp(debts.all().sumOf { it.remaining })}")
        if (low.isNotEmpty()) append("\nStok menipis: " + low.take(10).joinToString(", ") { "${it.name} (${it.stock})" })
    }
}

fun telegramDialog(parent: Component) {
    val token = JPasswordField(settings.getProperty("tg-token", ""), 24)
    val chat = JTextField(settings.getProperty("tg-chat", ""), 24)
    val actions = arrayOf("Simpan", "Simpan & kirim laporan hari ini", "Tutup")
    if (!owner(parent)) return
    val pick = JOptionPane.showOptionDialog(parent, arrayOf<Any>("Token bot (dari @BotFather)", token, "Chat ID tujuan", chat,
        "Token disimpan di komputer ini tanpa enkripsi."), "Telegram", 0, JOptionPane.PLAIN_MESSAGE, null, actions, actions[0])
    if (pick !in 0..1) return
    val t = String(token.password).trim(); val c = chat.text.trim()
    if (!Regex("\\d{5,}:[A-Za-z0-9_-]{20,}").matches(t) || !Regex("-?\\d{4,}").matches(c)) return info(parent, "Token atau Chat ID tidak valid.")
    remember("tg-token", t); remember("tg-chat", c)
    if (pick == 1) Thread {
        val message = runCatching {
            val body = "chat_id=${URLEncoder.encode(c, "UTF-8")}&text=${URLEncoder.encode(todayReport(), "UTF-8")}"
            val request = HttpRequest.newBuilder(URI("https://api.telegram.org/bot$t/sendMessage"))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build()
            val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() == 200) "Laporan terkirim." else "Telegram menolak (kode ${response.statusCode()}). Periksa token dan Chat ID."
        }.getOrElse { "Gagal terhubung: ${it.javaClass.simpleName}" }
        SwingUtilities.invokeLater { info(parent, message) }
    }.start()
}

// ---------- Upload Dokumen / Cetak dari Chrome ----------
fun documentDialog(parent: Component) {
    val chooser = JFileChooser()
    if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return
    val file = chooser.selectedFile
    when (file.extension.lowercase()) {
        "txt" -> printSafely(parent, EscPosBuilder().init().line(file.readText().take(20_000)).feed(4).build())
        "jpg", "jpeg", "png" -> {
            val src = runCatching { ImageIO.read(file) }.getOrNull() ?: return info(parent, "Gambar tidak bisa dibaca.")
            val w = if (paper().columns <= 32) 384 else 576
            val h = (src.height * w.toDouble() / src.width).toInt().coerceIn(1, 4000)
            val argb = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
                createGraphics().apply { color = java.awt.Color.WHITE; fillRect(0, 0, w, h); drawImage(src, 0, 0, w, h, null); dispose() }
            }
            val mono = MonoImage.fromArgb(argb.getRGB(0, 0, w, h, null, 0, w), w, h, true)
            printSafely(parent, EscPosBuilder().init().align(Align.CENTER).image(mono).feed(4).build())
        }
        else -> if (ask(parent, "Cetak Dokumen", "${file.name} dicetak lewat printer bawaan Windows (bukan printer struk). Lanjutkan?"))
            runCatching { Desktop.getDesktop().print(file) }.onFailure { info(parent, "Tidak bisa mencetak: ${it.message}") }
    }
}

fun chromeDialog(parent: Component) {
    val url = JTextField("https://", 30)
    if (!ask(parent, "Cetak dari Chrome", "Alamat halaman", url, "Halaman dibuka di browser. Cetak dengan Ctrl+P lalu pilih printer.")) return
    val text = url.text.trim()
    if (!Regex("https?://\\S+").matches(text)) return info(parent, "Alamat harus diawali http:// atau https://")
    openLink(parent, text)
}

// ---------- Scan Struk Pembelian (input manual dari struk pemasok) ----------
fun purchaseDialog(parent: Component) {
    val lines = JTextArea(8, 36)
    val expense = JCheckBox("Catat sebagai pengeluaran 'Pembelian stok'", true)
    if (!owner(parent) || !ask(parent, "Struk Pembelian", "Satu baris per barang: barcode atau nama, jumlah, modal per satuan dasar\\nContoh: Gula, 10, 12000".replace("\\n", "\n"),
            JScrollPane(lines), expense)) return
    data class Row(val productId: Long, val name: String, val qty: Int, val cost: Long)
    val rows = mutableListOf<Row>()
    for (line in lines.text.lines().filter { it.isNotBlank() }) {
        val p = line.split(',').map { it.trim() }
        val qty = p.getOrNull(1)?.toIntOrNull(); val cost = p.getOrNull(2)?.toLongOrNull()
        val found = products.filter { it.barcode == p[0] }.ifEmpty { products.filter { it.name.equals(p[0], true) } }
            .ifEmpty { products.filter { it.name.contains(p[0], true) } }
        if (p.size != 3 || qty == null || qty < 1 || cost == null || cost < 0) return info(parent, "Baris salah: \"$line\"")
        if (found.size != 1) return info(parent, "\"${p[0]}\" ${if (found.isEmpty()) "tidak ditemukan" else "cocok dengan ${found.size} produk"}. Tidak ada yang disimpan.")
        rows.add(Row(found[0].id, found[0].name, qty, cost))
    }
    if (rows.isEmpty()) return
    val total = rows.sumOf { it.qty * it.cost }
    if (!ask(parent, "Konfirmasi", rows.joinToString("\n") { "${it.name}: +${it.qty} @ ${rp(it.cost)}" } + "\nTotal ${rp(total)}")) return
    runCatching {
        rows.forEach { r ->
            val p = products.first { it.id == r.productId }
            if (p.trackStock) stockLog.add(p.id, p.name, "Pembelian", r.qty, p.stock, p.stock + r.qty, "Struk pembelian")
        }
        saveProducts(products.map { p ->
            val r = rows.filter { it.productId == p.id }
            if (r.isEmpty()) p else p.copy(cost = r.last().cost, stock = if (p.trackStock) p.stock + r.sumOf { it.qty } else p.stock)
        })
        if (expense.isSelected) ExpenseStore(dir).add("Pembelian stok", "Struk pembelian ${rows.size} barang", total)
    }.onSuccess { info(parent, "Tersimpan. Stok dan modal diperbarui.") }.onFailure { info(parent, "Gagal menyimpan: ${it.message}") }
}

fun activationInfo(parent: Component) = info(parent, "Aktivasi dinonaktifkan selama versi desktop dikembangkan.\nDaftar kode aktivasi akan dinyalakan setelah semua tahap selesai.")
