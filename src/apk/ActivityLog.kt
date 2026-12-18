package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType

import java.io.File
import java.util.Base64

/** Satu catatan aktivitas penting: siapa ([who] = nama kasir di pengaturan), kapan, melakukan apa. */
data class ActivityEntry(val time: Long, val who: String, val action: String, val detail: String)

/**
 * Catatan aktivitas penting (hapus transaksi, ubah modal, ubah poin, pemakaian PIN pemilik).
 * Disimpan di activity_log.tsv (ikut Backup & Restore). Hanya [MAX_ENTRIES] catatan terbaru disimpan.
 */
class ActivityLogStore(private val dir: File) {

    private val file: File get() = StoreType.dataFile(dir, "activity_log.tsv")
    private val lock = Any()

    private fun enc(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun dec(s: String) = runCatching { String(Base64.getUrlDecoder().decode(s), Charsets.UTF_8) }.getOrDefault("")

    /** Terbaru di atas. */
    fun all(): List<ActivityEntry> = synchronized(lock) {
        if (!file.exists()) return@synchronized emptyList()
        runCatching {
            file.readLines().mapNotNull { line ->
                val p = line.split('\t')
                val time = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                ActivityEntry(time, dec(p.getOrElse(1) { "" }), dec(p.getOrElse(2) { "" }), dec(p.getOrElse(3) { "" }))
            }.sortedByDescending { it.time }
        }.getOrDefault(emptyList())
    }

    fun add(who: String, action: String, detail: String, time: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            runCatching {
                val line = "$time\t${enc(who.take(60))}\t${enc(action.take(80))}\t${enc(detail.take(300))}\n"
                file.appendText(line)
                trimIfNeeded()
            }
        }
    }

    private fun trimIfNeeded() {
        if (file.length() < TRIM_BYTES) return
        val keep = file.readLines().takeLast(MAX_ENTRIES)
        file.writeText(keep.joinToString("\n", postfix = "\n"))
    }

    companion object {
        const val MAX_ENTRIES = 1000
        private const val TRIM_BYTES = 400_000L
    }
}
