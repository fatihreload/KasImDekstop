import java.awt.Component
import javax.swing.*

fun lockedMenus(): Set<String> = settings.getProperty("locked", "").split("|").filter { it.isNotBlank() }.toSet()

fun securityDialog(parent: Component) {
    if (settings.getProperty("pin") == null) return info(parent, "Buat PIN pemilik dulu lewat menu PIN Pemilik, lalu atur kunci menu di sini.")
    if (!owner(parent)) return
    // Menu ini tidak boleh dikunci agar pemilik tidak terkunci dari pengaturannya sendiri.
    val never = setOf("Keamanan & Kunci Menu", "PIN Pemilik")
    val locked = lockedMenus()
    val startup = JCheckBox("Minta PIN saat aplikasi dibuka", settings.getProperty("lock-start") == "1")
    val boxes = homeTiles.map { it.first }.filter { it !in never }.map { JCheckBox(it, it in locked) }
    val panel = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS); add(startup); add(JLabel("Menu yang meminta PIN pemilik saat dibuka:")); boxes.forEach { add(it) } }
    if (!ask(parent, "Keamanan & Kunci Menu", JScrollPane(panel).apply { preferredSize = java.awt.Dimension(380, 420) })) return
    remember("locked", boxes.filter { it.isSelected }.joinToString("|") { it.text })
    remember("lock-start", if (startup.isSelected) "1" else "0")
}
