package ir.hesabyar.app

import android.icu.util.Calendar
import android.icu.util.TimeZone
import android.icu.util.ULocale
import java.time.LocalDate
import java.util.UUID

internal fun newId() = UUID.randomUUID().toString()
internal fun today(): Long = LocalDate.now().toEpochDay()
internal const val MONEY_LIMIT = 90_000_000_000_000L

internal object PersianDate {
    private const val DAY_MS = 86_400_000L
    val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    private fun calendar() = Calendar.getInstance(TimeZone.getTimeZone("UTC"), ULocale("fa_IR@calendar=persian"))
    data class Parts(val year: Int, val month: Int, val day: Int)
    fun parts(day: Long): Parts = calendar().apply { timeInMillis = day * DAY_MS }.let {
        Parts(it[Calendar.YEAR], it[Calendar.MONTH] + 1, it[Calendar.DAY_OF_MONTH])
    }
    fun date(year: Int, month: Int, day: Int): Long = calendar().apply {
        clear()
        set(year, month - 1, day)
    }.timeInMillis / DAY_MS
    fun days(year: Int, month: Int): Int = calendar().apply {
        clear()
        set(year, month - 1, 1)
    }.getActualMaximum(Calendar.DAY_OF_MONTH)
    fun month(day: Long) = parts(day).let { date(it.year, it.month, 1) }
    fun year(day: Long) = parts(day).let { date(it.year, 1, 1) }
    fun shift(day: Long, n: Int, anchor: Int = parts(day).day): Long {
        val p = parts(day)
        val index = p.year * 12 + p.month - 1 + n
        val y = Math.floorDiv(index, 12)
        val m = Math.floorMod(index, 12) + 1
        return date(y, m, anchor.coerceAtMost(days(y, m)))
    }
    fun format(day: Long): String = parts(day).let { "%04d/%02d/%02d".format(java.util.Locale.ROOT, it.year, it.month, it.day) }
    fun title(day: Long) = parts(day).let { "${months[it.month - 1]} ${it.year}" }
}
internal fun String.asciiDigits() = map {
    when (it) {
        in '۰'..'۹' -> '0' + (it - '۰')
        in '٠'..'٩' -> '0' + (it - '٠')
        else -> it
    }
}.joinToString("")
internal fun String.searchKey() = asciiDigits().lowercase().replace('ي', 'ی').replace('ك', 'ک').replace("‌", " ")

internal enum class RecordType {
    ACCOUNT, CATEGORY, PERSON, BUDGET, LOAN, CHEQUE, RULE, GOAL
}

internal enum class Kind(val title: String, val direction: Int) {
    INCOME("درآمد", 1), EXPENSE("هزینه", -1), TRANSFER("انتقال وجه", -1),
    LEND("قرض دادن", -1), BORROW("قرض گرفتن", 1),
    COLLECT("دریافت طلب", 1), REPAY("پرداخت بدهی", -1),
    LOAN_DRAW("دریافت وام", 1), LOAN_PAY("قسط وام", -1),
    GOAL_IN("واریز به هدف", -1), GOAL_OUT("برداشت از هدف", 1),
    SHARED_EXPENSE("خرج مشترک", 0), SHARED_PAY("پرداخت تسویهٔ مشترک", -1),
    SHARED_RECEIVE("دریافت تسویهٔ مشترک", 1);
    val personRequired get() = this in setOf(LEND, BORROW, COLLECT, REPAY)
    val personAllowed get() = categoryAllowed || personRequired
    val categoryAllowed get() = this == INCOME || this == EXPENSE
    val sharedSettlement get() = this == SHARED_PAY || this == SHARED_RECEIVE
    val canSkipAccount get() = personRequired || sharedSettlement || this == SHARED_EXPENSE
}
internal enum class Frequency(val title: String) {
    DAILY("روزانه"), WEEKLY("هفتگی"), MONTHLY("ماهانه"), YEARLY("سالانه");
    fun next(day: Long, anchor: Int) = when (this) {
        DAILY -> day + 1
        WEEKLY -> day + 7
        MONTHLY -> PersianDate.shift(day, 1, anchor)
        YEARLY -> PersianDate.shift(day, 12, anchor)
    }
}
// The empty participant ID represents the owner of this personal ledger.
internal data class SharedExpense(val payer: String, val shares: Map<String, Long>) {
    val ownShare get() = shares[""] ?: 0L
}

internal fun equalShares(total: Long, participants: List<String>): Map<String, Long> {
    require(total >= 0 && participants.isNotEmpty() && participants.distinct().size == participants.size)
    val base = total / participants.size
    val remainder = total % participants.size
    return participants.withIndex().associate { (index, id) -> id to base + if (index < remainder) 1 else 0 }
}

internal data class Entry(
    val id: String = newId(),
    val kind: Kind,
    val amount: Long,
    val day: Long = today(),
    val minute: Int = 0,
    val account: String,
    val target: String = "",
    val person: String = "",
    val category: String = "",
    val description: String = "",
    val note: String = "",
    val tags: String = "",
    val due: Long? = null,
    val ref: String = "",
    val slot: Int = -1,
    val charge: Long = 0,
    val occurrence: String? = null,
    val receipt: Boolean = false,
    val shared: SharedExpense? = null,
    val skipAccount: Boolean = false
) {
    val income get() = if (kind == Kind.INCOME) amount else 0
    val expense get() = when (kind) {
        Kind.EXPENSE -> amount
        Kind.LOAN_PAY -> charge
        Kind.SHARED_EXPENSE -> shared?.ownShare ?: 0
        else -> 0
    }
    val accountDelta get() = when {
        skipAccount -> 0L
        kind == Kind.SHARED_EXPENSE && shared?.payer == "" -> -amount
        else -> amount * kind.direction
    }
    val sharedSettlementDelta get() = -amount * kind.direction
    val people get() = shared?.shares?.keys?.filter(String::isNotEmpty) ?: listOfNotNull(person.takeIf(String::isNotEmpty))
    fun cashFlow(accountId: String): Long = when {
        kind != Kind.TRANSFER -> if (accountId.isEmpty() || account == accountId) accountDelta else 0
        accountId.isEmpty() -> 0
        target == accountId -> amount
        account == accountId -> -amount
        else -> 0
    }
}
internal data class Record(
    val type: RecordType,
    val id: String = newId(),
    val name: String,
    val detail: String = "",
    val note: String = "",
    val link: String = "",
    val account: String = "",
    val mode: String = "",
    val amount: Long = 0,
    val extra: Long = 0,
    val day: Long = today(),
    val quantity: Int = 0,
    val color: Int = 0,
    val icon: String = "",
    val inactive: Boolean = false,
    val cardNumber: String = "",
    val iban: String = ""
)
internal data class OpenItem(val entry: Entry, val remaining: Long)
internal data class LoanPart(val index: Int, val due: Long, val principal: Long, val fee: Long, val paid: Long, val feePaid: Long) {
    val remaining get() = principal + fee - paid
    fun feeFor(payment: Long) = (fee - feePaid).coerceIn(0, payment)
}
internal class Ledger(val records: List<Record>, val entries: List<Entry>) {
    private val byId = records.associateBy(Record::id)
    fun items(type: RecordType) = records.filter { it.type == type }
    fun record(id: String) = byId[id]
    fun name(id: String) = record(id)?.name.orEmpty()
    fun personName(id: String): String = record(id)?.takeIf { it.type == RecordType.PERSON }?.let {
        it.detail.trim().ifEmpty { it.name }
    }.orEmpty()
    fun balances(until: Long = today()): Map<String, Long> {
        val totals = items(RecordType.ACCOUNT).associate { it.id to if (it.day <= until) it.amount else 0 }.toMutableMap()
        entries.asSequence().filter { it.day <= until }.forEach {
            if (it.account.isNotEmpty()) totals[it.account] = Math.addExact(totals.getValue(it.account), it.accountDelta)
            if (it.kind == Kind.TRANSFER) totals[it.target] = Math.addExact(totals.getValue(it.target), it.amount)
        }
        return totals
    }
    fun sharedBalances(until: Long = today(), exclude: String? = null): Map<String, Long> {
        val balances = mutableMapOf<String, Long>()
        entries.asSequence().filter { it.day <= until && it.id != exclude }.forEach { entry ->
            val receipt = entry.shared
            when {
                receipt != null && receipt.payer.isEmpty() -> receipt.shares.forEach { (person, share) ->
                    if (person.isNotEmpty()) balances.merge(person, share, Math::addExact)
                }
                receipt != null -> balances.merge(receipt.payer, -receipt.ownShare, Math::addExact)
                entry.kind.sharedSettlement -> balances.merge(entry.person, entry.sharedSettlementDelta, Math::addExact)
            }
        }
        return balances
    }

    fun openItems(until: Long = today()): List<OpenItem> {
        val repayments = entries.filter { it.day <= until && (it.kind == Kind.COLLECT || it.kind == Kind.REPAY) }
            .groupingBy { it.ref }.fold(0L) { total, entry -> Math.addExact(total, entry.amount) }
        return entries.filter { it.day <= until && (it.kind == Kind.LEND || it.kind == Kind.BORROW) }.map {
            OpenItem(it, it.amount - (repayments[it.id] ?: 0))
        }
    }
    fun goals(until: Long = today()): Map<String, Long> =
        entries.filter { it.day <= until && it.kind in setOf(Kind.GOAL_IN, Kind.GOAL_OUT) }
            .groupingBy { it.ref }.fold(0L) { total, entry -> Math.addExact(total, -entry.kind.direction * entry.amount) }

    fun loanSchedule(loan: Record, until: Long = Long.MAX_VALUE): List<LoanPart> {
        val payments = entries.filter { it.ref == loan.id && it.kind == Kind.LOAN_PAY && it.day <= until }.groupBy(Entry::slot)
        fun split(total: Long, index: Int) = total / loan.quantity + if (index < total % loan.quantity) 1 else 0
        return List(loan.quantity) { index ->
            val rows = payments[index].orEmpty()
            LoanPart(index, PersianDate.shift(loan.day, index), split(loan.amount, index), split(loan.extra, index),
                rows.sumOf(Entry::amount), rows.sumOf(Entry::charge))
        }
    }
    fun loanPrincipal(until: Long = today()) = entries.filter { it.day <= until }.sumOf {
        when (it.kind) {
            Kind.LOAN_DRAW -> it.amount
            Kind.LOAN_PAY -> it.charge - it.amount
            else -> 0L
        }
    }
    fun totals(until: Long = today()): Totals {
        val balances = balances(until).values
        val open = openItems(until)
        val shared = sharedBalances(until).values
        return Totals(balances.sum(), balances.filter { it > 0 }.sum(), -balances.filter { it < 0 }.sum(),
            open.filter { it.entry.kind == Kind.LEND }.sumOf(OpenItem::remaining),
            open.filter { it.entry.kind == Kind.BORROW }.sumOf(OpenItem::remaining), loanPrincipal(until),
            goals(until).values.sum(), shared.filter { it > 0 }.sum(), -shared.filter { it < 0 }.sum())
    }
    fun period(start: Long, end: Long) = entries.filter { it.day in start..end }
}
internal data class Totals(val cash: Long, val positive: Long, val overdraft: Long, val receivables: Long,
                           val payables: Long, val principal: Long, val saved: Long,
                           val sharedReceivables: Long = 0, val sharedPayables: Long = 0) {
    val assets get() = positive + receivables + sharedReceivables + saved
    val debt get() = overdraft + payables + sharedPayables + principal
    val net get() = assets - debt
}

internal data class EntryFilter(
    val query: String = "", val from: Long? = null, val to: Long? = null,
    val kind: Kind? = null, val account: String = "", val person: String = "",
    val category: String = "", val sort: Int = 0, val sharedOnly: Boolean = false
) {
    fun apply(ledger: Ledger): List<Entry> {
        val queryKey = query.searchKey().trim()
        val rows = ledger.entries.filter {
            (!sharedOnly || it.kind == Kind.SHARED_EXPENSE || it.kind.sharedSettlement) &&
                (from == null || it.day >= from) && (to == null || it.day <= to) &&
                (kind == null || it.kind == kind) && (account.isEmpty() || it.account == account || it.target == account) &&
                (person.isEmpty() || person in it.people) && (category.isEmpty() || it.category == category) &&
                (queryKey.isEmpty() || listOf(it.description, it.note, it.tags, it.kind.title, it.amount.toString(),
                    PersianDate.format(it.day), ledger.name(it.account), ledger.name(it.target), ledger.name(it.category))
                    .plus(it.people.flatMap { id -> listOf(ledger.name(id), ledger.personName(id)) })
                    .any { value -> value.searchKey().contains(queryKey) })
        }
        return when (sort) {
            1 -> rows.sortedWith(compareBy(Entry::day, Entry::minute, Entry::id))
            2 -> rows.sortedByDescending(Entry::amount)
            else -> rows
        }
    }
}
