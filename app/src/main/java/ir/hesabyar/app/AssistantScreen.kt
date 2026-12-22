package ir.hesabyar.app

import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager

private const val ENABLED = "assistant_enabled"

internal fun Context.assistantEnabled() =
    getSharedPreferences("private_settings", Context.MODE_PRIVATE).getBoolean(ENABLED, false)

internal fun MainActivity.assistantSettings() {
    title(body, "دستیار الگوی تراکنش")
    card {
        line(this, "دستیار متنی", if (assistantEnabled()) "فعال" else "غیرفعال") {
            prefs.edit().putBoolean(ENABLED, !assistantEnabled()).apply()
            AssistantWidget.refresh(this@assistantSettings)
            render()
        }
        line(this, "الگوهای تراکنش", "ویرایش ترتیب یا فیلدهای هر نوع تراکنش") {
            selectAssistantKind("الگوی کدام تراکنش؟") { editTransactionPattern(it) }
        }
    }
}

private fun MainActivity.editTransactionPattern(kind: Kind) {
    val form = Form(this)
    val key = "transaction_pattern_" + kind.name
    val current = form.field("فیلدها بعد از «${kind.title}»", formatPattern(transactionPattern(kind)), multiline = true)
    form.layout.addView(text("فیلدهای مجاز: ${formatPattern(defaultPattern(kind))}", 13, ui.muted))
    space(form.layout)
    form.layout.addView(action("بازگرداندن قالب پیش‌فرض") { current.setText(formatPattern(defaultPattern(kind))) })
    form.show("الگوی ${kind.title}") {
        val fields = parsePatternConfig(kind, current.text.toString())
        if (fields == defaultPattern(kind)) prefs.edit().remove(key).apply()
        else prefs.edit().putString(key, formatPattern(fields)).apply()
        true
    }
}

private fun MainActivity.selectAssistantKind(title: String, selected: (Kind) -> Unit) {
    modal(title).setItems(Kind.entries.map(Kind::title).toTypedArray()) { _, index -> selected(Kind.entries[index]) }.showRtl()
}

internal fun MainActivity.chooseAssistantTransaction() {
    if (unlocked) selectAssistantKind("نوع تراکنش") { openPatternDraft(PatternTransaction(it)) }
}

internal fun MainActivity.showAssistant(openKeyboard: Boolean = false) {
    if (!unlocked || !assistantEnabled() || assistantDialog?.isShowing == true) return
    val form = Form(this)
    val input = form.field("الگوی تراکنش", type = InputType.TYPE_CLASS_TEXT or
        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
    input.filters = arrayOf(InputFilter.LengthFilter(700))
    input.isSaveEnabled = false
    input.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    val hint = text(transactionPatternHint(Kind.SHARED_EXPENSE), 13, ui.muted)
    form.layout.addView(hint)
    input.onEdit { hint.text = transactionPatternHint(patternKind(input.text.toString()) ?: Kind.SHARED_EXPENSE) }
    val dialog = modal("دستیار آفلاین").setView(scrolled(form.layout)).setNegativeButton("بستن", null)
        .setPositiveButton("باز کردن فرم", null).create()
    assistantDialog = dialog
    fun process() {
        val request = input.text.toString()
        fun open(kind: Kind) {
            dialog.dismiss()
            openPatternDraft(readTransactionPattern(request, kind, transactionPattern(kind)))
        }
        val kind = patternKind(request)
        if (kind != null) open(kind) else selectAssistantKind("نوع تراکنش", ::open)
    }
    dialog.setOnDismissListener {
        openModals.remove(dialog)
        if (assistantDialog == dialog) assistantDialog = null
        input.text.clear()
    }
    if (openKeyboard) {
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }
    dialog.showRtl()
    if (openKeyboard) {
        input.requestFocus()
        input.setSelection(input.length())
        input.post {
            if (Build.VERSION.SDK_INT >= 30) input.windowInsetsController?.show(WindowInsets.Type.ime())
            else getSystemService(InputMethodManager::class.java).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { process() }
    input.setOnEditorActionListener { _, action, _ ->
        if (action != EditorInfo.IME_ACTION_GO) false else { process(); true }
    }
}
