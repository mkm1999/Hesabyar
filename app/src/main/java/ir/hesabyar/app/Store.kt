package ir.hesabyar.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

internal class Store(context: Context, name: String = "hesabyar.db") : SQLiteOpenHelper(context.applicationContext, name, null, 2) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "Unsupported schema upgrade: $oldVersion → $newVersion" }
        createOccurrenceJournal(db)
        db.execSQL("INSERT INTO posted_rules SELECT occurrence FROM entries WHERE occurrence IS NOT NULL AND occurrence NOT LIKE 'cheque:%'")
    }
    private fun createOccurrenceJournal(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE posted_rules (occurrence TEXT PRIMARY KEY NOT NULL)")
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE records (id TEXT PRIMARY KEY NOT NULL, type TEXT NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE INDEX record_type ON records(type)")
        db.execSQL("CREATE TABLE entries (id TEXT PRIMARY KEY NOT NULL, day INTEGER NOT NULL, minute INTEGER NOT NULL, occurrence TEXT UNIQUE, body TEXT NOT NULL)")
        db.execSQL("CREATE INDEX entry_date ON entries(day DESC, minute DESC, id)")
        db.execSQL("CREATE TABLE receipts (entry_id TEXT PRIMARY KEY NOT NULL REFERENCES entries(id) ON DELETE CASCADE, image BLOB NOT NULL)")
        createOccurrenceJournal(db)
        val expenses = listOf("خوراک" to "Food", "خرید" to "Shopping", "حمل‌ونقل" to "Transport", "مسکن" to "Housing",
            "قبض" to "Bills", "درمان" to "Health", "آموزش" to "Education", "تفریح" to "Entertainment",
            "پوشاک" to "Clothing", "سفر" to "Travel", "سایر هزینه‌ها" to "Other expenses")
        val incomes = listOf("حقوق" to "Salary", "درآمد شغلی" to "Business income", "هدیه" to "Gift",
            "سود" to "Interest", "فروش" to "Sales", "سایر درآمدها" to "Other incomes")
        listOf(Kind.EXPENSE to expenses, Kind.INCOME to incomes).forEach { (kind, list) ->
            list.forEachIndexed { index, (fa, en) ->
                putRecord(db, Record(RecordType.CATEGORY, "${kind.name}-$index", fa, detail = en,
                    mode = kind.name, icon = listOf("●", "◆", "■", "▲")[index % 4], color = index % 6))
            }
        }
        putRecord(db, Record(RecordType.ACCOUNT, "cash-default", "پول نقد", mode = "نقدی", icon = "▣",
            day = PersianDate.date(1320, 1, 1)))
    }

    private fun <T> atomic(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            return block(db).also { db.setTransactionSuccessful() }
        } finally { db.endTransaction() }
    }

    fun snapshot(): Ledger = atomic(::readLedger)

    private fun readLedger(db: SQLiteDatabase): Ledger {
        val records = db.rawQuery("SELECT body FROM records ORDER BY rowid", null).use { cur ->
            buildList { while (cur.moveToNext()) add(decodeRecord(JSONObject(cur.getString(0)))) }
        }
        val entries = db.rawQuery("""
            SELECT body, EXISTS(SELECT 1 FROM receipts WHERE entry_id = entries.id)
            FROM entries ORDER BY day DESC, minute DESC, id
        """.trimIndent(), null).use { cur ->
            buildList { while (cur.moveToNext()) add(decodeEntry(JSONObject(cur.getString(0))).copy(receipt = cur.getInt(1) != 0)) }
        }
        return Ledger(records, entries)
    }

    fun save(record: Record, receivedOn: Long = today(), receivedMinute: Int = 0, image: ByteArray? = null) = atomic { db ->
        val old = readLedger(db)
        if (record.type == RecordType.LOAN && old.record(record.id) == null) {
            requireActiveAccount(old, record.account)
            val entry = Entry(kind = Kind.LOAN_DRAW, amount = record.amount, day = receivedOn, minute = receivedMinute,
                account = record.account, description = record.name, ref = record.id)
            putEntry(db, entry)
            if (image != null) putImage(db, entry.id, image)
        }
        if (record.type == RecordType.LOAN && old.record(record.id) != null) {
            val previous = old.record(record.id)!!
            require(record.amount == previous.amount && record.account == previous.account) { "اصل وام و حساب دریافت بعد از ثبت تغییر نمی‌کند." }
        }
        putRecord(db, record)
        validate(readLedger(db))
    }

    fun save(entry: Entry, image: ByteArray? = null, removeImage: Boolean = false, expectedSharedBalance: Long? = null) = atomic { db ->
        val old = readLedger(db)
        val previous = old.entries.find { it.id == entry.id }
        if (entry.account.isNotEmpty() && previous?.account != entry.account) requireActiveAccount(old, entry.account)
        if (expectedSharedBalance != null) {
            val current = old.sharedBalances(entry.day, entry.id)[entry.person] ?: 0
            require(current == expectedSharedBalance) { "ماندهٔ مشترک تغییر کرده است. ثبت را دوباره بررسی کنید." }
        }
        if (entry.kind == Kind.TRANSFER && previous?.target != entry.target) requireActiveAccount(old, entry.target)
        putEntry(db, entry)
        if (removeImage) db.delete("receipts", "entry_id = ?", arrayOf(entry.id))
        if (image != null) putImage(db, entry.id, image)
        validate(readLedger(db))
    }

    fun removeEntry(id: String) = atomic { db ->
        require(readLedger(db).entries.none { it.id == id && (it.kind == Kind.LOAN_DRAW || it.occurrence?.startsWith("cheque:") == true) }) {
            "تراکنش به ثبت وام یا وصول چک متصل است."
        }
        db.delete("entries", "id = ?", arrayOf(id))
        validate(readLedger(db))
    }

    fun removeRecord(id: String) = atomic { db ->
        val ledger = readLedger(db)
        val record = ledger.record(id) ?: return@atomic
        require(record.type != RecordType.ACCOUNT || record.amount == 0L) { "حساب دارای موجودی اولیه را آرشیو کنید." }
        if (record.type == RecordType.LOAN) {
            require(ledger.entries.none { it.ref == id && it.kind == Kind.LOAN_PAY }) { "ابتدا پرداخت‌های این وام را حذف کنید." }
            ledger.entries.filter { it.ref == id && it.kind == Kind.LOAN_DRAW }.forEach {
                db.delete("entries", "id = ?", arrayOf(it.id))
            }
        }
        db.delete("records", "id = ?", arrayOf(id))
        validate(readLedger(db))
    }

    fun saveCheque(record: Record, book: Boolean = true, image: ByteArray? = null) = atomic { db ->
        require(record.type == RecordType.CHEQUE)
        val ledger = readLedger(db)
        val existing = ledger.entries.find { it.occurrence == "cheque:${record.id}" }
        if (record.mode == "وصول‌شده" && existing == null && book) {
            requireActiveAccount(ledger, record.account)
            val entry = Entry(kind = if (record.extra == 1L) Kind.INCOME else Kind.EXPENSE,
                amount = record.amount, account = record.account, person = record.link, description = record.name,
                ref = record.id, occurrence = "cheque:${record.id}")
            putEntry(db, entry)
            if (image != null) putImage(db, entry.id, image)
        } else if (existing != null) {
            require(record.mode == "وصول‌شده" && record.amount == existing.amount && record.account == existing.account &&
                record.link == existing.person && record.extra == if (existing.kind == Kind.INCOME) 1L else 0L) {
                "اطلاعات مالی چک وصول‌شده ثبت شده است."
            }
        }
        putRecord(db, record.copy(quantity = if (record.mode == "وصول‌شده" && (book || existing != null)) 1 else 0))
        validate(readLedger(db))
    }

    fun receipt(id: String): ByteArray? = readableDatabase.rawQuery("SELECT image FROM receipts WHERE entry_id = ?", arrayOf(id))
        .use { if (it.moveToFirst()) it.getBlob(0) else null }

    fun saveReceipt(id: String, image: ByteArray?) = atomic { db ->
        if (image == null) db.delete("receipts", "entry_id = ?", arrayOf(id))
        else putImage(db, id, image)
    }

    fun postRules(until: Long): Int = atomic { db ->
        val ledger = readLedger(db)
        var posted = 0
        ledger.items(RecordType.RULE).filter { !it.inactive && ledger.record(it.account)?.inactive == false }.forEach { rule ->
            var date = rule.day
            var processed = 0
            while (date <= until && processed < 366) {
                val key = "${rule.id}:$date"
                if (markOccurrence(db, key)) {
                    putEntry(db, Entry(kind = Kind.valueOf(rule.mode), amount = rule.amount, day = date, minute = rule.extra.toInt(),
                        account = rule.account, category = rule.link, description = rule.name, note = rule.note, occurrence = key))
                    posted++
                }
                date = Frequency.valueOf(rule.detail).next(date, rule.quantity)
                processed++
            }
            if (date != rule.day) putRecord(db, rule.copy(day = date))
        }
        if (posted != 0) validate(readLedger(db))
        posted
    }

    fun archive() = atomic { db ->
        val estimatedBytes = db.rawQuery("""
            SELECT (SELECT coalesce(sum(length(CAST(body AS BLOB))), 0) + count(*) FROM entries)
              + (SELECT coalesce(sum(length(CAST(body AS BLOB))), 0) + count(*) FROM records)
              + (SELECT coalesce(sum(((length(image) + 2) / 3) * 4 + length(entry_id) + 8), 0) FROM receipts)
              + (SELECT coalesce(sum(length(occurrence) + 3), 0) FROM posted_rules)
        """.trimIndent(), null).use { cursor -> cursor.moveToFirst(); cursor.getLong(0) }
        require(estimatedBytes < BackupCodec.MAX_BYTES - 128) { "حجم پشتیبان از حد فعلی بیشتر است." }
        val ledger = readLedger(db)
        org.json.JSONArray().apply {
            put(2)
            put(org.json.JSONArray(ledger.records.map(::encodeRecord)))
            put(org.json.JSONArray(ledger.entries.map(::encodeEntry)))
            put(org.json.JSONArray().apply {
                db.rawQuery("SELECT entry_id, image FROM receipts", null).use { cur ->
                    while (cur.moveToNext()) put(org.json.JSONArray().put(cur.getString(0))
                        .put(android.util.Base64.encodeToString(cur.getBlob(1), android.util.Base64.NO_WRAP)))
                }
            })
            put(org.json.JSONArray().apply {
                db.rawQuery("SELECT occurrence FROM posted_rules ORDER BY occurrence", null).use { cur ->
                    while (cur.moveToNext()) put(cur.getString(0))
                }
            })
        }
    }

    fun restore(data: org.json.JSONArray) {
        require(data.getInt(0) in 1..2) { "نسخهٔ پشتیبان پشتیبانی نمی‌شود." }
        val recordData = data.getJSONArray(1)
        val entryData = data.getJSONArray(2)
        val imageData = data.getJSONArray(3)
        val records = List(recordData.length()) { decodeRecord(recordData.getJSONObject(it)) }
        val entries = List(entryData.length()) { decodeEntry(entryData.getJSONObject(it)) }
        val occurrences = data.optJSONArray(4)
        require(entries.map(Entry::id).toSet().size == entries.size && records.map(Record::id).toSet().size == records.size)
        validate(Ledger(records, entries))
        atomic { db ->
            db.delete("entries", null, null)
            db.delete("records", null, null)
            db.delete("posted_rules", null, null)
            records.forEach { putRecord(db, it) }
            entries.forEach { putEntry(db, it) }
            entries.mapNotNull(Entry::occurrence).filterNot { it.startsWith("cheque:") }.forEach { markOccurrence(db, it) }
            if (occurrences != null) repeat(occurrences.length()) { markOccurrence(db, occurrences.getString(it)) }
            repeat(imageData.length()) { index ->
                val row = imageData.getJSONArray(index)
                val image = android.util.Base64.decode(row.getString(1), android.util.Base64.NO_WRAP)
                require(image.size in 1..MAX_RECEIPT)
                putImage(db, row.getString(0), image)
            }
        }
    }

    private fun markOccurrence(db: SQLiteDatabase, key: String) =
        db.insertWithOnConflict("posted_rules", null, ContentValues().apply { put("occurrence", key) },
            SQLiteDatabase.CONFLICT_IGNORE) != -1L

    private fun putRecord(db: SQLiteDatabase, r: Record) {
        val values = ContentValues().apply {
            put("body", encodeRecord(r).toString())
            put("type", r.type.name)
        }
        if (db.update("records", values, "id = ?", arrayOf(r.id)) == 0) {
            values.put("id", r.id)
            db.insertOrThrow("records", null, values)
        }
    }
    private fun putEntry(db: SQLiteDatabase, e: Entry) {
        val values = ContentValues().apply {
            put("day", e.day)
            put("minute", e.minute)
            put("occurrence", e.occurrence)
            put("body", encodeEntry(e).toString())
        }
        if (db.update("entries", values, "id = ?", arrayOf(e.id)) == 0) {
            values.put("id", e.id)
            db.insertOrThrow("entries", null, values)
        }
    }
    private fun putImage(db: SQLiteDatabase, id: String, image: ByteArray) {
        require(image.size in 1..MAX_RECEIPT) { "اندازه تصویر مجاز نیست." }
        db.insertWithOnConflict("receipts", null, ContentValues().apply {
            put("entry_id", id)
            put("image", image)
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
    }

    companion object { const val MAX_RECEIPT = 600_000 }
}

private fun encodeRecord(r: Record) = JSONObject().apply {
    put("type", r.type.name); put("id", r.id); put("name", r.name); put("detail", r.detail); put("note", r.note)
    put("link", r.link); put("account", r.account); put("mode", r.mode); put("amount", r.amount); put("extra", r.extra)
    put("day", r.day); put("quantity", r.quantity); put("color", r.color); put("icon", r.icon); put("inactive", r.inactive)
    if (r.cardNumber.isNotEmpty()) put("cardNumber", r.cardNumber)
    if (r.iban.isNotEmpty()) put("iban", r.iban)
}
private fun decodeRecord(j: JSONObject) = Record(RecordType.valueOf(j.getString("type")), j.getString("id"), j.getString("name"),
    j.getString("detail"), j.getString("note"), j.getString("link"), j.getString("account"), j.getString("mode"),
    j.getLong("amount"), j.getLong("extra"), j.getLong("day"), j.getInt("quantity"), j.getInt("color"),
    j.getString("icon"), j.getBoolean("inactive"), cardNumber = j.optString("cardNumber"), iban = j.optString("iban"))
private fun encodeEntry(e: Entry) = JSONObject().apply {
    put("id", e.id); put("kind", e.kind.name); put("amount", e.amount); put("day", e.day); put("minute", e.minute)
    put("account", e.account); put("target", e.target); put("person", e.person); put("category", e.category)
    put("description", e.description); put("note", e.note); put("tags", e.tags); put("due", e.due ?: JSONObject.NULL)
    put("ref", e.ref); put("slot", e.slot); put("charge", e.charge); put("occurrence", e.occurrence ?: JSONObject.NULL)
    if (e.skipAccount) put("skipAccount", true)
    e.shared?.let { shared ->
        put("shared", JSONObject().apply {
            put("payer", shared.payer)
            put("shares", org.json.JSONArray().apply {
                shared.shares.forEach { (person, amount) -> put(org.json.JSONArray().put(person).put(amount)) }
            })
        })
    }
}
private fun decodeShared(j: JSONObject): SharedExpense {
    val rows = j.getJSONArray("shares")
    val shares = buildMap {
        repeat(rows.length()) { index ->
            val row = rows.getJSONArray(index)
            require(put(row.getString(0), row.getLong(1)) == null) { "شخص تکراری در صورتحساب." }
        }
    }
    return SharedExpense(j.getString("payer"), shares)
}
private fun decodeEntry(j: JSONObject) = Entry(j.getString("id"), Kind.valueOf(j.getString("kind")), j.getLong("amount"),
    j.getLong("day"), j.getInt("minute"), j.getString("account"), j.getString("target"), j.getString("person"),
    j.getString("category"), j.getString("description"), j.getString("note"), j.getString("tags"),
    if (j.isNull("due")) null else j.getLong("due"), j.getString("ref"), j.getInt("slot"), j.getLong("charge"),
    if (j.isNull("occurrence")) null else j.getString("occurrence"), shared = j.optJSONObject("shared")?.let(::decodeShared),
    skipAccount = j.optBoolean("skipAccount"))
