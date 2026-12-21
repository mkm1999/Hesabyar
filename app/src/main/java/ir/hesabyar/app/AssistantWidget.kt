package ir.hesabyar.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import java.util.UUID

class AssistantWidgetActivity : MainActivity()

class AssistantWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { manager.updateAppWidget(it, views(context, it)) }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach(drafts::remove)
    }

    companion object {
        internal const val EDIT = "ir.hesabyar.app.widget.EDIT"
        internal const val MIC = "ir.hesabyar.app.widget.MIC"
        internal const val SUBMIT = "ir.hesabyar.app.widget.SUBMIT"
        private const val REQUEST = "widget_request"
        private val drafts = mutableMapOf<Int, String>()
        private var pendingRequest: Pair<String, String>? = null

        internal fun draft(id: Int) = drafts[id].orEmpty()

        internal fun remember(context: Context, id: Int, text: String) {
            if (text.isBlank()) drafts.remove(id) else drafts[id] = text
            AppWidgetManager.getInstance(context).updateAppWidget(id, views(context, id))
        }

        internal fun openProtected(context: Context, text: String? = null) {
            context.startActivity(protectedIntent(context, text))
        }

        internal fun protectedIntent(context: Context, text: String?) =
            Intent(context, AssistantWidgetActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                if (!text.isNullOrBlank()) {
                    val token = UUID.randomUUID().toString()
                    pendingRequest = token to text
                    putExtra(REQUEST, token)
                }
            }

        internal fun takeRequest(intent: Intent): String? {
            val token = intent.getStringExtra(REQUEST) ?: return null
            val request = pendingRequest?.takeIf { it.first == token } ?: return null
            pendingRequest = null
            return request.second
        }

        internal fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, AssistantWidget::class.java)
            if (!context.assistantEnabled()) drafts.clear()
            manager.getAppWidgetIds(component).forEach { manager.updateAppWidget(it, views(context, it)) }
        }

        internal fun views(context: Context, id: Int) = RemoteViews(context.packageName, R.layout.assistant_widget).apply {
            fun click(view: Int, kind: String) {
                val intent = Intent(context, AssistantWidgetComposer::class.java).apply {
                    action = kind
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                }
                setOnClickPendingIntent(view, PendingIntent.getActivity(context, id, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            click(R.id.assistant_widget_hint, EDIT)
            click(R.id.assistant_widget_mic, MIC)
            click(R.id.assistant_widget_submit, SUBMIT)
            setTextViewText(R.id.assistant_widget_hint,
                when {
                    !context.assistantEnabled() -> "فعال‌سازی دستیار"
                    id in drafts -> "درخواست آماده است"
                    else -> "درخواست را بنویسید"
                })
        }
    }
}

class AssistantWidgetComposer : Activity() {
    private lateinit var input: EditText
    private lateinit var dialog: AlertDialog
    private lateinit var mic: ImageButton
    private lateinit var status: TextView
    private var voice: VoiceCapture? = null
    private var processing = false
    private val widgetId get() = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val saved = (lastNonConfigurationInstance as? String) ?: AssistantWidget.draft(widgetId)
        if (!assistantEnabled() || intent.action == AssistantWidget.SUBMIT && saved.isNotBlank()) {
            submit(saved)
            return
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = LinearLayout.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val row = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        input = EditText(this).apply {
            hint = "درخواست شما"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters = arrayOf(InputFilter.LengthFilter(700))
            isSaveEnabled = false
            maxLines = 5
            setText(saved)
            setSelection(length())
        }
        mic = ImageButton(this).apply {
            contentDescription = "ضبط صدا"
            setImageResource(R.drawable.assistant_widget_mic_icon)
            setColorFilter(0xFF245BB1.toInt())
            background = null
            setOnClickListener {
                val capture = voice
                if (capture == null) startVoice() else capture.stop()
            }
        }
        status = TextView(this)
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(mic, LinearLayout.LayoutParams(dp(48), dp(48)))
        panel.addView(row)
        panel.addView(status)
        dialog = AlertDialog.Builder(this).setTitle(R.string.assistant_widget_label).setView(panel)
            .setPositiveButton("ثبت", null).setNegativeButton("انصراف", null)
            .setNeutralButton("بازگشت به ویجت") { _, _ ->
                AssistantWidget.remember(this, widgetId, input.text.toString())
            }.create()
        dialog.setOnDismissListener { finish() }
        dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val request = input.text.toString()
            if (request.isBlank()) status.text = "ابتدا درخواست را بنویسید یا ضبط کنید."
            else submit(request)
        }
        if (intent.action == AssistantWidget.MIC && state == null) startVoice()
        else {
            input.requestFocus()
            @Suppress("DEPRECATION")
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            input.post { getSystemService(InputMethodManager::class.java).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    private fun submit(request: String) {
        AssistantWidget.remember(this, widgetId, "")
        AssistantWidget.openProtected(this, request)
        finish()
    }

    private fun startVoice() {
        if (processing) return
        val models = AssistantModels(this)
        val speech = models.active(ModelType.SPEECH)
        if (speech == null) {
            status.text = "برای ضبط، مدل گفتار آفلاین را در تنظیمات فعال کنید."
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 13)
            return
        }
        val file = runCatching { models.inferenceFile(speech) }.getOrElse {
            status.text = it.localizedMessage ?: "مدل گفتار آماده نیست."
            return
        }
        setBusy(true)
        mic.isEnabled = true
        mic.setImageResource(R.drawable.assistant_widget_stop_icon)
        mic.contentDescription = "پایان ضبط"
        status.text = "در حال ضبط صدا"
        voice = VoiceCapture { captured ->
            runOnUiThread {
                if (isFinishing || isDestroyed || voice == null) {
                    captured.getOrNull()?.fill(0)
                    return@runOnUiThread
                }
                voice = null
                mic.setImageResource(R.drawable.assistant_widget_mic_icon)
                mic.contentDescription = "ضبط صدا"
                setBusy(true)
                captured.fold({ audio ->
                    status.text = "در حال تبدیل آفلاین صدا به متن…"
                    assistantWork({ try { LocalInference.transcribe(file, audio) } finally { audio.fill(0) } }) { result ->
                        setBusy(false)
                        result.fold({ recognized ->
                            if (recognized.isBlank()) status.text = "متنی تشخیص داده نشد."
                            else {
                                input.setText(recognized)
                                status.text = "متن را بازبینی و ثبت کنید."
                            }
                        }, { status.text = it.localizedMessage ?: "تبدیل صدا انجام نشد." })
                    }
                }, {
                    setBusy(false)
                    status.text = it.localizedMessage ?: "ضبط صدا انجام نشد."
                })
            }
        }.also { it.start() }
    }

    private fun setBusy(value: Boolean) {
        processing = value
        mic.isEnabled = !value
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = !value
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = !value
    }

    @Deprecated("API callback for microphone permission")
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != 13 || isFinishing) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startVoice()
        else status.text = "مجوز میکروفون داده نشد."
    }

    override fun onRetainNonConfigurationInstance(): Any? =
        if (::input.isInitialized) input.text.toString() else null

    override fun onStop() {
        voice?.stop(false)
        if (voice != null) {
            voice = null
            mic.setImageResource(R.drawable.assistant_widget_mic_icon)
            mic.contentDescription = "ضبط صدا"
            setBusy(false)
            status.text = ""
        }
        super.onStop()
    }
}
