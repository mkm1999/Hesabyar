package ir.hesabyar.app

import android.text.InputType
import android.widget.LinearLayout

internal fun sectionTitle(type: RecordType) = when (type) {
    RecordType.ACCOUNT -> "حساب‌ها"
    RecordType.CATEGORY -> "دسته‌بندی‌ها"
    RecordType.PERSON -> "اشخاص"
    RecordType.BUDGET -> "بودجه"
    RecordType.LOAN -> "وام و اقساط"
    RecordType.CHEQUE -> "چک‌ها"
    RecordType.RULE -> "تراکنش‌های تکرارشونده"
    RecordType.GOAL -> "اهداف پس‌انداز"
}
internal val accountModes = listOf("بانکی", "نقدی", "کیف پول", "پس‌انداز", "اعتباری")
internal val chequeModes = listOf("در انتظار وصول", "وصول‌شده", "برگشتی")
internal val recordIcons = listOf("●" to "●  دایره", "◆" to "◆  لوزی", "■" to "■  مربع", "▲" to "▲  مثلث",
    "▣" to "▣  کارت", "◈" to "◈  کیف پول", "✦" to "✦  ستاره", "◇" to "◇  پس‌انداز")
internal fun MainActivity.more() {
    val items = listOf(RecordType.BUDGET to "سقف هزینه‌های ماهانه",
        RecordType.LOAN to "سررسید و پرداخت اقساط", RecordType.CHEQUE to "دریافتی، پرداختی و وضعیت وصول",
        RecordType.RULE to "درآمدها و هزینه‌های ثابت", RecordType.GOAL to "واریز، برداشت و پیشرفت",
        RecordType.CATEGORY to "گروه‌های درآمد و هزینه")
    card {
        items.forEachIndexed { index, (type, subtitle) ->
            line(this, sectionTitle(type), subtitle, mark = listOf("◫", "▤", "▣", "⟳", "◇", "◆")[index]) { open(type) }
        }
    }
    card { line(this, "تنظیمات", "نمایش، امنیت و پشتیبان‌گیری", mark = "⚙") { go("تنظیمات") } }
}

internal fun MainActivity.accounts() {
    body.addView(pair(action("＋  حساب جدید", true) { recordForm(RecordType.ACCOUNT) }, action("جستجو و ترتیب") {
        val form = Form(this)
        val query = form.field("نام یا نوع حساب", prefs.getString("account_query", "").orEmpty())
        val order = form.select("مرتب‌سازی", listOf(0 to "نام حساب", 1 to "بیشترین موجودی", 2 to "تاریخ افتتاح"),
            prefs.getInt("account_order", 0))
        form.show("جستجوی حساب‌ها", "اعمال") {
            prefs.edit().putString("account_query", query.text.toString()).putInt("account_order", order.value).apply()
            render(); true
        }
    }))
    space(body)
    body.addView(action("انتقال وجه میان حساب‌ها") { entryForm(Kind.TRANSFER) })
    space(body)
    val query = prefs.getString("account_query", "").orEmpty().searchKey()
    if (query.isNotEmpty()) {
        body.addView(action("پاک کردن جستجو · $query") {
            prefs.edit().remove("account_query").apply()
            render()
        })
        space(body)
    }
    val balance = ledger.balances()
    val records = ledger.items(RecordType.ACCOUNT).filter { (it.name + " " + it.mode).searchKey().contains(query) }
    val ordered = when (prefs.getInt("account_order", 0)) {
        1 -> records.sortedByDescending { balance.getValue(it.id) }
        2 -> records.sortedByDescending(Record::day)
        else -> records.sortedBy(Record::name)
    }
    if (ordered.isEmpty()) empty(body, "حسابی پیدا نشد")
    ordered.groupBy(Record::inactive).toSortedMap().forEach { (archived, accounts) ->
        title(body, if (archived) "آرشیو" else "حساب‌های فعال")
        card {
            accounts.forEach { account ->
                line(this, account.name, account.mode + if (account.id == defaultAccount()) " · پیش‌فرض" else "",
                    money(balance.getValue(account.id)), account.icon.ifBlank { "▣" }, ui.colors[account.color % ui.colors.size]) {
                    recordDetail(account)
                }
            }
        }
    }
}

internal fun MainActivity.section(type: RecordType) {
    val records = ledger.items(type)
    val newLabel = when (type) {
        RecordType.CATEGORY -> "دسته‌بندی جدید"
        RecordType.PERSON -> "شخص جدید"
        RecordType.BUDGET -> "بودجه جدید"
        RecordType.LOAN -> "وام جدید"
        RecordType.CHEQUE -> "چک جدید"
        RecordType.RULE -> "برنامهٔ تکرار جدید"
        RecordType.GOAL -> "هدف جدید"
        else -> "حساب جدید"
    }
    body.addView(action("＋  $newLabel", true) { recordForm(type) })
    space(body)
    when (type) {
        RecordType.PERSON -> {
            val t = ledger.totals()
            card {
                line(this, "طلب‌ها", "قرض ${money(t.receivables)} · خرج مشترک ${money(t.sharedReceivables)}",
                    money(t.receivables + t.sharedReceivables))
                line(this, "بدهی‌ها", "قرض ${money(t.payables)} · خرج مشترک ${money(t.sharedPayables)}",
                    money(t.payables + t.sharedPayables), tone = ui.negative)
            }
            val due = ledger.openItems().filter { it.remaining > 0 && (it.entry.due ?: Long.MAX_VALUE) <= today() }
            if (due.isNotEmpty()) {
                title(body, "سررسیدهای باز")
                card {
                    due.forEach { item ->
                        val entry = item.entry
                        val details = iconButton(Symbol.LIST, "جزئیات ${entry.kind.title}") { entryDetail(entry) }
                        line(this, ledger.name(entry.person), "${entry.kind.title} · ${date(entry.due!!)}",
                            money(item.remaining), tone = ui.negative, trailingAction = details) { showPerson(entry.person) }
                    }
                }
            }
            title(body, "اشخاص")
        }
        RecordType.BUDGET -> {
            body.addView(pair(action("ماه قبل") { budgetMonth = PersianDate.shift(budgetMonth, -1); render() },
                action("ماه بعد") { budgetMonth = PersianDate.shift(budgetMonth, 1); render() }))
            title(body, month(budgetMonth))
        }
        RecordType.LOAN -> card {
            line(this, "اصل بدهی باقی‌مانده", trailing = money(ledger.loanPrincipal()))
            line(this, "مجموع اقساط باقی‌مانده", trailing = money(records.sumOf { loan -> ledger.loanSchedule(loan).sumOf(LoanPart::remaining) }))
        }
        RecordType.CHEQUE -> {
            val waiting = records.filter { it.mode == chequeModes[0] }
            card {
                line(this, "دریافتی در انتظار", trailing = money(waiting.filter { it.extra == 1L }.sumOf(Record::amount)))
                line(this, "پرداختی در انتظار", trailing = money(waiting.filter { it.extra == 0L }.sumOf(Record::amount)))
            }
        }
        else -> Unit
    }
    val selected = if (type == RecordType.BUDGET) records.filter { it.day == budgetMonth } else records
    if (selected.isEmpty()) empty(body, "موردی ثبت نشده است")
    val ordered = if (type in setOf(RecordType.CHEQUE, RecordType.LOAN, RecordType.RULE)) selected.sortedBy(Record::day) else selected
    ordered.forEach { record ->
        card {
            val details = recordSummary(record)
            val newTransaction = if (type == RecordType.PERSON) {
                iconButton(Symbol.PLUS, "ثبت تراکنش برای ${record.name}") { chooseTransaction(person = record.id) }.apply {
                    background = ripple(ui.soft, 14)
                }
            } else null
            line(this, record.name, details.first, details.second, record.icon, ui.colors[record.color.mod(ui.colors.size)],
                trailingAction = newTransaction) { recordDetail(record) }
            when (record.type) {
                RecordType.BUDGET -> progress(this, budgetSpent(record), record.amount)
                RecordType.GOAL -> progress(this, ledger.goals()[record.id] ?: 0L, record.amount)
                else -> Unit
            }
        }
    }
}
internal fun MainActivity.budgetSpent(record: Record) = ledger.period(record.day, minOf(today(), PersianDate.shift(record.day, 1) - 1))
    .filter { record.link.isEmpty() || it.category == record.link }.sumOf(Entry::expense)
private fun MainActivity.recordSummary(record: Record): Pair<String, String> = when (record.type) {
    RecordType.ACCOUNT -> record.mode to money(ledger.balances().getValue(record.id))
    RecordType.CATEGORY -> (Kind.valueOf(record.mode).title + " · " + record.detail).trimEnd(' ', '·') to ""
    RecordType.PERSON -> {
        val open = ledger.openItems().filter { it.entry.person == record.id }
        val net = open.sumOf { if (it.entry.kind == Kind.LEND) it.remaining else -it.remaining }
        listOf(record.detail, record.mode).filter(String::isNotEmpty).joinToString(" · ") to
            if (net >= 0) money(net) else "−${money(-net)}"
    }
    RecordType.BUDGET -> {
        val spent = budgetSpent(record)
        val state = when {
            spent > record.amount -> "عبور از بودجه"
            spent == record.amount -> "سقف بودجه تکمیل شد"
            spent * 100 >= record.amount * record.quantity -> "نزدیک سقف"
            else -> "باقی‌مانده ${money(record.amount - spent)}"
        }
        state to money(spent)
    }
    RecordType.LOAN -> {
        val parts = ledger.loanSchedule(record)
        "${number(parts.count { it.remaining == 0L }.toString())} قسط پرداخت‌شده" to money(parts.sumOf(LoanPart::remaining))
    }
    RecordType.CHEQUE -> "${if (record.extra == 1L) "دریافتی" else "پرداختی"} · ${record.mode} · ${date(record.day)}" to money(record.amount)
    RecordType.RULE -> "${Frequency.valueOf(record.detail).title} · ${if (record.inactive) "متوقف" else date(record.day)}" to money(record.amount)
    RecordType.GOAL -> "هدف تا ${date(record.day)}" to money(ledger.goals()[record.id] ?: 0L)
}
internal fun MainActivity.recordDetail(record: Record) {
    if (record.type == RecordType.PERSON) { showPerson(record.id); return }
    val sheet = column().apply { pad(this, 16, 10) }
    val dialog = modal(record.name).setView(scrolled(sheet)).setPositiveButton("بستن", null).create()
    val summary = recordSummary(record)
    if (summary.first.isNotEmpty() || summary.second.isNotEmpty()) line(sheet, summary.first, trailing = summary.second)
    fun button(label: String, dismiss: Boolean = true, operation: () -> Unit) {
        space(sheet, 6)
        sheet.addView(action(label) { if (dismiss) dialog.dismiss(); operation() })
    }
    when (record.type) {
        RecordType.ACCOUNT -> {
            line(sheet, "موجودی اولیه", date(record.day), money(record.amount))
            button("گردش حساب") { showEntries(EntryFilter(account = record.id)) }
            if (!record.inactive) {
                button("ثبت تراکنش در این حساب") { chooseTransaction(record.id) }
                button("انتقال از این حساب") { entryForm(Kind.TRANSFER, accountId = record.id) }
                button("انتخاب به عنوان پیش‌فرض") { prefs.edit().putString("default_account", record.id).apply(); render() }
            }
            button(if (record.inactive) "بازگردانی حساب" else "آرشیو حساب") { runChange { store.save(record.copy(inactive = !record.inactive)) } }
        }
        RecordType.PERSON -> Unit
        RecordType.BUDGET -> {
            line(sheet, "سقف ${month(record.day)}", ledger.name(record.link).ifBlank { "کل هزینه‌ها" }, money(record.amount))
            line(sheet, "هزینهٔ واقعی", trailing = money(budgetSpent(record)))
            line(sheet, "باقی‌مانده", trailing = money(record.amount - budgetSpent(record)))
            progress(sheet, budgetSpent(record), record.amount)
        }
        RecordType.LOAN -> {
            line(sheet, "اصل وام", trailing = money(record.amount))
            line(sheet, "سود و کارمزد کل", trailing = money(record.extra))
            title(sheet, "برنامه اقساط")
            ledger.loanSchedule(record).forEach { part ->
                line(sheet, "قسط ${number((part.index + 1).toString())}", date(part.due),
                    if (part.remaining == 0L) "پرداخت شد" else money(part.remaining), tone = if (part.due <= today() && part.remaining > 0) ui.negative else ui.accent) {
                    if (part.remaining == 0L) toast("این قسط تسویه شده است.")
                    else {
                        dialog.dismiss()
                        entryForm(Kind.LOAN_PAY, accountId = defaultAccount(), reference = record.id,
                            initialAmount = part.remaining, slot = part.index)
                    }
                }
            }
            button("پرداخت‌های ثبت‌شده") {
                val rows = ledger.entries.filter { it.ref == record.id }
                val views = column().apply { pad(this, 16, 8); rows.forEach { transactionLine(this, it) } }
                modal("گردش وام").setView(scrolled(views)).setPositiveButton("بستن", null).showRtl()
            }
        }
        RecordType.CHEQUE -> {
            line(sheet, "شماره چک", number(record.detail))
            line(sheet, "حساب مرتبط", ledger.name(record.account), personId = record.link)
            if (record.mode == chequeModes[0]) {
                button("ثبت وصول چک", false) {
                    chooseChequeClearance(record.copy(mode = chequeModes[1]), onSuccess = { dialog.dismiss() })
                }
                button("ثبت برگشت") { runChange { store.saveCheque(record.copy(mode = chequeModes[2])) } }
            }
        }
        RecordType.RULE -> button(if (record.inactive) "ادامه برنامه" else "توقف برنامه") {
            if (!record.inactive) runChange { store.save(record.copy(inactive = true)) }
            else modal("ادامه برنامه تکرار")
                .setItems(arrayOf("ادامه از سررسید بعدی", "ثبت دوره‌های زمان توقف")) { _, which ->
                    runChange {
                        val now = today()
                        val frequency = Frequency.valueOf(record.detail)
                        var next = record.day
                        if (which == 0) while (next < now) next = frequency.next(next, record.quantity)
                        store.save(record.copy(inactive = false, day = next))
                        store.postRules(now)
                    }
                }.setNegativeButton("انصراف", null).showRtl()
        }
        RecordType.GOAL -> {
            val amount = ledger.goals()[record.id] ?: 0
            line(sheet, "مبلغ هدف", trailing = money(record.amount))
            line(sheet, "باقی‌مانده تا هدف", trailing = money((record.amount - amount).coerceAtLeast(0)))
            progress(sheet, amount, record.amount)
            button("واریز به هدف") { entryForm(Kind.GOAL_IN, reference = record.id) }
            if (amount > 0) button("برداشت از هدف") { entryForm(Kind.GOAL_OUT, reference = record.id) }
            button("گردش هدف") {
                val views = column().apply { pad(this, 16, 8); ledger.entries.filter { it.ref == record.id }.forEach { transactionLine(this, it) } }
                modal("گردش هدف").setView(scrolled(views)).setPositiveButton("بستن", null).showRtl()
            }
        }
        RecordType.CATEGORY -> button("مشاهدهٔ تراکنش‌ها") { showEntries(EntryFilter(category = record.id)) }
    }
    if (record.note.isNotEmpty()) line(sheet, "یادداشت", record.note)
    button("ویرایش") { recordForm(record.type, record) }
    button("حذف", false) {
        confirm("حذف ${record.name}", "در صورت وجود وابستگی مالی، حذف انجام نمی‌شود.", "حذف") {
            runChange(onSuccess = { dialog.dismiss() }) { store.removeRecord(record.id) }
        }
    }
    dialog.showRtl()
}

internal fun MainActivity.personPage(person: Record) {
    val open = ledger.openItems().filter { it.entry.person == person.id && it.remaining > 0 }
    val lent = open.filter { it.entry.kind == Kind.LEND }.sumOf(OpenItem::remaining)
    val borrowed = open.filter { it.entry.kind == Kind.BORROW }.sumOf(OpenItem::remaining)
    card {
        if (person.detail.isNotBlank()) line(this, "نام مستعار", person.detail)
        if (person.mode.isNotBlank()) line(this, "شماره تلفن", number(person.mode))
        bankNumberLine(this, "شماره کارت", person.cardNumber)
        bankNumberLine(this, "شماره شبا", person.iban)
        line(this, "طلب بابت قرض", trailing = money(lent))
        line(this, "بدهی بابت قرض", trailing = money(borrowed), tone = ui.negative)
        if (person.note.isNotBlank()) line(this, "یادداشت", person.note)
    }
    body.addView(pair(action("ثبت تراکنش جدید", true) { chooseTransaction(person = person.id) },
        action("ویرایش شخص") { recordForm(RecordType.PERSON, person) }))
    space(body)
    val balance = ledger.sharedBalances()[person.id] ?: 0
    val entries = ledger.entries.filter { person.id in it.people }
    val sharedEntries = entries.filter { it.kind == Kind.SHARED_EXPENSE || it.kind.sharedSettlement }
    title(body, "حساب جاری مشترک")
    card {
        line(this, sharedBalanceLabel(balance), trailing = money(kotlin.math.abs(balance)),
            tone = if (balance < 0) ui.negative else ui.accent)
        addView(pair(action("خرج مشترک", true) { sharedExpenseForm(initialPerson = person.id) },
            action("تسویهٔ مشترک") { sharedSettlementForm(person.id) }))
        if (sharedEntries.isNotEmpty()) {
            space(this, 6)
            addView(action("تاریخچهٔ حساب مشترک") { showEntries(EntryFilter(person = person.id, sharedOnly = true)) })
        }
    }
    if (open.isNotEmpty()) {
        title(body, "قرض‌های باز")
        card {
            open.forEach { item ->
                line(this, item.entry.kind.title, item.entry.due?.let { "سررسید ${date(it)}" }.orEmpty(), money(item.remaining)) {
                    entryForm(if (item.entry.kind == Kind.LEND) Kind.COLLECT else Kind.REPAY, personId = person.id,
                        reference = item.entry.id, initialAmount = item.remaining)
                }
            }
        }
    }
    title(body, "تاریخچه تراکنش‌ها")
    if (entries.isEmpty()) empty(body, "تراکنشی برای این شخص ثبت نشده است.")
    else {
        card { entries.take(5).forEach { transactionLine(this, it, showPersonLink = false) } }
        body.addView(action("همهٔ تراکنش‌های شخص") { showEntries(EntryFilter(person = person.id)) })
        space(body)
    }
    body.addView(action("حذف شخص") {
        confirm("حذف ${person.name}", "در صورت وجود وابستگی مالی، حذف انجام نمی‌شود.", "حذف") {
            runChange(onSuccess = { go("اشخاص") }) { store.removeRecord(person.id) }
        }
    })
}

internal fun sharedBalanceLabel(balance: Long) = when {
    balance > 0 -> "طلب مشترک"
    balance < 0 -> "بدهی مشترک"
    else -> "ماندهٔ مشترک صفر است"
}

internal fun MainActivity.chooseChequeClearance(record: Record, form: Form? = null, onSuccess: () -> Unit = {}) {
    val kind = if (record.extra == 1L) "درآمد" else "هزینه"
    modal("نحوه ثبت وصول چک")
        .setItems(arrayOf("فقط تغییر وضعیت چک", "تغییر وضعیت و ثبت $kind")) { _, which ->
            if (which == 0) runChange(onSuccess, form) { store.saveCheque(record, book = false) }
            else {
                val transaction = Form(this)
                val receipt = ReceiptField(this, transaction)
                transaction.show("ثبت وصول چک") {
                    val image = receipt.image
                    runChange(onSuccess = {
                        form?.dialog?.dismiss()
                        onSuccess()
                    }, form = transaction) { store.saveCheque(record, image = image) }
                    false
                }
            }
        }.setNegativeButton("انصراف", null).showRtl()
}
