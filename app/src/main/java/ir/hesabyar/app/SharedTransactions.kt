package ir.hesabyar.app

import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import java.time.LocalTime

internal fun MainActivity.sharedExpenseForm(previous: Entry? = null, initialPerson: String = "", initialAccount: String = defaultAccount(),
                                            draft: Entry? = null, draftPayerKnown: Boolean = true,
                                            assistantTiming: AssistantTiming? = null) {
    val old = previous ?: draft
    val form = Form(this)
    val existing = old?.shared
    val id = old?.id ?: newId()
    val participants = (existing?.shares?.keys?.toList() ?: listOfNotNull("", initialPerson.takeIf(String::isNotEmpty))).toMutableList()
    val name: (String) -> String = { if (it.isEmpty()) "من" else ledger.personName(it) }
    var payer = if (draft != null && !draftPayerKnown) null else existing?.payer.orEmpty()
    val total = form.field("مبلغ کل (${currency()})", inputAmount(old?.amount ?: 0), amountInput)
    val participantsPanel = column()
    form.layout.addView(participantsPanel)
    val shareForm = Form(this).apply { layout.setPadding(0, 0, 0, 0) }
    participantsPanel.addView(shareForm.layout)
    val fields = linkedMapOf<String, EditText>()
    lateinit var refreshParticipants: () -> Unit
    form.layout.addView(action("＋  افزودن شخص") {
        val options = personOptions().filter { it.personId !in participants }
        choosePersonOption("افزودن شخص", options) { person ->
            participants.add(person)
            refreshParticipants()
        }
    })
    space(form.layout)
    val payerButton = action(payer?.let(name) ?: "انتخاب نشده") {}
    form.label("پرداخت‌کننده")
    form.layout.addView(payerButton)
    space(form.layout)
    val accountForm = Form(this).apply { layout.setPadding(0, 0, 0, 0) }
    val (account, skipAccount) = transactionAccount(accountForm, "حساب پرداخت", accountChoices(old?.account.orEmpty()),
        if (draft != null) draft.account else old?.account?.ifEmpty { initialAccount } ?: initialAccount, old?.skipAccount == true)
    form.layout.addView(accountForm.layout)
    fun showAccount() {
        payerButton.text = payer?.let(name) ?: "انتخاب نشده"
        accountForm.layout.visibility = if (payer == "" || payer == null && assistantTiming != null) View.VISIBLE else View.GONE
    }
    payerButton.setOnClickListener {
        choosePersonOption("پرداخت‌کننده", participants.map { PersonOption(it, it, name(it)) }, payer.orEmpty()) {
            payer = it
            showAccount()
        }
    }
    fun calculateShares(): Map<String, Long> {
        val value = runCatching { parseMoney(total.text.toString()) }.getOrDefault(0)
        return equalShares(value, participants)
    }
    fun refreshShares() {
        if (assistantTiming != null && total.text.isBlank()) return
        val values = calculateShares()
        fields.forEach { (person, input) ->
            val value = values.getValue(person)
            val amount = if (assistantTiming != null && value == 0L) "0"
                else groupFinancialInput(inputAmount(value), prefs.getBoolean("latin", false))
            if (input.text.toString() != amount) input.setText(amount)
        }
    }
    fun rebuild(shares: Map<String, String>) {
        fields.clear()
        shareForm.layout.removeAllViews()
        participants.forEach { person ->
            if (person.isNotEmpty()) {
                val heading = row()
                heading.addView(text(name(person), 14, ui.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
                heading.addView(iconButton(Symbol.CLOSE, "حذف ${name(person)} از خرج") {
                    participants.remove(person)
                    if (payer == person) { payer = if (draft == null) "" else null; showAccount() }
                    refreshParticipants()
                })
                shareForm.layout.addView(heading)
            }
            fields[person] = shareForm.field("سهم ${name(person)} (${currency()})", shares[person].orEmpty(), amountInput)
        }
    }
    refreshParticipants = {
        rebuild(if (assistantTiming != null) fields.mapValues { it.value.text.toString() }
            else calculateShares().mapValues { inputAmount(it.value) })
    }
    if (assistantTiming == null) {
        total.onEdit(::refreshShares)
        rebuild((existing?.shares ?: calculateShares()).mapValues { inputAmount(it.value) })
    } else {
        form.layout.addView(action("تقسیم مساوی") { refreshShares() })
        rebuild(emptyMap())
    }
    showAccount()
    val date = form.day("تاریخ", if (assistantTiming != null) assistantTiming.day else old?.day ?: today())
    val time = form.time(assistantTiming?.minute ?: old?.minute ?: LocalTime.now().let { it.hour * 60 + it.minute })
    val category = form.select("دسته‌بندی", listOf("" to "بدون دسته‌بندی") + categoryChoices(Kind.EXPENSE), old?.category.orEmpty())
    val description = form.field("شرح", old?.description.orEmpty())
    val note = form.field("یادداشت", old?.note.orEmpty(), multiline = true)
    form.show(if (previous == null) Kind.SHARED_EXPENSE.title else "ویرایش خرج مشترک") {
        require(participants.size > 1) { "دست‌کم یک نفر را به خرج اضافه کنید." }
        val selectedPayer = requireNotNull(payer) { "پرداخت‌کننده را انتخاب کنید." }
        val value = parseMoney(total.text.toString())
        require(value > 0) { "مبلغ کل باید مثبت باشد." }
        val selectedDay = requireNotNull(date.value) { "تاریخ تراکنش را انتخاب کنید." }
        require(time.value >= 0) { "ساعت تراکنش را انتخاب کنید." }
        require(assistantTiming == null || fields.values.none { it.text.isBlank() }) { "سهم هر نفر را وارد کنید." }
        val shares = fields.mapValues { (_, input) ->
            parseMoney(input.text.toString().ifBlank { "0" })
        }
        require(shares.values.sum() == value) { "جمع سهم هر نفر باید برابر مبلغ کل باشد." }
        val skipPaymentAccount = selectedPayer.isEmpty() && skipAccount.value
        if (selectedPayer.isEmpty() && !skipPaymentAccount) require(account.value.isNotEmpty()) { "حساب پرداخت را انتخاب کنید." }
        val entry = Entry(id = id, kind = Kind.SHARED_EXPENSE, amount = value, day = selectedDay, minute = time.value,
            account = if (selectedPayer.isEmpty()) account.value else "", category = category.value, description = description.text.toString().trim(),
            note = note.text.toString().trim(), shared = SharedExpense(selectedPayer, shares), skipAccount = skipPaymentAccount)
        fun save() = runChange(form = form) { store.save(entry) }
        if (previous == null && ledger.entries.any { it.kind == entry.kind && it.day == entry.day && it.amount == entry.amount &&
                it.account == entry.account && it.shared == entry.shared && it.description == entry.description }) {
            confirm("خرج مشترک مشابه", "صورتحسابی با همین مشخصات برای این تاریخ ثبت شده است.", "ثبت دوباره", ::save)
        } else save()
        false
    }
}

internal fun MainActivity.sharedSettlementForm(personId: String, previous: Entry? = null, initialAccount: String = defaultAccount(),
                                               draft: Entry? = null, assistantTiming: AssistantTiming? = null) {
    val old = previous ?: draft
    val form = Form(this)
    val id = old?.id ?: newId()
    val chosenDay = old?.day ?: today()
    var selectedPerson = personId
    fun balanceFor(person: String, day: Long) = ledger.sharedBalances(day, previous?.id)[person] ?: 0
    val balance = balanceFor(personId, chosenDay)
    lateinit var choosePerson: (String) -> Unit
    if (personId.isEmpty()) {
        val balances = ledger.sharedBalances(chosenDay)
        val options = personOptions().sortedByDescending { (balances[it.personId] ?: 0L) != 0L }.map { option ->
            val personBalance = balances[option.personId] ?: 0L
            val status = sharedBalanceLabel(personBalance)
            option.copy(subtitle = if (personBalance == 0L) status else "$status · ${money(kotlin.math.abs(personBalance))}")
        }
        val choices = if (draft == null) options else listOf(PersonOption("", "", "انتخاب نشده")) + options
        personSelect(form, "شخص مرتبط", choices, personId) { choosePerson(it) }
    } else line(form.layout, "شخص مرتبط", ledger.personName(personId))
    val direction = form.select("نوع تسویه", listOf(Kind.SHARED_PAY to "پرداخت به شخص", Kind.SHARED_RECEIVE to "دریافت از شخص"),
        old?.kind ?: if (balance > 0) Kind.SHARED_RECEIVE else Kind.SHARED_PAY)
    val amount = form.field("مبلغ تسویه (${currency()})", inputAmount(old?.amount ?: kotlin.math.abs(balance)), amountInput)
    val (account, skipAccount) = transactionAccount(form, "حساب", accountChoices(old?.account.orEmpty()),
        old?.account ?: initialAccount, old?.skipAccount == true)
    val day = form.day("تاریخ", if (assistantTiming != null) assistantTiming.day else chosenDay)
    choosePerson = { person ->
        if (selectedPerson != person) {
            selectedPerson = person
            val current = balanceFor(person, day.value ?: chosenDay)
            if (draft == null) {
                direction.value = if (current > 0) Kind.SHARED_RECEIVE else Kind.SHARED_PAY
                amount.setText(inputAmount(kotlin.math.abs(current)))
            }
        }
    }
    val time = form.time(assistantTiming?.minute ?: old?.minute ?: LocalTime.now().let { it.hour * 60 + it.minute })
    val note = form.field("یادداشت", old?.note.orEmpty(), multiline = true)
    form.show(if (previous == null) "تسویهٔ حساب مشترک" else "ویرایش تسویهٔ مشترک") {
        require(selectedPerson.isNotEmpty()) { "شخص مرتبط با تسویه را انتخاب کنید." }
        val value = parseMoney(amount.text.toString())
        require(value > 0) { "مبلغ تسویه باید مثبت باشد." }
        require(skipAccount.value || account.value.isNotEmpty()) { "حساب پرداخت یا دریافت را انتخاب کنید." }
        val date = requireNotNull(day.value) { "تاریخ تراکنش را انتخاب کنید." }
        require(time.value >= 0) { "ساعت تراکنش را انتخاب کنید." }
        val current = balanceFor(selectedPerson, date)
        val entry = Entry(id = id, kind = direction.value, amount = value, account = account.value, day = date, minute = time.value,
            person = selectedPerson, note = note.text.toString().trim(), skipAccount = skipAccount.value)
        val after = Math.addExact(current, entry.sharedSettlementDelta)
        fun save() = runChange(form = form) { store.save(entry, expectedSharedBalance = current) }
        val reversesOrIncreasesBalance = after != 0L &&
            (current == 0L || (after > 0) != (current > 0) || kotlin.math.abs(after) > kotlin.math.abs(current))
        if (reversesOrIncreasesBalance) {
            val visible = groupFinancialInput(inputAmount(kotlin.math.abs(after)), prefs.getBoolean("latin", false))
            val effect = if (after > 0) "طلبکار" else "بدهکار"
            confirm("تأیید تسویه", "پس از ثبت، $visible ${currency()} $effect می‌شوی.", "ثبت تسویه", ::save)
        } else save()
        false
    }
}
