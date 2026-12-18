package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType
import java.io.File

data class StockMovement(val id: Long, val time: Long, val productId: Long, val productName: String, val type: String, val quantity: Int, val before: Int, val after: Int, val note: String)

class StockMovementStore(private val dir: File) {
    private val file: File get() = StoreType.dataFile(dir, "stock_history.tsv")
    @Synchronized fun all(): List<StockMovement> = runCatching {
        if (!file.exists()) emptyList() else file.readLines().mapNotNull { line ->
            val p=line.split('\t'); if(p.size<9) return@mapNotNull null
            StockMovement(p[0].toLongOrNull()?:return@mapNotNull null,p[1].toLongOrNull()?:return@mapNotNull null,
                p[2].toLongOrNull()?:return@mapNotNull null,p[3],p[4],p[5].toIntOrNull()?:0,
                p[6].toIntOrNull()?:0,p[7].toIntOrNull()?:0,p[8])
        }.sortedByDescending { it.time }
    }.getOrDefault(emptyList())
    @Synchronized fun add(productId: Long, name: String, type: String, quantity: Int, before: Int, after: Int, note: String = "") {
        val rows = all().toMutableList()
        rows += StockMovement(System.currentTimeMillis(), System.currentTimeMillis(), productId, clean(name), type, quantity, before, after, clean(note))
        val tmp=File(file.parentFile,"stock_history.tmp")
        tmp.writeText(rows.sortedBy { it.time }.joinToString("\n") { listOf(it.id,it.time,it.productId,clean(it.productName),clean(it.type),it.quantity,it.before,it.after,clean(it.note)).joinToString("\t") })
        if(!tmp.renameTo(file)){file.writeText(tmp.readText());tmp.delete()}
    }
    @Synchronized fun deleteBetween(start: Long, end: Long, query: String = ""): Int { val q=query.lowercase(); val old = all(); val keep = old.filterNot { it.time in start..end && (q.isBlank() || "${it.productName} ${it.type} ${it.note}".lowercase().contains(q)) }; val removed = old.size - keep.size; val tmp=File(file.parentFile,"stock_history.tmp"); tmp.writeText(keep.sortedBy { it.time }.joinToString("\n") { listOf(it.id,it.time,it.productId,clean(it.productName),clean(it.type),it.quantity,it.before,it.after,clean(it.note)).joinToString("\t") }); if(!tmp.renameTo(file)){file.writeText(tmp.readText());tmp.delete()}; return removed }
    private fun clean(s:String)=s.replace('\t',' ').replace('\n',' ').replace('\r',' ').trim()
}
