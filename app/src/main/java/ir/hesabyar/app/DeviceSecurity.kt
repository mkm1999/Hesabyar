package ir.hesabyar.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object BackupCodec {
    private val plainHeader = "HYBK1P\n".toByteArray(Charsets.US_ASCII)
    private val cipherHeader = "HYBK1E\n".toByteArray(Charsets.US_ASCII)
    private const val SALT = 16
    private const val NONCE = 12
    private const val ITERATIONS = 600_000
    const val MAX_BYTES = 28_000_000

    fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

    fun passwordKey(password: String, salt: ByteArray): ByteArray {
        val secret = password.toCharArray()
        val spec = PBEKeySpec(secret, salt, ITERATIONS, 256)
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { secret.fill('\u0000'); spec.clearPassword() }
    }

    private fun cipher(mode: Int, password: String, salt: ByteArray, nonce: ByteArray): Cipher {
        val key = passwordKey(password, salt)
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                updateAAD(cipherHeader)
            }
        } finally { key.fill(0) }
    }

    fun encode(json: String, password: String): ByteArray {
        val data = json.toByteArray(Charsets.UTF_8)
        require(data.size <= MAX_BYTES - 64) { "حجم پشتیبان از حد فعلی بیشتر است." }
        if (password.isEmpty()) return plainHeader + data
        val salt = random(SALT)
        val nonce = random(NONCE)
        return cipherHeader + salt + nonce + cipher(Cipher.ENCRYPT_MODE, password, salt, nonce).doFinal(data)
    }

    fun encrypted(data: ByteArray) = data.size >= cipherHeader.size && data.copyOfRange(0, cipherHeader.size).contentEquals(cipherHeader)

    fun decode(data: ByteArray, password: String): JSONArray {
        require(data.size in (plainHeader.size + 1)..MAX_BYTES) { "اندازهٔ پشتیبان معتبر نیست." }
        val raw = if (encrypted(data)) {
            val s = cipherHeader.size
            val n = s + SALT
            val start = n + NONCE
            require(data.size > start + 16) { "فایل پشتیبان آسیب دیده است." }
            try {
                cipher(Cipher.DECRYPT_MODE, password, data.copyOfRange(s, n), data.copyOfRange(n, start))
                    .doFinal(data, start, data.size - start)
            } catch (_: javax.crypto.AEADBadTagException) {
                throw IllegalArgumentException("رمز نادرست است یا فایل تغییر کرده است.")
            }
        } else {
            require(data.copyOfRange(0, plainHeader.size).contentEquals(plainHeader)) { "فایل پشتیبان حساب‌یار معتبر نیست." }
            data.copyOfRange(plainHeader.size, data.size)
        }
        return try { JSONArray(raw.toString(Charsets.UTF_8)) }
        catch (_: org.json.JSONException) { throw IllegalArgumentException("ساختار فایل پشتیبان معتبر نیست.") }
    }
}

internal fun readBounded(stream: InputStream, limit: Int): ByteArray = stream.use {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(16_384)
    while (true) {
        val read = it.read(buffer)
        if (read < 0) break
        require(result.size() <= limit - read) { "حجم فایل از حد مجاز بیشتر است." }
        result.write(buffer, 0, read)
    }
    result.toByteArray()
}

internal fun readReceipt(context: Context, uri: Uri): ByteArray {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        val largest = maxOf(info.size.width, info.size.height)
        val sample = ((largest.toLong() + 1279) / 1280).coerceAtLeast(1).toInt()
        decoder.setTargetSampleSize(sample)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    try {
        for (quality in listOf(88, 72, 55, 35, 18)) {
            val bytes = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
            if (bytes.size() <= Store.MAX_RECEIPT) return bytes.toByteArray()
        }
        throw IllegalArgumentException("تصویر رسید بسیار بزرگ است.")
    } finally { bitmap.recycle() }
}

internal fun MainActivity.openFile(create: Boolean, mime: String, name: String = "", callback: (Uri) -> Unit) {
    openPicker(Intent(if (create) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
        type = mime
        addCategory(Intent.CATEGORY_OPENABLE)
        if (create) putExtra(Intent.EXTRA_TITLE, name)
    }, callback)
}

internal fun MainActivity.openPicker(intent: Intent, callback: (Uri) -> Unit) {
    pendingFile = callback
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, 12)
    } catch (error: android.content.ActivityNotFoundException) {
        pendingFile = null
        throw error
    }
}

internal fun MainActivity.settings() {
    title(body, "ظاهر و نمایش")
    card {
        line(this, "تم برنامه", listOf("هماهنگ با سیستم", "روشن", "تاریک")[prefs.getInt("theme", 0)]) {
            modal("تم برنامه").setItems(arrayOf("هماهنگ با سیستم", "روشن", "تاریک")) { _, which ->
                prefs.edit().putInt("theme", which).apply(); recreate()
            }.showRtl()
        }
        line(this, "رنگ تم", ui.theme.title) {
            modal("رنگ تم").setSingleChoiceItems(ColorTheme.entries.map(ColorTheme::title).toTypedArray(), ui.theme.ordinal) { dialog, which ->
                prefs.edit().putString("color_theme", ColorTheme.entries[which].name).apply()
                dialog.dismiss()
                render()
            }.showRtl()
        }
        line(this, "واحد پول", currency()) {
            modal("واحد نمایش پول").setItems(arrayOf("تومان", "ریال")) { _, which ->
                prefs.edit().putBoolean("rial", which == 1).apply(); render()
            }.showRtl()
        }
        line(this, "رقم‌ها", if (prefs.getBoolean("latin", false)) "انگلیسی" else "فارسی") {
            prefs.edit().putBoolean("latin", !prefs.getBoolean("latin", false)).apply(); render()
        }
        line(this, "مبالغ", if (hidden) "مخفی" else "نمایان") {
            hidden = !hidden; prefs.edit().putBoolean("hide", hidden).apply(); render()
        }
    }
    assistantSettings()
    title(body, "امنیت و داده‌ها")
    card {
        line(this, "قفل با رمز", if (prefs.contains("pass_hash")) "فعال" else "غیرفعال") { passwordSettings() }
        line(this, "بازکردن بیومتریک", if (prefs.getBoolean("biometric", false)) "فعال" else "غیرفعال") {
            if (prefs.getBoolean("biometric", false)) { prefs.edit().putBoolean("biometric", false).apply(); render() }
            else if (!prefs.contains("pass_hash")) toast("ابتدا رمز برنامه را برای بازیابی دسترسی تنظیم کنید.")
            else promptBiometric { prefs.edit().putBoolean("biometric", true).apply(); render() }
        }
        line(this, "ایجاد پشتیبان محلی", "فایل با رمز یا ساده") { backupForm() }
        line(this, "بازیابی پشتیبان", "جایگزینی دفتر و تصاویر رسید") { restoreForm() }
        line(this, "یادآوری‌های آفلاین", if (prefs.getBoolean("reminders", false)) "فعال" else "غیرفعال") {
            val enabled = !prefs.getBoolean("reminders", false)
            prefs.edit().putBoolean("reminders", enabled).apply()
            if (enabled) requestNotifications()
            ReminderService.schedule(this@settings)
            render()
        }
        line(this, "ورود پیامک بانکی", "چسباندن یا اشتراک‌گذاری متن پیامک") { importMessage() }
        line(this, "حریم خصوصی", "محل نگهداری و حذف داده‌ها") {
            modal("سیاست حریم خصوصی حساب‌یار")
                .setMessage("""حساب‌یار اطلاعات مالی، اشخاص، یادداشت‌ها و تصاویر رسید را برای کارکرد دفتر مالی در فضای خصوصی همین دستگاه نگه می‌دارد. برنامه داده‌ها را به توسعه‌دهنده یا سرویس تحلیل ارسال نمی‌کند. متن پیامک فقط زمانی خوانده می‌شود که آن را در برنامه وارد یا با برنامه به اشتراک بگذارید.

                    خروجی و پشتیبان فقط به مقصدی نوشته می‌شوند که در فایل‌گزین دستگاه انتخاب می‌کنید. اگر مقصد را یک سرویس ابری انتخاب کنید، فایل تحت شرایط همان سرویس نگهداری می‌شود. برای فایل پشتیبان می‌توانید رمز تعیین کنید. احراز هویت بیومتریک را اندروید انجام می‌دهد.

                    داده‌ها تا زمان حذف رکورد یا پاک کردن فضای ذخیرهٔ برنامه روی دستگاه باقی می‌مانند. پاک کردن داده‌های برنامه یا حذف برنامه، فایل‌های خروجی و پشتیبان را از محل انتخابی شما حذف نمی‌کند. اطلاعات تماس توسعه‌دهنده در صفحهٔ انتشار برنامه درج می‌شود.""".trimIndent())
                .setPositiveButton("بستن", null).showRtl()
        }
    }
}
private fun MainActivity.passwordSettings() {
    val secured = prefs.contains("pass_hash")
    if (secured) {
        modal("قفل برنامه").setItems(arrayOf("تغییر رمز", "خاموش کردن قفل")) { _, index ->
            passwordForm(index == 1)
        }.showRtl()
    } else passwordForm(false)
}
private val passwordInput = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
private fun MainActivity.passwordForm(remove: Boolean) {
    val form = Form(this)
    val existing = if (prefs.contains("pass_hash")) form.field("رمز فعلی", type = passwordInput) else null
    val next = if (!remove) form.field("رمز جدید، حداقل ۶ نویسه", type = passwordInput) else null
    val confirmation = if (!remove) form.field("تکرار رمز", type = passwordInput) else null
    form.show(if (remove) "خاموش کردن قفل" else "تنظیم رمز") {
        val current = existing?.text?.toString()
        val secret = next?.text?.toString().orEmpty()
        if (!remove) require(secret.length in 6..128 && secret == confirmation?.text?.toString()) { "رمزها باید یکسان و ۶ تا ۱۲۸ نویسه باشند." }
        val button = form.dialog!!.getButton(AlertDialog.BUTTON_POSITIVE)
        button.isEnabled = false
        background({
            val valid = current == null || verifyPassword(current)
            val salt = if (valid && !remove) BackupCodec.random(16) else null
            val key = salt?.let { BackupCodec.passwordKey(secret, it) }
            Triple(valid, salt, key)
        }) { (valid, salt, key) ->
            button.isEnabled = true
            if (!valid) toast("رمز فعلی نادرست است.")
            else {
                val edit = prefs.edit()
                if (remove) edit.remove("pass_salt").remove("pass_hash").remove("lock_until")
                    .remove("failures").putBoolean("biometric", false)
                else edit.putString("pass_salt", Base64.encodeToString(salt!!, Base64.NO_WRAP))
                    .putString("pass_hash", Base64.encodeToString(key!!, Base64.NO_WRAP))
                edit.apply()
                key?.fill(0)
                form.dialog?.dismiss(); render()
            }
        }
        false
    }
}
private fun MainActivity.verifyPassword(value: String): Boolean {
    if (value.length > 128) return false
    val salt = Base64.decode(prefs.getString("pass_salt", "").orEmpty(), Base64.NO_WRAP)
    val expected = Base64.decode(prefs.getString("pass_hash", "").orEmpty(), Base64.NO_WRAP)
    val actual = BackupCodec.passwordKey(value, salt)
    return try { MessageDigest.isEqual(actual, expected) } finally { actual.fill(0); expected.fill(0) }
}
internal fun MainActivity.showLock() {
    ui = palette()
    val root = column().apply { setBackgroundColor(ui.background); gravity = Gravity.CENTER }
    applyInsets(root)
    val panel = column().apply { pad(this, 24, 16); gravity = Gravity.CENTER }
    panel.addView(Glyph(this, Symbol.LOCK, ui.accent), LinearLayout.LayoutParams(dp(42), dp(42)))
    space(panel)
    panel.addView(text("حساب‌یار قفل است", 24, ui.ink, true))
    space(panel)
    val fields = Form(this)
    val pass = fields.field("رمز برنامه", type = passwordInput)
    panel.addView(fields.layout, LinearLayout.LayoutParams(-1, -2))
    fun unlock() {
        cancelBiometricPrompt()
        prefs.edit().remove("failures").remove("lock_until").apply()
        unlocked = true
        refreshAsync()
    }
    val button = action("باز کردن", true) {}
    button.setOnClickListener {
        if (System.currentTimeMillis() < prefs.getLong("lock_until", 0)) { toast("کمی صبر کنید و دوباره تلاش کنید."); return@setOnClickListener }
        button.isEnabled = false
        val entered = pass.text.toString()
        background({ verifyPassword(entered) }) { valid ->
            button.isEnabled = true
            if (valid) unlock() else {
                val failures = prefs.getInt("failures", 0) + 1
                val delay = if (failures < 5) 0L else (5_000L shl (failures - 5).coerceAtMost(7))
                prefs.edit().putInt("failures", failures).putLong("lock_until", System.currentTimeMillis() + delay).apply()
                toast("رمز نادرست است.")
            }
        }
    }
    panel.addView(button, LinearLayout.LayoutParams(-1, -2))
    val biometric = prefs.getBoolean("biometric", false)
    fun openBiometric() = promptBiometric(usePassword = { pass.requestFocus() }, unlock = ::unlock)
    if (biometric) {
        space(panel)
        panel.addView(action("بازکردن بیومتریک", click = ::openBiometric), LinearLayout.LayoutParams(-1, -2))
    }
    root.addView(panel, LinearLayout.LayoutParams(-1, -2))
    setContentView(root)
    if (biometric) offerAutomaticBiometric(::openBiometric)
}
internal fun MainActivity.cancelBiometricPrompt() {
    val request = biometricRequest
    biometricRequest = null
    request?.cancel()
}

internal fun MainActivity.promptBiometric(usePassword: (() -> Unit)? = null, unlock: () -> Unit) {
    if (biometricRequest != null || isDestroyed || isFinishing) return
    if (Build.VERSION.SDK_INT >= 30 && getSystemService(BiometricManager::class.java)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
        toast("ابتدا اثر انگشت یا بیومتریک امن را در تنظیمات دستگاه ثبت کنید."); return
    }
    val request = CancellationSignal()
    fun finishRequest(): Boolean {
        if (biometricRequest !== request) return false
        biometricRequest = null
        return !isDestroyed && !isFinishing
    }
    val builder = BiometricPrompt.Builder(this).setTitle("بازکردن حساب‌یار")
        .setNegativeButton(if (usePassword == null) "انصراف" else "ورود با رمز", mainExecutor) { _, _ ->
            if (finishRequest()) usePassword?.invoke()
        }
    if (Build.VERSION.SDK_INT >= 30) builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    biometricRequest = request
    builder.build().authenticate(request, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
            if (finishRequest()) unlock()
        }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
            if (!finishRequest()) return
            if (errorCode !in setOf(5, 10, 13)) toast(errString?.toString() ?: "بیومتریک در دسترس نیست.")
        }
    })
}
private fun MainActivity.backupForm() {
    val form = Form(this)
    val pass = form.field("رمز پشتیبان (اختیاری)", type = passwordInput)
    fun create(password: String) {
        openFile(true, "application/octet-stream", "HesabYar-${PersianDate.format(today()).replace('/', '-')}.hyb") { uri ->
            background({
                val bytes = BackupCodec.encode(store.archive().toString(), password)
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
            }) { toast("پشتیبان ذخیره شد.") }
        }
    }
    form.show("پشتیبان محلی", "انتخاب فایل") {
        val key = pass.text.toString()
        require(key.isEmpty() || key.length in 8..128) { "رمز پشتیبان باید ۸ تا ۱۲۸ نویسه باشد." }
        if (key.isEmpty()) confirm("پشتیبان ساده", "فایل بدون رمز حاوی داده‌های مالی و تصاویر رسید است.", "ادامه") { create("") }
        else create(key)
        true
    }
}
private fun MainActivity.restoreForm() {
    confirm("بازیابی پشتیبان", "داده‌های مالی و تصاویر رسید فعلی با محتوای فایل جایگزین می‌شوند.", "انتخاب فایل") {
        openFile(false, "*/*") { uri ->
            background({ readBounded(requireNotNull(contentResolver.openInputStream(uri)), BackupCodec.MAX_BYTES) }) { bytes ->
                fun restore(password: String, form: Form? = null) {
                    val button = form?.dialog?.getButton(AlertDialog.BUTTON_POSITIVE)
                    button?.isEnabled = false
                    background({
                        runCatching { store.restore(BackupCodec.decode(bytes, password)); store.snapshot() }
                    }) { result ->
                        button?.isEnabled = true
                        result.onSuccess {
                            ledger = it
                            form?.dialog?.dismiss()
                            render()
                            ReminderService.schedule(this)
                            toast("پشتیبان بازیابی شد.")
                        }.onFailure(::showError)
                    }
                }
                if (BackupCodec.encrypted(bytes)) {
                    val form = Form(this)
                    val pass = form.field("رمز پشتیبان", type = passwordInput)
                    form.show("فایل رمزنگاری‌شده", "بازیابی") { restore(pass.text.toString(), form); false }
                } else restore("")
            }
        }
    }
}
