import java.awt.Component
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import javax.swing.*

fun today(): String = SimpleDateFormat("yyyy-MM-dd").format(Date())

fun remember(key: String, value: String) {
    settings[key] = value
    File(dir, "settings.txt").writer().use { settings.store(it, null) }
}

private class Check(val ok: Boolean, val title: String, val detail: String)

fun checklistDialog(parent: Component) {
    val phases = arrayOf("Cek Buka Toko", "Cek Tutup Toko")
    var phase = if (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) < 15) 0 else 1
    while (true) {
        val low = products.count { it.trackStock && it.stock <= 5 }
        val checked = settings.getProperty("stockCheck") == today()
        val items = mutableListOf(
            Check(low == 0, "Stok menipis / habis", if (low == 0) "Semua stok aman" else "$low produk menipis atau habis"),
            Check(settings.getProperty("target", "").isNotBlank(), "Printer", settings.getProperty("target", "").ifBlank { "Belum dipilih" })
        )
        val cash = cashFloats.get(today())?.opening
        if (phase == 0) items.add(0, Check(cash != null, "Modal kas hari ini", cash?.let { rp(it) } ?: "Belum diisi"))
        else {
            items.add(0, Check(checked, "Cek stok akhir hari", if (checked) "Sudah ada stok yang dicek" else "Belum dicek"))
            items.add(Check(settings.getProperty("backup") == today(), "Backup hari ini",
                if (settings.getProperty("backup") == today()) "Sudah" else "Belum backup"))
        }
        val text = items.joinToString("\n\n") { (if (it.ok) "✓  " else "✗  ") + it.title + "\n     " + it.detail }
        val other = phases[1 - phase]
        val options = if (phase == 0) arrayOf("Isi modal kas", other, "Tutup") else arrayOf(other, "Tutup")
        val pick = JOptionPane.showOptionDialog(parent, text, phases[phase], 0, JOptionPane.PLAIN_MESSAGE, null, options, "Tutup")
        when (options.getOrNull(pick)) {
            "Isi modal kas" -> {
                val typed = JOptionPane.showInputDialog(parent, "Modal kas (Rp)", cash ?: "") ?: continue
                if (!owner(parent)) continue
                val value = typed.trim().toLongOrNull()?.takeIf { it >= 0 }
                if (value == null) info(parent, "Modal harus angka.") else cashFloats.saveOpening(today(), value, "", "")
            }
            other -> phase = 1 - phase
            else -> return
        }
    }
}
