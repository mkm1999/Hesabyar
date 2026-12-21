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
    private var nativeModels = false
    private var largerTextModel = false
    private var activeModels = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        nativeModels = arguments?.getString("assistantModels") == "true"
        largerTextModel = arguments?.getString("largerTextModel") == "true"
        activeModels = arguments?.getString("activeModels") == "true"
        start()
    }

    override fun onStart() {
        case("تفسیر امن مبلغ، تاریخ و اشخاص دستیار") {
            val draft = parseAssistantJson("""{"action":"entry","kind":"EXPENSE","amount":"۱۲٬۳۴۵٫۶","unit":"TOMAN"}""")
            check(assistantAmount(draft, false) == 123_456L)
            check(assistantAmount(parseAssistantJson("""{"action":"entry"}"""), true) == null)
            reject { assistantAmount(parseAssistantJson("""{"amount":"۰٫۱","unit":"RIAL"}"""), true) }
            reject { parseAssistantJson("پاسخ بدون داده") }
            reject { assistantDate("۱۴۰۴/۱۲/۳۰") }
            check(assistantDate("۱۴۰۳/۰۱/۰۱") == PersianDate.date(1403, 1, 1))
            val one = Record(RecordType.PERSON, name = "علی رضایی", detail = "رضا")
            val two = Record(RecordType.PERSON, name = "علی احمدی")
            val local = Ledger(listOf(one, two), emptyList())
            check(local.resolveAssistantRecord(RecordType.PERSON, "رضا") == one.id)
            reject { local.resolveAssistantRecord(RecordType.PERSON, "علی") }
            reject { local.resolveAssistantRecord(RecordType.PERSON, "حسن") }
            val contact = Record(RecordType.PERSON, name = "مریم محمدی", detail = "مریم")
            val group = Ledger(listOf(one, contact), emptyList())
            val corrected = group.verifyAssistantGroup("با مریم و رضا خرج مشترک داشتیم، مریم پرداخت کرد.",
                parseAssistantJson("""{"action":"entry","kind":"SHARED_PAY","amount":42,"people":["مریم"]}"""))
            check(corrected.optString("kind") == "SHARED_EXPENSE" && corrected.optString("payer") == contact.name)
            check(corrected.getJSONArray("people").length() == 2 && corrected.optInt("amount") == 42)
            val settle = group.verifyAssistantGroup("برای تسویهٔ حساب مشترک از رضا پول گرفتم.",
                parseAssistantJson("""{"action":"entry","kind":"COLLECT"}"""))
            check(settle.optString("kind") == "SHARED_RECEIVE" && settle.optString("person") == one.name)
            check(assistantKindHint("گزارش خرج مشترک با مریم") == null)
        }
        case("طبقه‌بندی مرحله‌ای، استخراج و تقویم دستیار") {
            val now = java.time.LocalDateTime.of(2026, 12, 21, 17, 26)
            fun interpret(request: String, vararg replies: String): org.json.JSONObject {
                var call = 0
                val json = interpretAssistantRequest(request, false, now) { prompt, _, _ ->
                    check(prompt.endsWith("\n$request"))
                    check(prompt.removeSuffix(request).all { it.code < 128 })
                    check(PersianDate.format(now.toLocalDate().toEpochDay()) !in prompt.removeSuffix(request))
                    replies[call++]
                }
                check(call == replies.size)
                return json
            }
            val draft = interpret("  دیروز ساعت ۸:۰۵ برای خوراک ۳۰۰ هزار تومان هزینه کردم  ",
                "1", "2", "300000|TOMAN|ملت||خوراک|||")
            check(draft.optString("kind") == "EXPENSE" && assistantAmount(draft, false) == 3_000_000L)
            check(!draft.has("account") && draft.optString("category") == "خوراک")
            check(assistantDate(draft.optString("date")) == now.toLocalDate().toEpochDay() - 1 &&
                draft.optString("time") == "08:05")
            val missing = interpret("یک هزینه ثبت کن", "1", "2", "300000|||||||")
            check(!missing.has("amount") && missing.optString("time") == "17:26")
            val report = interpret("گزارش هزینه‌های ماه قبل", "2", "3", "||")
            check(report.optString("period") == "last_month")
            check(interpret("قیمت فردا چقدر می‌شود؟", "0").optString("action") == "clarify")
            reject { interpret("ثبت هزینه", "1", "99") }
            reject { interpret("ثبت هزینه", "1", "2", "explanation") }
        }
        if (nativeModels) case("مدل واقعی GGUF و مدل گفتار آفلاین") {
            val dir = targetContext.filesDir
            val models = AssistantModels(targetContext)
            val textFile = java.io.File(dir, if (largerTextModel) "assistant-test-large.gguf" else "assistant-test.gguf")
            val speechFile = java.io.File(dir, "assistant-test.bin")
            val text = models.import(ModelType.TEXT, android.net.Uri.fromFile(textFile))
            var speech: LocalModel? = null
            try {
                try { models.activate(text) } catch (error: IllegalArgumentException) {
                    val result = LocalInference.interpret(models.file(text), "دیروز ۱۲۰۰۰ تومان هزینه برای خوراک کردم", false)
                    throw IllegalArgumentException("پاسخ مدل در آزمون فعال‌سازی: $result", error)
                }
                val report = LocalInference.interpret(models.file(text), "گزارش هزینه‌های ماه قبل", false)
                check(report.optString("action") == "report" && report.optString("report") == "expense" &&
                    report.optString("period") == "last_month") { "پاسخ مدل به آزمون گزارش: $report" }
                val contacts = Ledger(listOf(Record(RecordType.PERSON, name = "مریم"), Record(RecordType.PERSON, name = "رضا")), emptyList())
                fun entryFor(request: String) = contacts.verifyAssistantGroup(request,
                    LocalInference.interpret(models.file(text), request, false))
                val shared = entryFor("با مریم و رضا ۳۰۰ هزار تومان خرج مشترک داشتیم. مریم پرداخت کرد.")
                check(shared.optString("kind") == "SHARED_EXPENSE" && assistantAmount(shared, false) == 3_000_000L &&
                    shared.optString("payer") == "مریم" && shared.optJSONArray("people")?.length() == 2) {
                    "مدل خرج مشترک آزمون را درست تشخیص نداد: $shared"
                }
                val settlement = entryFor("برای تسویه حساب مشترک ۲۵ هزار تومان به رضا پرداخت کردم.")
                check(settlement.optString("kind") == "SHARED_PAY" && settlement.optString("person") == "رضا" &&
                    assistantAmount(settlement, false) == 250_000L) { "مدل تسویهٔ آزمون را درست تشخیص نداد: $settlement" }
                speech = models.import(ModelType.SPEECH, android.net.Uri.fromFile(speechFile))
                models.activate(speech)
                check(models.active(ModelType.SPEECH) == speech)
                val fixture = java.io.File(dir, "assistant-test.pcm")
                if (fixture.isFile) {
                    val transcript = LocalInference.transcribe(models.file(speech), pcmFixture(fixture))
                    check(transcript.any { it in '\u0600'..'\u06ff' }) { "متن فارسی از نمونهٔ صدا استخراج نشد." }
                }
                val broken = java.io.File(dir, "assistant-test-invalid.gguf").apply { writeText("GGUF-invalid") }
                val invalid = models.import(ModelType.TEXT, android.net.Uri.fromFile(broken))
                try {
                    reject { models.activate(invalid) }
                    check(models.active(ModelType.TEXT) == text)
                    models.activate(invalid, test = false)
                    check(models.active(ModelType.TEXT) == invalid)
                    models.activate(text, test = false)
                    check(models.active(ModelType.TEXT) == text)
                } finally {
                    models.remove(invalid)
                    broken.delete()
                }
            } finally {
                models.remove(text)
                speech?.let(models::remove)
            }
        }
        if (activeModels) case("مدل‌های آفلاین فعال پس از ارتقای موتور") {
            val models = AssistantModels(targetContext)
            val text = requireNotNull(models.active(ModelType.TEXT))
            val speech = requireNotNull(models.active(ModelType.SPEECH))
            val shenava = models.file(speech).isDirectory
            val fixture = java.io.File(targetContext.filesDir, if (shenava) "assistant-shenava.pcm" else "assistant-test.pcm")
            val transcript = LocalInference.transcribe(models.inferenceFile(speech), pcmFixture(fixture))
            check(transcript.any { it in '\u0600'..'\u06ff' }) { "متن فارسی از نمونهٔ صدا استخراج نشد." }
            if (shenava) {
                val reference = java.io.File(targetContext.filesDir, "assistant-shenava.txt").readText()
                fun words(value: String) = Regex("\\p{L}{3,}").findAll(value.searchKey()).map { it.value }.toSet()
                val expected = words(reference)
                val recognized = words(transcript)
                check(expected.isNotEmpty() && expected.intersect(recognized).size * 2 >= expected.size) {
                    "خروجی شنوا ریزه در نمونهٔ مرجع: $transcript"
                }
                val truncated = java.io.File(targetContext.cacheDir, "shenava-invalid.onnx").apply { writeText("invalid") }
                try {
                    reject { models.importShenava(android.net.Uri.fromFile(truncated)) }
                    check(models.active(ModelType.SPEECH) == speech)
                } finally {
                    truncated.delete()
                }
            }
            val report = LocalInference.interpret(models.inferenceFile(text), "گزارش هزینه‌های ماه قبل", false)
            check(report.optString("action") == "report" && report.optString("report") == "expense" &&
                report.optString("period") == "last_month")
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
            store.save(loan)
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
            store.saveCheque(cheque.copy(mode = chequeModes[1]))
            store.saveCheque(cheque.copy(mode = chequeModes[1]))
            check(store.snapshot().entries.sumOf(Entry::income) == 4_000L)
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
                        assistant.dismiss()
                        val contact = Record(RecordType.PERSON, name = "شخص آزمون دستیار", detail = "همکار دستیار")
                        activity.ledger = Ledger(activity.ledger.records + contact, activity.ledger.entries)
                        beforeDraft = activity.ledger.entries
                        activity.openAssistantDraft(parseAssistantJson("""{"action":"entry","kind":"SHARED_EXPENSE","amount":4500,"unit":"TOMAN","people":["همکار دستیار"]}""")) {}
                        val preview = activity.openModals.last()
                        val previewMessage = texts(preview.window!!.decorView).joinToString(" ")
                        check("پیش‌نمایش تراکنش" in previewMessage && contact.detail in previewMessage)
                        check(preview.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                    }
                    waitForIdleSync()
                    runOnMainSync {
                        val assistantForm = activity.openModals.last()
                        val assistantInputs = views(assistantForm.window!!.decorView).filterIsInstance<android.widget.EditText>()
                        check(activity.parseMoney(assistantInputs.first().text.toString()) == 45_000L)
                        check(activity.ledger.entries == beforeDraft)
                        assistantForm.dismiss()
                        activity.openAssistantDraft(parseAssistantJson("""{"action":"entry","kind":"EXPENSE","amount":4500,"unit":"TOMAN"}"""),
                            openForm = true) {}
                        val widgetForm = activity.openModals.last()
                        check(texts(widgetForm.window!!.decorView).contains("هزینه"))
                        check(activity.ledger.entries == beforeDraft)
                        widgetForm.dismiss()
                        activity.openAssistantReport(parseAssistantJson("""{"action":"report","report":"income","period":"month"}""")) {}
                        val report = activity.openModals.last()
                        check(report.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick())
                    }
                    waitForIdleSync()
                    runOnMainSync {
                        check(activity.page == "گزارش‌ها" && activity.reportType == 1)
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
            fun checkWidget(enabled: Boolean) {
                prefs.edit().putBoolean("assistant_enabled", enabled).commit()
                val request = "  یک هزینه ثبت کن  "
                val activity = startActivitySync(AssistantWidget.protectedIntent(targetContext, request)) as MainActivity
                try {
                    var ready = false
                    repeat(50) {
                        if (!ready) {
                            runOnMainSync {
                                ready = if (enabled) activity.assistantDialog?.isShowing == true else activity.page == "تنظیمات"
                            }
                            if (!ready) Thread.sleep(40)
                        }
                    }
                    check(ready)
                    runOnMainSync {
                        if (enabled) {
                            check(activity.page == "خانه")
                            val root = requireNotNull(activity.assistantDialog?.window).decorView
                            check(views(root).filterIsInstance<android.widget.EditText>().single().text.toString() == request)
                        }
                        else check(activity.assistantDialog == null)
                    }
                } finally { runOnMainSync { activity.finish() } }
            }
            try {
                val host = android.widget.FrameLayout(targetContext)
                val widget = AssistantWidget.views(targetContext, 1000).apply(targetContext, host)
                check(widget.findViewById<View>(R.id.assistant_widget_hint).hasOnClickListeners())
                check(widget.findViewById<View>(R.id.assistant_widget_mic).hasOnClickListeners())
                check(widget.findViewById<View>(R.id.assistant_widget_submit).hasOnClickListeners())
                checkWidget(false)
                checkWidget(true)
                prefs.edit().putBoolean("biometric", true).commit()
                val locked = startActivitySync(AssistantWidget.protectedIntent(targetContext, "ثبت هزینه")) as MainActivity
                try {
                    runOnMainSync {
                        check(!locked.unlocked && locked.assistantDialog == null)
                        check(texts(locked.window.decorView).contains("حساب‌یار قفل است"))
                    }
                } finally { runOnMainSync { locked.finish() } }
            } finally {
                prefs.edit().putBoolean("assistant_enabled", original).putBoolean("biometric", originalBiometric).commit()
            }
        }
        output.appendLine("$count checks, $failed failures")
        finish(if (failed == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString("stream", "\n$output")
        })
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
