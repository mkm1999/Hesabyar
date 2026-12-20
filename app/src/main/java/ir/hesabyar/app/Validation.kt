package ir.hesabyar.app

internal fun requireActiveAccount(ledger: Ledger, id: String) {
    require(ledger.record(id)?.let { it.type == RecordType.ACCOUNT && !it.inactive } == true) { "یک حساب فعال انتخاب کنید." }
}

internal fun validate(ledger: Ledger) {
    fun checkLink(id: String, type: RecordType) {
        require(ledger.record(id)?.type == type) { "این رکورد در بخش دیگری استفاده شده یا انتخاب معتبر نیست." }
    }
    fun positive(amount: Long) {
        require(amount in 1..MONEY_LIMIT) { "مبلغ باید مثبت و در محدوده مجاز باشد." }
    }
    fun checkDay(day: Long) {
        require(day in -25_000L..200_000L) { "تاریخ خارج از محدوده است." }
    }
    val entriesById = ledger.entries.associateBy(Entry::id)
    val entriesByRef = ledger.entries.filter { it.ref.isNotEmpty() }.groupBy(Entry::ref)
    val budgetKeys = HashSet<Pair<Long, String>>()
    ledger.records.forEach { record ->
        require(record.name.isNotBlank() && record.name.length <= 160) { "نام باید بین ۱ تا ۱۶۰ نویسه باشد." }
        require(record.detail.length <= 512 && record.note.length <= 8192) { "توضیحات بیش از حد طولانی است." }
        checkDay(record.day)
        when (record.type) {
            RecordType.ACCOUNT -> require(record.amount in -MONEY_LIMIT..MONEY_LIMIT)
            RecordType.CATEGORY -> require(Kind.valueOf(record.mode).categoryAllowed)
            RecordType.PERSON -> {
                require(normalizeCardNumber(record.cardNumber) == record.cardNumber) { "قالب ذخیرهٔ شماره کارت معتبر نیست." }
                require(normalizeIban(record.iban) == record.iban) { "قالب ذخیرهٔ شماره شبا معتبر نیست." }
            }
            RecordType.BUDGET -> {
                positive(record.amount)
                require(record.day == PersianDate.month(record.day) && budgetKeys.add(record.day to record.link)) {
                    "برای این ماه و دسته‌بندی بودجه ثبت شده است."
                }
                if (record.link.isNotEmpty()) {
                    checkLink(record.link, RecordType.CATEGORY)
                    require(ledger.record(record.link)?.mode == Kind.EXPENSE.name)
                }
                require(record.quantity in 1..100)
            }
            RecordType.GOAL -> positive(record.amount)
            RecordType.RULE -> {
                positive(record.amount)
                checkLink(record.account, RecordType.ACCOUNT)
                require(Kind.valueOf(record.mode).categoryAllowed && record.extra in 0..1439 && record.quantity in 1..31)
                Frequency.valueOf(record.detail)
                if (record.link.isNotEmpty()) {
                    checkLink(record.link, RecordType.CATEGORY)
                    require(ledger.record(record.link)?.mode == record.mode)
                }
            }
            RecordType.CHEQUE -> {
                positive(record.amount)
                require(record.detail.isNotBlank() && record.extra in 0..1)
                require(record.mode in chequeModes && record.quantity in 0..1)
                require(record.quantity == 0 || record.mode == "وصول‌شده")
                if (record.link.isNotEmpty()) checkLink(record.link, RecordType.PERSON)
                checkLink(record.account, RecordType.ACCOUNT)
                val clearance = entriesByRef[record.id].orEmpty()
                require(clearance.size == record.quantity)
                if (clearance.isNotEmpty()) {
                    val entry = clearance.single()
                    require(entry.kind == if (record.extra == 1L) Kind.INCOME else Kind.EXPENSE)
                    require(entry.occurrence == "cheque:${record.id}" && entry.amount == record.amount &&
                        entry.account == record.account && entry.person == record.link)
                }
            }
            RecordType.LOAN -> {
                positive(record.amount)
                checkLink(record.account, RecordType.ACCOUNT)
                require(record.extra in 0..MONEY_LIMIT && record.quantity in 1..360 && record.quantity <= record.amount)
                val draw = entriesByRef[record.id].orEmpty().filter { it.kind == Kind.LOAN_DRAW }.singleOrNull()
                require(draw != null && draw.amount == record.amount && draw.account == record.account)
                ledger.loanSchedule(record).forEach {
                    require(it.remaining >= 0 && it.feePaid <= it.fee && it.paid - it.feePaid <= it.principal) {
                        "پرداخت از ماندهٔ قسط بیشتر است."
                    }
                }
            }
        }
    }
    val goalBalance = HashMap<String, Long>()
    ledger.entries.sortedBy(Entry::day).groupBy(Entry::day).forEach { (_, rows) ->
        rows.forEach { entry ->
            positive(entry.amount)
            require(entry.description.length <= 512 && entry.note.length <= 8192 && entry.tags.length <= 512) {
                "شرح، یادداشت یا برچسب بیش از حد طولانی است."
            }
            checkDay(entry.day)
            require(entry.minute in 0..1439) { "ساعت تراکنش معتبر نیست." }
            val paidBySomeoneElse = entry.kind == Kind.SHARED_EXPENSE && entry.shared?.payer?.isNotEmpty() == true
            require(!entry.skipAccount || entry.kind.canSkipAccount && !paidBySomeoneElse) {
                "این تراکنش از گزینهٔ «روی حساب اعمال نشود» پشتیبانی نمی‌کند."
            }
            if (paidBySomeoneElse || entry.skipAccount) require(entry.account.isEmpty()) { "برای این تراکنش نباید حساب انتخاب شود." }
            else {
                checkLink(entry.account, RecordType.ACCOUNT)
                require(entry.day >= ledger.record(entry.account)!!.day) { "تاریخ تراکنش قبل از افتتاح حساب است." }
            }
            require((entry.kind == Kind.SHARED_EXPENSE) == (entry.shared != null)) { "صورتحساب مشترک معتبر نیست." }
            require(entry.charge in 0..entry.amount && (entry.charge == 0L || entry.kind == Kind.LOAN_PAY))
            if (entry.person.isNotEmpty() || entry.kind.personRequired) checkLink(entry.person, RecordType.PERSON)
            if (entry.category.isNotEmpty()) {
                checkLink(entry.category, RecordType.CATEGORY)
                val categoryKind = if (entry.kind == Kind.SHARED_EXPENSE) Kind.EXPENSE else entry.kind
                require(categoryKind.categoryAllowed && ledger.record(entry.category)?.mode == categoryKind.name)
            }
            if (entry.kind in setOf(Kind.INCOME, Kind.EXPENSE) && entry.ref.isNotEmpty()) checkLink(entry.ref, RecordType.CHEQUE)
            when (entry.kind) {
                Kind.SHARED_EXPENSE -> {
                    val shared = requireNotNull(entry.shared)
                    require(entry.person.isEmpty() && shared.shares.size >= 2 && "" in shared.shares && shared.payer in shared.shares &&
                        shared.shares.values.all { it in 0..entry.amount } && shared.shares.values.sum() == entry.amount) {
                        "جمع سهم‌ها باید برابر مبلغ صورتحساب باشد و پرداخت‌کننده در جمع باشد."
                    }
                    shared.shares.keys.filter(String::isNotEmpty).forEach { checkLink(it, RecordType.PERSON) }
                }
                Kind.SHARED_PAY, Kind.SHARED_RECEIVE -> checkLink(entry.person, RecordType.PERSON)
                Kind.TRANSFER -> {
                    checkLink(entry.target, RecordType.ACCOUNT)
                    require(entry.account != entry.target && entry.day >= ledger.record(entry.target)!!.day) { "حساب مقصد یا تاریخ انتقال معتبر نیست." }
                }
                Kind.COLLECT, Kind.REPAY -> {
                    val original = entriesById[entry.ref]
                    val expected = if (entry.kind == Kind.COLLECT) Kind.LEND else Kind.BORROW
                    require(original != null && original.kind == expected && original.person == entry.person && original.day <= entry.day) {
                        "قرض مرتبط با این تسویه معتبر نیست."
                    }
                }
                Kind.LEND, Kind.BORROW -> entry.due?.let { checkDay(it); require(it >= entry.day) }
                Kind.GOAL_IN, Kind.GOAL_OUT -> {
                    checkLink(entry.ref, RecordType.GOAL)
                    goalBalance.merge(entry.ref, -entry.kind.direction * entry.amount, Math::addExact)
                }
                Kind.LOAN_DRAW -> checkLink(entry.ref, RecordType.LOAN)
                Kind.LOAN_PAY -> {
                    checkLink(entry.ref, RecordType.LOAN)
                    val loan = ledger.record(entry.ref)!!
                    val draw = entriesByRef[entry.ref].orEmpty().firstOrNull { it.kind == Kind.LOAN_DRAW }
                    require(draw != null && entry.day >= draw.day && entry.slot in 0 until loan.quantity)
                }
                else -> Unit
            }
        }
        require(goalBalance.values.none { it < 0 }) { "برداشت از موجودی هدف بیشتر است." }
    }
    require(ledger.openItems(Long.MAX_VALUE).none { it.remaining < 0 }) { "جمع تسویه از مبلغ قرض بیشتر است." }
    ledger.balances(Long.MAX_VALUE)
    ledger.sharedBalances(Long.MAX_VALUE)
}
