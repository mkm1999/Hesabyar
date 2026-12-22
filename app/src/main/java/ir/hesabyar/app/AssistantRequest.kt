package ir.hesabyar.app

import android.content.Context

internal enum class PatternField(val label: String, val example: String = "") {
    AMOUNT("مبلغ", "۲۰۰۰۰۰"), ACCOUNT("حساب", "پول نقد"), TARGET("حساب مقصد", "ملت"),
    PERSON("شخص", "ممد"), PEOPLE("اشخاص", "ممد،حسین"), PAYER("پرداخت‌کننده", "من"),
    CATEGORY("دسته‌بندی"), DESCRIPTION("شرح"), NOTE("یادداشت"), TAGS("برچسب‌ها"),
    DATE("تاریخ", "۱۴۰۵/۰۹/۳۰"), TIME("ساعت", "۱۸:۳۰"), DUE("سررسید", "۱۴۰۵/۱۰/۳۰"),
    NAME("نام وام", "وام خرید"), FEE("کارمزد", "۱۰۰۰"), COUNT("تعداد اقساط", "۱۲"),
    REFERENCE("وام یا هدف", "سفر"), INSTALLMENT("شماره قسط", "۱")
}

private val alternateSeparators = Regex("[|؛]")
private val spacedPeriod = Regex("""(?<=\s)\.(?=\s|$)""")
private const val DELIMITER = "."
private val marks = Regex("[\u0640\u064B-\u065F]")
private val spaces = Regex("\\s+")
internal fun String.patternKey() = searchKey().replace(marks, "").replace('ۀ', 'ه').replace(spaces, " ").trim()
private fun String.patternParts() = when {
    alternateSeparators.containsMatchIn(this) -> split(alternateSeparators)
    spacedPeriod.containsMatchIn(this) -> split(spacedPeriod)
    else -> split('.')
}.map(String::trim)

internal fun defaultPattern(kind: Kind): List<PatternField> {
    return listOf(PatternField.AMOUNT) + when (kind) {
        Kind.INCOME, Kind.EXPENSE -> listOf(PatternField.ACCOUNT, PatternField.CATEGORY, PatternField.PERSON, PatternField.DESCRIPTION)
        Kind.TRANSFER -> listOf(PatternField.ACCOUNT, PatternField.TARGET, PatternField.DESCRIPTION)
        Kind.LEND, Kind.BORROW -> listOf(PatternField.PERSON, PatternField.ACCOUNT, PatternField.DUE, PatternField.DESCRIPTION)
        Kind.COLLECT, Kind.REPAY, Kind.SHARED_PAY, Kind.SHARED_RECEIVE -> listOf(PatternField.PERSON, PatternField.ACCOUNT)
        Kind.LOAN_DRAW -> listOf(PatternField.NAME, PatternField.ACCOUNT, PatternField.COUNT, PatternField.FEE, PatternField.DUE)
        Kind.LOAN_PAY -> listOf(PatternField.REFERENCE, PatternField.INSTALLMENT, PatternField.ACCOUNT)
        Kind.GOAL_IN, Kind.GOAL_OUT -> listOf(PatternField.REFERENCE, PatternField.ACCOUNT)
        Kind.SHARED_EXPENSE -> listOf(PatternField.PEOPLE, PatternField.PAYER, PatternField.ACCOUNT, PatternField.CATEGORY, PatternField.DESCRIPTION)
    } + listOf(PatternField.DATE, PatternField.TIME, PatternField.NOTE) + if (kind.categoryAllowed || kind == Kind.TRANSFER) listOf(PatternField.TAGS) else emptyList()
}

internal fun patternKind(entry: String): Kind? {
    val name = entry.patternParts().first().patternKey()
    return Kind.entries.firstOrNull { it.title.patternKey() == name } ?: when (name) {
        "پرداخت قرض", "بازپرداخت قرض" -> Kind.REPAY
        "وصول طلب", "پس گرفتن قرض" -> Kind.COLLECT
        "پرداخت قسط", "پرداخت قسط وام" -> Kind.LOAN_PAY
        "انتقال" -> Kind.TRANSFER
        else -> null
    }
}

internal data class PatternTransaction(val kind: Kind, val values: Map<PatternField, String> = emptyMap()) {
    operator fun get(field: PatternField): String = values[field].orEmpty()
}

internal fun readTransactionPattern(request: String, kind: Kind, fields: List<PatternField>): PatternTransaction {
    val parts = request.patternParts()
    val values = if (patternKind(request) != null || parts.first().asciiDigits().firstOrNull()?.isDigit() != true)
        parts.drop(1) else parts
    return PatternTransaction(kind, fields.zip(values).filter { it.second.isNotBlank() }.toMap())
}

internal fun formatPattern(fields: List<PatternField>) = fields.joinToString(DELIMITER) { it.label }

internal fun parsePatternConfig(kind: Kind, text: String): List<PatternField> {
    val allowed = defaultPattern(kind).associateBy { it.label.patternKey() }
    val fields = text.patternParts().map { name ->
        requireNotNull(allowed[name.patternKey()]) { "«$name» در قالب این تراکنش قابل استفاده نیست." }
    }
    require(fields.distinct().size == fields.size) { "هر فیلد را یک بار بنویسید." }
    require(PatternField.AMOUNT in fields) { "فیلد مبلغ را به قالب اضافه کنید." }
    return fields
}

internal fun Context.transactionPattern(kind: Kind): List<PatternField> {
    val saved = getSharedPreferences("private_settings", Context.MODE_PRIVATE)
        .getString("transaction_pattern_" + kind.name, null) ?: return defaultPattern(kind)
    return runCatching { parsePatternConfig(kind, saved) }.getOrElse { defaultPattern(kind) }
}

internal fun Context.transactionPatternHint(kind: Kind): String {
    val fields = transactionPattern(kind)
    val count = if (kind == Kind.SHARED_EXPENSE) 3 else 2
    val example = fields.take(count).joinToString(DELIMITER) { it.example.ifBlank { it.label } }
    return "نمونه: ${kind.title}$DELIMITER$example\nقالب: نوع تراکنش$DELIMITER${formatPattern(fields)}\nبخش‌های پایانی اختیاری‌اند."
}
