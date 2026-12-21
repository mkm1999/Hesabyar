package ir.hesabyar.app

import android.widget.LinearLayout

internal val reportNames = listOf("نمای مالی", "درآمد", "هزینه", "دسته‌بندی‌ها", "حساب‌ها", "اشخاص",
    "بدهکاری و طلبکاری", "جریان نقدی", "ارزش خالص دارایی", "مقایسه ماه‌ها", "بیشترین هزینه‌ها")
internal val reportPeriods = listOf("این ماه", "ماه قبل", "امروز", "امسال", "سال قبل", "بازهٔ سفارشی")
internal data class ReportData(val from: Long, val to: Long, val rows: List<Entry>, val activeFilter: EntryFilter)
internal fun MainActivity.reportData(type: Int = reportType, period: Int = reportPeriod, scope: EntryFilter = reportFilter): ReportData {
    val now = today()
    val month = PersianDate.month(now)
    val year = PersianDate.year(now)
    val (start, end) = when (period) {
        1 -> PersianDate.shift(month, -1) to month - 1
        2 -> now to now
        3 -> year to now
        4 -> PersianDate.shift(year, -12) to year - 1
        else -> month to now
    }
    val from = scope.from ?: minOf(start, scope.to?.let(PersianDate::month) ?: start)
    val to = scope.to ?: maxOf(end, from)
    val filter = scope.copy(from = from, to = to)
    val rows = filter.apply(ledger).filter {
        when (type) {
            1 -> it.income > 0
            2, 10 -> it.expense > 0
            else -> true
        }
    }
    return ReportData(from, to, rows, filter)
}
internal fun MainActivity.reports() {
    val data = reportData()
    val rows = data.rows
    val income = rows.sumOf(Entry::income)
    val expense = rows.sumOf(Entry::expense)
    val days = (data.to - data.from + 1).coerceAtLeast(1)
    body.addView(pair(action(reportNames[reportType], true) {
        modal("نوع گزارش").setItems(reportNames.toTypedArray()) { _, which ->
            reportType = which; render()
        }.showRtl()
    }, action(reportPeriods[reportPeriod]) {
        modal("بازهٔ گزارش").setItems(reportPeriods.toTypedArray()) { _, which ->
            if (which == 5) filterForm(data.activeFilter) { reportFilter = it; reportPeriod = 5; render() }
            else { reportPeriod = which; reportFilter = reportFilter.copy(from = null, to = null); render() }
        }.showRtl()
    }))
    space(body, 8)
    body.addView(pair(action("فیلتر گزارش") {
        filterForm(data.activeFilter) { reportFilter = it; reportPeriod = 5; render() }
    }, action("خروجی گزارش") { chooseExport(data) }))
    space(body)
    title(body, "${date(data.from)} تا ${date(data.to)}")
    when (reportType) {
        0, 1, 2 -> {
            card {
                if (reportType != 2) line(this, "درآمد", trailing = money(income))
                if (reportType != 1) line(this, "هزینه", trailing = money(expense), tone = ui.negative)
                if (reportType == 0) line(this, "خالص درآمد و هزینه", trailing = money(income - expense))
                if (reportType != 1) line(this, "میانگین هزینه روزانه", trailing = money(expense / days))
            }
            if (rows.isNotEmpty()) {
                title(body, if (days <= 35) "روند روزانه" else "روند ماهانه")
                val periods = rows.groupBy { if (days <= 35) it.day else PersianDate.month(it.day) }.toSortedMap().entries.toList().takeLast(12)
                card {
                    val values = periods.map { (day, group) ->
                        (if (days <= 35) date(day) else month(day)) to when (reportType) {
                            1 -> group.sumOf(Entry::income)
                            2 -> group.sumOf(Entry::expense)
                            else -> group.sumOf { it.income - it.expense }
                        }
                    }
                    chart(this, values) { i ->
                        val start = periods[i].key
                        showEntries(data.activeFilter.copy(from = maxOf(start, data.from),
                            to = minOf(data.to, if (days <= 35) start else PersianDate.shift(start, 1) - 1)))
                    }
                }
            } else empty(body, "داده‌ای در این بازه ثبت نشده است.")
        }
        3 -> {
            title(body, "هزینه بر اساس دسته")
            val categories = groupedExpenses(rows)
            card {
                if (categories.isEmpty()) addView(text("هزینه‌ای یافت نشد", 14, ui.muted))
                else chart(this, categories.map { expenseLabel(it.first) to it.second }) { index ->
                    val group = categories[index].first
                    if (group.isEmpty() || group == "loan-fees") reportList(rows.filter {
                        if (group.isEmpty()) it.kind == Kind.EXPENSE && it.category.isEmpty() else it.charge > 0
                    }, expenseLabel(group)) else showEntries(data.activeFilter.copy(category = group))
                }
            }
            title(body, "درآمد بر اساس دسته")
            val groups = rows.filter { it.income > 0 }.groupBy(Entry::category).entries.toList()
            card {
                if (groups.isEmpty()) addView(text("درآمدی یافت نشد", 14, ui.muted))
                else chart(this, groups.map { (id, entries) -> expenseLabel(id) to entries.sumOf(Entry::income) }) { index ->
                    reportList(groups[index].value, expenseLabel(groups[index].key))
                }
            }
        }
        4 -> {
            val balances = ledger.balances(data.to)
            val previous = ledger.balances(data.from - 1)
            card { ledger.items(RecordType.ACCOUNT).filter { data.activeFilter.account.isEmpty() || it.id == data.activeFilter.account }.forEach {
                val difference = balances.getValue(it.id) - previous.getValue(it.id)
                line(this, it.name, "تغییر موجودی ${money(difference)}", money(balances.getValue(it.id))) {
                    showEntries(data.activeFilter.copy(account = it.id))
                }
            } }
        }
        5, 6 -> {
            val open = ledger.openItems(data.to).filter { data.activeFilter.person.isEmpty() || it.entry.person == data.activeFilter.person }
            val shared = ledger.sharedBalances(data.to).filterKeys { data.activeFilter.person.isEmpty() || it == data.activeFilter.person }
            card {
                line(this, "طلب بابت قرض تا پایان بازه", trailing = money(open.filter { it.entry.kind == Kind.LEND }.sumOf(OpenItem::remaining)))
                line(this, "بدهی بابت قرض تا پایان بازه", trailing = money(open.filter { it.entry.kind == Kind.BORROW }.sumOf(OpenItem::remaining)))
                line(this, "طلب بابت خرج مشترک", trailing = money(shared.values.filter { it > 0 }.sum()))
                line(this, "بدهی بابت خرج مشترک", trailing = money(-shared.values.filter { it < 0 }.sum()))
                if (reportType == 6) line(this, "اصل وام‌های باقی‌مانده", trailing = money(ledger.loanPrincipal(data.to)))
            }
            ledger.items(RecordType.PERSON).filter { data.activeFilter.person.isEmpty() || it.id == data.activeFilter.person }.forEach { person ->
                val personItems = open.filter { it.entry.person == person.id }
                val lent = personItems.filter { it.entry.kind == Kind.LEND }.sumOf(OpenItem::remaining)
                val borrowed = personItems.filter { it.entry.kind == Kind.BORROW }.sumOf(OpenItem::remaining)
                val balance = shared[person.id] ?: 0
                card { line(this, ledger.personName(person.id),
                    "طلب بابت قرض ${money(lent)} · بدهی بابت قرض ${money(borrowed)}\n${sharedBalanceLabel(balance)} · ${money(kotlin.math.abs(balance))}") {
                    showPerson(person.id)
                } }
            }
        }
        7 -> {
            val scopedAccount = data.activeFilter.account
            val cashFlow = rows.map { it.cashFlow(scopedAccount) }
            val incoming = cashFlow.filter { it > 0 }.sum()
            val outgoing = -cashFlow.filter { it < 0 }.sum()
            card {
                chart(this, listOf("ورود وجه" to incoming, "خروج وجه" to outgoing), listOf(ui.accent, ui.negative)) { index ->
                    reportList(rows.filterIndexed { i, _ -> if (index == 0) cashFlow[i] > 0 else cashFlow[i] < 0 }, "گردش نقدی")
                }
                line(this, "خالص جریان نقدی", trailing = money(incoming - outgoing))
            }
        }
        8 -> {
            val start = ledger.totals(data.from - 1)
            val end = ledger.totals(data.to)
            card {
                chart(this, listOf("ابتدای بازه" to start.net, "انتهای بازه" to end.net))
                line(this, "تغییر خالص دارایی", trailing = money(end.net - start.net))
                line(this, "دارایی در انتهای بازه", trailing = money(end.assets))
                line(this, "بدهی در انتهای بازه", trailing = money(end.debt))
            }
        }
        9 -> {
            val last = PersianDate.month(data.to)
            val first = PersianDate.month(data.from)
            val base = if (first == last && reportPeriod != 5) PersianDate.shift(last, -5) else first
            val groups = ArrayList<Long>()
            var month = base
            while (month <= last && groups.size < 60) { groups.add(month); month = PersianDate.shift(month, 1) }
            groups.asReversed().forEach { start ->
                val end = minOf(data.to, PersianDate.shift(start, 1) - 1)
                val rangeStart = if (base < first) start else maxOf(data.from, start)
                val monthly = data.activeFilter.copy(from = rangeStart, to = end).apply(ledger)
                card {
                    title(this, month(start))
                    chart(this, listOf("درآمد" to monthly.sumOf(Entry::income), "هزینه" to monthly.sumOf(Entry::expense)),
                        listOf(ui.accent, ui.negative)) { index ->
                        reportList(monthly.filter { if (index == 0) it.income > 0 else it.expense > 0 }, month(start))
                    }
                }
            }
        }
        10 -> {
            val highest = rows.sortedByDescending(Entry::expense)
            if (highest.isEmpty()) empty(body, "هزینه‌ای پیدا نشد")
            else card { highest.take(30).forEach { transactionLine(this, it) } }
        }
    }
    if (rows.isNotEmpty()) body.addView(action("تراکنش‌های این گزارش") { reportList(rows, "تراکنش‌های گزارش") })
}
internal fun MainActivity.reportList(rows: List<Entry>, heading: String) {
    var limit = 100
    val content = column().apply { pad(this, 16, 8) }
    fun display() {
        content.removeAllViews()
        if (rows.isEmpty()) content.addView(text("تراکنشی یافت نشد", 14, ui.muted))
        rows.take(limit).forEach { transactionLine(content, it) }
        if (rows.size > limit) content.addView(action("نمایش بیشتر") { limit += 100; display() })
    }
    display()
    modal(heading).setView(scrolled(content)).setPositiveButton("بستن", null).showRtl()
}
