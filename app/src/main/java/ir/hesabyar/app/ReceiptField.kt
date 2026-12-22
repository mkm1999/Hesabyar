package ir.hesabyar.app

import android.app.AlertDialog

internal class ReceiptField(host: MainActivity, form: Form, existing: Boolean = false, initial: ByteArray? = null) {
    var image = initial
        private set
    var removed = false
        private set

    init {
        val pick = host.action("افزودن تصویر رسید") {}
        val remove = host.action("حذف تصویر رسید") {}
        fun refresh() {
            val hasImage = image != null || existing && !removed
            pick.text = when {
                image != null -> "تصویر رسید انتخاب شد · تغییر"
                hasImage -> "تغییر تصویر رسید"
                else -> "افزودن تصویر رسید"
            }
            remove.visibility = if (hasImage) android.view.View.VISIBLE else android.view.View.GONE
        }
        pick.setOnClickListener {
            host.openFile(false, "image/*") { uri ->
                val save = form.dialog?.getButton(AlertDialog.BUTTON_POSITIVE)
                save?.isEnabled = false
                pick.isEnabled = false
                remove.isEnabled = false
                host.background({ runCatching { readReceipt(host, uri) } }) { result ->
                    save?.isEnabled = true
                    pick.isEnabled = true
                    remove.isEnabled = true
                    result.onSuccess {
                        image = it
                        removed = false
                        refresh()
                    }.onFailure(host::showError)
                }
            }
        }
        remove.setOnClickListener {
            image = null
            removed = existing
            refresh()
        }
        form.layout.addView(pick)
        form.layout.addView(remove)
        host.space(form.layout)
        refresh()
    }
}
