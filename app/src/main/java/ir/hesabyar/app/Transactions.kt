package ir.hesabyar.app

import android.graphics.BitmapFactory
import android.text.InputType
import android.widget.ImageView
import android.widget.LinearLayout
import java.time.LocalTime
import java.util.Locale

internal fun MainActivity.showEntries(newFilter: EntryFilter) {
    filter = newFilter
    transactionLimit = 100
    go("تراکنش‌ها")
}
internal fun MainActivity.transactions() {
    val rows = filter.apply(ledger)
    body.addView(pair(action("＋  تراکنش جدید", true) { chooseTransaction() }, action("جستجو و فیلتر") {
        filterForm(filter) { showEntries(it) }
    }))
    if (rows.isNotEmpty()) {
        space(body, 6)
        body.addView(action("خروجی تراکنش‌ها") { chooseTransactionExport(rows) })
    }
    space(body)
    title(body, "${number(rows.size.toString())} تراکنش")
    val chips = listOf(filter.query, filter.kind?.title.orEmpty(), ledger.name(filter.account),
        ledger.name(filter.category), filter.from?.let(::date).orEmpty(), filter.to?.let(::date).orEmpty(),
        if (filter.sharedOnly) "حساب مشترک" else "").filter(String::isNotEmpty)
    if (chips.isNotEmpty() || filter.person.isNotEmpty()) {
        personLink(filter.person)?.let { body.addView(it, LinearLayout.LayoutParams(-2, -2)) }
        body.addView(action(listOf("پاک کردن فیلتر", chips.joinToString("، ")).filter(String::isNotBlank).joinToString(" · ")) {
            showEntries(EntryFilter())
        })
        space(body)
    }
    if (rows.isEmpty()) empty(body, "تراکنشی پیدا نشد", "با ثبت تراکنش جدید، گردش مالی خود را دنبال کنید.")
    val visible = rows.take(transactionLimit)
    if (filter.sort == 2 && visible.isNotEmpty()) card { visible.forEach { transactionLine(this, it) } }
    else visible.groupBy(Entry::day).forEach { (day, entries) ->
        title(body, date(day))
        card { entries.forEach { transactionLine(this, it) } }
    }
    if (rows.size > transactionLimit) body.addView(action("نمایش تراکنش‌های بیشتر") { transactionLimit += 100; render() })
}

internal fun MainActivity.transactionLine(parent: LinearLayout, entry: Entry, showPersonLink: Boolean = true) {
    val summary = listOf(entry.kind.title, ledger.name(entry.account),
        if (entry.skipAccount) "بدون اثر روی حساب" else "",
        entry.shared?.let {
            val payer = if (it.payer.isEmpty()) "پرداخت من" else "پرداخت ${ledger.personName(it.payer)}"
            "$payer · کل ${money(entry.amount)}"
        }.orEmpty(),
        ledger.name(entry.target)).filter(String::isNotEmpty)
    val tone = when {
        entry.income > 0 -> ui.accent
        entry.expense > 0 -> ui.negative
        else -> ui.colors[1]
    }
    line(parent, entry.description.ifBlank { ledger.name(entry.category).ifBlank { entry.kind.title } },
        summary.joinToString(" · "), money(if (entry.shared != null) entry.expense else entry.amount),
        when { entry.income > 0 -> "↙"; entry.expense > 0 -> "↗"; else -> "⇄" }, tone,
        personId = if (showPersonLink) entry.person else "", transaction = true,
        relatedPeople = if (showPersonLink) entry.people.takeIf { entry.shared != null }.orEmpty() else emptyList()
    ) { entryDetail(entry) }
}
internal fun MainActivity.accountChoices(inactive: String = "") = ledger.items(RecordType.ACCOUNT)
    .filter { !it.inactive || it.id == inactive }.map { it.id to it.name }
internal fun MainActivity.defaultAccount(): String {
    val choices = accountChoices()
    return choices.find { it.first == prefs.getString("default_account", "") }?.first ?: choices.firstOrNull()?.first.orEmpty()
}
internal fun MainActivity.categoryChoices(kind: Kind? = null) = ledger.items(RecordType.CATEGORY)
    .filter { kind == null || it.mode == kind.name }.map { it.id to it.name }
internal fun MainActivity.chooseTransaction(account: String = defaultAccount(), person: String = "") {
    val kinds = listOf(Kind.EXPENSE, Kind.INCOME, Kind.SHARED_EXPENSE) + if (person.isEmpty()) {
        listOf(Kind.TRANSFER)
    } else listOf(Kind.LEND, Kind.BORROW, Kind.COLLECT, Kind.REPAY)
    val choices = kinds.map { kind ->
        kind.title to {
            if (kind == Kind.SHARED_EXPENSE) sharedExpenseForm(initialPerson = person, initialAccount = account)
            else entryForm(kind, accountId = account, personId = person)
        }
    }.toMutableList()
    val settlement = "تسویهٔ مشترک" to { sharedSettlementForm(person, initialAccount = account) }
    if (person.isEmpty()) choices.add(choices.lastIndex, settlement)
    else {
        choices.add(settlement)
        choices.add("تسویهٔ قرض" to { chooseSettlement(account, person) })
    }
    modal("نوع تراکنش")
        .setItems(choices.map { it.first }.toTypedArray()) { _, index -> choices[index].second() }
        .showRtl()
}
private fun MainActivity.chooseSettlement(account: String, person: String) {
    val open = ledger.openItems().filter { it.remaining > 0 && it.entry.person == person }
    if (open.isEmpty()) { toast("قرض بازی برای تسویه وجود ندارد."); return }
    choosePersonOption("قرض برای تسویه", open.map(::loanChoice)) { id ->
        val item = open.first { it.entry.id == id }
        val kind = if (item.entry.kind == Kind.LEND) Kind.COLLECT else Kind.REPAY
        entryForm(kind, accountId = account, personId = item.entry.person, reference = item.entry.id, initialAmount = item.remaining)
    }
}
private fun MainActivity.loanChoice(item: OpenItem) = PersonOption(item.entry.id, item.entry.person,
    ledger.personName(item.entry.person), "${item.entry.kind.title} · ${date(item.entry.day)} · ${money(item.remaining)}")

internal fun MainActivity.entryForm(
    kind: Kind, previous: Entry? = null, accountId: String = defaultAccount(), personId: String = "",
    reference: String = "", initialAmount: Long = 0, slot: Int = -1, copyImage: ByteArray? = null, draft: Entry? = null
) {
    val old = previous ?: draft
    val form = Form(this)
    val accounts = accountChoices(old?.account.orEmpty())
    if (accounts.isEmpty() && !kind.canSkipAccount) {
        toast("ابتدا یک حساب فعال بسازید.")
        return
    }
    val id = old?.id ?: newId()
    val settlement = kind in setOf(Kind.COLLECT, Kind.REPAY)
    val borrow = kind in setOf(Kind.LEND, Kind.BORROW)
    val relatedPerson = draft?.person ?: personId
    val refs = if (settlement) {
        ledger.openItems(Long.MAX_VALUE).filter {
            (if (kind == Kind.COLLECT) it.entry.kind == Kind.LEND else it.entry.kind == Kind.BORROW) &&
                (relatedPerson.isEmpty() || it.entry.person == relatedPerson) &&
                (it.remaining > 0 || it.entry.id == old?.ref) &&
                it.entry.day <= today()
        }
    } else emptyList()
    if (settlement && refs.isEmpty()) { toast("ابتدا قرض مربوط را ثبت کنید."); return }
    val selectedRef = refs.firstOrNull { it.entry.id == old?.ref || it.entry.id == reference }
        ?: refs.firstOrNull().takeIf { draft == null || relatedPerson.isNotEmpty() }
    val defaultSettlement = selectedRef?.remaining?.takeIf { draft != null && draft.amount == 0L }
    val receipt = ReceiptField(this, form, existing = previous?.receipt == true, initial = copyImage)
    val amount = form.field("مبلغ (${currency()})", inputAmount(defaultSettlement ?: old?.amount ?: initialAmount), amountInput)
    val suggestAmount = amountSuggestion(amount, defaultSettlement)
    val selectedAccount = old?.account ?: accountId.ifEmpty(::defaultAccount)
    val (account, skipAccount) = transactionAccount(form, "حساب", accounts, selectedAccount,
        old?.skipAccount == true, allowSkip = kind.canSkipAccount)
    val target = if (kind == Kind.TRANSFER) form.select("حساب مقصد", listOf("" to "انتخاب حساب مقصد") +
        accountChoices(old?.target.orEmpty()), old?.target.orEmpty()) else null
    val date = form.day("تاریخ", old?.day ?: today())
    val clock = form.time(old?.minute ?: LocalTime.now().let { it.hour * 60 + it.minute })
    val category = if (kind.categoryAllowed) form.select("دسته‌بندی", listOf("" to "بدون دسته‌بندی") + categoryChoices(kind),
        old?.category?.takeIf { ledger.record(it)?.mode == kind.name }.orEmpty()) else null
    val fixedPerson = personId.takeIf { kind.personAllowed && !settlement && it.isNotEmpty() }
    if (fixedPerson != null) line(form.layout, "شخص مرتبط", ledger.personName(fixedPerson))
    val person = if (kind.personAllowed && !settlement && fixedPerson == null)
        personSelect(form, "شخص مرتبط", listOf(PersonOption("", "", "انتخاب نشده")) + personOptions(),
            old?.person.orEmpty()) else null
    val ref = if (settlement) personSelect(form, "قرض مرتبط", refs.map {
        loanChoice(it).let { option -> option.copy(title = "${option.title} · ${option.subtitle}", subtitle = "") }
    }, selectedRef?.entry?.id.orEmpty(), placeholder = "انتخاب قرض") { refId ->
        if (draft != null) refs.firstOrNull { it.entry.id == refId }?.let { suggestAmount(it.remaining) }
    } else null
    var linkedDraft: Selection<String>? = null
    var draftSlot: Selection<Int>? = null
    if (draft != null && kind in setOf(Kind.GOAL_IN, Kind.GOAL_OUT, Kind.LOAN_PAY)) {
        val isLoan = kind == Kind.LOAN_PAY
        val options = ledger.items(if (isLoan) RecordType.LOAN else RecordType.GOAL).filterNot(Record::inactive)
        val installment = Form(this).apply { layout.setPadding(0, 0, 0, 0) }
        fun installments(loanId: String, selected: Int) {
            installment.layout.removeAllViews()
            val parts = ledger.record(loanId)?.let(ledger::loanSchedule).orEmpty().filter { it.remaining > 0 }
            val part = if (selected == -1) parts.firstOrNull() else parts.firstOrNull { it.index == selected }
            suggestAmount(part?.remaining ?: 0L)
            draftSlot = installment.select("شمارهٔ قسط", listOf(-1 to "انتخاب نشده") +
                parts.map { it.index to "${number((it.index + 1).toString())} · ${money(it.remaining)}" },
                part?.index ?: -1) { index ->
                suggestAmount(parts.firstOrNull { it.index == index }?.remaining ?: 0L)
            }
        }
        linkedDraft = form.select(if (isLoan) "وام" else "هدف",
            listOf("" to "انتخاب نشده") + options.map { it.id to it.name }, draft.ref) {
            if (isLoan) installments(it, draft.slot.takeIf { _ -> draft.ref.isEmpty() } ?: -1)
        }
        if (isLoan) {
            installments(draft.ref, draft.slot)
            form.layout.addView(installment.layout)
        }
    }
    val due = if (borrow) form.day("سررسید قرض", old?.due, true) else null
    val description = form.field("شرح", old?.description.orEmpty())
    val note = form.field("یادداشت", old?.note.orEmpty(), multiline = true)
    val tags = form.field("برچسب‌ها", old?.tags.orEmpty())
    form.show(if (previous == null) kind.title else "ویرایش ${kind.title}") {
        val value = parseMoney(amount.text.toString())
        val selectedDay = requireNotNull(date.value) { "تاریخ تراکنش را انتخاب کنید." }
        require(skipAccount.value || account.value.isNotEmpty()) { "حساب را انتخاب کنید." }
        val linked = ref?.value ?: linkedDraft?.value ?: old?.ref?.takeIf { old.kind == kind } ?: reference
        require(ref == null && linkedDraft == null || linked.isNotEmpty()) { "قرض، وام یا هدف مرتبط را انتخاب کنید." }
        val partIndex = draftSlot?.value ?: old?.slot ?: slot
        val charge = if (kind == Kind.LOAN_PAY) {
            val loan = requireNotNull(ledger.record(linked))
            val part = Ledger(ledger.records, ledger.entries.filter { it.id != id }).loanSchedule(loan).getOrNull(partIndex)
                ?: throw IllegalArgumentException("شمارهٔ قسط را انتخاب کنید.")
            require(value <= part.remaining) { "مبلغ از مانده این قسط بیشتر است." }
            part.feeFor(value)
        } else 0
        val selectedPerson = when {
            settlement -> refs.first { it.entry.id == linked }.entry.person
            fixedPerson != null -> fixedPerson
            person != null -> person.value
            else -> old?.person.orEmpty()
        }
        val entry = Entry(id, kind, value, selectedDay, clock.value, account.value,
            target?.value.orEmpty(), selectedPerson, category?.value.orEmpty(), description.text.toString().trim(),
            note.text.toString().trim(), tags.text.toString().trim(), due?.value, linked, partIndex, charge, old?.occurrence,
            skipAccount = skipAccount.value)
        val similar = ledger.entries.any {
            it.id != entry.id && it.day == entry.day && it.kind == entry.kind && it.amount == entry.amount &&
                it.account == entry.account && it.target == entry.target &&
                (!entry.kind.personAllowed || it.person == entry.person) &&
                it.ref == entry.ref && it.category == entry.category && it.description.searchKey() == entry.description.searchKey()
        }
        val selectedImage = receipt.image
        val dropReceipt = receipt.removed
        fun saveEntry() = runChange(form = form) { store.save(entry, selectedImage, dropReceipt) }
        if (similar && ledger.entries.none { it.id == id }) {
            confirm("تراکنش مشابه", "تراکنشی با همین مبلغ و مشخصات برای این تاریخ ثبت شده است.", "ثبت دوباره", ::saveEntry)
        } else saveEntry()
        false
    }
}

internal fun MainActivity.entryDetail(entry: Entry) {
    val sheet = column().apply { pad(this, 16, 10) }
    val dialog = modal(entry.kind.title).setView(scrolled(sheet)).setPositiveButton("بستن", null).create()
    line(sheet, if (entry.shared != null) "مبلغ کل صورتحساب" else "مبلغ", trailing = money(entry.amount))
    line(sheet, "تاریخ و ساعت", "${date(entry.day)}    " + number("%02d:%02d".format(Locale.ROOT, entry.minute / 60, entry.minute % 60)))
    if (entry.skipAccount) line(sheet, "بدون اثر روی حساب")
    if (entry.person.isNotEmpty()) line(sheet, "شخص مرتبط", personId = entry.person)
    listOf("حساب" to ledger.name(entry.account), "حساب مقصد" to ledger.name(entry.target),
        "دسته‌بندی" to ledger.name(entry.category), "سررسید" to entry.due?.let(::date).orEmpty(), "شرح" to entry.description,
        "یادداشت" to entry.note, "برچسب‌ها" to entry.tags).filter { it.second.isNotEmpty() }.forEach { (label, value) -> line(sheet, label, value) }
    entry.shared?.let { shared ->
        if (shared.payer.isEmpty()) line(sheet, "پرداخت‌کننده", "من")
        else line(sheet, "پرداخت‌کننده", personId = shared.payer)
        title(sheet, "سهم افراد")
        shared.shares.forEach { (person, share) ->
            if (person.isEmpty()) line(sheet, "سهم من", trailing = money(share))
            else line(sheet, "سهم", trailing = money(share), personId = person)
        }
    }
    if (entry.charge > 0) line(sheet, "سود و کارمزد پرداختی", trailing = money(entry.charge))
    sheet.addView(action(if (entry.receipt) "مدیریت تصویر رسید" else "افزودن تصویر رسید") {
        val form = Form(this)
        val receipt = ReceiptField(this, form, existing = entry.receipt)
        form.show("تصویر رسید") {
            val image = receipt.image
            if (image == null && !receipt.removed) true
            else {
                runChange(onSuccess = {
                    dialog.dismiss()
                    ledger.entries.find { it.id == entry.id }?.let(::entryDetail)
                }, form = form) { store.saveReceipt(entry.id, image) }
                false
            }
        }
    })
    space(sheet, 6)
    store.receipt(entry.id)?.let { image ->
        sheet.addView(ImageView(this).apply {
            adjustViewBounds = true
            setImageBitmap(BitmapFactory.decodeByteArray(image, 0, image.size))
            contentDescription = "تصویر رسید"
            setOnLongClickListener {
                val day = PersianDate.format(entry.day).replace('/', '-')
                openFile(true, "image/jpeg", "HesabYar-receipt-$day.jpg") { uri ->
                    background({
                        requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(image) }
                    }) { toast("تصویر رسید ذخیره شد.") }
                }
                true
            }
        })
        title(sheet, "برای ذخیره، تصویر را لمس کنید و نگه دارید.")
    }
    if (entry.occurrence?.startsWith("cheque:") != true && entry.kind != Kind.LOAN_DRAW) {
        space(sheet)
        sheet.addView(action("ویرایش") {
            dialog.dismiss()
            when {
                entry.kind == Kind.SHARED_EXPENSE -> sharedExpenseForm(entry)
                entry.kind.sharedSettlement -> sharedSettlementForm(entry.person, entry)
                else -> entryForm(entry.kind, entry)
            }
        })
        space(sheet, 6)
        sheet.addView(action("حذف تراکنش") { confirm("حذف تراکنش", "مانده‌ها و گزارش‌ها دوباره محاسبه می‌شوند.", "حذف") {
            runChange(onSuccess = { dialog.dismiss() }) { store.removeEntry(entry.id) }
        } })
    }
    if (entry.kind in listOf(Kind.INCOME, Kind.EXPENSE, Kind.TRANSFER, Kind.LEND, Kind.BORROW, Kind.REPAY, Kind.COLLECT)) {
        space(sheet, 6)
        sheet.addView(action("کپی تراکنش") {
            dialog.dismiss()
            val old = entry.copy(id = newId(), day = today(), due = entry.due?.coerceAtLeast(today()), occurrence = null,
                person = entry.person.takeIf { entry.kind.personAllowed }.orEmpty(),
                ref = if (entry.kind in setOf(Kind.COLLECT, Kind.REPAY)) entry.ref else "", receipt = false)
            entryForm(old.kind, old, copyImage = store.receipt(entry.id))
        })
    }
    if (entry.kind.categoryAllowed) {
        space(sheet, 6)
        sheet.addView(action("ساخت برنامهٔ تکرار از تراکنش") {
            dialog.dismiss()
            recordForm(RecordType.RULE, preset = Record(RecordType.RULE, name = entry.description.ifBlank { entry.kind.title },
                mode = entry.kind.name, amount = entry.amount, account = entry.account, link = entry.category,
                day = today() + 1, extra = entry.minute.toLong()))
        })
    }
    dialog.showRtl()
}

internal fun MainActivity.filterForm(initial: EntryFilter, apply: (EntryFilter) -> Unit) {
    val form = Form(this)
    val query = form.field("متن، مبلغ، برچسب یا تاریخ", initial.query, InputType.TYPE_CLASS_TEXT)
    val from = form.day("از تاریخ", initial.from, true)
    val to = form.day("تا تاریخ", initial.to, true)
    val kinds: List<Pair<Kind?, String>> = listOf(null to "همه") + Kind.entries.map { it to it.title }
    val kind = form.select("نوع تراکنش", kinds, initial.kind)
    val account = form.select("حساب", listOf("" to "همه") + ledger.items(RecordType.ACCOUNT).map { it.id to it.name }, initial.account)
    val person = personSelect(form, "شخص", listOf(PersonOption("", "", "همه")) + personOptions(), initial.person)
    val category = form.select("دسته‌بندی", listOf("" to "همه") + categoryChoices(), initial.category)
    val sort = form.select("مرتب‌سازی", listOf(0 to "جدیدترین", 1 to "قدیمی‌ترین", 2 to "بیشترین مبلغ"), initial.sort)
    form.show("جستجو و فیلتر", "اعمال") {
        require(from.value == null || to.value == null || from.value!! <= to.value!!) { "بازهٔ تاریخ معتبر نیست." }
        apply(EntryFilter(query.text.toString(), from.value, to.value, kind.value, account.value, person.value,
            category.value, sort.value, sharedOnly = initial.sharedOnly))
        true
    }
}
