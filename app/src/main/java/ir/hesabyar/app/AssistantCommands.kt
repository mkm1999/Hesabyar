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

internal fun assistantPrompt(request: String, rial: Boolean, now: Long): String {
    val hint = assistantKindHint(request)
    val examples = when (hint) {
        Kind.SHARED_EXPENSE -> """
        Example: «برای من و علی و سارا ۶۰۰ هزار تومان خرج مشترک ثبت کن، سارا پرداخت کرد» -> {"action":"entry","kind":"SHARED_EXPENSE","amount":600000,"unit":"TOMAN","people":["علی","سارا"],"payer":"سارا"}
        """
        Kind.SHARED_PAY, Kind.SHARED_RECEIVE -> """
        Example: «بابت تسویه مشترک ۱۲۰ هزار تومان به علی پرداخت کردم» -> {"action":"entry","kind":"SHARED_PAY","amount":120000,"unit":"TOMAN","person":"علی"}
        Example: «بابت تسویه مشترک از سارا ۵۰ هزار تومان گرفتم» -> {"action":"entry","kind":"SHARED_RECEIVE","amount":50000,"unit":"TOMAN","person":"سارا"}
        """
        else -> """
        Example: «دیروز ۱۲۰۰۰ تومان هزینه برای خوراک کردم» -> {"action":"entry","kind":"EXPENSE","amount":12000,"unit":"TOMAN","category":"خوراک","dayOffset":-1}
        Example: «گزارش هزینه‌های ماه قبل» -> {"action":"report","report":"expense","period":"last_month"}
        """
    }.trimIndent()
    return """
    Interpret Persian personal bookkeeping requests. Return one JSON object only, without commentary.
    Never claim an entry was saved. Preserve the names in the request. Expand هزار and میلیون into numbers.
    Today is ${PersianDate.format(now)} (Persian calendar). Default currency is ${if (rial) "RIAL" else "TOMAN"}.
    Entry format: {"action":"entry","kind":"EXPENSE","amount":45000,"unit":"TOMAN","account":"","target":"","person":"","category":"","description":"","dayOffset":0,"date":"","skipAccount":false}.
    Types: ${Kind.entries.joinToString("، ") { "${it.name}=${it.title}" }}.
    For relative dates use dayOffset (yesterday -1, today 0) and leave date empty. For a specific date use Persian YYYY/MM/DD in date.
    If specified, include time as 24-hour HH:MM, note as text, tags as comma-separated text, and due as a Persian date for LEND/BORROW.
    For SHARED_EXPENSE add people (array of names), payer (SELF or name), and optional shares (array of objects {"name":"SELF","amount":10000}). No shares means equal split.
    For LOAN_PAY and GOAL_IN/GOAL_OUT use reference for the loan or goal name. LOAN_PAY may include installment (one-based).
    For LOAN_DRAW add name (loan name), installments (count), fee (total interest and fees in the same unit), and firstDue (Persian YYYY/MM/DD).
    For COLLECT and REPAY specify the person; the app will let the user choose the exact loan.
    For SHARED_PAY and SHARED_RECEIVE use the actual direction and person. An omitted amount defaults to the balance.
    Reports: {"action":"report","report":"expense","period":"month","account":"","person":"","category":"","from":"","to":""}.
    Report keys: overview, income, expense, categories, accounts, people, debts, cash, net, compare, top.
    Period keys: today, month, last_month, year, last_year. Optional from/to are Persian dates.
    Unsupported or unclear requests: {"action":"clarify"}.
    ${hint?.let { "The user explicitly requested ${it.name}. Extract fields for that kind only." }.orEmpty()}
    Examples:
    ${examples.replace("\n", "\n    ")}
    User request:
    $request
""".trimIndent()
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

internal fun MainActivity.openAssistantDraft(json: JSONObject, dismiss: () -> Unit) {
    val kind = Kind.entries.firstOrNull { it.name == json.optString("kind") }
        ?: throw IllegalArgumentException("نوع تراکنش را مشخص کنید.")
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
        ledger.resolveAssistantRecord(RecordType.PERSON, json.optString("person")) else ""
    val account = if (kind.canSkipAccount && json.optBoolean("skipAccount")) "" else
        ledger.resolveAssistantRecord(RecordType.ACCOUNT, json.optString("account"))
    val target = if (kind == Kind.TRANSFER) ledger.resolveAssistantRecord(RecordType.ACCOUNT, json.optString("target")) else ""
    val category = if (kind.categoryAllowed || kind == Kind.SHARED_EXPENSE) ledger.resolveAssistantRecord(
        RecordType.CATEGORY, json.optString("category"), if (kind == Kind.SHARED_EXPENSE) Kind.EXPENSE.name else kind.name
    ) else ""
    if (kind == Kind.LOAN_DRAW) {
        val name = json.optString("name").take(120)
        val fee = json.opt("fee")?.let { assistantAmount(JSONObject().put("amount", it)
            .put("unit", json.optString("unit", if (rial) "RIAL" else "TOMAN")), rial) } ?: 0L
        val count = json.optInt("installments").takeIf { it in 1..360 } ?: 0
        val due = assistantDate(json.optString("firstDue")) ?: PersianDate.shift(today(), 1)
        val loan = Record(RecordType.LOAN, name = name, account = account, amount = amount ?: 0,
            extra = fee, quantity = count, day = due, note = json.optString("description").take(512))
        confirm("پیش‌نمایش دریافت وام", listOfNotNull(name.takeIf(String::isNotBlank),
            amount?.let { "اصل وام · ${money(it)}" }, "تاریخ دریافت · ${date(day)}",
            "سررسید اولین قسط · ${date(due)}").joinToString("\n"), "باز کردن فرم") {
            dismiss()
            recordForm(RecordType.LOAN, preset = loan, loanDay = day)
        }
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
        reference = ledger.resolveAssistantRecord(recordType, json.optString("reference"))
        require(reference.isNotEmpty()) { "نام وام یا هدف را مشخص کنید." }
        if (kind == Kind.LOAN_PAY) {
            val schedule = ledger.loanSchedule(requireNotNull(ledger.record(reference)))
            val installment = json.optInt("installment") - 1
            slot = if (installment >= 0) installment else schedule.firstOrNull { it.remaining > 0 }?.index ?: -1
            require(slot in schedule.indices && schedule[slot].remaining > 0) { "شمارهٔ قسط پرداخت‌نشده را مشخص کنید." }
        }
    }
    val shared = if (kind != Kind.SHARED_EXPENSE) null else {
        fun member(value: String) = if (value in listOf("", "SELF", "من")) "" else ledger.resolveAssistantRecord(RecordType.PERSON, value)
        val people = json.optJSONArray("people")
        val ids = buildList {
            add("")
            if (person.isNotEmpty()) add(person)
            if (people != null) repeat(people.length()) { add(member(people.getString(it))) }
        }
        val payer = member(json.optString("payer"))
        val members = (ids + payer).distinct()
        val custom = json.optJSONArray("shares")
        val shares = if (custom == null) equalShares(amount ?: 0L, members) else buildMap {
            repeat(custom.length()) {
                val share = custom.getJSONObject(it)
                val shareRial = json.optString("unit", if (rial) "RIAL" else "TOMAN").equals("RIAL", true)
                require(put(member(share.getString("name")), assistantAmount(share, shareRial)
                    ?: throw IllegalArgumentException("سهم هر نفر را مشخص کنید.")) == null) { "سهم یک شخص دوبار آمده است." }
            }
        }
        require(shares.keys.containsAll(members) && shares.values.sum() == (amount ?: 0L)) { "جمع سهم‌ها باید برابر مبلغ کل باشد." }
        SharedExpense(payer, shares)
    }
    if (kind.sharedSettlement) require(person.isNotEmpty()) { "نام شخص برای تسویهٔ مشترک را مشخص کنید." }
    val skip = kind.canSkipAccount && json.optBoolean("skipAccount") && shared?.payer.orEmpty().isEmpty()
    val balance = if (kind.sharedSettlement) ledger.sharedBalances(day)[person] ?: 0L else 0L
    val effectiveAccount = if (skip || shared?.payer?.isNotEmpty() == true) "" else account.ifEmpty(::defaultAccount)
    val description = json.optString("description").take(512)
    val note = json.optString("note").take(512)
    val entry = Entry(kind = kind, amount = amount ?: if (kind.sharedSettlement) kotlin.math.abs(balance) else 0L,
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
            append("\nپرداخت‌کننده · ${shared.payer.takeIf(String::isNotEmpty)?.let(ledger::personName) ?: "من"}")
            shared.shares.forEach { (id, value) ->
                append("\n${if (id.isEmpty()) "سهم من" else ledger.personName(id)} · ${money(value)}")
            }
        }
    }
    val edit = {
        dismiss()
        when {
            kind == Kind.SHARED_EXPENSE -> sharedExpenseForm(draft = entry)
            kind.sharedSettlement -> sharedSettlementForm(person, draft = entry)
            else -> entryForm(kind, personId = person.takeIf { kind.personRequired }.orEmpty(), draft = entry)
        }
    }
    val quick = assistantFromWidget && entry.amount > 0 && (entry.skipAccount || effectiveAccount.isNotEmpty() ||
        shared?.payer?.isNotEmpty() == true) && (!kind.personRequired || person.isNotEmpty()) && when (kind) {
        Kind.TRANSFER -> target.isNotEmpty() && target != effectiveAccount
        Kind.SHARED_EXPENSE -> shared != null && shared.shares.size >= 2
        Kind.SHARED_PAY -> balance < 0 && entry.amount <= -balance
        Kind.SHARED_RECEIVE -> balance > 0 && entry.amount <= balance
        Kind.COLLECT, Kind.REPAY, Kind.LOAN_PAY -> false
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
    val types = listOf("overview", "income", "expense", "categories", "accounts", "people", "debts", "cash", "net", "compare", "top")
    val type = types.indexOf(json.optString("report"))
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
