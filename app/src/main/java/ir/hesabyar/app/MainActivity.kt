package ir.hesabyar.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.Executors

open class MainActivity : Activity() {
    internal lateinit var store: Store
    internal lateinit var ledger: Ledger
    internal lateinit var prefs: android.content.SharedPreferences
    internal lateinit var ui: Palette
    internal lateinit var body: LinearLayout
    internal var page = "خانه"
    internal var filter = EntryFilter()
    internal var reportFilter = EntryFilter()
    internal var reportPeriod = 0
    internal var reportType = 0
    internal var budgetMonth = PersianDate.month(today())
    internal var transactionLimit = 100
    internal var hidden = false
    internal var unlocked = false
    private var relockOnResume = false
    private var automaticBiometric: (() -> Unit)? = null
    private var automaticBiometricAttempted = false
    internal var biometricRequest: android.os.CancellationSignal? = null
    internal var pendingReceipt: ((ByteArray) -> Unit)? = null
    internal var pendingFile: ((android.net.Uri) -> Unit)? = null
    internal var pendingMessage: String? = null
    internal var displayedDetail: RecordType? = null
    internal val openModals = linkedSetOf<AlertDialog>()
    internal var assistantDialog: AlertDialog? = null
    internal var assistantModelBusy = false
    internal var pendingAssistantMic: ((Boolean) -> Unit)? = null
    internal var stopAssistantCapture: (() -> Unit)? = null
    private var widgetPending = false
    private var widgetRequest: String? = null
    internal val assistantFromWidget get() = this is AssistantWidgetActivity
    private var personId = ""
    private var personBackPage = "اشخاص"
    private var personBackSection: RecordType? = null
    internal val io = Executors.newSingleThreadExecutor()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        prefs = getSharedPreferences("private_settings", MODE_PRIVATE)
        widgetPending = assistantFromWidget
        if (assistantFromWidget) {
            widgetRequest = (lastNonConfigurationInstance as? String) ?: AssistantWidget.takeRequest(intent)
        }
        hidden = prefs.getBoolean("hide", false)
        page = state?.getString("page") ?: "خانه"
        displayedDetail = state?.getString("section")?.let(RecordType::valueOf)
        personId = state?.getString("person").orEmpty()
        personBackPage = state?.getString("person_back_page") ?: "اشخاص"
        personBackSection = state?.getString("person_back_section")?.let(RecordType::valueOf)
        store = Store(this)
        ledger = Ledger(emptyList(), emptyList())
        unlocked = !prefs.contains("pass_hash") && !prefs.getBoolean("biometric", false)
        if (intent.action == Intent.ACTION_SEND) pendingMessage = intent.getStringExtra(Intent.EXTRA_TEXT)?.take(20_000)
        ui = palette()
        if (unlocked) {
            setContentView(text("در حال باز کردن دفتر مالی…", 16, ui.muted).apply { gravity = Gravity.CENTER })
            refreshAsync()
        } else showLock()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (!goBackInApp()) finishAfterTransition()
            }
        }
        ReminderService.schedule(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("page", page)
        outState.putString("section", displayedDetail?.name)
        outState.putString("person", personId)
        outState.putString("person_back_page", personBackPage)
        outState.putString("person_back_section", personBackSection?.name)
        super.onSaveInstanceState(outState)
    }

    override fun onRetainNonConfigurationInstance(): Any? = widgetRequest
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND) {
            val message = intent.getStringExtra(Intent.EXTRA_TEXT)?.take(20_000) ?: return
            if (unlocked) importMessage(message) else pendingMessage = message
        } else if (unlocked) refreshAsync()
    }
    override fun onStop() {
        super.onStop()
        if (pendingAssistantMic == null) assistantDialog?.dismiss()
        stopAssistantCapture?.invoke()
        automaticBiometric = null
        cancelBiometricPrompt()
        if (pendingFile == null && pendingReceipt == null && (prefs.contains("pass_hash") || prefs.getBoolean("biometric", false))) {
            unlocked = false
            relockOnResume = true
        }
    }
    override fun onResume() {
        super.onResume()
        if (relockOnResume) {
            relockOnResume = false
            recreate()
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) startAutomaticBiometric()
    }

    internal fun offerAutomaticBiometric(openPrompt: () -> Unit) {
        if (automaticBiometricAttempted) return
        automaticBiometric = openPrompt
        window.decorView.post(::startAutomaticBiometric)
    }

    private fun startAutomaticBiometric() {
        if (unlocked || isFinishing || isDestroyed || !hasWindowFocus()) return
        val openPrompt = automaticBiometric ?: return
        automaticBiometric = null
        automaticBiometricAttempted = true
        openPrompt()
    }

    override fun onDestroy() {
        cancelBiometricPrompt()
        openModals.toList().asReversed().forEach { it.dismiss() }
        io.execute { store.close() }
        io.shutdown()
        super.onDestroy()
    }

    @Deprecated("API callback for microphone permission")
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 13) {
            val callback = pendingAssistantMic
            pendingAssistantMic = null
            callback?.invoke(results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        }
    }
    @Deprecated("API callback for native document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        when (requestCode) {
            11 -> {
                val callback = pendingReceipt
                pendingReceipt = null
                if (resultCode == RESULT_OK && uri != null && callback != null) {
                    background({ readReceipt(this, uri) }, callback)
                }
            }
            12 -> {
                val callback = pendingFile
                pendingFile = null
                if (resultCode == RESULT_OK && uri != null) callback?.invoke(uri)
            }
        }
    }

    @SuppressLint("GestureBackNavigation") // The platform dispatcher handles API 33 and later.
    @Deprecated("Back dispatch for Android 12 and older")
    override fun onBackPressed() {
        if (!goBackInApp()) super.onBackPressed()
    }
    private fun goBackInApp(): Boolean {
        if (!unlocked || page == "خانه") return false
        if (page == "اشخاص" && personId.isNotEmpty()) {
            personId = ""
            page = personBackPage
            displayedDetail = personBackSection
            render()
            return true
        }
        go(if (displayedDetail != null || page == "تنظیمات") "بیشتر" else "خانه")
        return true
    }

    internal fun go(name: String) {
        page = name
        displayedDetail = null
        personId = ""
        render()
    }
    internal fun open(type: RecordType) {
        if (type == RecordType.PERSON) { go("اشخاص"); return }
        personId = ""
        displayedDetail = type
        page = sectionTitle(type)
        render()
    }
    internal fun showPerson(id: String) {
        if (ledger.record(id)?.type != RecordType.PERSON) return
        openModals.toList().asReversed().forEach { it.dismiss() }
        if (page != "اشخاص" || personId.isEmpty()) {
            personBackPage = page
            personBackSection = displayedDetail
        }
        personId = id
        page = "اشخاص"
        displayedDetail = null
        render()
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        dismissKeyboardOutside(window, currentFocus, event)
        return super.dispatchTouchEvent(event)
    }
    internal fun refreshAsync() {
        background({
            val posted = store.postRules(today())
            if (posted > 0) ReminderService.schedule(this)
            store.snapshot()
        }) {
            ledger = it
            if (unlocked) {
                render()
                pendingMessage?.let { message -> pendingMessage = null; importMessage(message) }
                if (widgetPending) {
                    widgetPending = false
                    val request = widgetRequest
                    widgetRequest = null
                    if (assistantEnabled()) showAssistant(widgetRequest = request) else go("تنظیمات")
                }
            }
        }
    }
    internal fun <T> background(work: () -> T, done: (T) -> Unit) {
        io.execute {
            val result = runCatching { work() }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) result.onSuccess(done).onFailure { showError(it) }
            }
        }
    }
    internal fun runChange(onSuccess: () -> Unit = {}, form: Form? = null, action: () -> Unit) {
        val button = form?.dialog?.getButton(AlertDialog.BUTTON_POSITIVE)
        button?.isEnabled = false
        background({
            runCatching {
                action()
                store.snapshot()
            }
        }) { result ->
            button?.isEnabled = true
            result.onSuccess {
                ledger = it
                form?.dialog?.dismiss()
                onSuccess()
                render()
                ReminderService.schedule(this)
            }.onFailure(::showError)
        }
    }
    internal fun showError(error: Throwable) {
        val message = if (error is IllegalArgumentException || error is IllegalStateException) error.message
            else "عملیات انجام نشد. دوباره تلاش کنید."
        toast(message ?: "مقادیر واردشده را بررسی کنید.")
        android.util.Log.w("HesabYar", error.javaClass.simpleName)
    }
    internal fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    internal fun number(value: String): String = if (prefs.getBoolean("latin", false)) value.asciiDigits() else
        value.asciiDigits().map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
    internal val rial get() = prefs.getBoolean("rial", false)
    internal fun currency() = if (rial) "ریال" else "تومان"
    internal fun amount(value: Long): String {
        if (hidden) return "••••"
        val output = if (rial) value.toBigDecimal() else java.math.BigDecimal.valueOf(value, 1).stripTrailingZeros()
        return number(NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 1 }.format(output))
    }
    internal fun money(value: Long) = if (hidden) amount(value) else "${amount(value)} ${currency()}"
    internal fun inputAmount(value: Long) = if (value == 0L) "" else
        number((if (rial) value.toBigDecimal() else java.math.BigDecimal.valueOf(value, 1).stripTrailingZeros()).toPlainString())
    internal fun parseMoney(input: String, allowNegative: Boolean = false): Long {
        val normalized = input.asciiDigits().trim().replace(",", "").replace("٬", "").replace("٫", ".")
        val n = normalized.toBigDecimalOrNull()
        require(n != null && normalized.length <= 24) { "مبلغ معتبر وارد کنید." }
        val value = try { (if (rial) n else n.movePointRight(1)).longValueExact() }
        catch (_: ArithmeticException) { throw IllegalArgumentException("مبلغ با واحد انتخاب‌شده سازگار نیست.") }
        require(value in (if (allowNegative) -MONEY_LIMIT else 0L)..MONEY_LIMIT) { "مبلغ خارج از محدوده است." }
        return value
    }
    internal fun date(day: Long) = number(PersianDate.format(day))
    internal fun month(day: Long) = number(PersianDate.title(day))
    internal fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 20)
        }
    }

    internal fun render() {
        if (!unlocked) { showLock(); return }
        ui = palette()
        val root = column().apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(ui.background)
        }
        applyInsets(root)
        val person = if (page == "اشخاص") ledger.record(personId) else null
        val primary = person == null && page in listOf("خانه", "تراکنش‌ها", "حساب‌ها", "اشخاص", "گزارش‌ها", "بیشتر")
        val header = row().apply { setPadding(dp(20), dp(10), dp(20), dp(6)); gravity = Gravity.CENTER_VERTICAL }
        if (!primary) {
            val back = iconButton(Symbol.BACK, "بازگشت") { goBackInApp() }
            val position = back.layoutParams as LinearLayout.LayoutParams
            position.marginEnd = position.marginStart
            position.marginStart = 0
            header.addView(back, position)
        }
        val heading = column()
        heading.addView(text(person?.name ?: if (page == "خانه") "حساب‌یار" else page, 25, ui.ink, true))
        if (page == "خانه") heading.addView(text(month(today()), 13, ui.muted))
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        if (primary) {
            if (page == "خانه" && assistantEnabled()) {
                header.addView(iconButton(Symbol.ASSISTANT, "دستیار آفلاین") { showAssistant() })
            }
            if (page == "خانه") header.addView(iconButton(if (hidden) Symbol.EYE_OFF else Symbol.EYE, "تغییر نمایش مبالغ") {
                hidden = !hidden
                prefs.edit().putBoolean("hide", hidden).apply()
                render()
            })
            header.addView(iconButton(Symbol.SEARCH, "جستجوی سراسری") { globalSearch() })
        }
        root.addView(header)
        if (assistantFromWidget && page == "خانه") {
            root.addView(action("باز کردن دستیار آفلاین") { showAssistant() })
            setContentView(root)
            return
        }
        val scroller = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; isVerticalScrollBarEnabled = false }
        body = column().apply { setPadding(dp(20), dp(12), dp(20), dp(24)) }
        scroller.addView(body)
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        when (page) {
            "خانه" -> dashboard()
            "تراکنش‌ها" -> transactions()
            "حساب‌ها" -> accounts()
            "اشخاص" -> if (person == null) section(RecordType.PERSON) else personPage(person)
            "گزارش‌ها" -> reports()
            "بیشتر" -> more()
            "تنظیمات" -> settings()
            else -> displayedDetail?.let { section(it) }
        }
        root.addView(navigation())
        setContentView(root)
    }
    internal fun palette(): Palette {
        val night = when (prefs.getInt("theme", 0)) {
            1 -> false
            2 -> true
            else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
        setTheme(if (night) android.R.style.Theme_Material_NoActionBar else R.style.AppTheme)
        val color = ColorTheme.entries.firstOrNull { it.name == prefs.getString("color_theme", null) } ?: ColorTheme.BLUE
        theme.applyStyle(when (color) {
            ColorTheme.BLUE -> if (night) R.style.AccentBlueDark else R.style.AccentBlue
            ColorTheme.GREEN -> if (night) R.style.AccentGreenDark else R.style.AccentGreen
            ColorTheme.ORANGE -> if (night) R.style.AccentOrangeDark else R.style.AccentOrange
        }, true)
        return Palette(night, color)
    }
    internal fun applyInsets(root: View) {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.decorView.systemUiVisibility = if (ui.night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val area = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(area.left, area.top, area.right, area.bottom)
            } else view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
    }
}
