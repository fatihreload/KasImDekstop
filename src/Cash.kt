import com.printerstruk.app.management.*
import java.text.SimpleDateFormat
import java.util.Date

val cashFloats = CashFloatStore(dir)

/** Sama dengan APK: modal awal + penjualan tunai + cicilan diterima - pengeluaran (bukan beli stok). */
fun cashInDrawer(): Long {
    val from = SimpleDateFormat("yyyy-MM-dd").parse(today()).time
    val to = from + 86_400_000L
    val spent = ExpenseStore(dir).all().filter { it.time >= from && it.time < to && it.category != "Pembelian stok" }.map { it.amount }
    val opening = cashFloats.get(today())?.opening ?: 0L
    return CashCalc.summarize(sales.all().filter { it.time >= from && it.time < to }, debts.all(), spent, from, to, 0L).expected(opening)
}
