package online.velozen.spendvault.replay

import kotlinx.coroutines.runBlocking
import online.velozen.spendvault.data.db.TransactionEntity
import online.velozen.spendvault.parser.model.SmsMessage
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * Replays a private SMS dump through the real pipeline and writes a report next to it. Skipped
 * unless the (git-ignored) dump exists, so it never runs in CI and no message text is committed.
 */
class SmsDumpReplayTest {

    @Test
    fun `replay dump and report`() {
        val dump = File("../.adb_shots/sms-dump/sms.json")
        assumeTrue(dump.exists())
        val finance = InMemoryFinance()
        runBlocking {
            finance.seed()
            val rows = JSONArray(dump.readText())
            (0 until rows.length()).map { rows.getJSONObject(it) }
                .filter { it.getInt("type") == 1 }
                .sortedByDescending { it.getLong("date") } // SmsImporter reads newest first
                .forEach { finance.processor.process(SmsMessage(it.getString("address"), it.getString("body"), it.getLong("date"))) }
            println("linked " + finance.processor.linkMoneyFlows())
            println("linked again " + finance.processor.linkMoneyFlows())
            val imported = finance.txns.toMap()
            println("refreshed " + finance.processor.refreshHistory())
            val refreshed = finance.txns.toMap()
            println("refresh differs from import: " + refreshed.values.count { it != imported[it.id] })
            finance.processor.refreshHistory()
            println("second refresh differs: " + finance.txns.values.count { it != refreshed[it.id] })
        }
        File(dump.parentFile, "report.txt").writeText(report(finance))
    }

    private fun report(f: InMemoryFinance): String = buildString {
        val live = f.txns.values.filter { !it.isDuplicate }
        val cat = f.categories.mapValues { it.value.name }
        fun rs(minor: Long) = "%,d".format(minor / 100)
        fun body(t: TransactionEntity) = f.raws[t.rawSmsId]?.body.orEmpty().replace("\n", " | ").take(230)
        fun line(t: TransactionEntity) =
            "${Instant.ofEpochMilli(t.occurredAt)} ${t.direction} ${rs(t.amountMinor)} ${t.accountKey} [${t.counterparty}] " +
                "${t.channel} cat=${cat[t.categoryId]} ex=${t.excludedFromExpense} card=${t.cardPaymentKey} :: ${body(t)}"

        appendLine("raw by status: " + f.raws.values.groupingBy { it.status }.eachCount())
        appendLine("txns ${f.txns.size}, live ${live.size}, excluded ${live.count { it.excludedFromExpense }}")
        appendLine("\n== month: spend / income / transfers out / card payments")
        live.groupBy { YearMonth.from(Instant.ofEpochMilli(it.occurredAt).atZone(ZoneId.systemDefault())) }.toSortedMap().forEach { (m, ts) ->
            val counted = ts.filter { !it.excludedFromExpense }
            appendLine(
                "$m spend=${rs(counted.filter { it.direction == "DEBIT" }.sumOf { it.amountBaseMinor })} " +
                    "income=${rs(counted.filter { it.direction == "CREDIT" }.sumOf { it.amountBaseMinor })} " +
                    "transfers=${rs(ts.filter { it.categoryId == 10L && it.direction == "DEBIT" }.sumOf { it.amountBaseMinor })} " +
                    "cardPay=${rs(ts.filter { it.categoryId == 12L && it.direction == "CREDIT" }.sumOf { it.amountBaseMinor })}",
            )
        }
        appendLine("\n== accounts")
        live.groupBy { it.accountKey }.entries.sortedByDescending { it.value.size }.take(40).forEach { (k, ts) ->
            appendLine("$k n=${ts.size} ${ts.groupingBy { it.channel }.eachCount()} in=${rs(ts.filter { it.direction == "CREDIT" }.sumOf { it.amountMinor })} out=${rs(ts.filter { it.direction == "DEBIT" }.sumOf { it.amountMinor })}")
        }
        appendLine("\n== bills"); f.bills.values.forEach { appendLine("$it") }
        appendLine("\n== categories (counted debits)")
        val counted = live.filter { !it.excludedFromExpense && it.direction == "DEBIT" }
        counted.groupBy { cat[it.categoryId] }.entries.sortedByDescending { it.value.size }.forEach { (c, ts) ->
            appendLine("$c n=${ts.size} sum=${rs(ts.sumOf { it.amountBaseMinor })}")
        }
        appendLine("\n== uncategorized merchants")
        counted.filter { it.categoryId == null }.groupBy { it.counterparty }.entries.sortedByDescending { it.value.sumOf { t -> t.amountBaseMinor } }.take(150)
            .forEach { (m, ts) -> appendLine("$m n=${ts.size} sum=${rs(ts.sumOf { it.amountBaseMinor })} :: ${body(ts.first()).take(110)}") }
        appendLine("\n== merchants per category")
        counted.filter { it.categoryId != null }.groupBy { cat[it.categoryId] }.forEach { (c, ts) ->
            appendLine("$c: " + ts.groupingBy { it.counterparty }.eachCount().entries.sortedByDescending { it.value }.take(60).joinToString { "${it.key}(${it.value})" })
        }
        appendLine("\n== largest counted"); live.filter { !it.excludedFromExpense }.sortedByDescending { it.amountBaseMinor }.take(120).forEach { appendLine(line(it)) }
        appendLine("\n== counted credits"); live.filter { !it.excludedFromExpense && it.direction == "CREDIT" }.sortedByDescending { it.occurredAt }.forEach { appendLine(line(it)) }
        appendLine("\n== excluded"); live.filter { it.excludedFromExpense }.sortedByDescending { it.occurredAt }.forEach { appendLine(line(it)) }
        appendLine("\n== unparsed"); f.raws.values.filter { it.status == "UNPARSED" }.forEach { appendLine("${it.sender} :: ${it.body.replace("\n", " | ").take(200)}") }
    }
}
