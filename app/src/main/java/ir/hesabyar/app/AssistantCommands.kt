package ir.hesabyar.app

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

internal fun patternDate(raw: String): Long? {
    val (year, month, day) = raw.asciiDigits().split('/').map { it.toIntOrNull() }
        .takeIf { it.size == 3 && it.all { part -> part != null } }?.filterNotNull() ?: return null
    if (year !in 1302..1900 || month !in 1..12 || day !in 1..PersianDate.days(year, month)) return null
    return PersianDate.date(year, month, day)
}

internal fun Ledger.patternRecord(type: RecordType, name: String, mode: String? = null): String {
    val key = name.patternKey()
    if (key.isEmpty()) return ""
    return items(type).singleOrNull { record ->
        !record.inactive && (mode == null || record.mode == mode) &&
            (record.name.patternKey() == key ||
                type in setOf(RecordType.PERSON, RecordType.CATEGORY) && record.detail.patternKey() == key)
    }?.id.orEmpty()
}

internal fun MainActivity.openPatternDraft(command: PatternTransaction) {
    val kind = command.kind
    fun money(field: PatternField) = runCatching { parseMoney(command[field]) }.getOrDefault(0)
    fun id(type: RecordType, field: PatternField, mode: String? = null) = ledger.patternRecord(type, command[field], mode)
    val account = if (command[PatternField.ACCOUNT].isBlank()) defaultAccount() else id(RecordType.ACCOUNT, PatternField.ACCOUNT)
    val amount = money(PatternField.AMOUNT)
    val now = LocalDateTime.now()
    val time = runCatching { LocalTime.parse(command[PatternField.TIME].asciiDigits().padStart(5, '0')) }.getOrNull()
        ?: now.toLocalTime()
    val day = patternDate(command[PatternField.DATE]) ?: now.toLocalDate().toEpochDay()
    val due = patternDate(command[PatternField.DUE])
    val note = command[PatternField.NOTE]
    if (kind == Kind.LOAN_DRAW) {
        val count = command[PatternField.COUNT].asciiDigits().toIntOrNull()?.takeIf { it in 1..360 } ?: 0
        val loan = Record(RecordType.LOAN, name = command[PatternField.NAME], account = account, amount = amount,
            extra = money(PatternField.FEE), quantity = count, day = due ?: PersianDate.shift(day, 1), note = note)
        recordForm(RecordType.LOAN, preset = loan, receivedAt = LocalDate.ofEpochDay(day).atTime(time))
        return
    }
    val person = id(RecordType.PERSON, PatternField.PERSON)
    val reference = when (kind) {
        Kind.GOAL_IN, Kind.GOAL_OUT -> id(RecordType.GOAL, PatternField.REFERENCE)
        Kind.LOAN_PAY -> id(RecordType.LOAN, PatternField.REFERENCE)
        else -> ""
    }
    val payerText = command[PatternField.PAYER].patternKey()
    val payer = if (payerText == "من") "" else id(RecordType.PERSON, PatternField.PAYER)
    val shared = if (kind == Kind.SHARED_EXPENSE) {
        val people = command[PatternField.PEOPLE].split('،', ',').mapNotNull { name ->
            ledger.patternRecord(RecordType.PERSON, name).takeIf(String::isNotEmpty)
        }
        SharedExpense(payer, (listOf("", payer) + people).distinct().associateWith { 0L })
    } else null
    val installment = command[PatternField.INSTALLMENT]
    val slot = if (installment.isBlank()) -1 else
        installment.asciiDigits().toIntOrNull()?.takeIf { it in 1..360 }?.minus(1) ?: -2
    val entry = Entry(kind = kind, amount = amount, day = day, minute = time.hour * 60 + time.minute, account = account,
        target = id(RecordType.ACCOUNT, PatternField.TARGET), person = person,
        category = id(RecordType.CATEGORY, PatternField.CATEGORY, if (kind == Kind.SHARED_EXPENSE) Kind.EXPENSE.name else kind.name),
        description = command[PatternField.DESCRIPTION], note = note, tags = command[PatternField.TAGS], due = due,
        ref = reference, slot = slot, shared = shared)
    when {
        kind == Kind.SHARED_EXPENSE -> sharedExpenseForm(draft = entry,
            draftPayerKnown = payerText.isEmpty() || payerText == "من" || payer.isNotEmpty())
        kind.sharedSettlement -> sharedSettlementForm(person, draft = entry)
        else -> entryForm(kind, draft = entry)
    }
}
