package ir.hesabyar.app

import android.text.InputType

internal fun MainActivity.recordForm(type: RecordType, previous: Record? = null, preset: Record? = null,
                                    assistantTiming: AssistantTiming? = null) {
    val old = previous ?: preset ?: Record(type, name = "", day = if (type == RecordType.BUDGET) budgetMonth else today())
    val form = Form(this)
    val name = form.field("نام", old.name)
    val currentKinds = listOf(Kind.EXPENSE.name to Kind.EXPENSE.title, Kind.INCOME.name to Kind.INCOME.title)
    val mode = when (type) {
        RecordType.ACCOUNT -> form.select("نوع حساب", accountModes.map { it to it }, old.mode.ifEmpty { accountModes.first() })
        RecordType.CATEGORY, RecordType.RULE -> form.select("نوع", currentKinds, old.mode.ifEmpty { Kind.EXPENSE.name })
        RecordType.CHEQUE -> form.select("وضعیت", chequeModes.map { it to it }, old.mode.ifEmpty { chequeModes.first() })
        else -> null
    }
    val detail = when (type) {
        RecordType.PERSON -> form.field("نام مستعار", old.detail)
        RecordType.CATEGORY -> form.field("نام انگلیسی", old.detail)
        RecordType.CHEQUE -> form.field("شماره چک", old.detail, InputType.TYPE_CLASS_TEXT)
        else -> null
    }
    val phone = if (type == RecordType.PERSON) form.field("تلفن اختیاری", old.mode, InputType.TYPE_CLASS_PHONE) else null
    val cardNumber = if (type == RecordType.PERSON)
        form.field("شماره کارت اختیاری", number(old.cardNumber), InputType.TYPE_CLASS_NUMBER).apply {
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩ -")
            setRawInputType(InputType.TYPE_CLASS_NUMBER)
            textDirection = android.view.View.TEXT_DIRECTION_LTR
        } else null
    val iban = if (type == RecordType.PERSON)
        form.field("شماره شبا اختیاری", number(old.iban), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS).apply {
            textDirection = android.view.View.TEXT_DIRECTION_LTR
        } else null
    val link = when (type) {
        RecordType.BUDGET -> form.select("دسته هزینه", listOf("" to "بودجهٔ کل") + categoryChoices(Kind.EXPENSE), old.link)
        RecordType.CHEQUE -> personSelect(form, "شخص مرتبط", listOf(PersonOption("", "", "انتخاب نشده")) + personOptions(), old.link)
        RecordType.RULE -> form.select("دسته‌بندی متناسب با نوع تراکنش", listOf("" to "بدون دسته‌بندی") + categoryChoices(), old.link)
        else -> null
    }
    val account = if (type in setOf(RecordType.CHEQUE, RecordType.LOAN, RecordType.RULE))
        form.select("حساب مرتبط", accountChoices(old.account),
            if (assistantTiming != null) old.account else old.account.ifEmpty(::defaultAccount)) else null
    val amountLabel = when (type) {
        RecordType.ACCOUNT -> "موجودی اولیه"
        RecordType.LOAN -> "اصل وام"
        RecordType.BUDGET -> "سقف بودجه"
        RecordType.GOAL -> "مبلغ هدف"
        else -> "مبلغ"
    }
    val amount = if (type !in setOf(RecordType.PERSON, RecordType.CATEGORY))
        form.field("$amountLabel (${currency()})", inputAmount(old.amount), amountInput) else null
    val day = when (type) {
        RecordType.ACCOUNT -> form.day("تاریخ افتتاح", old.day)
        RecordType.BUDGET -> form.day("یکی از روزهای ماه بودجه", old.day)
        RecordType.LOAN -> form.day("سررسید اولین قسط",
            if (assistantTiming != null) preset?.day?.takeIf { it != Long.MIN_VALUE } else previous?.day ?: preset?.day ?: PersianDate.shift(today(), 1))
        RecordType.RULE -> form.day("تاریخ اجرای بعدی", if (previous == null && preset == null) today() + 1 else old.day)
        RecordType.GOAL -> form.day("تاریخ هدف", previous?.day ?: PersianDate.shift(today(), 1))
        RecordType.CHEQUE -> form.day("سررسید چک", old.day)
        else -> null
    }
    val receiptDay = if (type == RecordType.LOAN && previous == null && assistantTiming != null)
        form.day("تاریخ دریافت وام", assistantTiming.day) else null
    val receiptTime = if (receiptDay != null && assistantTiming != null) form.time(assistantTiming.minute) else null
    val fee = if (type == RecordType.LOAN) form.field("مجموع سود و کارمزد (${currency()})", inputAmount(old.extra), amountInput) else null
    val quantity = when (type) {
        RecordType.LOAN -> form.field("تعداد اقساط",
            (old.quantity.takeIf { it > 0 } ?: 12.takeIf { assistantTiming == null })?.toString()?.let(::number).orEmpty(),
            InputType.TYPE_CLASS_NUMBER)
        RecordType.BUDGET -> form.field("آستانهٔ هشدار (درصد)", number((old.quantity.takeIf { it > 0 } ?: 80).toString()), InputType.TYPE_CLASS_NUMBER)
        else -> null
    }
    val frequency = if (type == RecordType.RULE) form.select("تناوب",
        Frequency.entries.map { it.name to it.title }, old.detail.ifEmpty { Frequency.MONTHLY.name }) else null
    val direction = if (type == RecordType.CHEQUE) form.select("نوع چک", listOf(0L to "پرداختی", 1L to "دریافتی"), old.extra) else null
    val color = if (type in listOf(RecordType.ACCOUNT, RecordType.CATEGORY)) form.select("رنگ", listOf("سبز", "آبی", "بنفش",
        "کهربایی", "قرمز", "زیتونی").mapIndexed { index, label -> index to label }, old.color) else null
    val icon = if (color != null) form.select("آیکون", recordIcons, old.icon.ifEmpty { "●" }) else null
    val note = form.field("یادداشت", old.note, multiline = true)
    form.show(if (previous == null) "ثبت · ${sectionTitle(type)}" else "ویرایش · ${previous.name}") {
        require(assistantTiming == null || day?.value != null) { "سررسید اولین قسط را انتخاب کنید." }
        require(receiptDay == null || receiptDay.value != null) { "تاریخ دریافت وام را انتخاب کنید." }
        require(receiptTime == null || receiptTime.value >= 0) { "ساعت دریافت وام را انتخاب کنید." }
        val d = day?.value ?: old.day
        val receivedOn = receiptDay?.value ?: today()
        val input = amount?.text?.toString().orEmpty()
        val quantityValue = quantity?.text?.toString()?.asciiDigits()?.toIntOrNull()
        require(quantity == null || quantityValue != null) { "تعداد یا درصد معتبر نیست." }
        val selected = old.copy(name = name.text.toString().trim(),
            detail = detail?.text?.toString()?.trim() ?: frequency?.value ?: old.detail,
            note = note.text.toString().trim(), account = account?.value ?: old.account, link = link?.value ?: old.link,
            mode = phone?.text?.toString()?.trim() ?: mode?.value ?: old.mode, day = if (type == RecordType.BUDGET) PersianDate.month(d) else d,
            amount = if (input.isBlank()) 0 else parseMoney(input, type == RecordType.ACCOUNT),
            extra = direction?.value ?: if (fee != null) fee.text.toString().ifBlank { "0" }.let { parseMoney(it) } else old.extra,
            quantity = quantityValue ?: if (type == RecordType.RULE && (previous == null || d != old.day))
                PersianDate.parts(d).day else old.quantity,
            color = color?.value ?: 0, icon = icon?.value ?: old.icon,
            cardNumber = cardNumber?.text?.toString()?.let(::normalizeCardNumber) ?: old.cardNumber,
            iban = iban?.text?.toString()?.let(::normalizeIban) ?: old.iban)
        require(selected.name.isNotBlank()) { "نام را وارد کنید." }
        if (type == RecordType.CHEQUE && selected.mode == chequeModes[1] && previous?.mode != chequeModes[1]) {
            chooseChequeClearance(selected, form = form)
        } else {
            runChange(form = form) {
                if (type == RecordType.CHEQUE) store.saveCheque(selected, book = selected.quantity == 1)
                else store.save(selected, receivedOn = receivedOn, receivedMinute = receiptTime?.value ?: 0)
                if (type == RecordType.RULE) store.postRules(today())
            }
        }
        false
    }
}

internal fun MainActivity.globalSearch() {
    val form = Form(this)
    val query = form.field("جستجو در دفتر مالی")
    form.show("جستجوی سراسری", "جستجو") {
        val raw = query.text.toString().trim()
        require(raw.isNotEmpty()) { "عبارتی برای جستجو وارد کنید." }
        val key = raw.searchKey()
        val records = ledger.records.filter {
            listOf(it.name, it.detail, it.note, it.mode).any { value -> value.searchKey().contains(key) }
        }
        val entries = EntryFilter(query = raw).apply(ledger)
        val results = column().apply { pad(this, 16, 8) }
        val dialog = modal("نتایج جستجو").setView(scrolled(results))
            .setPositiveButton("بستن", null).create()
        if (records.isEmpty() && entries.isEmpty()) results.addView(text("نتیجه‌ای پیدا نشد.", 14, ui.muted))
        records.take(50).forEach {
            val name = if (it.type == RecordType.PERSON) ledger.personName(it.id) else it.name
            line(results, name, sectionTitle(it.type)) { recordDetail(it) }
        }
        if (entries.isNotEmpty()) {
            entries.take(12).forEach { transactionLine(results, it) }
            results.addView(action("همه تراکنش‌های مطابق") { dialog.dismiss(); showEntries(EntryFilter(query = raw)) })
        }
        dialog.showRtl()
        true
    }
}

internal fun MainActivity.importMessage(message: String = "") {
    val form = Form(this)
    val input = form.field("متن پیامک بانکی", message, multiline = true)
    form.show("ورود پیامک بانکی", "بررسی متن") {
        val raw = input.text.toString().asciiDigits()
        val amountRegex = Regex("""(?:مبلغ\s*[:：]?\s*)?([0-9][0-9,٬.]*)\s*(ریال|تومان)""")
        val normalized = raw.replace("ي", "ی").replace("ك", "ک")
        val matches = amountRegex.findAll(normalized).toList()
        val amountMatch = matches.firstOrNull { it.value.trim().startsWith("مبلغ") } ?: matches.firstOrNull()
        val amount = if (amountMatch == null) 0L else {
            val parsed = amountMatch.groupValues[1].replace(",", "").replace("٬", "").toBigDecimalOrNull()
            runCatching { if (amountMatch.groupValues[2] == "تومان") parsed?.movePointRight(1)?.longValueExact()
                else parsed?.longValueExact() }.getOrNull()?.takeIf { it in 1..MONEY_LIMIT } ?: 0L
        }
        val kind = if (Regex("واریز|بستانکار").containsMatchIn(normalized) && !Regex("برداشت|خرید").containsMatchIn(normalized))
            Kind.INCOME else Kind.EXPENSE
        entryForm(kind, draft = Entry(kind = kind, amount = amount, account = defaultAccount(), description = "پیامک بانکی",
            note = "اطلاعات شناسایی‌شده را با پیام اصلی تطبیق دهید."))
        true
    }
}
