package ir.hesabyar.app

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import kotlin.math.roundToInt

private const val financialCharacters = "0123456789۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩.,٬٫-− \u00a0\u202f"
private fun Char.isMoneyGrouping() = this in ",٬ \u00a0\u202f"

internal fun groupFinancialInput(raw: String, latin: Boolean): String {
    val ascii = raw.asciiDigits().replace('٫', '.').replace('−', '-')
    val canonical = buildString {
        ascii.forEach { char ->
            if (char in '0'..'9' || char == '-' && isEmpty() || char == '.' && '.' !in this) append(char)
        }
    }
    val negative = canonical.startsWith('-')
    val unsigned = canonical.removePrefix("-")
    val whole = unsigned.substringBefore('.')
    val separator = if (latin) "," else "٬"
    val wholeGrouped = whole.reversed().chunked(3).joinToString(separator).reversed()
    val fraction = if (unsigned.contains('.')) (if (latin) "." else "٫") + unsigned.substringAfter('.') else ""
    val result = (if (negative) "-" else "") + wholeGrouped + fraction
    return if (latin) result else result.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
}

internal fun EditText.setFinancialInput(host: MainActivity, initial: String) {
    val latin = host.prefs.getBoolean("latin", false)
    keyListener = DigitsKeyListener.getInstance(financialCharacters)
    setRawInputType(amountInput)
    textDirection = View.TEXT_DIRECTION_LTR
    setText(groupFinancialInput(initial, latin))
    addTextChangedListener(object : TextWatcher {
        private var editing = false
        private var groupingRemoved: Int? = null

        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
            if (editing) return
            groupingRemoved = if (count == 1 && after == 0 && s[start].isMoneyGrouping()) {
                if (selectionEnd <= start) start else start - 1
            } else null
        }

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

        override fun afterTextChanged(s: Editable) {
            if (editing) return
            var source = s.toString()
            var cursor = selectionEnd.coerceIn(0, source.length)
            val deleted = groupingRemoved
            groupingRemoved = null
            if (deleted != null && deleted in source.indices && source[deleted].isDigit()) {
                source = source.removeRange(deleted, deleted + 1)
                if (deleted < cursor) cursor--
            }
            val formatted = groupFinancialInput(source, latin)
            if (formatted == s.toString()) return
            val significant = source.take(cursor).count { !it.isMoneyGrouping() }
            val offset = if (significant == 0) 0 else {
                var seen = 0
                val last = formatted.indexOfFirst { !it.isMoneyGrouping() && ++seen == significant }
                if (last < 0) formatted.length else last + 1
            }
            editing = true
            try {
                s.replace(0, s.length, formatted)
                setSelection(offset.coerceIn(0, s.length))
            } finally {
                editing = false
            }
        }
    })
}

internal fun MainActivity.pickTime(initial: Int, picked: (Int) -> Unit) {
    val content = column().apply { pad(this, 18, 10) }
    val labels = row()
    listOf("دقیقه", "ساعت").forEach { label ->
        labels.addView(text(label, 13, ui.muted, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, dp(29), 1f))
    }
    content.addView(labels)

    val itemHeight = dp(36)
    val viewport = itemHeight * 7
    val wheels = FrameLayout(this).apply {
        background = shape(ui.soft, 16)
        clipToOutline = true
    }
    wheels.addView(View(this).apply { setBackgroundColor(ui.line) },
        FrameLayout.LayoutParams(-1, itemHeight, Gravity.CENTER_VERTICAL))
    val columns = row()
    val minutes = TimeWheel(this, "دقیقه", 60, initial % 60, itemHeight)
    val hours = TimeWheel(this, "ساعت", 24, initial / 60, itemHeight)
    columns.addView(minutes, LinearLayout.LayoutParams(0, -1, 1f))
    columns.addView(hours, LinearLayout.LayoutParams(0, -1, 1f))
    wheels.addView(columns, FrameLayout.LayoutParams(-1, -1))
    content.addView(wheels, LinearLayout.LayoutParams(-1, viewport))
    space(content, 12)

    val dialog = modal("انتخاب ساعت").setView(content).create()
    val buttons = row().apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    buttons.addView(action("انصراف") { dialog.dismiss() })
    buttons.addView(action("تأیید", true) {
        val selected = hours.chosenValue * 60 + minutes.chosenValue
        dialog.dismiss()
        picked(selected)
    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
    content.addView(buttons)
    dialog.showRtl()
}

@android.annotation.SuppressLint("ViewConstructor")
private class TimeWheel(
    private val host: MainActivity,
    private val label: String,
    private val count: Int,
    initial: Int,
    private val itemHeight: Int
) : ScrollView(host) {
    private val items = ArrayList<TextView>(count)
    private var selected = initial.coerceIn(0, count - 1)
    private var flung = false
    private var laidOut = false
    private var destination: Int? = null
    private val value get() = (scrollY / itemHeight.toFloat()).roundToInt().coerceIn(0, count - 1)
    val chosenValue get() = destination ?: value

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(itemHeight + itemHeight / 2)
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        val list = host.column().apply {
            setPadding(0, itemHeight * 3, 0, itemHeight * 3)
        }
        repeat(count) { index ->
            val display = host.number("%02d".format(Locale.ROOT, index))
            val item = host.text(display, 16, host.ui.muted, true).apply {
                gravity = Gravity.CENTER
                contentDescription = "$label $display"
                setOnClickListener { settle(index) }
            }
            items.add(item)
            list.addView(item, LinearLayout.LayoutParams(-1, itemHeight))
        }
        addView(list, LayoutParams(-1, -2))
        decorate()
    }

    override fun getSolidColor(): Int = Color.TRANSPARENT

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!laidOut) {
            laidOut = true
            scrollTo(0, selected * itemHeight)
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (items.isNotEmpty() && selected != value) {
            selected = value
            decorate()
        }
    }

    override fun fling(velocityY: Int) {
        flung = true
        settle(value + (velocityY / (itemHeight * 9)).coerceIn(-6, 6))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            flung = false
            destination = null
        }
        val handled = super.dispatchTouchEvent(event)
        val ended = event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP
        if (ended && !flung && destination == null) {
            settle(value)
        }
        return handled
    }

    private fun settle(index: Int) {
        val target = index.coerceIn(0, count - 1)
        destination = target
        smoothScrollTo(0, target * itemHeight)
    }

    private fun decorate() {
        items.forEachIndexed { index, item ->
            val distance = kotlin.math.abs(index - selected)
            item.isSelected = distance == 0
            item.alpha = if (distance == 0) 1f else if (distance < 3) 0.83f else 0.50f
            item.setTextColor(if (distance == 0) host.ui.ink else host.ui.muted)
            val scale = if (distance == 0) 1.24f else 1f
            item.scaleX = scale
            item.scaleY = scale
        }
    }
}
