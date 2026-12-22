package ir.hesabyar.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private enum class ExportFormat(val extension: String, val mime: String, val title: String) {
    CSV("csv", "text/csv", "CSV"), EXCEL("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Excel (.xlsx)"),
    PDF("pdf", "application/pdf", "PDF")
}
internal fun MainActivity.chooseExport(report: ReportData) {
    val exportedLedger = ledger
    val currentReport = reportType
    val label = reportNames[currentReport]
    val summary = mutableListOf<List<Any>>(listOf("گزارش", label), listOf("از", PersianDate.format(report.from)),
        listOf("تا", PersianDate.format(report.to)), listOf("واحد پول", "ریال"),
        listOf("درآمد", report.rows.sumOf(Entry::income)), listOf("هزینه", report.rows.sumOf(Entry::expense)))
    when (currentReport) {
        0, 2 -> summary.add(listOf("میانگین روزانه هزینه", report.rows.sumOf(Entry::expense) / (report.to - report.from + 1).coerceAtLeast(1)))
        3 -> {
            groupedExpenses(report.rows).forEach { (id, total) -> summary.add(listOf("هزینه: " + expenseLabel(id), total)) }
            report.rows.filter { it.income > 0 }.groupBy(Entry::category).forEach { (id, entries) ->
                summary.add(listOf("درآمد: " + expenseLabel(id), entries.sumOf(Entry::income)))
            }
        }
        4 -> {
            val balances = exportedLedger.balances(report.to)
            val previous = exportedLedger.balances(report.from - 1)
            summary.add(listOf("حساب", "مانده", "تغییر موجودی"))
            exportedLedger.items(RecordType.ACCOUNT).filter {
                report.activeFilter.account.isEmpty() || it.id == report.activeFilter.account
            }.forEach { summary.add(listOf(it.name, balances.getValue(it.id), balances.getValue(it.id) - previous.getValue(it.id))) }
        }
        5, 6 -> {
            val open = exportedLedger.openItems(report.to)
            val shared = exportedLedger.sharedBalances(report.to)
            summary.add(listOf("شخص", "طلب بابت قرض", "بدهی بابت قرض", "ماندهٔ خرج مشترک"))
            exportedLedger.items(RecordType.PERSON).filter {
                report.activeFilter.person.isEmpty() || it.id == report.activeFilter.person
            }.forEach { person ->
                val personItems = open.filter { it.entry.person == person.id }
                summary.add(listOf(exportedLedger.personName(person.id), personItems.filter { it.entry.kind == Kind.LEND }.sumOf(OpenItem::remaining),
                    personItems.filter { it.entry.kind == Kind.BORROW }.sumOf(OpenItem::remaining), shared[person.id] ?: 0L))
            }
            if (currentReport == 6) summary.add(listOf("اصل مانده وام", exportedLedger.loanPrincipal(report.to)))
        }
        7 -> {
            val scoped = report.activeFilter.account
            val signed = report.rows.map { it.cashFlow(scoped) }
            summary.add(listOf("ورود وجه", signed.filter { it > 0 }.sum()))
            summary.add(listOf("خروج وجه", -signed.filter { it < 0 }.sum()))
            summary.add(listOf("خالص جریان", signed.sum()))
        }
        8 -> {
            val start = exportedLedger.totals(report.from - 1)
            val end = exportedLedger.totals(report.to)
            summary.add(listOf("ارزش خالص ابتدا", start.net))
            summary.add(listOf("ارزش خالص انتها", end.net))
            summary.add(listOf("دارایی انتها", end.assets))
            summary.add(listOf("بدهی انتها", end.debt))
        }
        9 -> {
            val last = PersianDate.month(report.to)
            val first = PersianDate.month(report.from)
            var cursor = if (first == last && reportPeriod != 5) PersianDate.shift(last, -5) else first
            summary.add(listOf("ماه", "درآمد", "هزینه"))
            var count = 0
            while (cursor <= last && count++ < 60) {
                val end = minOf(report.to, PersianDate.shift(cursor, 1) - 1)
                val entries = report.activeFilter.copy(from = if (cursor < first) cursor else maxOf(cursor, report.from), to = end).apply(exportedLedger)
                summary.add(listOf(PersianDate.title(cursor), entries.sumOf(Entry::income), entries.sumOf(Entry::expense)))
                cursor = PersianDate.shift(cursor, 1)
            }
        }
    }
    val entries = if (currentReport == 10) report.rows.sortedByDescending(Entry::expense) else report.rows
    chooseFileExport("خروجی گزارش", label, "HesabYar", summary, transactionRows(exportedLedger, entries), "فایل گزارش ذخیره شد.")
}

internal fun MainActivity.chooseTransactionExport(entries: List<Entry>) {
    chooseFileExport("خروجی تراکنش‌ها", "فهرست تراکنش‌ها", "HesabYar-transactions", emptyList(),
        transactionRows(ledger, entries), "فایل تراکنش‌ها ذخیره شد.")
}

private fun transactionRows(ledger: Ledger, entries: List<Entry>): Sequence<List<Any>> = sequence {
    yield(listOf("تاریخ شمسی", "ساعت", "نوع", "مبلغ ریال", "حساب", "مقصد", "شخص", "دسته", "شرح", "یادداشت", "برچسب", "هزینه ريالی", "پرداخت‌کنندهٔ مشترک", "سهم افراد ریال"))
    for (e in entries) {
        yield(listOf(PersianDate.format(e.day), "%02d:%02d".format(java.util.Locale.ROOT, e.minute / 60, e.minute % 60),
            e.kind.title, e.amount, ledger.name(e.account), ledger.name(e.target),
            e.people.joinToString("، ", transform = ledger::personName),
            ledger.name(e.category), e.description, e.note, e.tags, e.expense,
            e.shared?.let { if (it.payer.isEmpty()) "من" else ledger.personName(it.payer) }.orEmpty(),
            e.shared?.shares?.entries?.joinToString("، ") { (id, share) ->
                "${if (id.isEmpty()) "من" else ledger.personName(id)}: $share"
            }.orEmpty()))
    }
}

private fun MainActivity.chooseFileExport(title: String, label: String, filePrefix: String,
    summary: List<List<Any>>, transactions: Sequence<List<Any>>, savedMessage: String) {
    modal("$title با مبالغ کامل")
        .setItems(ExportFormat.entries.map(ExportFormat::title).toTypedArray()) { _, which ->
            val format = ExportFormat.entries[which]
            val day = PersianDate.format(today()).replace('/', '-')
            openFile(true, format.mime, "$filePrefix-$day.${format.extension}") { uri ->
                background({
                    requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { output ->
                        when (format) {
                            ExportFormat.CSV -> writeCsv(output, if (summary.isEmpty()) transactions
                                else summary.asSequence() + sequenceOf(emptyList()) + transactions)
                            ExportFormat.EXCEL -> writeExcel(output, summary.asSequence(), transactions)
                            ExportFormat.PDF -> writePdf(output, label, summary.asSequence(), transactions)
                        }
                    }
                }) { toast(savedMessage) }
            }
        }.showRtl()
}
internal fun writeCsv(output: OutputStream, rows: Sequence<List<Any>>) {
    output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
    output.bufferedWriter(Charsets.UTF_8).use { writer ->
        rows.forEach { row ->
            writer.write(row.joinToString(",") { value ->
                if (value is Number) value.toString()
                else {
                    val text = value.toString()
                    val prefix = if (text.trimStart().firstOrNull() in listOf('=', '+', '-', '@') ||
                        text.firstOrNull() in listOf('\r', '\n', '\t')) "'" else ""
                    "\"${prefix + text.replace("\"", "\"\"")}\""
                }
            })
            writer.write("\r\n")
        }
    }
}

private fun xml(value: String) = buildString {
    value.codePoints().forEach { code ->
        when (code) {
            38 -> append("&amp;")
            60 -> append("&lt;")
            62 -> append("&gt;")
            34 -> append("&quot;")
            9, 10, 13, in 32..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> appendCodePoint(code)
        }
    }
}

internal fun writeExcel(output: OutputStream, summary: Sequence<List<Any>>, transactions: Sequence<List<Any>>) {
    val main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    val office = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    val pkg = "http://schemas.openxmlformats.org/package/2006/relationships"
    ZipOutputStream(output).use { zip ->
        fun part(path: String, content: String) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        part("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
            <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
            <Default Extension="xml" ContentType="application/xml"/>
            <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
            <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
            <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
            </Types>""".trimIndent())
        part("_rels/.rels", """<Relationships xmlns="$pkg"><Relationship Id="rId1" Type="$office/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
        part("xl/workbook.xml", """<workbook xmlns="$main" xmlns:r="$office"><sheets>
            <sheet name="خلاصه" sheetId="1" r:id="rId1"/><sheet name="تراکنش‌ها" sheetId="2" r:id="rId2"/>
            </sheets></workbook>""")
        part("xl/_rels/workbook.xml.rels", """<Relationships xmlns="$pkg"><Relationship Id="rId1" Type="$office/worksheet" Target="worksheets/sheet1.xml"/>
            <Relationship Id="rId2" Type="$office/worksheet" Target="worksheets/sheet2.xml"/></Relationships>""")
        fun sheet(index: Int, rows: Sequence<List<Any>>) {
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet$index.xml"))
            val writer = zip.bufferedWriter(Charsets.UTF_8)
            writer.write("""<worksheet xmlns="$main"><sheetViews><sheetView workbookViewId="0" rightToLeft="1"/></sheetViews>
                <cols><col min="1" max="12" width="21" customWidth="1"/></cols><sheetData>""")
            rows.forEachIndexed { i, row ->
                require(i < 1_048_576) { "تعداد ردیف‌ها بیشتر از ظرفیت Excel است." }
                writer.write("<row r=\"${i + 1}\">")
                row.forEachIndexed { col, value ->
                    val reference = "${'A' + col}${i + 1}"
                    if (value is Number) writer.write("<c r=\"$reference\"><v>$value</v></c>")
                    else writer.write("<c r=\"$reference\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(value.toString().take(32_767))}</t></is></c>")
                }
                writer.write("</row>")
            }
            writer.write("</sheetData></worksheet>")
            writer.flush()
            zip.closeEntry()
        }
        sheet(1, summary)
        sheet(2, transactions)
    }
}

internal fun writePdf(output: OutputStream, title: String, summary: Sequence<List<Any>>, transactions: Sequence<List<Any>>) {
    val document = PdfDocument()
    try {
        var pageNumber = 0
        fun newPage() = document.startPage(PdfDocument.PageInfo.Builder(595, 842, ++pageNumber).create())
        var page = newPage()
        var y = 33
        val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(23, 46, 38); textSize = 11f }
        fun draw(value: String, heading: Boolean = false) {
            paint.typeface = if (heading) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            paint.textSize = if (heading) 17f else 11f
            val line = StaticLayout.Builder.obtain(value, 0, value.length, paint, 529)
                .setTextDirection(TextDirectionHeuristics.RTL).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            if (y + line.height > 807) { document.finishPage(page); page = newPage(); y = 33 }
            page.canvas.save()
            page.canvas.translate(33f, y.toFloat())
            line.draw(page.canvas)
            page.canvas.restore()
            y += line.height + 8
        }
        draw("حساب‌یار · $title", true)
        summary.forEach { draw(it.joinToString("   ·   ")) }
        draw("تراکنش‌ها", true)
        transactions.drop(1).forEach { row ->
            row.map(Any::toString).filter(String::isNotBlank).joinToString("   ·   ").chunked(850).forEach { draw(it) }
        }
        document.finishPage(page)
        document.writeTo(output)
    } finally {
        document.close()
    }
}
