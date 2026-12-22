package ir.hesabyar.app

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

internal enum class ColorTheme(val title: String) {
    BLUE("آبی"), GREEN("سبز"), ORANGE("نارنجی")
}
internal class Palette(val night: Boolean, val theme: ColorTheme) {
    private fun c(light: String, dark: String) = Color.parseColor(if (night) dark else light)
    private fun themed(blue: Int, green: Int, orange: Int) = when (theme) {
        ColorTheme.BLUE -> blue
        ColorTheme.GREEN -> green
        ColorTheme.ORANGE -> orange
    }
    val background = themed(c("#F0F4FA", "#101925"), c("#F0F5F2", "#101A17"), c("#F8F3EE", "#201712"))
    val surface = themed(c("#FFFFFF", "#192737"), c("#FFFFFF", "#1A2923"), c("#FFFFFF", "#2D2119"))
    val soft = themed(c("#E8F0FC", "#243A54"), c("#E9F3EC", "#243D32"), c("#F6EBE1", "#422C20"))
    val ink = themed(c("#172B47", "#EDF4FF"), c("#172E26", "#ECF5EE"), c("#39251A", "#FBEEE4"))
    val muted = themed(c("#49617D", "#ADC5E0"), c("#49645A", "#AEC8BA"), c("#715749", "#D4B9A6"))
    val line = themed(c("#D6E0ED", "#354B63"), c("#D8E6DE", "#344940"), c("#E7D6C8", "#533C2E"))
    val accent = themed(c("#245BB1", "#AECFFF"), c("#076B55", "#A9E9C0"), c("#984411", "#FFB881"))
    val onAccent = themed(c("#FFFFFF", "#152E50"), c("#FFFFFF", "#112D21"), c("#FFFFFF", "#3C2010"))
    val negative = c("#AA4339", "#FFACA2")
    val hero = themed(c("#17385F", "#17385F"), c("#103A30", "#103A30"), c("#673416", "#673416"))
    val heroSub = themed(c("#CEE2FA", "#CEE2FA"), c("#B4D3C9", "#B4D3C9"), c("#F7DAC3", "#F7DAC3"))
    val colors = listOf(accent, themed(c("#08756D", "#92DFD0"), c("#315C98", "#A6C8FF"), c("#315C98", "#A6C8FF")),
        c("#6C4B96", "#DEB9FF"),
        c("#8C591C", "#F8C276"), negative, c("#527324", "#C8E68E"))
}
internal enum class Symbol { HOME, LIST, ACCOUNT, PEOPLE, CHART, MORE, SEARCH, EYE, EYE_OFF, PLUS, BACK, ARROW, CALENDAR, LOCK, IN, OUT, TRANSFER, CLOSE, LEFT, RIGHT, COPY, ASSISTANT }
@android.annotation.SuppressLint("ViewConstructor") // Icons are constructed with an explicit symbol and tint.
internal class Glyph(host: MainActivity, private val symbol: Symbol, color: Int) : View(host) {
    private val path = Path()
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = minOf(width, height)
        canvas.save()
        canvas.translate((width - side) / 2f, (height - side) / 2f)
        canvas.scale(side / 24f, side / 24f)
        fun p(vararg points: Int) {
            path.rewind()
            path.moveTo(points[0].toFloat(), points[1].toFloat())
            for (i in 2 until points.size step 2) path.lineTo(points[i].toFloat(), points[i + 1].toFloat())
            canvas.drawPath(path, pen)
        }
        fun box(l: Int, t: Int, r: Int, b: Int) = canvas.drawRoundRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), 2.5f, 2.5f, pen)
        fun dot(x: Float, y: Float, radius: Float) = canvas.drawCircle(x, y, radius, pen)
        when (symbol) {
            Symbol.HOME -> { p(3, 10, 12, 3, 21, 10, 21, 21, 3, 21, 3, 10); p(9, 21, 9, 14, 15, 14, 15, 21) }
            Symbol.LIST -> { box(4, 3, 20, 21); p(8, 8, 16, 8); p(8, 12, 16, 12); p(8, 16, 13, 16) }
            Symbol.ACCOUNT -> { box(3, 5, 21, 19); p(3, 10, 21, 10); p(7, 15, 11, 15) }
            Symbol.PEOPLE -> {
                dot(9f, 7f, 3f)
                path.rewind()
                path.moveTo(3f, 20f); path.lineTo(3f, 17f); path.quadTo(3f, 13f, 9f, 13f)
                path.quadTo(15f, 13f, 15f, 17f); path.lineTo(15f, 20f)
                path.moveTo(16f, 4f); path.cubicTo(21f, 4f, 21f, 10f, 16f, 10f)
                path.moveTo(18f, 13f); path.quadTo(22f, 14f, 22f, 18f); path.lineTo(22f, 20f)
                canvas.drawPath(path, pen)
            }
            Symbol.CHART -> { p(4, 4, 4, 20, 21, 20); p(8, 15, 8, 12); p(13, 15, 13, 7); p(18, 15, 18, 5) }
            Symbol.MORE -> { dot(5f, 12f, 1f); dot(12f, 12f, 1f); dot(19f, 12f, 1f) }
            Symbol.SEARCH -> { dot(10f, 10f, 5.5f); p(15, 15, 20, 20) }
            Symbol.ASSISTANT -> { p(12, 3, 14, 10, 21, 12, 14, 14, 12, 21, 10, 14, 3, 12, 10, 10, 12, 3); p(19, 3, 19, 7); p(17, 5, 21, 5) }
            Symbol.EYE, Symbol.EYE_OFF -> {
                path.rewind()
                path.moveTo(2f, 12f)
                path.quadTo(12f, 0f, 22f, 12f)
                path.quadTo(12f, 24f, 2f, 12f)
                canvas.drawPath(path, pen); dot(12f, 12f, 2.5f)
                if (symbol == Symbol.EYE_OFF) p(3, 3, 21, 21)
            }
            Symbol.PLUS -> { p(5, 12, 19, 12); p(12, 5, 12, 19) }
            Symbol.BACK -> { p(5, 12, 19, 12); p(13, 6, 19, 12, 13, 18) }
            Symbol.ARROW -> p(14, 6, 8, 12, 14, 18)
            Symbol.CALENDAR -> { box(3, 5, 21, 21); p(3, 10, 21, 10); p(8, 3, 8, 7); p(16, 3, 16, 7) }
            Symbol.LOCK -> { box(5, 10, 19, 21); p(8, 10, 8, 6, 10, 3, 14, 3, 16, 6, 16, 10); p(12, 14, 12, 17) }
            Symbol.IN -> { p(17, 7, 7, 17, 7, 10); p(7, 17, 14, 17) }
            Symbol.OUT -> { p(7, 17, 17, 7, 17, 14); p(17, 7, 10, 7) }
            Symbol.TRANSFER -> { p(4, 8, 19, 8, 15, 4); p(20, 16, 5, 16, 9, 20) }
            Symbol.CLOSE -> { p(6, 6, 18, 18); p(18, 6, 6, 18) }
            Symbol.COPY -> { p(5, 16, 3, 16, 3, 3, 16, 3, 16, 5); box(8, 8, 21, 21) }
            Symbol.LEFT -> p(14, 6, 8, 12, 14, 18)
            Symbol.RIGHT -> p(10, 6, 16, 12, 10, 18)
        }
        canvas.restore()
    }
}

internal fun MainActivity.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
internal fun MainActivity.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
internal fun MainActivity.row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; gravity = Gravity.CENTER_VERTICAL }
internal fun MainActivity.shape(fill: Int, radius: Int = 16, stroke: Int? = null) = GradientDrawable().apply {
    setColor(fill); cornerRadius = dp(radius).toFloat()
    if (stroke != null) setStroke(dp(1), stroke)
}
internal fun MainActivity.ripple(fill: Int, radius: Int = 16, stroke: Int? = null) =
    RippleDrawable(ColorStateList.valueOf(if (ui.night) 0x22FFFFFF else 0x19000000 or (ui.accent and 0xFFFFFF)),
        shape(fill, radius, stroke), shape(Color.WHITE, radius))
internal fun MainActivity.text(value: String, size: Int = 15, tone: Int = ui.ink, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(tone)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
internal fun MainActivity.space(parent: LinearLayout, n: Int = 12) { parent.addView(View(this), LinearLayout.LayoutParams(dp(1), dp(n))) }
internal fun MainActivity.pad(view: View, horizontal: Int = 16, vertical: Int = 14) = view.setPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical))
internal fun MainActivity.action(label: String, primary: Boolean = false, click: () -> Unit): TextView =
    text(label, 14, if (primary) ui.onAccent else ui.accent, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        pad(this, 12, 8)
        background = ripple(if (primary) ui.accent else ui.soft, 14)
        setOnClickListener { click() }
        accessibilityClassNameForButton(this)
    }
private fun accessibilityClassNameForButton(view: View) {
    view.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = "android.widget.Button"
        }
    }
}
internal fun MainActivity.iconButton(icon: Symbol, label: String, click: () -> Unit): View = row().apply {
    gravity = Gravity.CENTER
    background = ripple(ui.surface, 15)
    addView(Glyph(this@iconButton, icon, ui.accent), LinearLayout.LayoutParams(dp(21), dp(21)))
    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) }
    contentDescription = label
    setOnClickListener { click() }
    accessibilityClassNameForButton(this)
}
internal fun MainActivity.pair(first: View, second: View): LinearLayout = row().apply {
    addView(first, LinearLayout.LayoutParams(0, -2, 1f))
    addView(second, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
}
internal fun MainActivity.card(parent: LinearLayout = body, fill: Int = ui.surface, add: LinearLayout.() -> Unit): LinearLayout =
    column().apply { background = shape(fill, 20); pad(this); add(); parent.addView(this); space(parent, 10) }
internal fun MainActivity.title(parent: LinearLayout, label: String) {
    parent.addView(text(label, 17, ui.ink, true).apply { setPadding(0, dp(7), 0, dp(10)); isAccessibilityHeading = true })
}
internal fun MainActivity.line(parent: LinearLayout, heading: String, supporting: String = "", trailing: String = "",
                               mark: String = "", tone: Int = ui.accent, personId: String = "", transaction: Boolean = false,
                               trailingAction: View? = null, relatedPeople: List<String> = emptyList(), click: (() -> Unit)? = null) {
    val fill = if (transaction) blend(ui.surface, tone, if (ui.night) 10 else 6) else ui.surface
    val amountFill = if (transaction) blend(fill, tone, if (ui.night) 15 else 9) else ui.soft
    val r = row().apply {
        minimumHeight = dp(if (transaction) 64 else 58)
        pad(this, 9, 7)
    }
    if (mark.isNotEmpty()) r.addView(text(mark, 17, tone, true).apply {
        gravity = Gravity.CENTER; background = shape(amountFill, 12)
    }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) })
    val label = column()
    label.addView(text(heading, 14, ui.ink, true))
    if (supporting.isNotEmpty()) label.addView(text(supporting, 12, ui.muted))
    personLink(personId)?.let { label.addView(it, LinearLayout.LayoutParams(-2, -2)) }
    relatedPeople.take(2).forEach { id -> personLink(id)?.let { label.addView(it, LinearLayout.LayoutParams(-2, -2)) } }
    if (relatedPeople.size > 2) label.addView(text(number("+${relatedPeople.size - 2}") + " نفر دیگر", 12, ui.muted))
    r.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
    if (trailing.isNotEmpty()) r.addView(text(trailing, 13, tone, true).apply {
        if (transaction) {
            gravity = Gravity.CENTER
            pad(this, 8, 5)
            background = shape(amountFill, 10)
        } else pad(this, 3, 0)
    }, LinearLayout.LayoutParams(-2, -2).apply { if (transaction) marginStart = dp(6) })
    if (trailingAction != null) r.addView(trailingAction)
    if (click != null) {
        r.background = ripple(fill, 13)
        r.setOnClickListener { click() }
        if (trailing.isEmpty() && trailingAction == null) r.addView(Glyph(this, Symbol.ARROW, ui.muted), LinearLayout.LayoutParams(dp(18), dp(18)))
    } else if (transaction) r.background = shape(fill, 13)
    parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply {
        if (transaction) { topMargin = dp(3); bottomMargin = dp(3) }
    })
}
private fun blend(background: Int, tint: Int, percent: Int): Int {
    fun mix(base: Int, overlay: Int) = (base * (100 - percent) + overlay * percent) / 100
    return Color.rgb(mix(Color.red(background), Color.red(tint)), mix(Color.green(background), Color.green(tint)),
        mix(Color.blue(background), Color.blue(tint)))
}
internal fun MainActivity.personLink(id: String): TextView? {
    val name = ledger.personName(id).ifEmpty { return null }
    return text(name, 13, ui.accent, true).apply {
        minHeight = dp(48)
        setPadding(dp(3), 0, dp(5), 0)
        paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
        contentDescription = "مشاهدهٔ شخص $name"
        setOnClickListener { showPerson(id) }
        accessibilityClassNameForButton(this)
    }
}
internal fun MainActivity.empty(parent: LinearLayout, heading: String, supporting: String = "", click: (() -> Unit)? = null) {
    card(parent) {
        addView(text(heading, 15, ui.ink, true))
        if (supporting.isNotEmpty()) { space(this, 5); addView(text(supporting, 13, ui.muted)) }
        if (click != null) { space(this); addView(action("ثبت جدید", true, click)) }
    }
}
internal fun MainActivity.navigation() = row().apply {
    background = shape(ui.surface, 0)
    setPadding(dp(6), dp(5), dp(6), dp(4))
    listOf("خانه" to Symbol.HOME, "تراکنش‌ها" to Symbol.LIST, "حساب‌ها" to Symbol.ACCOUNT,
        "اشخاص" to Symbol.PEOPLE, "گزارش‌ها" to Symbol.CHART, "بیشتر" to Symbol.MORE).forEach { (name, symbol) ->
        val active = page == name || name == "بیشتر" && (displayedDetail != null || page == "تنظیمات")
        val item = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            minimumHeight = dp(62)
            isSelected = active
            contentDescription = name
            background = ripple(ui.surface, 14)
            val token = row().apply {
                gravity = Gravity.CENTER
                if (active) background = shape(ui.soft, 14)
                addView(Glyph(this@navigation, symbol, if (active) ui.accent else ui.muted), LinearLayout.LayoutParams(dp(21), dp(21)))
            }
            addView(token, LinearLayout.LayoutParams(dp(44), dp(30)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(text(name, 11, if (active) ui.accent else ui.muted, active).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, -2))
            setOnClickListener {
                if (name == "تراکنش‌ها") { filter = EntryFilter(); transactionLimit = 100 }
                go(name)
            }
        }
        addView(item, LinearLayout.LayoutParams(0, -2, 1f))
    }
}
internal fun MainActivity.confirm(title: String, message: String, accept: String = "تأیید", action: () -> Unit) {
    modal(title).setMessage(message).setNegativeButton("انصراف", null)
        .setPositiveButton(accept) { _, _ -> action() }.showRtl()
}
internal fun MainActivity.scrolled(content: View) = ScrollView(this).apply {
    layoutDirection = View.LAYOUT_DIRECTION_RTL
    isFillViewport = true
    addView(content)
}
internal fun EditText.onEdit(changed: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = changed()
    })
}
private const val MODAL_CLOSE = "hesabyar_modal_close"

internal fun MainActivity.modal(title: String): AlertDialog.Builder {
    val header = row().apply {
        tag = this@modal
        setPadding(dp(20), dp(12), dp(16), dp(12))
        addView(text(title, 18, ui.ink, true).apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(0, -2, 1f))
        addView(iconButton(Symbol.CLOSE, "خروج از پنجره") {}.apply {
            tag = MODAL_CLOSE
            background = ripple(ui.soft, 13, ui.line)
        })
    }
    return AlertDialog.Builder(this).setCustomTitle(header)
}
internal fun AlertDialog.showRtl(): AlertDialog = apply {
    window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    show()
    window?.let { dialogWindow ->
        val decor = dialogWindow.decorView
        decor.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val close = decor.findViewWithTag<View>(MODAL_CLOSE)
        close?.setOnClickListener { dismiss() }
        val host = (close?.parent as? View)?.tag as? MainActivity
        if (host != null) {
            host.openModals.add(this)
            setOnDismissListener { host.openModals.remove(this) }
            listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { button ->
                getButton(button)?.setTextColor(host.ui.accent)
            }
        }
        val original = dialogWindow.callback
        dialogWindow.callback = object : Window.Callback by original {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                dismissKeyboardOutside(dialogWindow, currentFocus, event)
                return original.dispatchTouchEvent(event)
            }
        }
    }
}
internal fun AlertDialog.Builder.showRtl(): AlertDialog = create().showRtl()

internal fun dismissKeyboardOutside(window: Window, focus: View?, event: MotionEvent) {
    if (focus !is EditText || event.actionMasked != MotionEvent.ACTION_DOWN) return
    val rect = Rect()
    val x = event.rawX.toInt()
    val y = event.rawY.toInt()
    fun hitsEditor(view: View): Boolean {
        if (!view.isShown) return false
        if (view is EditText && view.getGlobalVisibleRect(rect)) {
            val location = IntArray(2)
            val screen = IntArray(2)
            view.getLocationInWindow(location)
            view.getLocationOnScreen(screen)
            rect.offset(screen[0] - location[0], screen[1] - location[1])
            return rect.contains(x, y)
        }
        return view is ViewGroup && (0 until view.childCount).any { hitsEditor(view.getChildAt(it)) }
    }
    if (!hitsEditor(window.decorView)) {
        focus.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(focus.windowToken, 0)
        focus.clearFocus()
    }
}

internal class Form(private val host: MainActivity) {
    val layout = host.column().apply { host.pad(this, 20, 14); isFocusableInTouchMode = true }
    var dialog: AlertDialog? = null
    fun label(value: String) { layout.addView(host.text(value, 13, host.ui.muted, true)) }
    fun field(label: String, initial: String = "", type: Int = InputType.TYPE_CLASS_TEXT, multiline: Boolean = false,
              caption: Boolean = true): EditText {
        if (caption) label(label)
        val field = EditText(host).apply {
            inputType = type
            if (!multiline) setSingleLine(true) else minLines = 2
            if (type == amountInput) setFinancialInput(host, initial) else setText(initial)
            hint = label
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            textSize = 15f
            setTextColor(host.ui.ink)
            setHintTextColor(host.ui.muted)
            minHeight = host.dp(48)
            setPadding(host.dp(12), host.dp(8), host.dp(12), host.dp(8))
            background = host.shape(host.ui.surface, 12, host.ui.line)
        }
        layout.addView(field)
        host.space(layout, 10)
        return field
    }
    fun <T> select(label: String, options: List<Pair<T, String>>, selected: T, changed: (T) -> Unit = {}): Selection<T> {
        label(label)
        fun labelFor(value: T) = options.firstOrNull { it.first == value }?.second ?: "انتخاب کنید"
        val button = host.action(labelFor(selected)) {}
        val result = Selection(selected) { button.text = labelFor(it) }
        button.setOnClickListener {
            if (options.isEmpty()) { host.toast("گزینه‌ای برای انتخاب وجود ندارد."); return@setOnClickListener }
            host.modal(label).setItems(options.map { it.second }.toTypedArray()) { _, which ->
                result.value = options[which].first
                changed(result.value)
            }.showRtl()
        }
        layout.addView(button)
        host.space(layout, 10)
        return result
    }
    fun day(label: String, initial: Long?, optional: Boolean = false): Selection<Long?> {
        val result = Selection(initial)
        label(label)
        val button = host.action(initial?.let(host::date) ?: "انتخاب تاریخ شمسی") {}
        button.setOnClickListener { host.pickDate(result.value ?: today(), optional) {
            result.value = it
            button.text = it?.let(host::date) ?: "انتخاب تاریخ شمسی"
        } }
        layout.addView(button)
        host.space(layout, 10)
        return result
    }
    fun time(initial: Int): Selection<Int> {
        val selected = Selection(initial)
        fun timeLabel() = host.number("%02d:%02d".format(java.util.Locale.ROOT, selected.value / 60, selected.value % 60))
        label("ساعت")
        val button = host.action(timeLabel()) {}
        button.setOnClickListener { host.pickTime(selected.value) { selected.value = it; button.text = timeLabel() } }
        layout.addView(button)
        host.space(layout)
        return selected
    }
    fun show(title: String, positive: String = "ذخیره", save: () -> Boolean) {
        val box = host.modal(title).setView(host.scrolled(layout)).setNegativeButton("انصراف", null)
            .setPositiveButton(positive, null).create()
        dialog = box
        box.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        box.showRtl()
        box.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try { if (save()) box.dismiss() } catch (error: Exception) { host.showError(error) }
        }
    }
}
internal class Selection<T>(initial: T, private val update: (T) -> Unit = {}) {
    var value = initial
        set(value) {
            field = value
            update(value)
        }
}
internal fun MainActivity.amountSuggestion(input: EditText, initial: Long? = null): (Long) -> Unit {
    var previous = initial
    return { amount ->
        val current = input.text.toString()
        if (current.isBlank() || previous != null && runCatching { parseMoney(current) }.getOrNull() == previous) {
            input.setText(inputAmount(amount))
            previous = amount
        }
    }
}

internal fun MainActivity.transactionAccount(
    form: Form, label: String, accounts: List<Pair<String, String>>, selected: String,
    skip: Boolean, allowSkip: Boolean = true
): Pair<Selection<String>, Selection<Boolean>> {
    val skipAccount = Selection(skip)
    val accountForm = Form(this).apply { layout.setPadding(0, 0, 0, 0) }
    val account = accountForm.select(label, accounts, if (skip) "" else selected)
    fun updateVisibility() {
        if (skipAccount.value) account.value = ""
        accountForm.layout.visibility = if (skipAccount.value) View.GONE else View.VISIBLE
    }
    if (allowSkip) {
        form.layout.addView(android.widget.CheckBox(this).apply {
            text = "روی حساب اعمال نشود"
            setTextColor(ui.ink)
            minimumHeight = dp(48)
            isChecked = skip
            setOnCheckedChangeListener { _, checked ->
                skipAccount.value = checked
                updateVisibility()
            }
        })
    }
    form.layout.addView(accountForm.layout)
    updateVisibility()
    return account to skipAccount
}
internal val amountInput = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED

internal fun MainActivity.pickDate(initial: Long, optional: Boolean = false, picked: (Long?) -> Unit) {
    var shown = PersianDate.month(initial)
    val content = column().apply { pad(this, 14, 8) }
    val dialog = modal("تقویم شمسی").setView(content)
        .setNegativeButton("انصراف", null).apply {
            if (optional) setNeutralButton("پاک کردن") { _, _ -> picked(null) }
        }.create()
    fun draw() {
        content.removeAllViews()
        val p = PersianDate.parts(shown)
        val heading = row()
        heading.addView(iconButton(Symbol.RIGHT, "ماه قبل") { shown = PersianDate.shift(shown, -1); draw() }.apply {
            background = ripple(ui.soft, 14)
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        heading.addView(action(month(shown)) {
            val form = Form(this)
            val year = form.field("سال شمسی", number(p.year.toString()), InputType.TYPE_CLASS_NUMBER)
            val month = form.select("ماه", PersianDate.months.mapIndexed { i, name -> i + 1 to name }, p.month)
            form.show("انتخاب ماه", "نمایش") {
                val y = year.text.toString().asciiDigits().toIntOrNull()
                require(y != null && y in 1302..1900) { "سال شمسی معتبر وارد کنید." }
                shown = PersianDate.date(y, month.value, 1); draw(); true
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        heading.addView(iconButton(Symbol.LEFT, "ماه بعد") { shown = PersianDate.shift(shown, 1); draw() }.apply {
            background = ripple(ui.soft, 14)
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.addView(heading)
        val names = row()
        listOf("ش", "ی", "د", "س", "چ", "پ", "ج").forEach { label ->
            names.addView(text(label, 12, ui.muted, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, dp(34), 1f))
        }
        content.addView(names)
        val offset = java.time.LocalDate.ofEpochDay(shown).dayOfWeek.value.plus(1) % 7
        val days = PersianDate.days(p.year, p.month)
        for (week in 0 until (offset + days + 6) / 7) {
            val r = row()
            for (weekday in 0..6) {
                val d = week * 7 + weekday - offset + 1
                val view = if (d in 1..days) action(number(d.toString()), shown + d - 1 == initial) {
                    dialog.dismiss(); picked(shown + d - 1)
                }.apply { setPadding(0, 0, 0, 0); contentDescription = date(shown + d - 1) } else View(this)
                r.addView(view, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(2); bottomMargin = dp(2) })
            }
            content.addView(r)
        }
    }
    draw()
    dialog.showRtl()
}
