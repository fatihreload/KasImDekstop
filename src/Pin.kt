import java.awt.Component
import java.io.File
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.swing.*

/** PIN disimpan sebagai hash PBKDF2 di settings.txt, bukan angka aslinya. */
private fun hash(pin: String, salt: String): String = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
    .generateSecret(PBEKeySpec(pin.toCharArray(), salt.toByteArray(), 120_000, 256)).encoded
    .joinToString("") { "%02x".format(it) }

private fun askPin(parent: Component?, label: String): String? {
    val field = JPasswordField(10)
    return if (ask(parent, "PIN Pemilik", label, field)) String(field.password) else null
}

/** true bila PIN belum dibuat atau PIN yang diketik benar. */
fun owner(parent: Component?): Boolean {
    val saved = settings.getProperty("pin") ?: return true
    val typed = askPin(parent, "Masukkan PIN pemilik") ?: return false
    if (hash(typed, settings.getProperty("salt", "")) == saved) return true
    Thread.sleep(1000) // memperlambat tebak-tebakan
    info(parent, "PIN salah.")
    return false
}

fun pinDialog(parent: Component) {
    if (!owner(parent)) return
    val first = askPin(parent, "PIN baru (4-8 angka)") ?: return
    if (!first.matches(Regex("\\d{4,8}"))) return info(parent, "PIN harus 4-8 angka.")
    if (askPin(parent, "Ulangi PIN baru") != first) return info(parent, "PIN tidak sama.")
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    settings["salt"] = salt
    settings["pin"] = hash(first, salt)
    File(dir, "settings.txt").writer().use { settings.store(it, null) }
    info(parent, "PIN pemilik tersimpan.")
}
