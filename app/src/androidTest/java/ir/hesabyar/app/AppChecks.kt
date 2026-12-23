package ir.hesabyar.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream

class AppChecks : Instrumentation() {
    private var count = 0
    private val output = StringBuilder()
    private var failed = 0

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        case("الگوی قابل تنظیم برای همهٔ تراکنش‌ها") {
            for (kind in Kind.entries) {
                val fields = defaultPattern(kind)
                check(patternKind(kind.title + ".۲۰۰۰۰۰") == kind)
                check(parsePatternConfig(kind, formatPattern(fields)) == fields)
                check(readTransactionPattern(kind.title + " . ۲۰۰۰۰۰", kind, fields)[PatternField.AMOUNT] == "۲۰۰۰۰۰")
            }
            check(patternKind("پرداخت قرض . ۲۵۰۰۰۰ . رضا") == Kind.REPAY)
            check(patternKind("گزارش هزینه") == null)
            val kind = Kind.SHARED_EXPENSE
            val shared = readTransactionPattern("خرج مشترک.2000000.ممد،حسین.من", kind, defaultPattern(kind))
            check(shared[PatternField.AMOUNT] == "2000000" && shared[PatternField.PEOPLE] == "ممد،حسین" &&
                shared[PatternField.PAYER] == "من" && shared[PatternField.ACCOUNT].isEmpty())
            val reordered = parsePatternConfig(kind, "پرداخت‌کننده . اشخاص . مبلغ")
            val custom = readTransactionPattern("خرج مشترک | من | ممد،حسین | 200000.50", kind, reordered)
            check(custom[PatternField.AMOUNT] == "200000.50" && custom[PatternField.PAYER] == "من")
            val partial = readTransactionPattern("خرج مشترک.۲۰۰۰۰۰..من", kind, defaultPattern(kind))
            check(partial[PatternField.PEOPLE].isEmpty() && partial[PatternField.PAYER] == "من")
            reject { parsePatternConfig(kind, "مبلغ . مبلغ") }
            reject { parsePatternConfig(kind, "شماره قسط . مبلغ") }
            check(patternDate("۱۴۰۳/۰۱/۰۱") == PersianDate.date(1403, 1, 1) && patternDate("۱۴۰۴/۱۲/۳۰") == null)
            val contact = Record(RecordType.PERSON, name = "محمد", detail = "ممد")
            val ledger = Ledger(listOf(contact), emptyList())
            check(ledger.patternRecord(RecordType.PERSON, "ممد") == contact.id)
            check(ledger.patternRecord(RecordType.PERSON, "محمدرضا").isEmpty())
        }
        case("پاک‌سازی فایل‌های قدیمی دستیار") {
            val root = java.io.File(targetContext.cacheDir, newId()).apply { mkdirs() }
            val settingsName = newId()
            val context = object : android.content.ContextWrapper(targetContext) {
                override fun getNoBackupFilesDir() = root
                override fun deleteSharedPreferences(name: String) = super.deleteSharedPreferences(settingsName)
            }
            val model = java.io.File(root, "assistant-models/model-id/weights").apply {
                parentFile!!.mkdirs()
                writeText("old file")
            }
            val unrelated = java.io.File(root, "preserved.txt").apply { writeText("unrelated") }
            try {
                targetContext.getSharedPreferences(settingsName, 0).edit().putString("models", "legacy").commit()
                removeRetiredAssistantModels(context)
                removeRetiredAssistantModels(context)
                check(!model.exists() && unrelated.isFile)
                check(!targetContext.getSharedPreferences(settingsName, 0).contains("models"))
            } finally {
                targetContext.deleteSharedPreferences(settingsName)
                root.deleteRecursively()
            }
        }
        case("شمسی و اعداد") {
            val equinox = LocalDate.of(2024, 3, 20).toEpochDay()
            check(PersianDate.date(1403, 1, 1) == equinox)
            check(PersianDate.format(equinox) == "1403/01/01")
            check(PersianDate.days(1403, 12) == 30)
            check(PersianDate.days(1404, 12) == 29)
            val start = PersianDate.date(1403, 6, 31)
            val second = Frequency.MONTHLY.next(start, 31)
            check(PersianDate.parts(second) == PersianDate.Parts(1403, 7, 30))
            check(PersianDate.parts(Frequency.MONTHLY.next(second, 31)).day == 30)
            check("١۲۳".asciiDigits() == "123")
        }
        case("دفتر، انتقال، تسویه و بازگشت اتمی") { withStore { store ->
            val bank = Record(RecordType.ACCOUNT, name = "Bank", amount = 20_000, day = today() - 30)
            val person = Record(RecordType.PERSON, name = "Roya")
            store.save(bank)
            store.save(person)
            fun add(kind: Kind, value: Long, ref: String = "", target: String = ""): Entry {
                return Entry(kind = kind, amount = value, account = bank.id, target = target, ref = ref,
                    person = if (kind.personRequired) person.id else "").also { store.save(it) }
            }
            val income = add(Kind.INCOME, 10_000)
            val bill = add(Kind.EXPENSE, 5_000)
            add(Kind.TRANSFER, 2_000, target = "cash-default")
            val lend = add(Kind.LEND, 4_000)
            val borrow = add(Kind.BORROW, 6_000)
            add(Kind.COLLECT, 1_000, ref = lend.id)
            add(Kind.REPAY, 2_000, ref = borrow.id)
            val before = store.snapshot()
            check(before.totals() == Totals(26_000, 26_000, 0, 3_000, 4_000, 0, 0))
            check(before.totals().net == 25_000L)
            check(before.entries.sumOf(Entry::income) == 10_000L)
            check(before.entries.sumOf(Entry::expense) == 5_000L)
            check(EntryFilter(account = "cash-default").apply(before).single().kind == Kind.TRANSFER)
            reject { add(Kind.COLLECT, 4_000, ref = lend.id) }
            reject { store.removeEntry(lend.id) }
            reject { add(Kind.TRANSFER, 1, target = bank.id) }
            reject { store.removeRecord(bank.id) }
            check(store.snapshot().entries.size == before.entries.size)
            store.save(income)
            check(store.snapshot().entries.size == before.entries.size)
            store.save(bill.copy(amount = 3_000))
            check(store.snapshot().totals().net == 27_000L)
            store.removeEntry(bill.id)
            check(store.snapshot().totals().net == 30_000L)
        } }
        case("اقساط و کارمزد، پس‌انداز، چک و بودجه") { withStore { store ->
            val now = today()
            val loan = Record(RecordType.LOAN, name = "Loan", account = "cash-default", amount = 10_000, extra = 801,
                day = PersianDate.shift(now, 1), quantity = 3)
            val receipt = byteArrayOf(1, 2, 3)
            store.save(loan, image = receipt)
            val draw = store.snapshot().entries.single { it.kind == Kind.LOAN_DRAW }
            check(draw.receipt && store.receipt(draw.id)!!.contentEquals(receipt))
            val parts = store.snapshot().loanSchedule(loan)
            check(parts.sumOf(LoanPart::principal) == 10_000L)
            check(parts.sumOf(LoanPart::fee) == 801L)
            val fee = parts.first().feeFor(100)
            check(fee == 100L)
            store.save(Entry(kind = Kind.LOAN_PAY, amount = 100, charge = fee, account = "cash-default", ref = loan.id, slot = 0))
            store.save(Entry(kind = Kind.LOAN_PAY, amount = 600, charge = 167, account = "cash-default", ref = loan.id, slot = 0))
            check(store.snapshot().loanPrincipal() == 9_567L)
            check(store.snapshot().entries.sumOf(Entry::expense) == 267L)
            val goal = Record(RecordType.GOAL, name = "Goal", amount = 5_000)
            store.save(goal)
            store.save(Entry(kind = Kind.GOAL_IN, amount = 2_400, account = "cash-default", ref = goal.id))
            reject { store.save(Entry(kind = Kind.GOAL_OUT, amount = 2_401, account = "cash-default", ref = goal.id)) }
            store.save(Entry(kind = Kind.GOAL_OUT, amount = 1_100, account = "cash-default", ref = goal.id))
            check(store.snapshot().goals().getValue(goal.id) == 1_300L)
            check(store.snapshot().totals().net == -267L)
            val cheque = Record(RecordType.CHEQUE, name = "Cheque", detail = "123", mode = chequeModes[0],
                account = "cash-default", amount = 4_000, extra = 1)
            store.saveCheque(cheque)
            check(store.snapshot().entries.sumOf(Entry::income) == 0L)
            store.saveCheque(cheque.copy(mode = chequeModes[1]), image = receipt)
            store.saveCheque(cheque.copy(mode = chequeModes[1]))
            check(store.snapshot().entries.sumOf(Entry::income) == 4_000L)
            val cleared = store.snapshot().entries.single { it.occurrence == "cheque:${cheque.id}" }
            check(store.receipt(cleared.id)!!.contentEquals(receipt))
            store.saveReceipt(cleared.id, null)
            check(store.receipt(cleared.id) == null)
            store.saveReceipt(cleared.id, receipt)
            check(store.snapshot().entries.single { it.id == cleared.id } == cleared)
            reject { store.saveCheque(cheque.copy(mode = chequeModes[2])) }
            val tracked = cheque.copy(id = newId(), detail = "456", mode = chequeModes[1])
            store.saveCheque(tracked, book = false)
            check(store.snapshot().record(tracked.id)?.mode == chequeModes[1])
            check(store.snapshot().entries.sumOf(Entry::income) == 4_000L)
            val budget = Record(RecordType.BUDGET, name = "Monthly", day = PersianDate.month(now), amount = 1_000, quantity = 80)
            store.save(budget)
            reject { store.save(budget.copy(id = newId())) }
        } }
        case("ثبت دوره‌ای، توقف و تلاش هم‌زمان") { withStore { store ->
            val rule = Record(RecordType.RULE, name = "Daily", detail = Frequency.DAILY.name, mode = Kind.INCOME.name,
                day = today() - 3, account = "cash-default", quantity = 1, amount = 300)
            store.save(rule)
            val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
            try {
                val jobs = List(4) { executor.submit<Int> { store.postRules(today()) } }
                check(jobs.sumOf { it.get() } == 4)
            } finally { executor.shutdownNow() }
            check(store.snapshot().entries.sumOf(Entry::income) == 1_200L)
            check(store.postRules(today()) == 0)
            val generated = store.snapshot().entries.first()
            store.save(generated.copy(description = "Edited occurrence"))
            store.removeEntry(generated.id)
            store.restore(store.archive())
            store.save(store.snapshot().record(rule.id)!!.copy(day = today() - 3))
            check(store.postRules(today()) == 0)
            check(store.snapshot().entries.size == 3)
            store.save(store.snapshot().record(rule.id)!!.copy(inactive = true))
            check(store.postRules(today() + 5) == 0)
        } }
        case("پشتیبان ساده و رمز‌شده، دستکاری، و بازیابی رسید") { withStore { store ->
            val entry = Entry(kind = Kind.EXPENSE, amount = 1000, account = "cash-default", description = "با رسید")
            val receipt = byteArrayOf(1, 2, 3)
            store.save(entry, receipt)
            val raw = store.archive().toString()
            val encoded = BackupCodec.encode(raw, "testing-123")
            check(BackupCodec.encrypted(encoded))
            check(BackupCodec.decode(encoded, "testing-123").toString() == raw)
            check(BackupCodec.decode(BackupCodec.encode(raw, ""), "").toString() == raw)
            reject { BackupCodec.decode(encoded, "wrong password") }
            val tampered = encoded.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
            reject { BackupCodec.decode(tampered, "testing-123") }
            store.removeEntry(entry.id)
            check(store.receipt(entry.id) == null)
            store.restore(BackupCodec.decode(encoded, "testing-123").put(0, 1))
            check(store.snapshot().entries.single().receipt)
            check(store.receipt(entry.id)!!.contentEquals(receipt))
            val badImage = store.archive().apply { getJSONArray(3).put(org.json.JSONArray().put("invalid").put("AQID")) }
            check(runCatching { store.restore(badImage) }.isFailure)
            check(store.snapshot().entries.single().id == entry.id && store.receipt(entry.id)!!.contentEquals(receipt))
        } }
        case("CSV، XLSX و PDF واقعی") {
            val rows = sequenceOf(listOf("خوراک", 1000L, "=SUM(1,2)"), listOf("الف < ب", -300L))
            val source = ByteArrayOutputStream()
            writeCsv(source, rows)
            val csv = source.toString("UTF-8")
            check(csv.startsWith("\uFEFF") && csv.contains("\"'=SUM(1,2)\"") && csv.contains("-300"))
            source.reset()
            writeExcel(source, sequenceOf(listOf("درآمد", 700L)), rows)
            val parts = ZipInputStream(source.toByteArray().inputStream()).use { zip ->
                buildMap {
                    while (true) {
                        val file = zip.nextEntry ?: break
                        put(file.name, zip.readBytes().toString(Charsets.UTF_8))
                    }
                }
            }
            check(parts.size == 6 && parts.getValue("xl/worksheets/sheet2.xml").contains("<v>1000</v>"))
            check(parts.getValue("xl/worksheets/sheet2.xml").contains("&lt;"))
            source.reset()
            writePdf(source, "آزمون", sequenceOf(listOf("درآمد", 700L)), rows)
            val file = java.io.File(targetContext.cacheDir, "report-check.pdf")
            try {
                file.writeBytes(source.toByteArray())
                android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(file,
                    android.os.ParcelFileDescriptor.MODE_READ_ONLY)).use { check(it.pageCount == 1) }
            } finally { file.delete() }
        }
        case("خرج گروهی، ماندهٔ دوطرفه، تسویه، ویرایش و بازیابی") { withStore { store ->
            val day = today()
            val account = Record(RecordType.ACCOUNT, name = "حساب مشترک آزمون", amount = 10_000, day = day)
            val ali = Record(RecordType.PERSON, name = "علی", detail = "همراه")
            val sara = Record(RecordType.PERSON, name = "سارا")
            listOf(account, ali, sara).forEach(store::save)
            val group = listOf("", ali.id, sara.id)
            check(equalShares(1000, group).values.toList() == listOf(334L, 333L, 333L))
            val lunch = Entry(kind = Kind.SHARED_EXPENSE, amount = 900, account = account.id, day = day,
                shared = SharedExpense("", equalShares(900, group)))
            store.save(lunch)
            check(store.snapshot().let { it.balances(day)[account.id] == 9100L && it.totals(day).net == 9700L })
            val dinner = Entry(kind = Kind.SHARED_EXPENSE, amount = 1500, account = "", day = day,
                shared = SharedExpense(ali.id, equalShares(1500, group)))
            reject { store.save(dinner.copy(shared = dinner.shared!!.copy(shares = mapOf("" to 1500L, sara.id to 0L)))) }
            reject { store.save(dinner.copy(account = account.id)) }
            store.save(dinner)
            fun settle(kind: Kind, amount: Long, expected: Long) {
                store.save(Entry(kind = kind, amount = amount, account = account.id, person = ali.id, day = day),
                    expectedSharedBalance = expected)
            }
            val first = store.snapshot()
            check(first.openItems(day).isEmpty())
            check(first.sharedBalances(day) == mapOf(ali.id to -200L, sara.id to 300L))
            check(first.balances(day)[account.id] == 9100L)
            check(first.entries.sumOf(Entry::expense) == 800L && dinner.cashFlow("") == 0L)
            check(first.totals(day).let { it.sharedReceivables == 300L && it.sharedPayables == 200L && it.net == 9200L })
            check(EntryFilter(person = sara.id, sharedOnly = true).apply(first).size == 2)
            check(EntryFilter(query = ali.detail).apply(first).size == 2)
            reject { settle(Kind.SHARED_PAY, 100, -100) }
            settle(Kind.SHARED_PAY, 100, -200)
            check(store.snapshot().sharedBalances(day)[ali.id] == -100L)
            settle(Kind.SHARED_PAY, 130, -100)
            check(store.snapshot().sharedBalances(day)[ali.id] == 30L)
            settle(Kind.SHARED_RECEIVE, 50, 30)
            check(store.snapshot().let { it.sharedBalances(day)[ali.id] == -20L && it.totals(day).net == 9200L })
            store.save(dinner.copy(shared = SharedExpense(ali.id, linkedMapOf("" to 400L, ali.id to 600L, sara.id to 500L))))
            check(store.snapshot().let { it.sharedBalances(day)[ali.id] == 80L && it.totals(day).net == 9300L })
            reject { store.removeRecord(sara.id) }
            store.removeEntry(lunch.id)
            val beforeBackup = store.snapshot()
            check(beforeBackup.let { it.balances(day)[account.id] == 9820L && it.totals(day).net == 9600L && it.sharedBalances(day)[ali.id] == -220L })
            check(beforeBackup.entries.sumOf(Entry::accountDelta) == -180L)
            val backup = BackupCodec.decode(BackupCodec.encode(store.archive().toString(), ""), "")
            store.removeEntry(dinner.id)
            store.restore(backup)
            check(store.snapshot().let { it.entries == beforeBackup.entries && it.totals(day) == beforeBackup.totals(day) })
        } }
        case("ثبت تاریخی بدون گردش بانکی") { withStore { store ->
            val person = Record(RecordType.PERSON, name = "شخص تاریخی")
            val bank = Record(RecordType.ACCOUNT, name = "حساب امروز", amount = 4000, day = today())
            store.save(person)
            store.save(bank)
            val day = today() - 3
            fun entry(kind: Kind, amount: Long, ref: String = "") = Entry(kind = kind, amount = amount, day = day,
                account = "", person = person.id, ref = ref, skipAccount = true)
            val lent = entry(Kind.LEND, 1000)
            val borrowed = entry(Kind.BORROW, 700)
            store.save(lent)
            store.save(borrowed)
            store.save(entry(Kind.COLLECT, 400, lent.id))
            store.save(entry(Kind.REPAY, 200, borrowed.id))
            reject { store.save(lent.copy(account = bank.id)) }
            reject { store.save(entry(Kind.EXPENSE, 100)) }
            store.save(Entry(kind = Kind.SHARED_EXPENSE, amount = 600, day = day, account = "",
                shared = SharedExpense("", mapOf("" to 250L, person.id to 350L)), skipAccount = true))
            store.save(entry(Kind.SHARED_RECEIVE, 100), expectedSharedBalance = 350)
            store.save(entry(Kind.SHARED_PAY, 30), expectedSharedBalance = 250)
            val historical = store.snapshot()
            check(historical.balances()[bank.id] == 4000L)
            check(historical.entries.all { it.cashFlow("") == 0L && it.account.isEmpty() })
            check(historical.openItems().associate { it.entry.kind to it.remaining } == mapOf(Kind.LEND to 600L, Kind.BORROW to 500L))
            check(historical.sharedBalances()[person.id] == 280L)
            check(historical.entries.sumOf(Entry::expense) == 250L)
            store.restore(store.archive())
            check(store.snapshot().entries == historical.entries)
            store.save(entry(Kind.COLLECT, 100, lent.id).copy(day = today(), account = bank.id, skipAccount = false))
            check(store.snapshot().balances()[bank.id] == 4100L)
        } }
        case("شماره کارت و شبا، ویرایش و بازیابی سازگار") { withStore { store ->
            val person = Record(RecordType.PERSON, name = "شخص آزمایشی")
            store.save(person)
            check(store.snapshot().record(person.id) == person)
            val card = normalizeCardNumber("۰۰۰۰-۱۱۱۱-٢٢٢٢-٣٣٣٣")
            val iban = normalizeIban(" ir۰۰۱۱ ۲۲۳۳ ۴۴۵۵ ۶۶۷۷ ۸۸۹۹ ۰۰۱۱ ")
            check(card == "0000111122223333" && iban == "IR001122334455667788990011")
            check(normalizeIban("001122334455667788990011") == iban)
            check(normalizeIban("") == "" && normalizeCardNumber(" ") == "")
            check(bankClipboardData("شماره شبا", iban).description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true)
            reject { normalizeCardNumber("1234") }
            reject { normalizeIban("DE001122334455667788990011") }
            val withDetails = person.copy(cardNumber = card, iban = iban)
            store.save(withDetails)
            val archive = store.archive()
            store.save(person)
            check(store.snapshot().record(person.id) == person)
            store.restore(archive)
            check(store.snapshot().record(person.id) == withDetails)
        } }
        case("جداکنندهٔ مبلغ برای اعداد فارسی و انگلیسی") {
            check(groupFinancialInput("-١۲34567.89", false) == "-۱٬۲۳۴٬۵۶۷٫۸۹")
            check(groupFinancialInput("۱٬۲۳۴٬۵۶۷٫۸۹", true) == "1,234,567.89")
            check(groupFinancialInput("-.5", true) == "-.5")
            check(groupFinancialInput("0", false) == "۰")
        }
        case("پایداری و زمان خواندن دفتر ۲۵۶۲ سطری") {
            val name = "load-${newId()}.db"
            try {
                Store(targetContext, name).use { store ->
                    repeat(7) { index ->
                        store.save(Record(RecordType.RULE, name = "Daily $index", mode = Kind.EXPENSE.name,
                            detail = Frequency.DAILY.name, account = "cash-default", day = today() - 365,
                            amount = 100, quantity = 1))
                    }
                    check(store.postRules(today()) == 2562)
                }
                Store(targetContext, name).use { store ->
                    val start = android.os.SystemClock.elapsedRealtime()
                    val ledger = store.snapshot()
                    check(ledger.entries.size == 2562)
                    check(ledger.entries.sumOf(Entry::expense) == 256_200L)
                    check(ledger.totals().cash == -256_200L)
                    output.appendLine("MEASURE snapshot+totals (2562 rows): ${android.os.SystemClock.elapsedRealtime() - start} ms")
                }
            } finally { targetContext.deleteDatabase(name) }
        }
        case("اجرای رابط RTL و ناوبری اصلی") {
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            try {
                val limit = System.currentTimeMillis() + 8_000
                var opened = false
                while (!opened && System.currentTimeMillis() < limit) {
                    runOnMainSync { opened = texts(activity.window.decorView).contains("حساب‌یار") }
                    if (!opened) Thread.sleep(100)
                }
                check(opened)
                listOf("تراکنش‌ها", "حساب‌ها", "اشخاص", "گزارش‌ها", "بیشتر").forEach { label ->
                    runOnMainSync {
                        val root = activity.window.decorView
                        val nav = views(root).first { it.contentDescription == label }
                        check(nav.performClick())
                        check(texts(activity.window.decorView).contains(label))
                    }
                }
                runOnMainSync {
                    views(activity.window.decorView).filterIsInstance<TextView>().first { it.text == "اهداف پس‌انداز" }.parent.let {
                        val row = (it as View).parent as View
                        check(row.performClick())
                    }
                    val root = activity.window.decorView
                    check(texts(root).contains("اهداف پس‌انداز"))
                    check(views(root).any { it.layoutDirection == View.LAYOUT_DIRECTION_RTL })
                }
                waitForIdleSync()
                runOnMainSync {
                    val root = activity.window.decorView
                    val tab = views(root).first { it.contentDescription == "اشخاص" } as ViewGroup
                    val icon = (tab.getChildAt(0) as ViewGroup).getChildAt(0)
                    val label = tab.getChildAt(1) as TextView
                    val iconPosition = IntArray(2).also(icon::getLocationOnScreen)
                    val textPosition = IntArray(2).also(label::getLocationOnScreen)
                    check(kotlin.math.abs(iconPosition[0] + icon.width / 2 - textPosition[0] - label.width / 2) <= 1)
                    check(label.gravity == android.view.Gravity.CENTER)
                    val person = Record(RecordType.PERSON, name = "شخص آزمون", detail = "همراه",
                        cardNumber = "0000111122223333", iban = "IR001122334455667788990011")
                    val entry = Entry(kind = Kind.INCOME, amount = 12_340, account = "cash-default",
                        person = person.id, description = "رسید آزمون")
                    activity.ledger = Ledger(activity.ledger.records + person, listOf(entry))
                    check(EntryFilter(query = person.detail).apply(activity.ledger).single() == entry)
                    check(EntryFilter(query = person.name).apply(activity.ledger).single() == entry)
                    activity.globalSearch()
                    val search = activity.openModals.last()
                    views(search.window!!.decorView).filterIsInstance<android.widget.EditText>().first().setText(person.detail)
                    check(search.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                    val searchResults = activity.openModals.last().window!!.decorView
                    check(person.name !in texts(searchResults))
                    check(views(searchResults).first { it.contentDescription == "مشاهدهٔ شخص ${person.detail}" }.performClick())
                    check(texts(activity.window.decorView).containsAll(listOf(person.name, "تاریخچه تراکنش‌ها", entry.description)))
                    val personRoot = activity.window.decorView
                    check(texts(personRoot).containsAll(listOf("شماره کارت", "شماره شبا")))
                    val clipboard = activity.getSystemService(android.content.ClipboardManager::class.java)
                    val previousClip = clipboard.primaryClip
                    try {
                        val copyCard = views(personRoot).first { it.contentDescription == "کپی شماره کارت" }
                        check(texts(copyCard).isEmpty() && views(copyCard).any { it is Glyph })
                        check(copyCard.performClick())
                        check(clipboard.primaryClip?.getItemAt(0)?.text == person.cardNumber)
                        val copyIban = views(personRoot).first { it.contentDescription == "کپی شماره شبا" }
                        check(texts(copyIban).isEmpty() && views(copyIban).any { it is Glyph })
                        check(copyIban.performClick())
                        check(clipboard.primaryClip?.getItemAt(0)?.text == person.iban)
                    } finally {
                        if (previousClip == null) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(previousClip)
                    }
                    activity.reportType = 5
                    activity.go("گزارش‌ها")
                    val name = views(activity.window.decorView).filterIsInstance<TextView>().first { it.text == person.detail }
                    check(((name.parent as View).parent as View).performClick())
                    check(texts(activity.window.decorView).containsAll(listOf(person.name, "تاریخچه تراکنش‌ها")))
                    activity.go("اشخاص")
                    val people = activity.window.decorView
                    check(texts(people).contains(person.name))
                    val register = views(people).first { it.contentDescription == "ثبت تراکنش برای ${person.name}" }
                    check(texts(register).isEmpty())
                    check(register.performClick())
                    val types = activity.openModals.last()
                    val visibleTypes = List(types.listView.adapter.count) { types.listView.adapter.getItem(it).toString() }
                    check(Kind.TRANSFER.title !in visibleTypes)
                    check(Kind.entries.filter(Kind::personAllowed).all { it.title in visibleTypes })
                    check("تسویهٔ مشترک" in visibleTypes && "تسویهٔ قرض" in visibleTypes)
                    check(types.listView.performItemClick(null, 0, 0))
                    val linkedForm = activity.openModals.last()
                    check(texts(linkedForm.window!!.decorView).containsAll(listOf("شخص مرتبط", person.detail)))
                    linkedForm.dismiss()
                    activity.entryForm(Kind.TRANSFER)
                    val transfer = activity.openModals.last()
                    check("حساب مقصد" in texts(transfer.window!!.decorView) && "شخص مرتبط" !in texts(transfer.window!!.decorView))
                    transfer.dismiss()
                    val third = Record(RecordType.PERSON, name = "شخص سوم", detail = "دوست سوم")
                    activity.ledger = Ledger(activity.ledger.records + third, activity.ledger.entries)
                    activity.sharedExpenseForm(initialPerson = person.id)
                    val expense = activity.openModals.last()
                    val expenseRoot = expense.window!!.decorView
                    check("افزودن تصویر رسید" in texts(expenseRoot))
                    val inputs = views(expenseRoot).filterIsInstance<android.widget.EditText>().toList()
                    inputs.first { it.hint.toString().startsWith("مبلغ کل") }.setText("900")
                    fun shares() = views(expenseRoot).filterIsInstance<android.widget.EditText>()
                        .filter { it.hint.toString().startsWith("سهم ") }.map { it.text.toString().asciiDigits() }.toList()
                    check(shares() == listOf("450", "450"))
                    val skip = views(expenseRoot).filterIsInstance<android.widget.CheckBox>()
                        .single { it.text == "روی حساب اعمال نشود" }
                    check(!skip.isChecked)
                    skip.performClick()
                    check(skip.isChecked)
                    val accountLabel = views(expenseRoot).filterIsInstance<TextView>().first { it.text == "حساب پرداخت" }
                    check((accountLabel.parent as View).visibility == View.GONE)
                    skip.performClick()
                    check((accountLabel.parent as View).visibility == View.VISIBLE)
                    check(texts(accountLabel.parent as View).contains("انتخاب کنید"))
                    val initialSplit = inputs.first { it.hint.toString().startsWith("سهم من") }
                    check(initialSplit.isEnabled)
                    initialSplit.setText("500")
                    check(shares() == listOf("500", "450"))
                    check(views(expenseRoot).filterIsInstance<TextView>().first { it.text.toString().contains("افزودن شخص") }.performClick())
                    val peoplePicker = activity.openModals.last()
                    check(peoplePicker !== expense)
                    val peopleQuery = pickerSearch(peoplePicker)
                    peopleQuery.setText("کسی که وجود ندارد")
                    check(pickerList(peoplePicker).count == 0)
                    peopleQuery.setText("سوم شخص")
                    check(pickerList(peoplePicker).count == 1)
                    selectPersonOption(peoplePicker, third.id)
                    check(shares() == listOf("300", "300", "300"))
                    check(views(expenseRoot).filterIsInstance<TextView>().first { it.text == "من" && it.isClickable }.performClick())
                    val payer = activity.openModals.last()
                    pickerSearch(payer).setText(third.detail)
                    check(pickerList(payer).count == 1)
                    selectPersonOption(payer, third.id)
                    check(views(expenseRoot).filterIsInstance<TextView>().any { it.text == third.detail && it.isClickable })
                    val split = views(expenseRoot).filterIsInstance<android.widget.EditText>()
                        .first { it.hint.toString().startsWith("سهم من") }
                    check(split.isEnabled)
                    split.setText("500")
                    check(shares() == listOf("500", "300", "300"))
                    inputs.first { it.hint.toString().startsWith("مبلغ کل") }.setText("600")
                    check(shares() == listOf("200", "200", "200"))
                    expense.dismiss()
                    val sharedRow = Entry(kind = Kind.SHARED_EXPENSE, amount = activity.parseMoney("200"), account = "",
                        shared = SharedExpense(person.id, equalShares(activity.parseMoney("200"), listOf("", person.id))))
                    activity.ledger = Ledger(activity.ledger.records, activity.ledger.entries + sharedRow)
                    check(views(activity.window.decorView).first { it.contentDescription == "ثبت تراکنش برای ${person.name}" }.performClick())
                    val personMenu = activity.openModals.last().listView
                    val personSettlement = (0 until personMenu.adapter.count).first { personMenu.adapter.getItem(it) == "تسویهٔ مشترک" }
                    check(personMenu.performItemClick(null, personSettlement, 0))
                    val settlement = activity.openModals.last()
                    val settlementAmount = views(settlement.window!!.decorView).filterIsInstance<android.widget.EditText>()
                        .first { it.hint.toString().startsWith("مبلغ تسویه") }
                    check(settlementAmount.text.toString().asciiDigits() == "100")
                    settlementAmount.setText("150")
                    check(settlement.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                    val confirmation = activity.openModals.last()
                    check(texts(confirmation.window!!.decorView).any { it.contains("طلبکار") && it.asciiDigits().contains("50") })
                    confirmation.dismiss()
                    settlement.dismiss()
                    activity.go("خانه")
                    check(views(activity.window.decorView).filterIsInstance<TextView>()
                        .first { it.text.toString().contains("ثبت تراکنش") }.performClick())
                    val homeMenu = activity.openModals.last().listView
                    val homeChoices = List(homeMenu.adapter.count) { homeMenu.adapter.getItem(it).toString() }
                    check(homeChoices == listOf("هزینه", "درآمد", "خرج مشترک", "تسویهٔ مشترک", "انتقال وجه"))
                    check(homeMenu.performItemClick(null, homeChoices.indexOf("تسویهٔ مشترک"), 0))
                    val homeSettlement = activity.openModals.last()
                    val settlementRoot = homeSettlement.window!!.decorView
                    check("افزودن تصویر رسید" in texts(settlementRoot))
                    check("تسویهٔ حساب مشترک" in texts(settlementRoot))
                    val combo = views(settlementRoot).filterIsInstance<TextView>().first { it.text.toString().startsWith("انتخاب شخص") }
                    check(combo.performClick())
                    val settlementPicker = activity.openModals.last()
                    check(settlementPicker !== homeSettlement)
                    check(views(settlementRoot).none { it is android.widget.ListView })
                    val searchPerson = pickerSearch(settlementPicker)
                    searchPerson.setText(person.name)
                    check(pickerList(settlementPicker).count == 1)
                    selectPersonOption(settlementPicker, person.id)
                    check(combo.text.toString().startsWith(person.detail))
                    check(views(settlementRoot).filterIsInstance<android.widget.EditText>().first { it.hint.toString().startsWith("مبلغ تسویه") }
                        .text.toString().asciiDigits() == "100")
                    homeSettlement.dismiss()
                    activity.entryForm(Kind.EXPENSE)
                    val normal = activity.openModals.last()
                    val normalCombo = views(normal.window!!.decorView).filterIsInstance<TextView>()
                        .first { it.text.toString().startsWith("انتخاب نشده") }
                    check(normalCombo.performClick())
                    val normalPicker = activity.openModals.last()
                    pickerSearch(normalPicker).setText(person.detail)
                    check(pickerList(normalPicker).count == 1)
                    selectPersonOption(normalPicker, person.id)
                    check(normalCombo.text.toString().startsWith(person.detail))
                    normal.dismiss()
                }
                runOnMainSync {
                    val initial = PersianDate.date(1404, 5, 2)
                    activity.pickDate(initial) {}
                    val dateDialog = activity.openModals.last()
                    val dateRoot = dateDialog.window!!.decorView
                    check(views(dateRoot).first { it.contentDescription == "ماه قبل" }.performClick())
                    check(texts(dateRoot).contains(activity.month(PersianDate.shift(initial, -1))))
                    check(views(dateRoot).first { it.contentDescription == "ماه بعد" }.performClick())
                    check(texts(dateRoot).contains(activity.month(initial)))
                    check(views(dateRoot).first { it.contentDescription == "خروج از پنجره" }.performClick())
                }
                var selectedTime = -1
                runOnMainSync { activity.pickTime(375) { selectedTime = it } }
                waitForIdleSync()
                runOnMainSync {
                    val timeRoot = activity.openModals.last().window!!.decorView
                    check(texts(timeRoot).containsAll(listOf("انتخاب ساعت", "ساعت", "دقیقه", "انصراف", "تأیید")))
                    check(views(timeRoot).first { it.contentDescription == "دقیقه ${activity.number("17")}" }.performClick())
                    check(views(timeRoot).filterIsInstance<TextView>().first { it.text == "تأیید" }.performClick())
                    check(selectedTime == 377)
                }
                val assistantWasEnabled = activity.assistantEnabled()
                var beforeDraft = emptyList<Entry>()
                try {
                    runOnMainSync {
                        activity.prefs.edit().remove("assistant_enabled").commit()
                        activity.go("خانه")
                        check(views(activity.window.decorView).none { it.contentDescription == "دستیار آفلاین" })
                        activity.prefs.edit().putBoolean("assistant_enabled", true).commit()
                        activity.render()
                        check(views(activity.window.decorView).first { it.contentDescription == "دستیار آفلاین" }.performClick())
                        val assistant = requireNotNull(activity.assistantDialog)
                        check(texts(assistant.window!!.decorView).contains("دستیار آفلاین"))
                        val contact = Record(RecordType.PERSON, name = "شخص آزمون دستیار", detail = "همکار دستیار")
                        activity.ledger = Ledger(activity.ledger.records + contact, activity.ledger.entries)
                        beforeDraft = activity.ledger.entries
                        val root = assistant.window!!.decorView
                        check(texts(root).any { "نمونه:" in it && "اشخاص" in it })
                        views(root).filterIsInstance<android.widget.EditText>().single().setText(
                            "خرج مشترک.۴۵۰۰.همکار دستیار")
                        check(assistant.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                        val draftRoot = activity.openModals.last().window!!.decorView
                        check("افزودن تصویر رسید" in texts(draftRoot))
                        check(texts(draftRoot).containsAll(listOf(contact.detail, "من", activity.date(today()),
                            activity.ledger.name(activity.defaultAccount()))))
                        val time = java.time.LocalTime.now().withSecond(0).withNano(0)
                        check(listOf(time, time.minusMinutes(1)).any { activity.number(it.toString()) in texts(draftRoot) })
                    }
                    waitForIdleSync()
                    runOnMainSync {
                        val assistantForm = activity.openModals.last()
                        val assistantInputs = views(assistantForm.window!!.decorView).filterIsInstance<android.widget.EditText>()
                        check(activity.parseMoney(assistantInputs.first().text.toString()) == 45_000L)
                        check(assistantInputs.drop(1).take(2).all { activity.parseMoney(it.text.toString()) == 22_500L })
                        check(assistantInputs.drop(3).all { it.text.isBlank() })
                        assistantInputs.first().setText("۶۰۰۰")
                        check(assistantInputs.drop(1).take(2).all { activity.parseMoney(it.text.toString()) == 30_000L })
                        check(activity.ledger.entries == beforeDraft)
                        assistantForm.dismiss()
                        val contact = activity.ledger.items(RecordType.PERSON).single { it.detail == "همکار دستیار" }
                        val account = Record(RecordType.ACCOUNT, name = "حساب دوم آزمون")
                        val cash = activity.defaultAccount()
                        val loan = Record(RecordType.LOAN, name = "وام آزمون", amount = 300_000,
                            quantity = 3, day = PersianDate.shift(today(), 1), account = cash)
                        val borrowed = Entry(kind = Kind.BORROW, amount = 75_000, account = cash, person = contact.id)
                        val shared = Entry(kind = Kind.SHARED_EXPENSE, amount = 100_000, account = cash,
                            shared = SharedExpense("", mapOf("" to 50_000L, contact.id to 50_000L)))
                        activity.ledger = Ledger(activity.ledger.records + listOf(account, loan), beforeDraft + borrowed + shared)

                        fun inspect(kind: Kind, vararg fields: Pair<PatternField, String>, checkForm: (View) -> Unit) {
                            activity.openPatternDraft(PatternTransaction(kind, fields.toMap()))
                            val dialog = activity.openModals.last()
                            check("افزودن تصویر رسید" in texts(dialog.window!!.decorView))
                            checkForm(dialog.window!!.decorView)
                            dialog.dismiss()
                        }
                        fun amountOf(root: View) = activity.parseMoney(views(root)
                            .filterIsInstance<android.widget.EditText>().first().text.toString())
                        inspect(Kind.REPAY, PatternField.PERSON to contact.detail) { root ->
                            check(amountOf(root) == 75_000L)
                            check(texts(root).any { contact.detail in it })
                        }
                        inspect(Kind.SHARED_RECEIVE, PatternField.PERSON to contact.detail) { root ->
                            check(amountOf(root) == 50_000L && "دریافت از شخص" in texts(root))
                        }
                        inspect(Kind.LOAN_PAY, PatternField.REFERENCE to loan.name) { root ->
                            check(amountOf(root) == 100_000L && loan.name in texts(root))
                        }
                        inspect(Kind.LOAN_DRAW) { root ->
                            check(texts(root).containsAll(listOf(activity.date(today()), activity.date(PersianDate.shift(today(), 1)),
                                activity.number("12"), activity.ledger.name(cash))))
                        }
                        inspect(Kind.EXPENSE, PatternField.AMOUNT to "۱۳۰۰", PatternField.ACCOUNT to account.name,
                            PatternField.DATE to "۱۴۰۳/۱/۱", PatternField.TIME to "۰۸:۰۵") { root ->
                            check(amountOf(root) == 13_000L)
                            check(texts(root).containsAll(listOf(account.name, activity.date(PersianDate.date(1403, 1, 1)),
                                activity.number("08:05"))))
                        }
                    }
                } finally {
                    runOnMainSync {
                        activity.prefs.edit().putBoolean("assistant_enabled", assistantWasEnabled).commit()
                    }
                }
                runOnMainSync {
                    val amount = Form(activity).field("مبلغ", type = amountInput)
                    amount.append("123456")
                    check(amount.text.toString() == if (activity.prefs.getBoolean("latin", false)) "123,456" else "۱۲۳٬۴۵۶")
                    check(activity.parseMoney(amount.text.toString()) == if (activity.rial) 123_456L else 1_234_560L)
                }
            } finally { runOnMainSync { activity.finish() } }
        }
        case("مسیر ویجت و حالت پیش‌فرض دستیار") {
            val prefs = targetContext.getSharedPreferences("private_settings", android.content.Context.MODE_PRIVATE)
            val original = prefs.getBoolean("assistant_enabled", false)
            val originalBiometric = prefs.getBoolean("biometric", false)
            fun checkWidget(enabled: Boolean, manual: Boolean = false) {
                prefs.edit().putBoolean("assistant_enabled", enabled).commit()
                val activity = startActivitySync(AssistantWidget.protectedIntent(targetContext, manual)) as MainActivity
                try {
                    var ready = false
                    repeat(100) {
                        if (!ready) {
                            runOnMainSync {
                                ready = when {
                                    manual -> activity.openModals.any { it.listView?.count == Kind.entries.size }
                                    enabled -> activity.assistantDialog?.isShowing == true
                                    else -> activity.page == "تنظیمات"
                                }
                            }
                            if (!ready) Thread.sleep(40)
                        }
                    }
                    check(ready)
                    runOnMainSync {
                        if (manual) {
                            val person = Record(RecordType.PERSON, name = "شخص قرض ویجت")
                            val entry = Entry(kind = Kind.BORROW, amount = 75_000L, account = activity.defaultAccount(), person = person.id)
                            activity.ledger = Ledger(activity.ledger.records + person, activity.ledger.entries + entry)
                            val list = activity.openModals.last().listView
                            val index = Kind.REPAY.ordinal
                            list.performItemClick(null, index, list.adapter.getItemId(index))
                            check(texts(activity.openModals.last().window!!.decorView).contains("قرض مرتبط"))
                        } else if (enabled) {
                            val dialog = requireNotNull(activity.assistantDialog)
                            val root = dialog.window!!.decorView
                            val input = views(root).filterIsInstance<android.widget.EditText>().single()
                            check(input.hasFocus())
                            input.setText("هزینه.۴۵۰۰")
                            check(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                            val form = activity.openModals.last().window!!.decorView
                            check(texts(form).containsAll(listOf("هزینه", activity.date(today()),
                                activity.ledger.name(activity.defaultAccount()))))
                            check(activity.parseMoney(views(form).filterIsInstance<android.widget.EditText>()
                                .first().text.toString()) == 45_000L)
                        } else check(activity.assistantDialog == null)
                    }
                } finally { runOnMainSync { activity.finish() } }
            }
            try {
                val host = android.widget.FrameLayout(targetContext)
                val widget = AssistantWidget.views(targetContext, 1000).apply(targetContext, host)
                check(widget.findViewById<View>(R.id.assistant_widget_hint).hasOnClickListeners())
                check(widget.findViewById<View>(R.id.assistant_widget_add).hasOnClickListeners())
                check((widget as ViewGroup).childCount == 2)
                checkWidget(false)
                checkWidget(true)
                checkWidget(false, manual = true)
                prefs.edit().putBoolean("biometric", true).commit()
                val locked = startActivitySync(AssistantWidget.protectedIntent(targetContext, manual = true)) as MainActivity
                try {
                    runOnMainSync {
                        check(!locked.unlocked && locked.assistantDialog == null && locked.openModals.isEmpty())
                        check(texts(locked.window.decorView).contains("حساب‌یار قفل است"))
                    }
                } finally { runOnMainSync { locked.finish() } }
            } finally {
                prefs.edit().putBoolean("assistant_enabled", original).putBoolean("biometric", originalBiometric).commit()
            }
        }
        case("پیوست و ذخیرهٔ رسید از خانه، تراکنش‌ها، دستیار و ویجت") {
            val fixture = java.io.File.createTempFile("receipt-input", ".jpg", targetContext.cacheDir)
            val outputFile = java.io.File.createTempFile("receipt-output", ".jpg", targetContext.cacheDir)
            android.graphics.Bitmap.createBitmap(24, 16, android.graphics.Bitmap.Config.ARGB_8888).let { bitmap ->
                bitmap.eraseColor(android.graphics.Color.RED)
                fixture.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it)) }
                bitmap.recycle()
            }
            val prefs = targetContext.getSharedPreferences("private_settings", android.content.Context.MODE_PRIVATE)
            val enabled = prefs.getBoolean("assistant_enabled", false)
            val hostIntent = Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            fun chooseExpense(activity: MainActivity) {
                val list = activity.openModals.last().listView
                val index = (0 until list.count).single { list.adapter.getItem(it) == Kind.EXPENSE.title }
                check(list.performItemClick(null, index, list.adapter.getItemId(index)))
            }
            fun exercise(intent: Intent, open: (MainActivity) -> Unit) {
                val activity = startActivitySync(intent) as MainActivity
                val description = "رسید آزمون ${newId()}"
                var entryId: String? = null
                try {
                    awaitUi {
                        activity.unlocked && activity.ledger.records.isNotEmpty() &&
                            (activity !is AssistantWidgetActivity || if (AssistantWidget.isManual(intent)) {
                                activity.openModals.any { it.listView?.count == Kind.entries.size }
                            } else activity.assistantDialog?.isShowing == true)
                    }
                    val pick = addMonitor(android.content.IntentFilter(receiptPickerAction()).apply {
                        addDataType("image/*")
                    },
                        ActivityResult(Activity.RESULT_OK, Intent().setData(android.net.Uri.fromFile(fixture))), true)
                    val dialog = try {
                        var shown: android.app.AlertDialog? = null
                        runOnMainSync {
                            open(activity)
                            shown = activity.openModals.last()
                            val root = shown!!.window!!.decorView
                            val fields = views(root).filterIsInstance<android.widget.EditText>().toList()
                            fields.first { it.hint.toString().startsWith("مبلغ (") }.setText("1200")
                            fields.first { it.hint == "شرح" }.setText(description)
                            check(receiptButton(root).performClick())
                        }
                        check(pick.hits == 1)
                        requireNotNull(shown)
                    } finally { removeMonitor(pick) }
                    awaitUi { texts(dialog.window!!.decorView).any { it.startsWith("تصویر رسید انتخاب شد") } }
                    runOnMainSync { check(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()) }
                    awaitUi { activity.ledger.entries.any { it.description == description && it.receipt } }
                    val create = addMonitor(android.content.IntentFilter(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        addDataType("image/jpeg")
                    },
                        ActivityResult(Activity.RESULT_OK, Intent().setData(android.net.Uri.fromFile(outputFile))), true)
                    try {
                        runOnMainSync {
                            val entry = activity.ledger.entries.single { it.description == description }
                            entryId = entry.id
                            activity.entryDetail(entry)
                            val detail = activity.openModals.last().window!!.decorView
                            check(views(detail).single { it.contentDescription == "تصویر رسید" }.performLongClick())
                        }
                        check(create.hits == 1)
                        val saved = requireNotNull(activity.store.receipt(requireNotNull(entryId)))
                        awaitUi { outputFile.length() == saved.size.toLong() }
                        check(outputFile.readBytes().contentEquals(saved))
                        outputFile.writeBytes(byteArrayOf())
                    } finally { removeMonitor(create) }
                } finally {
                    entryId?.let(activity.store::removeEntry)
                    runOnMainSync { activity.finish() }
                    waitForIdleSync()
                }
            }
            try {
                prefs.edit().putBoolean("assistant_enabled", true).commit()
                exercise(hostIntent) { activity ->
                    activity.go("خانه")
                    clickText(activity.window.decorView, "＋  ثبت تراکنش")
                    chooseExpense(activity)
                }
                exercise(hostIntent) { activity ->
                    activity.go("تراکنش‌ها")
                    clickText(activity.window.decorView, "＋  تراکنش جدید")
                    chooseExpense(activity)
                }
                fun fillAssistant(activity: MainActivity) {
                    val dialog = requireNotNull(activity.assistantDialog)
                    views(dialog.window!!.decorView).filterIsInstance<android.widget.EditText>().single().setText("هزینه.۱۲۰۰")
                    check(dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                }
                exercise(hostIntent) { activity ->
                    check(views(activity.window.decorView).first { it.contentDescription == "دستیار آفلاین" }.performClick())
                    fillAssistant(activity)
                }
                exercise(AssistantWidget.protectedIntent(targetContext, manual = true), ::chooseExpense)
                exercise(AssistantWidget.protectedIntent(targetContext), ::fillAssistant)
            } finally {
                prefs.edit().putBoolean("assistant_enabled", enabled).commit()
                fixture.delete()
                outputFile.delete()
            }
        }
        case("دکمهٔ رسید در انتهای همهٔ فرم‌ها و باز شدن آلبوم تصاویر") {
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            try {
                awaitUi { activity.unlocked && activity.ledger.records.isNotEmpty() }
                val person = Record(RecordType.PERSON, name = "شخص آزمون آلبوم")
                val account = activity.defaultAccount()
                runOnMainSync {
                    val loans = listOf(Kind.LEND, Kind.BORROW).map {
                        Entry(kind = it, amount = 100_000, account = account, person = person.id)
                    }
                    activity.ledger = Ledger(activity.ledger.records + person, activity.ledger.entries + loans)
                }
                val action = receiptPickerAction()
                val pickerPackage = android.os.ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(
                    "cmd package resolve-activity --brief -a $action -t image/*"
                )).bufferedReader().use { reader ->
                    reader.readLines().last { '/' in it }.substringBefore('/')
                }
                check(!pickerPackage.contains("documentsui"))
                fun inspect(label: String, open: () -> Unit) {
                    lateinit var dialog: android.app.AlertDialog
                    lateinit var pick: TextView
                    runOnMainSync {
                        open()
                        dialog = activity.openModals.last()
                        pick = receiptButton(dialog.window!!.decorView)
                    }
                    awaitUi { pick.height > 0 }
                    runOnMainSync {
                        pick.requestRectangleOnScreen(android.graphics.Rect(0, 0, pick.width, pick.height), true)
                    }
                    awaitUi {
                        val visible = android.graphics.Rect()
                        pick.getGlobalVisibleRect(visible) && visible.height() == pick.height
                    }
                    runOnMainSync { check(pick.performClick()) }
                    awaitCondition { uiAutomation.rootInActiveWindow?.packageName?.toString() == pickerPackage }
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand("input keyevent 4"))
                        .use { it.readBytes() }
                    awaitUi { activity.pendingFile == null && dialog.window!!.decorView.hasWindowFocus() }
                    runOnMainSync { dialog.dismiss() }
                    output.appendLine("  آلبوم تأیید شد · $label")
                }
                Kind.entries.forEach { kind ->
                    inspect(kind.title) { activity.openPatternDraft(PatternTransaction(kind)) }
                }
                inspect("ثبت دستی وام") { activity.recordForm(RecordType.LOAN) }
                val expense = Entry(kind = Kind.EXPENSE, amount = 10_000, account = account)
                inspect("ویرایش تراکنش") { activity.entryForm(Kind.EXPENSE, previous = expense) }
                inspect("ویرایش خرج مشترک") {
                    activity.sharedExpenseForm(expense.copy(kind = Kind.SHARED_EXPENSE,
                        shared = SharedExpense("", mapOf("" to 5_000L, person.id to 5_000L))))
                }
                inspect("ویرایش تسویهٔ مشترک") {
                    activity.sharedSettlementForm(person.id, expense.copy(kind = Kind.SHARED_PAY, person = person.id))
                }
                inspect("ثبت وصول چک") {
                    activity.chooseChequeClearance(Record(RecordType.CHEQUE, name = "چک آزمون", mode = chequeModes[1], account = account))
                    val list = activity.openModals.last().listView
                    check(list.performItemClick(null, 1, list.adapter.getItemId(1)))
                }
                inspect("پیوست از جزئیات تراکنش") {
                    activity.entryDetail(expense)
                    clickText(activity.openModals.last().window!!.decorView, "افزودن تصویر رسید")
                }
            } finally { runOnMainSync { activity.finish() } }
        }
        output.appendLine("$count checks, $failed failures")
        finish(if (failed == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", "\n$output")
        })
    }

    private fun awaitUi(predicate: () -> Boolean) {
        awaitCondition {
            var ready = false
            runOnMainSync { ready = predicate() }
            ready
        }
    }

    private fun awaitCondition(predicate: () -> Boolean) {
        repeat(150) {
            if (predicate()) return
            Thread.sleep(40)
        }
        error("UI or file operation did not complete")
    }

    private fun receiptPickerAction(): String {
        val sdk = android.os.Build.VERSION.SDK_INT
        return if (sdk >= 33 || sdk >= 30 && android.os.ext.SdkExtensions.getExtensionVersion(30) >= 2)
            android.provider.MediaStore.ACTION_PICK_IMAGES else Intent.ACTION_PICK
    }

    private fun receiptButton(root: View): TextView {
        val pick = views(root).filterIsInstance<TextView>().single { it.text == "افزودن تصویر رسید" }
        val fields = pick.parent as ViewGroup
        check(fields.getChildAt(fields.childCount - 1) === pick)
        return pick
    }

    private fun clickText(root: View, label: String) {
        check(views(root).filterIsInstance<TextView>().single { it.text == label && it.isClickable }.performClick())
    }

    private fun views(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) yieldAll(views(root.getChildAt(i)))
    }
    private fun texts(root: View) = views(root).filterIsInstance<TextView>().map { it.text.toString() }.toList()
    private fun pickerSearch(dialog: android.app.AlertDialog) = views(dialog.window!!.decorView)
        .filterIsInstance<android.widget.EditText>().first { it.hint == "جستجوی نام یا نام مستعار" }
    private fun pickerList(dialog: android.app.AlertDialog) = views(dialog.window!!.decorView)
        .filterIsInstance<android.widget.ListView>().first()
    private fun selectPersonOption(dialog: android.app.AlertDialog, value: String) {
        val list = pickerList(dialog)
        val index = (0 until list.count).first { (list.adapter.getItem(it) as PersonOption).value == value }
        check(list.performItemClick(null, index, 0))
    }
    private fun case(name: String, body: () -> Unit) {
        count++
        try { body(); output.appendLine("PASS $name") }
        catch (error: Throwable) { failed++; output.appendLine("FAIL $name\n${error.stackTraceToString()}") }
    }
    private fun withStore(body: (Store) -> Unit) {
        val name = "check-${newId()}.db"
        try { Store(targetContext, name).use(body) }
        finally { targetContext.deleteDatabase(name) }
    }
    private fun reject(block: () -> Unit) = check(runCatching(block).exceptionOrNull() is IllegalArgumentException)
}
