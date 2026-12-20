package ir.hesabyar.app

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import kotlin.math.roundToInt

internal fun MainActivity.dashboard() {
    val now = today()
    val start = PersianDate.month(now)
    val previous = PersianDate.shift(start, -1)
    val rows = ledger.period(start, now)
    val old = ledger.period(previous, start - 1)
    val income = rows.sumOf(Entry::income)
    val expense = rows.sumOf(Entry::expense)
    val totals = ledger.totals(now)
    card(fill = ui.hero) {
        addView(text("ارزش خالص دارایی", 14, ui.heroSub))
        space(this, 4)
        addView(text(amount(totals.net), 38, Color.WHITE, true))
        addView(text(if (hidden) "مبالغ مخفی‌اند" else currency(), 13, ui.heroSub))
        space(this, 14)
        val divider = android.view.View(this@dashboard).apply { setBackgroundColor(0x44000000 or (ui.heroSub and 0xFFFFFF)) }
        addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
        space(this, 12)
        addView(pair(heroMetric("دارایی‌ها", totals.assets), heroMetric("بدهی‌ها", totals.debt)))
    }
    body.addView(action("＋  ثبت تراکنش", true) { chooseTransaction() })
    space(body, 16)
    title(body, "گردش مالی این ماه")
    body.addView(pair(metric("درآمد", income, "↙", ui.accent) {
        showEntries(EntryFilter(from = start, to = now, kind = Kind.INCOME))
    }, metric("هزینه", expense, "↗", ui.negative) {
        reportFilter = EntryFilter(); reportType = 2; reportPeriod = 0; go("گزارش‌ها")
    }))
    space(body)
    card {
        addView(text("مقایسه با ماه قبل", 15, ui.ink, true))
        space(this, 4)
        val delta = income - expense - (old.sumOf(Entry::income) - old.sumOf(Entry::expense))
        addView(text(if (delta == 0L) "تغییری در خالص درآمد و هزینه ثبت نشده" else
            (if (delta > 0) "بهبود خالص درآمد و هزینه  " else "کاهش خالص درآمد و هزینه  ") + money(kotlin.math.abs(delta)), 12, ui.muted))
        space(this, 8)
        chart(this, listOf("درآمد این ماه" to income, "درآمد ماه قبل" to old.sumOf(Entry::income),
            "هزینه این ماه" to expense, "هزینه ماه قبل" to old.sumOf(Entry::expense)),
            listOf(ui.accent, ui.colors[1], ui.negative, ui.colors[3])) { index ->
            reportType = if (index < 2) 1 else 2
            reportPeriod = if (index % 2 == 0) 0 else 1
            reportFilter = EntryFilter()
            go("گزارش‌ها")
        }
    }
    title(body, "موجودی و تعهدات")
    val balances = ledger.balances()
    val accounts = ledger.items(RecordType.ACCOUNT)
    card {
        line(this, "مجموع موجودی حساب‌ها", trailing = money(totals.cash), mark = "▣") { go("حساب‌ها") }
        line(this, "موجودی بانکی", trailing = money(accounts.filter { it.mode == "بانکی" }.sumOf { balances.getValue(it.id) }))
        line(this, "موجودی نقدی", trailing = money(accounts.filter { it.mode == "نقدی" }.sumOf { balances.getValue(it.id) }))
        line(this, "مجموع طلب‌ها", "قرض ${money(totals.receivables)} · خرج مشترک ${money(totals.sharedReceivables)}",
            money(totals.receivables + totals.sharedReceivables)) { open(RecordType.PERSON) }
        line(this, "بدهی به اشخاص", "قرض ${money(totals.payables)} · خرج مشترک ${money(totals.sharedPayables)}",
            money(totals.payables + totals.sharedPayables), tone = ui.negative) { open(RecordType.PERSON) }
    }
    title(body, "ترکیب هزینه‌ها")
    card {
        val categories = groupedExpenses(rows)
        if (categories.isEmpty()) addView(text("هزینه‌ای برای این ماه ثبت نشده است.", 13, ui.muted))
        else chart(this, categories.take(6).map { (id, value) -> expenseLabel(id) to value }) { index ->
            val id = categories[index].first
            if (id.isEmpty()) go("گزارش‌ها")
            else showEntries(EntryFilter(category = id, from = start, to = now))
        }
    }
    title(body, "آخرین تراکنش‌ها")
    if (ledger.entries.isEmpty()) empty(body, "دفتر مالی شما آماده است", "اولین درآمد، هزینه یا انتقال خود را ثبت کنید.")
    else card { ledger.entries.take(5).forEach { transactionLine(this, it) } }
    body.addView(action("مشاهدهٔ همه تراکنش‌ها") { showEntries(EntryFilter()) })
}
private fun MainActivity.heroMetric(label: String, value: Long) = column().apply {
    addView(text(label, 12, ui.heroSub))
    addView(text(money(value), 16, Color.WHITE, true))
}
private fun MainActivity.metric(label: String, value: Long, icon: String, color: Int, click: () -> Unit) =
    column().apply {
        background = ripple(ui.surface, 18)
        pad(this)
        addView(text("$icon   $label", 13, color, true))
        space(this, 7)
        addView(text(money(value), 15, ui.ink, true))
        setOnClickListener { click() }
    }

internal fun MainActivity.chart(parent: LinearLayout, values: List<Pair<String, Long>>,
                                colors: List<Int> = ui.colors, clicked: (Int) -> Unit = {}) {
    val maximum = values.maxOfOrNull { kotlin.math.abs(it.second) }?.coerceAtLeast(1L) ?: return
    values.forEachIndexed { index, (name, value) ->
        val item = column().apply { minimumHeight = dp(48); setPadding(0, dp(5), 0, dp(5)) }
        val head = row()
        head.addView(text(name, 12, ui.muted), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(text(money(value), 12, ui.ink, true))
        item.addView(head)
        if (!hidden) {
            val track = row().apply { background = shape(ui.soft, 8) }
            item.addView(track, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(6) })
            val weight = (kotlin.math.abs(value).toDouble() / maximum).toFloat().coerceIn(0f, 1f)
            if (weight > 0) track.addView(android.view.View(this).apply {
                background = shape(colors[index % colors.size], 8)
                pivotX = dp(0).toFloat()
                scaleX = 0.12f
                post { pivotX = width.toFloat(); animate().scaleX(1f).setDuration(210).start() }
            }, LinearLayout.LayoutParams(0, -1, weight))
            if (weight < 1) track.addView(android.view.View(this), LinearLayout.LayoutParams(0, -1, 1f - weight))
        }
        item.background = ripple(ui.surface, 8)
        item.setOnClickListener { clicked(index) }
        parent.addView(item)
    }
}
internal fun MainActivity.progress(parent: LinearLayout, spent: Long, total: Long) {
    if (hidden) return
    val percentage = (spent.toDouble() / total).coerceIn(0.0, 1.0)
    parent.addView(android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progress = (percentage * 100).roundToInt()
        progressTintList = android.content.res.ColorStateList.valueOf(if (spent > total) ui.negative else ui.accent)
        contentDescription = number("${progress} درصد")
    }, LinearLayout.LayoutParams(-1, dp(10)))
}
internal fun MainActivity.groupedExpenses(rows: List<Entry>) = rows.filter { it.expense > 0 }
    .groupingBy { if (it.kind == Kind.LOAN_PAY) "loan-fees" else it.category }.fold(0L) { total, entry -> total + entry.expense }
    .toList().sortedByDescending { it.second }
internal fun MainActivity.expenseLabel(id: String) = when (id) {
    "" -> "بدون دسته‌بندی"
    "loan-fees" -> "سود و کارمزد وام"
    else -> ledger.name(id)
}
