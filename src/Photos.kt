import java.awt.Color
import java.awt.Component
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.*

/** Sama dengan APK: product_images/<id produk>.jpg */
val imageDir get() = File(dir, "product_images").apply { mkdirs() }
fun photoFile(id: Long) = File(imageDir, "$id.jpg")

fun thumbnail(id: Long): ImageIcon? {
    val image = photoFile(id).takeIf { it.exists() }?.let { runCatching { ImageIO.read(it) }.getOrNull() } ?: return null
    return ImageIcon(scaled(image, 48))
}

private fun scaled(source: BufferedImage, max: Int, turn: Boolean = false): BufferedImage {
    val ratio = minOf(1.0, max.toDouble() / maxOf(source.width, source.height))
    val w = (source.width * ratio).toInt().coerceAtLeast(1)
    val h = (source.height * ratio).toInt().coerceAtLeast(1)
    val out = BufferedImage(if (turn) h else w, if (turn) w else h, BufferedImage.TYPE_INT_RGB)
    val g = out.createGraphics()
    g.color = Color.WHITE
    g.fillRect(0, 0, out.width, out.height)
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
    if (turn) { g.translate(h, 0); g.rotate(Math.PI / 2) }
    g.drawImage(source, 0, 0, w, h, null)
    g.dispose()
    return out
}

fun savePhoto(parent: Component, source: File, id: Long) {
    try {
        val image = ImageIO.read(source) ?: return info(parent, "File bukan gambar yang didukung.")
        ImageIO.write(scaled(image, 600), "jpg", photoFile(id))
    } catch (e: Exception) { info(parent, "Gagal menyimpan foto: ${e.message}") }
}

fun rotatePhoto(id: Long) {
    val image = photoFile(id).takeIf { it.exists() }?.let { ImageIO.read(it) } ?: return
    ImageIO.write(scaled(image, 600, turn = true), "jpg", photoFile(id))
}
