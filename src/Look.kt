import com.printerstruk.app.printer.*
import java.awt.*
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.*
import javax.swing.filechooser.FileNameExtensionFilter

val logoFile get() = File(dir, "logo.png")
val backgroundFile get() = File(dir, "app_background.jpg")

private fun pickImage(parent: Component): BufferedImage? {
    val chooser = JFileChooser().apply { fileFilter = FileNameExtensionFilter("Gambar (jpg, png)", "jpg", "jpeg", "png") }
    if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return null
    return runCatching { ImageIO.read(chooser.selectedFile) }.getOrNull() ?: run { info(parent, "File bukan gambar yang didukung."); null }
}

/** Logo hitam-putih untuk dicetak di atas struk; null bila belum ada atau dimatikan. */
fun logoForReceipt(): MonoImage? {
    if (settings.getProperty("logo-on", "1") != "1" || !logoFile.exists()) return null
    val image = runCatching { ImageIO.read(logoFile) }.getOrNull() ?: return null
    val max = if (paper().columns <= 32) 384 else 576
    val w = minOf(image.width, max)
    val h = maxOf(1, image.height * w / image.width)
    val argb = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().apply { color = Color.WHITE; fillRect(0, 0, w, h); drawImage(image, 0, 0, w, h, null); dispose() }
    }
    return MonoImage.fromArgb(argb.getRGB(0, 0, w, h, null, 0, w), w, h, false)
}

fun logoDialog(parent: Component) {
    if (!owner(parent)) return
    val on = JCheckBox("Cetak logo di atas struk", settings.getProperty("logo-on", "1") == "1")
    val actions = arrayOf("Simpan pengaturan", "Pilih logo baru", "Hapus logo")
    val status = if (logoFile.exists()) "Logo tersimpan." else "Belum ada logo."
    val pick = JOptionPane.showOptionDialog(parent, arrayOf<Any>(status, on), "Logo Toko", 0, JOptionPane.PLAIN_MESSAGE, null, actions, actions[0])
    if (pick < 0) return
    remember("logo-on", if (on.isSelected) "1" else "0")
    when (pick) {
        1 -> pickImage(parent)?.let { src ->
            // Disimpan hitam-putih lebar maksimal 384 titik, sama dengan cara APK.
            val w = minOf(src.width, 384)
            val h = maxOf(1, src.height * w / src.width)
            val argb = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).apply {
                createGraphics().apply { color = Color.WHITE; fillRect(0, 0, w, h); drawImage(src, 0, 0, w, h, null); dispose() }
            }
            val mono = MonoImage.fromArgb(argb.getRGB(0, 0, w, h, null, 0, w), w, h, true)
            val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until h) for (x in 0 until w) out.setRGB(x, y, if (mono.isBlack(x, y)) 0 else 0xFFFFFF)
            ImageIO.write(out, "png", logoFile)
            info(parent, "Logo tersimpan (${w} x ${h} titik).")
        }
        2 -> { logoFile.delete(); info(parent, "Logo dihapus.") }
    }
}

fun backgroundDialog(parent: Component) {
    val actions = arrayOf("Pilih gambar", "Hapus latar", "Tutup")
    val pick = JOptionPane.showOptionDialog(parent, if (backgroundFile.exists()) "Latar belakang aktif." else "Belum ada latar belakang.",
        "Latar Belakang", 0, JOptionPane.PLAIN_MESSAGE, null, actions, actions[2])
    when (pick) {
        0 -> pickImage(parent)?.let { src ->
            val ratio = minOf(1.0, 1600.0 / maxOf(src.width, src.height))
            val w = (src.width * ratio).toInt().coerceAtLeast(1); val h = (src.height * ratio).toInt().coerceAtLeast(1)
            val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            out.createGraphics().apply { drawImage(src, 0, 0, w, h, null); dispose() }
            ImageIO.write(out, "jpg", backgroundFile)
        }
        1 -> backgroundFile.delete()
    }
}

/** Panel yang menggambar latar belakang (diredupkan agar menu tetap terbaca). */
class BackgroundPanel : JPanel(BorderLayout()) {
    private val image = backgroundFile.takeIf { it.exists() }?.let { runCatching { ImageIO.read(it) }.getOrNull() }
    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        image?.let {
            g.drawImage(it, 0, 0, width, height, null)
            g.color = Color(0, 0, 0, 150); g.fillRect(0, 0, width, height)
        }
    }
}
