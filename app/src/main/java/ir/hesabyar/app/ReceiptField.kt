package ir.hesabyar.app

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore

private fun MainActivity.pickReceiptImage(callback: (Uri) -> Unit) {
    val photoPickerAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ||
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2
    if (photoPickerAvailable) {
        try {
            openPicker(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), callback)
            return
        } catch (_: ActivityNotFoundException) {
            // Some devices provide a gallery without the system Photo Picker.
        }
    }
    try {
        openPicker(Intent(Intent.ACTION_PICK).setType("image/*"), callback)
    } catch (_: ActivityNotFoundException) {
        toast("برنامه‌ای برای انتخاب عکس پیدا نشد.")
    }
}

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
            host.pickReceiptImage { uri ->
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
        host.space(form.layout)
        form.layout.addView(remove)
        form.layout.addView(pick)
        refresh()
    }
}
