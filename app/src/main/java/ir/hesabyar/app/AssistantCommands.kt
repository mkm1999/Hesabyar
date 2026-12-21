package ir.hesabyar.app

import org.json.JSONObject

internal fun assistantKindHint(request: String): Kind? {
    val words = request.searchKey()
    if (listOf("گزارش", "چقدر", "مانده", "چقدره").any(words::contains)) return null
    val shared = "مشترک" in words || "دنگ" in words
    if (!shared) return null
    if ("تسویه" in words || "پرداخت سهم" in words) {
        val received = listOf("گرفتم", "دریافت کردم", "به من داد").any(words::contains)
        val paid = listOf("پرداخت کردم", "دادم", "واریز کردم").any(words::contains)
        return when {
            received && !paid -> Kind.SHARED_RECEIVE
            paid && !received -> Kind.SHARED_PAY
            else -> null
        }
    }
    return Kind.SHARED_EXPENSE.takeIf { listOf("خرج", "هزینه", "صورتحساب", "صورت حساب").any(words::contains) }
}

internal fun Ledger.verifyAssistantGroup(request: String, json: JSONObject): JSONObject {
    if (json.optString("action") != "entry") return json
    val hint = assistantKindHint(request) ?: return json
    json.put("kind", hint.name)
    val input = request.searchKey()
    fun names(person: Record) = listOf(person.name, person.detail).filter(String::isNotBlank).map { it.searchKey().trim() }.distinct()
    fun namePattern(name: String) = "(?<![\\p{L}\\p{N}])${Regex.escape(name)}(?![\\p{L}\\p{N}])"
    val contacts = items(RecordType.PERSON).filterNot(Record::inactive)
    val byAlias = contacts.flatMap { person -> names(person).map { it to person } }.groupBy({ it.first }, { it.second })
    val uniquelyMentioned = byAlias.mapNotNull { (alias, matches) ->
        matches.singleOrNull()?.takeIf { Regex(namePattern(alias)).containsMatchIn(input) }?.let { it to alias }
    }.groupBy({ it.first }, { it.second })
    if (hint.sharedSettlement) {
        uniquelyMentioned.keys.singleOrNull()?.let { json.put("person", it.name) }
        return json
    }
    if (uniquelyMentioned.isNotEmpty()) {
        json.put("people", org.json.JSONArray(uniquelyMentioned.keys.map(Record::name)))
        json.remove("person")
    }
    val payer = uniquelyMentioned.filterValues { aliases ->
        aliases.any { Regex("${namePattern(it)}\\s+(?:پرداخت|حساب)\\s+کرد(?!م)").containsMatchIn(input) }
    }.keys.singleOrNull()
    if (payer != null) json.put("payer", payer.name)
    else if (listOf("من پرداخت کردم", "من حساب کردم").any(input::contains)) json.put("payer", "SELF")
    return json
}

internal fun parseAssistantJson(raw: String): JSONObject {
    val clean = raw.trim()
    val start = clean.indexOf('{')
    val end = clean.lastIndexOf('}')
    require(start >= 0 && end > start) { "پاسخ مدل قابل خواندن نیست. دستور را کوتاه‌تر و دقیق‌تر بنویسید." }
    return try {
        JSONObject(clean.substring(start, end + 1)).also { json ->
            json.keys().asSequence().filter(json::isNull).toList().forEach(json::remove)
        }
    }
    catch (_: org.json.JSONException) { throw IllegalArgumentException("پاسخ مدل معتبر نیست. متن دستور را بازبینی کنید.") }
}

internal fun assistantAmount(json: JSONObject, rial: Boolean): Long? {
    if (!json.has("amount") || json.isNull("amount")) return null
    val raw = json.getString("amount").asciiDigits().replace("٬", "").replace(",", "").replace("٫", ".")
    require(raw.length in 1..24 && raw.matches(Regex("[0-9]+(\\.[0-9]+)?"))) { "مبلغ معتبر نیست." }
    val unit = json.optString("unit", if (rial) "RIAL" else "TOMAN").uppercase(java.util.Locale.ROOT)
    require(unit in listOf("RIAL", "TOMAN")) { "واحد مبلغ را مشخص کنید." }
    val value = try { (if (unit == "TOMAN") raw.toBigDecimal().movePointRight(1) else raw.toBigDecimal()).longValueExact() }
    catch (_: ArithmeticException) { throw IllegalArgumentException("مبلغ با دقت ریال قابل ثبت نیست.") }
    require(value in 0..MONEY_LIMIT) { "مبلغ خارج از محدودهٔ مجاز است." }
    return value
}

internal fun assistantDate(raw: String): Long? {
    if (raw.isBlank()) return null
    val parts = raw.asciiDigits().split('/', '-')
    val nums = parts.mapNotNull(String::toIntOrNull)
    require(parts.size == 3 && nums.size == 3) { "تاریخ شمسی را به صورت سال/ماه/روز مشخص کنید." }
    val (y, m, d) = nums
    require(y in 1302..1900 && m in 1..12 && d in 1..PersianDate.days(y, m)) { "تاریخ شمسی معتبر نیست." }
    return PersianDate.date(y, m, d)
}

internal fun Ledger.resolveAssistantRecord(type: RecordType, name: String, mode: String? = null): String {
    if (name.isBlank()) return ""
    val key = name.searchKey().trim()
    val eligible = items(type).filter { !it.inactive && (mode == null || it.mode == mode) }
    fun names(r: Record) = if (type in setOf(RecordType.PERSON, RecordType.CATEGORY) && r.detail.isNotBlank())
        listOf(r.name, r.detail) else listOf(r.name)
    val exact = eligible.filter { names(it).any { value -> value.searchKey().trim() == key } }
    val matches = exact.ifEmpty { eligible.filter { names(it).any { value -> value.searchKey().contains(key) } } }
    require(matches.size == 1) {
        if (matches.isEmpty()) "«$name» در دفتر مالی پیدا نشد." else "برای «$name» چند نتیجه وجود دارد. نام کامل را مشخص کنید."
    }
    return matches.single().id
}

internal fun MainActivity.openAssistantDraft(json: JSONObject, openForm: Boolean = false, dismiss: () -> Unit) {
    val kind = Kind.entries.firstOrNull { it.name == json.optString("kind") }
        ?: throw IllegalArgumentException("نوع تراکنش را مشخص کنید.")
    var unresolved = false
    fun resolve(type: RecordType, name: String, mode: String? = null): String =
        try { ledger.resolveAssistantRecord(type, name, mode) }
        catch (_: IllegalArgumentException) { unresolved = true; "" }
    val amount = assistantAmount(json, rial)
    val day = assistantDate(json.optString("date")) ?: run {
        val offset = json.optInt("dayOffset", 0)
        require(offset in -3650..3650) { "برای این بازه، تاریخ دقیق شمسی را مشخص کنید." }
        today() + offset
    }
    val clock = java.time.LocalTime.now()
    val requestedTime = json.optString("time").asciiDigits()
    val time = if (requestedTime.isBlank()) clock else try {
        java.time.LocalTime.parse(requestedTime.padStart(5, '0'))
    } catch (_: java.time.format.DateTimeParseException) {
        throw IllegalArgumentException("ساعت تراکنش را به شکل ساعت:دقیقه مشخص کنید.")
    }
    val due = if (kind in setOf(Kind.LEND, Kind.BORROW)) assistantDate(json.optString("due")) else null
    val person = if (kind.personAllowed || kind.sharedSettlement || kind == Kind.SHARED_EXPENSE)
        resolve(RecordType.PERSON, json.optString("person")) else ""
    val account = if (kind.canSkipAccount && json.optBoolean("skipAccount")) "" else
        resolve(RecordType.ACCOUNT, json.optString("account"))
    val target = if (kind == Kind.TRANSFER) resolve(RecordType.ACCOUNT, json.optString("target")) else ""
    val category = if (kind.categoryAllowed || kind == Kind.SHARED_EXPENSE) resolve(
        RecordType.CATEGORY, json.optString("category"), if (kind == Kind.SHARED_EXPENSE) Kind.EXPENSE.name else kind.name
    ) else ""
    if (kind == Kind.LOAN_DRAW) {
        val name = json.optString("name").take(120)
        val fee = json.opt("fee")?.let { assistantAmount(JSONObject().put("amount", it)
            .put("unit", json.optString("unit", if (rial) "RIAL" else "TOMAN")), rial) } ?: 0L
        val count = json.optInt("installments").takeIf { it in 1..360 } ?: 0
        val due = assistantDate(json.optString("firstDue"))
        val loan = Record(RecordType.LOAN, name = name, account = account, amount = amount ?: 0,
            extra = fee, quantity = count, day = due ?: 0, note = json.optString("description").take(512))
        val edit = {
            dismiss()
            recordForm(RecordType.LOAN, preset = loan, loanDay = day, loanMinute = time.hour * 60 + time.minute)
        }
        if (openForm) edit()
        else confirm("پیش‌نمایش دریافت وام", listOfNotNull(name.takeIf(String::isNotBlank),
            amount?.let { "اصل وام · ${money(it)}" }, "تاریخ دریافت · ${date(day)}",
            due?.let { "سررسید اولین قسط · ${date(it)}" }).joinToString("\n"), "باز کردن فرم", edit)
        return
    }
    var reference = ""
    var slot = -1
    val recordType = when (kind) {
        Kind.GOAL_IN, Kind.GOAL_OUT -> RecordType.GOAL
        Kind.LOAN_PAY -> RecordType.LOAN
        else -> null
    }
    if (recordType != null) {
        reference = resolve(recordType, json.optString("reference"))
        slot = json.optInt("installment") - 1
        if (kind == Kind.LOAN_PAY && reference.isNotEmpty()) {
            val schedule = ledger.loanSchedule(requireNotNull(ledger.record(reference)))
            if (slot !in schedule.indices || schedule[slot].remaining <= 0) slot = -1
        }
    }
    var payerKnown = false
    val shared = if (kind != Kind.SHARED_EXPENSE) null else {
        fun member(value: String) = if (value in listOf("SELF", "من")) "" else
            resolve(RecordType.PERSON, value).takeIf(String::isNotEmpty)
        val people = json.optJSONArray("people")
        val ids = buildList {
            add("")
            if (person.isNotEmpty()) add(person)
            if (people != null) repeat(people.length()) { member(people.getString(it))?.let(::add) }
        }
        val payer = member(json.optString("payer"))
        payerKnown = payer != null
        val custom = json.optJSONArray("shares")
        val explicit = buildMap {
            if (custom == null) return@buildMap
            repeat(custom.length()) {
                val share = custom.getJSONObject(it)
                val shareRial = json.optString("unit", if (rial) "RIAL" else "TOMAN").equals("RIAL", true)
                val member = member(share.getString("name"))
                val value = runCatching { assistantAmount(share, shareRial) }.getOrNull()
                if (member != null && value != null && put(member, value) != null) unresolved = true
            }
        }
        val members = (ids + listOfNotNull(payer) + explicit.keys).distinct()
        val shares = if (custom == null) equalShares(amount ?: 0L, members)
            else members.associateWith { explicit[it] ?: 0L }
        SharedExpense(payer.orEmpty(), shares)
    }
    val skip = kind.canSkipAccount && json.optBoolean("skipAccount") && shared?.payer.orEmpty().isEmpty()
    val balance = if (kind.sharedSettlement) ledger.sharedBalances(day)[person] ?: 0L else 0L
    val effectiveAccount = if (skip || shared?.payer?.isNotEmpty() == true) "" else account
    val description = json.optString("description").take(512)
    val note = json.optString("note").take(512)
    val entry = Entry(kind = kind, amount = amount ?: 0L,
        day = day, minute = time.hour * 60 + time.minute, account = effectiveAccount,
        target = target, person = if (shared != null) "" else person, category = category,
        description = if (kind.sharedSettlement) "" else description,
        note = if (kind.sharedSettlement) listOf(description, note).filter(String::isNotBlank).joinToString("\n") else note,
        tags = if (shared == null && !kind.sharedSettlement) json.optString("tags").take(200) else "",
        due = due, ref = reference, slot = slot, shared = shared, skipAccount = skip)
    val details = buildString {
        append(kind.title)
        append(if (entry.amount > 0) " · ${money(entry.amount)}" else "\nمبلغ را در فرم مشخص کنید")
        append("\nتاریخ · ${date(entry.day)} · ${number(time.toString().take(5))}")
        if (person.isNotEmpty() && shared == null) append("\nشخص · ${ledger.personName(person)}")
        if (entry.account.isNotEmpty()) append("\nحساب · ${ledger.name(entry.account)}")
        if (entry.skipAccount) append("\nروی حساب اعمال نمی‌شود")
        if (entry.target.isNotEmpty()) append("\nحساب مقصد · ${ledger.name(entry.target)}")
        if (entry.category.isNotEmpty()) append("\nدسته‌بندی · ${ledger.name(entry.category)}")
        if (reference.isNotEmpty()) append("\n${if (kind == Kind.LOAN_PAY) "وام" else "هدف"} · ${ledger.name(reference)}")
        if (slot >= 0) append("\nشمارهٔ قسط · ${number((slot + 1).toString())}")
        if (description.isNotBlank()) append("\nشرح · $description")
        if (note.isNotBlank()) append("\nیادداشت · $note")
        if (entry.due != null) append("\nسررسید · ${date(entry.due)}")
        if (entry.tags.isNotEmpty()) append("\nبرچسب‌ها · ${entry.tags}")
        if (kind.sharedSettlement && entry.amount > 0) {
            val resulting = balance + entry.sharedSettlementDelta
            append("\n${sharedBalanceLabel(resulting)} پس از ثبت · ${money(kotlin.math.abs(resulting))}")
        }
        if (shared != null) {
            if (payerKnown) append("\nپرداخت‌کننده · ${shared.payer.takeIf(String::isNotEmpty)?.let(ledger::personName) ?: "من"}")
            shared.shares.forEach { (id, value) ->
                append("\n${if (id.isEmpty()) "سهم من" else ledger.personName(id)} · ${money(value)}")
            }
        }
    }
    val edit = {
        dismiss()
        when {
            kind == Kind.SHARED_EXPENSE -> sharedExpenseForm(draft = entry, draftPayerKnown = payerKnown)
            kind.sharedSettlement -> sharedSettlementForm(person, draft = entry)
            else -> entryForm(kind, draft = entry)
        }
    }
    if (openForm) { edit(); return }
    val quick = assistantFromWidget && !unresolved && entry.amount > 0 && (entry.skipAccount || effectiveAccount.isNotEmpty() ||
        shared?.payer?.isNotEmpty() == true) && (!kind.personRequired || person.isNotEmpty()) && when (kind) {
        Kind.TRANSFER -> target.isNotEmpty() && target != effectiveAccount
        Kind.SHARED_EXPENSE -> payerKnown && shared != null && shared.shares.size >= 2 && shared.shares.values.sum() == entry.amount
        Kind.SHARED_PAY -> balance < 0 && entry.amount <= -balance
        Kind.SHARED_RECEIVE -> balance > 0 && entry.amount <= balance
        Kind.COLLECT, Kind.REPAY, Kind.LOAN_PAY -> false
        Kind.GOAL_IN, Kind.GOAL_OUT -> reference.isNotEmpty()
        else -> true
    } && !ledger.entries.any { it.kind == kind && it.day == day && it.amount == entry.amount && it.account == entry.account }
    val preview = modal("پیش‌نمایش تراکنش").setMessage(details).setNegativeButton("انصراف", null)
    if (quick && !hidden) {
        preview.setNeutralButton("ویرایش فرم") { _, _ -> edit() }
            .setPositiveButton("ثبت تراکنش") { _, _ ->
                dismiss()
                runChange(onSuccess = { toast("تراکنش ثبت شد.") }) {
                    store.save(entry, expectedSharedBalance = balance.takeIf { kind.sharedSettlement })
                }
            }
    } else preview.setPositiveButton("باز کردن فرم") { _, _ -> edit() }
    preview.showRtl()
}

internal fun MainActivity.openAssistantReport(json: JSONObject, dismiss: () -> Unit) {
    val type = assistantReportTypes.indexOf(json.optString("report"))
    require(type >= 0) { "نوع گزارش را مشخص کنید." }
    val period = listOf("month", "last_month", "today", "year", "last_year").indexOf(json.optString("period")).coerceAtLeast(0)
    val from = assistantDate(json.optString("from"))
    val to = assistantDate(json.optString("to"))
    require(from == null || to == null || from <= to) { "بازهٔ گزارش معتبر نیست." }
    val account = ledger.resolveAssistantRecord(RecordType.ACCOUNT, json.optString("account"))
    val person = ledger.resolveAssistantRecord(RecordType.PERSON, json.optString("person"))
    val category = ledger.resolveAssistantRecord(RecordType.CATEGORY, json.optString("category"),
        when (type) { 1 -> Kind.INCOME.name; 2, 10 -> Kind.EXPENSE.name; else -> null })
    require(type !in listOf(4, 5, 6, 8) || category.isEmpty() && when (type) {
        4 -> person.isEmpty()
        5, 6 -> account.isEmpty()
        else -> account.isEmpty() && person.isEmpty()
    }) { "این فیلتر برای نوع گزارش انتخاب‌شده قابل اعمال نیست." }
    val filter = EntryFilter(from = from, to = to, account = account, person = person, category = category)
    val actualPeriod = if (from != null || to != null) 5 else period
    val data = reportData(type, actualPeriod, filter)
    val rows = data.rows
    val summary = when (type) {
        4 -> {
            val balances = ledger.balances(data.to)
            val value = if (account.isEmpty()) balances.values.sum() else balances[account] ?: 0
            "موجودی · ${money(value)}"
        }
        5, 6 -> {
            val open = ledger.openItems(data.to).filter { person.isEmpty() || it.entry.person == person }
            val shared = ledger.sharedBalances(data.to).filterKeys { person.isEmpty() || it == person }.values
            val summary = "طلب قرض · ${money(open.filter { it.entry.kind == Kind.LEND }.sumOf(OpenItem::remaining))}\n" +
                "بدهی قرض · ${money(open.filter { it.entry.kind == Kind.BORROW }.sumOf(OpenItem::remaining))}\n" +
                "طلب مشترک · ${money(shared.filter { it > 0 }.sum())}\nبدهی مشترک · ${money(-shared.filter { it < 0 }.sum())}"
            if (type == 6 && person.isEmpty()) "$summary\nاصل وام باقی‌مانده · ${money(ledger.loanPrincipal(data.to))}" else summary
        }
        7 -> "خالص جریان نقدی · ${money(rows.sumOf { it.cashFlow(account) })}"
        8 -> "ارزش خالص دارایی · ${money(ledger.totals(data.to).net)}"
        1 -> "درآمد · ${money(rows.sumOf(Entry::income))}"
        2, 10 -> "هزینه · ${money(rows.sumOf(Entry::expense))}"
        else -> "درآمد · ${money(rows.sumOf(Entry::income))}\nهزینه · ${money(rows.sumOf(Entry::expense))}"
    }
    confirm(reportNames[type], "${date(data.from)} تا ${date(data.to)}\n$summary", "مشاهدهٔ جزئیات") {
        dismiss()
        reportFilter = filter
        reportPeriod = actualPeriod
        reportType = type
        go("گزارش‌ها")
    }
}
