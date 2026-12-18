import com.printerstruk.app.printer.*
import java.awt.Component
import java.awt.Desktop
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import javax.imageio.ImageIO
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

fun imagePrintDialog(parent: Component) {
    val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter("Gambar (jpg, png)", "jpg", "jpeg", "png") }
    if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return
    val source = runCatching { ImageIO.read(chooser.selectedFile) }.getOrNull() ?: return info(parent, "File bukan gambar yang didukung.")
    val dither = JCheckBox("Titik halus (cocok untuk foto)", true)
    if (!ask(parent, "Cetak Gambar", dither)) return
    val width = if (paper().columns <= 32) 384 else 576
    val height = (source.height * width.toDouble() / source.width).toInt().coerceIn(1, 4000)
    val rgb = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    rgb.createGraphics().apply {
        color = java.awt.Color.WHITE; fillRect(0, 0, width, height)
        drawImage(source, 0, 0, width, height, null); dispose()
    }
    val mono = MonoImage.fromArgb(rgb.getRGB(0, 0, width, height, null, 0, width), width, height, dither.isSelected)
    printSafely(parent, EscPosBuilder().init().align(Align.CENTER).image(mono).feed(4).build())
}

fun storeNameDialog(parent: Component) {
    val name = JTextField(settings.getProperty("store", "Toko Saya"), 20)
    if (!owner(parent) || !ask(parent, "Nama Toko", "Nama toko (tampil di struk)", name) || name.text.isBlank()) return
    remember("store", name.text.trim())
}

fun openLink(parent: Component, url: String) {
    try { Desktop.getDesktop().browse(URI(url)) } catch (e: Exception) { info(parent, "Tidak bisa membuka $url") }
}

fun guideDialog(parent: Component) = info(parent, """
    Panduan singkat KasIm Desktop

    1. Beranda: ketuk menu. Kas Kasir di atas adalah perkiraan uang di laci.
    2. Pilih jenis toko (Grosir/Eceran) di menu Jenis Toko; tulisannya tampil di menunya.
    3. Isi produk lebih dulu (Pcs/Pack/Dus, banding, kedaluwarsa, foto), lalu pelanggan.
    4. Transaksi: scan barcode atau ketik nama, Enter, lalu Bayar & Cetak.
    5. Hutang/cicilan: pilih pelanggan, isi DP, klik Hutang / Cicilan.
    6. Backup & Restore membaca backup dari aplikasi HP.
    7. Printer: USB pilih nama printer; Bluetooth ketik port COM (mis. COM5).
""".trimIndent())
