package com.printerstruk.app.management

import com.printerstruk.app.store.StoreType
import java.io.File

data class Expense(val id: Long, val time: Long, val category: String, val note: String, val amount: Long)

class ExpenseStore(private val dir: File) {
    private val file: File get() = StoreType.dataFile(dir, "expenses.tsv")
    @Synchronized fun all(): List<Expense> = runCatching {
        if (!file.exists()) emptyList() else file.readLines().mapNotNull { line ->
            val p = line.split('\t'); if (p.size < 5) return@mapNotNull null
            Expense(p[0].toLongOrNull() ?: return@mapNotNull null, p[1].toLongOrNull() ?: return@mapNotNull null,
                p[2], p[3], p[4].toLongOrNull() ?: return@mapNotNull null)
        }
    }.getOrDefault(emptyList())
    @Synchronized fun add(category: String, note: String, amount: Long, time: Long = System.currentTimeMillis()): Expense {
        require(amount > 0)
        val e = Expense(System.currentTimeMillis(), time, clean(category), clean(note), amount)
        val all = all() + e
        write(all); return e
    }
    @Synchronized fun deleteBetween(start: Long, end: Long, query: String = ""): Int { val q=query.lowercase(); val old=all(); val keep=old.filterNot { it.time in start..end && (q.isBlank() || "${it.category} ${it.note}".lowercase().contains(q)) }; val removed=old.size-keep.size; write(keep); return removed }
    fun delete(id: Long) = write(all().filterNot { it.id == id })
    private fun write(list: List<Expense>) {
        val tmp = File(file.parentFile, "expenses.tmp")
        tmp.writeText(list.joinToString("\n") { "${it.id}\t${it.time}\t${clean(it.category)}\t${clean(it.note)}\t${it.amount}" })
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }
    private fun clean(s: String) = s.replace('\t',' ').replace('\n',' ').replace('\r',' ').trim()
}

