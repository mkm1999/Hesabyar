package ir.hesabyar.app

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.Locale

private val entryTypes = Kind.entries.zip(listOf(
    "income", "expense", "transfer", "lend money", "borrow money", "collect debt", "repay debt",
    "receive bank loan", "pay loan installment", "deposit to savings goal", "withdraw from savings goal",
    "shared expense", "pay shared settlement", "receive shared settlement"
))
internal val assistantReportTypes = listOf(
    "overview", "income", "expense", "categories", "accounts", "people", "debts", "cash", "net", "compare", "top"
)
private val reportLabels = listOf(
    "overview", "income", "expenses", "categories", "account balances", "people", "debts",
    "cash flow", "net worth", "compare months", "top expenses"
)
private const val INVALID_REPLY = "پاسخ مدل معتبر نیست. متن درخواست را بازبینی کنید."

private fun choose(labels: List<String>, question: String, request: String,
                   generate: (String, String, Int) -> String): Int {
    val options = (listOf("unknown") + labels).mapIndexed { id, label -> "$id $label" }
    val grammar = options.indices.joinToString(" | ", "root ::= \" \"? (", ")") { "\"$it\"" }
    val reply = generate("$question Return one number. ${options.joinToString(", ")}.\n$request", grammar, 4)
    return reply.trim().toIntOrNull()?.takeIf { it in options.indices && reply.trim() == it.toString() }
        ?: throw IllegalArgumentException(INVALID_REPLY)
}

private data class Field(val key: String, val label: String = key)

private fun entryFields(kind: Kind, source: String) = buildList {
    add(Field("amount", "amount (full digits)"))
    add(Field("unit", "currency (RIAL/TOMAN)"))
    add(Field("account", if (kind == Kind.TRANSFER) "source account" else "account"))
    if (kind == Kind.TRANSFER) add(Field("target", "destination account"))
    if (kind.personAllowed || kind.sharedSettlement) add(Field("person"))
    if (kind.categoryAllowed || kind == Kind.SHARED_EXPENSE) add(Field("category"))
    if (kind.canSkipAccount) add(Field("skipAccount", "no account impact (1 if explicit)"))
    when (kind) {
        Kind.LOAN_DRAW -> {
            add(Field("name", "loan name"))
            add(Field("installments", "installment count"))
            add(Field("fee", "total fee in amount currency"))
        }
        Kind.LOAN_PAY -> {
            add(Field("reference", "loan name"))
            add(Field("installment", "installment number"))
        }
        Kind.GOAL_IN, Kind.GOAL_OUT -> add(Field("reference", "goal name"))
        Kind.SHARED_EXPENSE -> {
            add(Field("people", "participants (comma-separated names)"))
            add(Field("payer", "payer (name or SELF)"))
            add(Field("shares", "explicit shares (comma-separated name:amount, SELF for user)"))
        }
        else -> Unit
    }
    if (!kind.sharedSettlement) add(Field("description"))
    if (kind != Kind.LOAN_DRAW && (!kind.sharedSettlement || Regex("یادداشت|توضیحات|شرح").containsMatchIn(source)))
        add(Field("note"))
    if (kind != Kind.LOAN_DRAW && kind != Kind.SHARED_EXPENSE && !kind.sharedSettlement)
        add(Field("tags", "tags (comma-separated)"))
}

private fun reportFields(type: Int) = buildList {
    if (type !in listOf(5, 6, 8)) add(Field("account", "account filter"))
    if (type !in listOf(4, 8)) add(Field("person", "person filter"))
    if (type !in listOf(4, 5, 6, 8)) add(Field("category", "category filter"))
}

internal fun interpretAssistantRequest(request: String, rial: Boolean, now: LocalDateTime,
                                       generate: (String, String, Int) -> String): JSONObject {
    val source = request.searchKey()
    val explicitReport = Regex("""^\s*(?:لطفا\s+)?گزارش(?:\s|$)""").containsMatchIn(source)
    val entryHint = assistantKindHint(request) ?: when {
        Regex("ثبت هزینه|هزینه\\s+کردم").containsMatchIn(source) -> Kind.EXPENSE
        Regex("ثبت درآمد|درآمد\\s+داشتم").containsMatchIn(source) -> Kind.INCOME
        else -> null
    }
    val classified = choose(listOf("entry", "report"), "Classify the bookkeeping request.", request, generate)
    val action = when {
        explicitReport -> 2
        entryHint != null -> 1
        else -> classified
    }
    if (action == 0) return JSONObject().put("action", "clarify")
    val entry = action == 1
    val selectedType = choose(if (entry) entryTypes.map { it.second } else reportLabels,
        if (entry) "Select the transaction type." else "Select the report type.", request, generate) - 1
    val reportHint = if (explicitReport) explicitReportType(source) else null
    val type = if (entry) entryHint?.let { hint -> entryTypes.indexOfFirst { it.first == hint } }
        ?: selectedType else reportHint?.let(assistantReportTypes::indexOf) ?: selectedType
    if (type < 0) return JSONObject().put("action", "clarify")
    val kind = if (entry) entryTypes[type].first else null
    val json = if (kind != null) JSONObject().put("action", "entry").put("kind", kind.name)
    else JSONObject().put("action", "report").put("report", assistantReportTypes[type])
    val fields = if (kind != null) entryFields(kind, source) else reportFields(type)
    if (fields.isNotEmpty()) {
        val grammar = fields.joinToString(" \"|\" ", "root ::= ") {
            "space? " + when (it.key) {
                "amount", "fee" -> "number?"
                "installments", "installment" -> "digits?"
                "unit" -> "(\"RIAL\" | \"TOMAN\")?"
                "skipAccount" -> "\"1\"?"
                "description", "note", "people", "tags", "shares" -> "text"
                else -> "field"
            }
        } + "\nspace ::= \" \"\nfield ::= [^|\\x00-\\x1f]{0,48}\ntext ::= [^|\\x00-\\x1f]{0,120}" +
            "\nnumber ::= digits ([.,٫٬] digits){0,6}\ndigits ::= [0-9۰-۹٠-٩]{1,16}"
        val order = fields.joinToString("|") { it.label }
        val reply = generate("Extract ${if (entry) entryTypes[type].second else reportLabels[type]} fields in order. " +
            "Return one | separated line. Leave unknown fields empty. Copy names and text.\nFields: $order\n$request",
            grammar, minOf(192, 24 * fields.size))
        val values = reply.split('|')
        require(values.size == fields.size && reply.none(Char::isISOControl) &&
            !reply.contains("```") && reply.length <= 2048) { INVALID_REPLY }
        val (numbers, money) = explicitNumbers(source)
        fun grounded(value: String) = value.searchKey().trim().takeIf { key ->
            key.isNotEmpty() && Regex("(?<![\\p{L}\\p{N}])${Regex.escape(key)}(?![\\p{L}\\p{N}])").containsMatchIn(source)
        } != null
        val currencies = currencyWords.filterKeys(::grounded).values.distinct()
        fields.zip(values).forEach { (field, raw) ->
            val value = raw.trim()
            if (value.isBlank()) return@forEach
            when (field.key) {
                "unit" -> value.uppercase(Locale.ROOT).takeIf { it in currencies }?.let { json.put("unit", it) }
                "amount", "fee" -> if (numericValue(value)?.let { it in numbers } == true)
                    json.put(field.key, value)
                "installments", "installment" -> value.asciiDigits().toIntOrNull()
                    ?.takeIf { it in 1..360 && it.toBigDecimal().stripTrailingZeros() in numbers }
                    ?.let { json.put(field.key, it) }
                "skipAccount" -> if (value == "1" && Regex("بدون\\s+(?:اثر|حساب)|روی حساب.*(?:نشود|نشه)|no account")
                    .containsMatchIn(source)) json.put(field.key, true)
                "payer" -> if (grounded(value)) json.put(field.key, value)
                    else if (value == "SELF" && Regex("پرداخت کردم|حساب کردم|دادم|i paid").containsMatchIn(source))
                        json.put(field.key, value)
                "people", "tags" -> {
                    val parts = value.split(',', '،').map(String::trim).filter {
                        grounded(it) && (field.key == "people" || grounded("برچسب") || "#${it.searchKey()}" in source)
                    }.distinct()
                    if (parts.isNotEmpty()) json.put(field.key, if (field.key == "people") JSONArray(parts) else parts.joinToString(","))
                }
                "shares" -> {
                    val parts = value.split(',', '،').mapNotNull { item ->
                        val pair = item.split(':', limit = 2).map(String::trim)
                        if (pair.size != 2 || numericValue(pair[1]) !in numbers ||
                            !(grounded(pair[0]) || pair[0] == "SELF" && grounded("سهم من"))) null
                        else JSONObject().put("name", pair[0]).put("amount", pair[1])
                    }
                    if (parts.isNotEmpty()) json.put("shares", JSONArray(parts))
                }
                else -> if (grounded(value)) json.put(field.key, value)
            }
        }
        currencies.singleOrNull()?.takeIf { entry }?.let { json.put("unit", it) }
        val statedAmount = money.singleOrNull()
        if (entry && !json.has("amount") && statedAmount != null && !Regex("سهم|کارمزد|سود").containsMatchIn(source)) {
            json.put("amount", statedAmount.first.toPlainString()).put("unit", statedAmount.second)
        }
        for (key in listOf("amount", "fee")) {
            if (json.has(key) && runCatching {
                assistantAmount(JSONObject().put("amount", json.getString(key)).put("unit", json.opt("unit")), rial)
            }.getOrNull() == null) json.remove(key)
        }
        if (currencies.size > 1 && !json.has("unit")) {
            listOf("amount", "fee", "shares").forEach(json::remove)
        }
    }
    return applyAssistantCalendar(json, request, now)
}

private fun explicitReportType(source: String): String? = when {
    Regex("بیشترین\\s+(هزینه|خرج)").containsMatchIn(source) -> "top"
    "مقایسه" in source && "ماه" in source -> "compare"
    "جریان نقد" in source -> "cash"
    "خالص دارایی" in source -> "net"
    "دسته بندی" in source -> "categories"
    Regex("بدهی|طلب|بدهکار").containsMatchIn(source) -> "debts"
    Regex("موجودی|مانده\\s+حساب").containsMatchIn(source) -> "accounts"
    "اشخاص" in source -> "people"
    "درآمد" in source && !Regex("هزینه|خرج").containsMatchIn(source) -> "income"
    "درآمد" !in source && Regex("هزینه|خرج").containsMatchIn(source) -> "expense"
    else -> null
}

private val scales = mapOf("هزار" to 1_000L, "میلیون" to 1_000_000L, "میلیارد" to 1_000_000_000L)
private val currencyWords = mapOf("ریال" to "RIAL", "rial" to "RIAL", "تومان" to "TOMAN", "تومن" to "TOMAN", "toman" to "TOMAN")
private val numberWords = buildMap {
    listOf("صفر یک دو سه چهار پنج شش هفت هشت نه ده یازده دوازده سیزده چهارده پانزده شانزده هفده هجده نوزده",
        "بیست سی چهل پنجاه شصت هفتاد هشتاد نود", "صد دویست سیصد چهارصد پانصد ششصد هفتصد هشتصد نهصد")
        .zip(listOf(0 to 1, 20 to 10, 100 to 100)).forEach { (words, range) ->
            words.split(' ').forEachIndexed { index, word -> put(word, range.first + index * range.second) }
        }
    put("یه", 1)
}
private val numericToken = Regex("[0-9]+(?:[٬,.٫][0-9]+)*")

private fun numericValue(value: String): BigDecimal? = value.asciiDigits().takeIf { it.length <= 24 && numericToken.matches(it) }
    ?.replace("٬", "")?.replace(",", "")?.replace("٫", ".")?.toBigDecimalOrNull()?.stripTrailingZeros()

private fun explicitNumbers(source: String): Pair<Set<BigDecimal>, List<Pair<BigDecimal, String>>> {
    val text = timeExpression.replace(dayExpression.replace(source, " "), " ")
    val tokens = Regex("${numericToken.pattern}|\\p{L}+|[^\\s]").findAll(text).map { it.value }.toList()
    val numbers = mutableSetOf<BigDecimal>()
    val money = mutableListOf<Pair<BigDecimal, String>>()
    var total = BigDecimal.ZERO
    var group: BigDecimal? = null
    fun flush(currency: String? = null) {
        if (group != null || total.signum() != 0) {
            val value = (total + (group ?: BigDecimal.ZERO)).stripTrailingZeros()
            numbers.add(value)
            if (currency != null) money.add(value to currency)
        }
        total = BigDecimal.ZERO
        group = null
    }
    tokens.forEachIndexed { index, token ->
        val number = numericValue(token) ?: numberWords[token]?.toBigDecimal()
        val scale = scales[token]
        when {
            number != null -> {
                if (group != null && tokens.getOrNull(index - 1) != "و") flush()
                group = (group ?: BigDecimal.ZERO) + number
            }
            scale != null -> {
                total += (group ?: BigDecimal.ONE) * scale.toBigDecimal()
                group = null
            }
            token != "و" -> flush(currencyWords[token])
        }
    }
    flush()
    return numbers to money
}

private val datePattern = """(?<!\d)\d{4}[/\-]\d{1,2}[/\-]\d{1,2}(?!\d)"""
private val dayExpression = Regex("""$datePattern|(?<!\p{L})(?:پریروز|دیروز|امروز|فردا)(?!\p{L})""")
private val dueLabel = Regex("سررسید|موعد|قسط اول|اولین قسط")
private val timeExpression = Regex("""(?<!\d)(\d{1,2}):([0-5]\d)(?!\d)|ساعت\s+(\d{1,2})(?![\d:])""")

private fun applyAssistantCalendar(json: JSONObject, request: String, now: LocalDateTime): JSONObject {
    val current = now.toLocalDate().toEpochDay()
    val source = request.searchKey()
    fun day(value: String) = when (value) {
        "پریروز" -> current - 2
        "دیروز" -> current - 1
        "امروز" -> current
        "فردا" -> current + 1
        else -> requireNotNull(assistantDate(value))
    }
    fun putDate(key: String, value: Long) { json.put(key, PersianDate.format(value).asciiDigits()) }
    if (json.optString("action") == "entry") {
        val dueKey = when (json.optString("kind")) {
            "LEND", "BORROW" -> "due"
            "LOAN_DRAW" -> "firstDue"
            else -> null
        }
        val due = if (dueKey != null) dueLabel.find(source)?.let { label ->
            dayExpression.find(source, label.range.last + 1)
        } else null
        if (due != null && dueKey != null) putDate(dueKey, day(due.value))
        val date = dayExpression.findAll(source).firstOrNull { it.range != due?.range }
        putDate("date", date?.let { day(it.value) } ?: current)
        val time = timeExpression.find(source)
        val hour = time?.groupValues?.let { it[1].ifEmpty { it[3] }.toInt() }
        require(hour == null || hour in 0..23) { "ساعت تراکنش معتبر نیست." }
        val minute = time?.groupValues?.get(2)?.toIntOrNull() ?: if (hour == null) now.minute else 0
        json.put("time", "%02d:%02d".format(Locale.ROOT, hour ?: now.hour, minute))
    } else {
        val dates = dayExpression.findAll(source).toList()
        val first = dates.firstOrNull()
        if (first != null) {
            val last = dates.getOrNull(1)
            val fromOnly = Regex("از\\s*$").containsMatchIn(source.substring(0, first.range.first))
            val toOnly = Regex("تا\\s*$").containsMatchIn(source.substring(0, first.range.first))
            if (!toOnly) putDate("from", day(first.value))
            if (last != null || !fromOnly) putDate("to", day((last ?: first).value))
        }
        json.put("period", when {
            Regex("ماه\\s+(قبل|گذشته)").containsMatchIn(source) -> "last_month"
            Regex("سال\\s+(قبل|گذشته)|پارسال").containsMatchIn(source) -> "last_year"
            Regex("این\\s+ماه|ماه\\s+جاری").containsMatchIn(source) -> "month"
            Regex("امسال|این\\s+سال|سال\\s+جاری").containsMatchIn(source) -> "year"
            else -> "today"
        })
    }
    return json
}
