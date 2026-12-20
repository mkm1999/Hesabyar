package ir.hesabyar.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import android.text.BidiFormatter
import android.text.TextDirectionHeuristics
import android.widget.LinearLayout
import java.util.Locale

private val cardPattern = Regex("[0-9]{16}")
private val iranianIbanPattern = Regex("IR[0-9]{24}")

private fun String.bankDigits() = asciiDigits().filterNot {
    it.isWhitespace() || it == '-' || it == '\u200e' || it == '\u200f'
}

internal fun normalizeCardNumber(value: String): String {
    val digits = value.bankDigits()
    require(digits.isEmpty() || cardPattern.matches(digits)) { "شماره کارت باید ۱۶ رقم باشد." }
    return digits
}

internal fun normalizeIban(value: String): String {
    val compact = value.bankDigits().uppercase(Locale.ROOT)
    if (compact.isEmpty()) return ""
    val iban = if (compact.startsWith("IR")) compact else "IR$compact"
    require(iranianIbanPattern.matches(iban)) { "شماره شبا باید با IR شروع شود و ۲۴ رقم داشته باشد." }
    return iban
}

internal fun bankClipboardData(label: String, value: String): ClipData = ClipData.newPlainText(label, value).apply {
    description.extras = PersistableBundle().apply {
        val sensitiveKey = if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE
            else "android.content.extra.IS_SENSITIVE"
        putBoolean(sensitiveKey, true)
    }
}

internal fun MainActivity.bankNumberLine(parent: LinearLayout, label: String, value: String) {
    if (value.isEmpty()) return
    val formatted = BidiFormatter.getInstance(true).unicodeWrap(
        number(value.chunked(4).joinToString(" ")), TextDirectionHeuristics.LTR)
    line(parent, label, formatted, trailingAction = iconButton(Symbol.COPY, "کپی $label") {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(bankClipboardData(label, value))
        if (Build.VERSION.SDK_INT < 33) toast("$label کپی شد.")
    }.apply {
        background = ripple(ui.soft, 14)
    })
}
