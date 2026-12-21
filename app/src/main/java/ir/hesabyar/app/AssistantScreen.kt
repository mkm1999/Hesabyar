package ir.hesabyar.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private val inferenceExecutor = Executors.newSingleThreadExecutor()

internal fun <T> Activity.assistantWork(work: () -> T, done: (Result<T>) -> Unit) {
    inferenceExecutor.execute {
        val result = runCatching { work() }
        runOnUiThread { if (!isDestroyed && !isFinishing) done(result) }
    }
}

internal class VoiceCapture(private val complete: (Result<ShortArray>) -> Unit) {
    private val recording = AtomicBoolean(true)
    private val discard = AtomicBoolean(false)
    fun start() = Thread {
        val result = runCatching(::record)
        if (!discard.get()) complete(result) else result.getOrNull()?.fill(0)
    }.apply {
        name = "hesabyar-microphone"
        start()
    }
    fun stop(save: Boolean = true) {
        if (!save) discard.set(true)
        recording.set(false)
    }

    @SuppressLint("MissingPermission") // The activity requests permission before starting this worker.
    private fun record(): ShortArray {
        val rate = 16000
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "میکروفون با تنظیمات ضبط سازگار نیست." }
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, 4096))
        val data = ShortArray(rate * 30)
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "میکروفون آماده نیست." }
            recorder.startRecording()
            var offset = 0
            while (recording.get() && offset < data.size) {
                val count = recorder.read(data, offset, minOf(1600, data.size - offset))
                check(count >= 0) { "خواندن صدا از میکروفون موفق نبود." }
                offset += count
            }
            require(offset >= rate / 3) { "دست‌کم یک ثانیه صحبت کنید." }
            return data.copyOf(offset)
        } finally {
            data.fill(0)
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            recorder.release()
        }
    }
}

internal fun MainActivity.showAssistant(micTest: Boolean = false, widgetRequest: String? = null) {
    if (!unlocked || !micTest && !assistantEnabled() || assistantDialog?.isShowing == true) return
    val models = AssistantModels(this)
    val form = Form(this)
    val input = form.field(if (micTest) "متن تشخیص داده‌شده" else "درخواست شما", type =
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE, multiline = true)
    input.filters = arrayOf(InputFilter.LengthFilter(700))
    if (widgetRequest != null) input.setText(widgetRequest)
    input.isSaveEnabled = false
    input.imeOptions = input.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    val status = text("", 13, ui.muted)
    val speech = models.active(ModelType.SPEECH)
    val language = models.active(ModelType.TEXT)
    status.text = when {
        micTest -> "یک جمله بگویید و سپس ضبط را متوقف کنید."
        language == null -> "برای پردازش درخواست، یک مدل زبان را در تنظیمات فعال کنید."
        else -> "مثال: برای من و علی ۳۰۰ هزار تومان خرج مشترک ثبت کن، من پرداخت کردم."
    }
    val mic = action(if (speech == null) "مدل گفتار فعال نیست" else "ضبط صدا") {}
    mic.isEnabled = speech != null
    if (micTest) input.isFocusable = false
    if (language == null && !micTest) form.layout.addView(action("رفتن به تنظیمات") {
        assistantDialog?.dismiss()
        go("تنظیمات")
    })
    form.layout.addView(mic)
    space(form.layout)
    form.layout.addView(status)
    val loading = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
        isIndeterminate = true
        indeterminateTintList = ColorStateList.valueOf(ui.accent)
        contentDescription = "در حال بررسی درخواست"
        visibility = View.GONE
    }
    form.layout.addView(loading, LinearLayout.LayoutParams(dp(28), dp(28)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
    })
    val builder = modal(if (micTest) "تست میکروفون" else "دستیار آفلاین")
        .setView(scrolled(form.layout)).setNegativeButton("بستن", null)
    if (!micTest) builder.setPositiveButton("بررسی درخواست", null)
    val dialog = builder.create().showRtl()
    assistantDialog = dialog
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    val submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    submit?.isEnabled = language != null
    var voice: VoiceCapture? = null
    fun busy(value: Boolean) {
        submit?.isEnabled = !value && language != null
        mic.isEnabled = !value && speech != null
    }
    fun startVoice() {
        if (!dialog.isShowing || speech == null || !unlocked) return
        val path = runCatching { models.inferenceFile(speech) }.getOrElse {
            status.text = it.localizedMessage ?: "شروع مدل گفتار ممکن نشد."
            return
        }
        val session = VoiceCapture { captured ->
            runOnUiThread {
                if (!dialog.isShowing || isDestroyed || !unlocked) {
                    captured.getOrNull()?.fill(0)
                } else {
                    voice = null
                    stopAssistantCapture = null
                    mic.text = "ضبط صدا"
                    captured.fold({ audio ->
                        status.text = "در حال تبدیل آفلاین صدا به متن…"
                        busy(true)
                        assistantWork({
                            try { LocalInference.transcribe(path, audio) } finally { audio.fill(0) }
                        }) { result ->
                            if (!dialog.isShowing || !unlocked) return@assistantWork
                            busy(false)
                            result.fold({ recognized ->
                                if (recognized.isBlank()) status.text = "متنی تشخیص داده نشد. دوباره امتحان کنید."
                                else {
                                    input.setText(recognized)
                                    status.text = if (micTest) "آزمون میکروفون و تبدیل صدا انجام شد." else "متن را بازبینی و سپس ارسال کنید."
                                }
                            }, { status.text = it.localizedMessage ?: "تبدیل صدا انجام نشد." })
                        }
                    }, {
                        busy(false)
                        status.text = it.localizedMessage ?: "ضبط صدا انجام نشد."
                    })
                }
            }
        }
        voice = session
        stopAssistantCapture = { session.stop(false) }
        mic.text = "پایان ضبط"
        submit?.isEnabled = false
        status.text = "در حال ضبط · حداکثر ۳۰ ثانیه"
        session.start()
    }
    mic.setOnClickListener {
        val current = voice
        when {
            current != null -> {
                current.stop()
                mic.isEnabled = false
            }
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startVoice()
            else -> {
                pendingAssistantMic = { allowed ->
                    if (allowed) startVoice() else if (dialog.isShowing) status.text = "مجوز میکروفون داده نشد."
                }
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 13)
            }
        }
    }
    submit?.setOnClickListener {
        if (!submit.isEnabled) return@setOnClickListener
        val request = input.text.toString()
        if (request.isBlank()) { status.text = "ابتدا درخواست را بنویسید یا ضبط کنید."; return@setOnClickListener }
        val path = runCatching { models.inferenceFile(requireNotNull(language)) }.getOrElse {
            status.text = it.localizedMessage ?: "شروع مدل زبان ممکن نشد."
            return@setOnClickListener
        }
        val inRials = rial
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        busy(true)
        status.visibility = View.GONE
        loading.visibility = View.VISIBLE
        assistantWork({ LocalInference.interpret(path, request, inRials) }) { result ->
            if (!dialog.isShowing || !unlocked || !assistantEnabled()) return@assistantWork
            loading.visibility = View.GONE
            status.visibility = View.VISIBLE
            busy(false)
            result.mapCatching { json ->
                when (json.optString("action")) {
                    "entry" -> openAssistantDraft(ledger.verifyAssistantGroup(request, json),
                        openForm = widgetRequest != null, dismiss = dialog::dismiss)
                    "report" -> openAssistantReport(json, dialog::dismiss)
                    else -> throw IllegalArgumentException("درخواست را با نوع تراکنش یا نام گزارش و جزئیات بیشتر مشخص کنید.")
                }
            }.fold({ status.text = "" }, { status.text = it.localizedMessage ?: "پردازش درخواست انجام نشد." })
        }
    }
    dialog.setOnDismissListener {
        openModals.remove(dialog)
        if (assistantDialog == dialog) {
            assistantDialog = null
            pendingAssistantMic = null
            stopAssistantCapture?.invoke()
            stopAssistantCapture = null
        }
        input.text.clear()
    }
    if (widgetRequest != null && submit?.isEnabled == true) submit.performClick()
}
