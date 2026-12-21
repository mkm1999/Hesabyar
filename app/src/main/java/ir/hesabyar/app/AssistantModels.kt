package ir.hesabyar.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.LocalDateTime

private const val ASSISTANT_ENABLED = "assistant_enabled"
internal fun Context.assistantEnabled() =
    getSharedPreferences("private_settings", Context.MODE_PRIVATE).getBoolean(ASSISTANT_ENABLED, false)

internal enum class ModelType(val title: String, val format: String, val downloads: String) {
    TEXT("مدل زبان", "GGUF", "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF"),
    SPEECH("مدل گفتار", "شنوا ریزه (.onnx) یا Whisper چندزبانه (.bin)", "https://huggingface.co/ggerganov/whisper.cpp/tree/main")
}

internal data class LocalModel(val id: String, val type: ModelType, val name: String, val bytes: Long)

internal object LocalInference {
    private val loaded by lazy { runCatching { System.loadLibrary("hesabyar_ai") } }
    private val threads get() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    private external fun openTextNative(file: ByteArray, threads: Int): Long
    private external fun closeTextNative(handle: Long)
    private external fun generateNative(handle: Long, prompt: ByteArray, grammar: ByteArray, limit: Int): ByteArray
    private external fun voiceNative(file: ByteArray, audio: ShortArray, threads: Int): ByteArray

    @Synchronized
    fun interpret(file: File, request: String, rial: Boolean, now: LocalDateTime = LocalDateTime.now()): JSONObject {
        return withTextModel(file) { generate -> interpretAssistantRequest(request, rial, now, generate) }
    }

    @Synchronized
    fun testTextModel(file: File) {
        val answer = withTextModel(file) { generate -> generate("Return only the digit 1.", "root ::= \" \"? \"1\"", 4) }
        require(answer.trim() == "1") { "مدل پاسخ آزمون سازگاری را تولید نکرد." }
    }

    private fun <T> withTextModel(file: File, work: ((String, String, Int) -> String) -> T): T {
        check(loaded.isSuccess) { "موتور محلی روی این دستگاه در دسترس نیست." }
        val handle = openTextNative(file.absolutePath.encodeToByteArray(), threads)
        try {
            return work { prompt, grammar, limit ->
                generateNative(handle, prompt.encodeToByteArray(), grammar.encodeToByteArray(), limit).decodeToString()
            }
        } finally {
            closeTextNative(handle)
        }
    }

    fun transcribe(file: File, audio: ShortArray): String {
        if (file.isDirectory) return transcribeShenava(file, audio, threads)
        check(loaded.isSuccess) { "موتور محلی روی این دستگاه در دسترس نیست." }
        return voiceNative(file.absolutePath.encodeToByteArray(), audio, threads).decodeToString().trim()
    }
}

internal class AssistantModels(private val context: Context) {
    private val settings = context.getSharedPreferences("assistant_models", Context.MODE_PRIVATE)
    private val directory = File(context.noBackupFilesDir, "assistant-models")
    fun list(): List<LocalModel> {
        val entries = JSONArray(settings.getString("models", "[]"))
        return List(entries.length()) { index ->
            val item = entries.getJSONObject(index)
            LocalModel(item.getString("id"), ModelType.valueOf(item.getString("type")), item.getString("name"), item.getLong("size"))
        }
    }

    fun file(model: LocalModel) = File(directory, model.id)
    private fun available(model: LocalModel): Boolean {
        val path = file(model)
        return path.isFile || model.type == ModelType.SPEECH &&
            File(path, SHENAVA_MODEL).length() == SHENAVA_BYTES && File(path, SHENAVA_TOKENS).isFile
    }
    fun inferenceFile(model: LocalModel): File {
        require(available(model)) { "فایل مدل پیدا نشد." }
        // The text engine maps GGUF pages on demand. Its file size is not a RAM requirement.
        if (model.type == ModelType.TEXT) return file(model)
        val memory = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(memory)
        require(model.bytes <= memory.availMem - memory.threshold - (96L * 1024 * 1024)) {
            "حافظهٔ در دسترس برای این مدل کافی نیست. یک مدل کوچک‌تر انتخاب کنید."
        }
        return file(model)
    }
    fun active(type: ModelType): LocalModel? = list().firstOrNull {
        it.type == type && it.id == settings.getString(type.name, null) && available(it)
    }

    fun importShenava(uri: Uri): LocalModel {
        check(directory.isDirectory || directory.mkdirs()) { "پوشهٔ مدل‌ها قابل ایجاد نیست." }
        require(directory.usableSpace >= SHENAVA_BYTES + 32L * 1024 * 1024) { "فضای خالی برای وارد کردن مدل کافی نیست." }
        val id = newId()
        val partial = File(directory, "$id.partial")
        val target = File(directory, id)
        check(partial.mkdir()) { "پوشهٔ موقت مدل قابل ایجاد نیست." }
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val source = requireNotNull(context.contentResolver.openInputStream(uri)) { "فایل مدل خوانده نشد." }
            DigestInputStream(source.buffered(), digest).use { input ->
                // Read one extra byte so a file with additional trailing contents is rejected.
                File(partial, SHENAVA_MODEL).outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        written += count
                        require(written <= SHENAVA_BYTES) { "فایل رسمی شنوا ریزه v1.0 را انتخاب کنید." }
                        output.write(buffer, 0, count)
                    }
                    require(written == SHENAVA_BYTES) { "حجم فایل با مدل رسمی شنوا ریزه v1.0 مطابقت ندارد." }
                }
            }
            require(digest.digest().joinToString("") { "%02x".format(it) } == SHENAVA_SHA256) {
                "فایل رسمی شنوا ریزه v1.0 را انتخاب کنید."
            }
            context.assets.open("shenava/$SHENAVA_TOKENS").use { tokens ->
                File(partial, SHENAVA_TOKENS).outputStream().use { tokens.copyTo(it) }
            }
            check(partial.renameTo(target)) { "ذخیرهٔ مدل کامل نشد." }
            return LocalModel(id, ModelType.SPEECH, SHENAVA_NAME, SHENAVA_BYTES).also { save(list() + it, null) }
        } catch (error: Exception) {
            partial.deleteRecursively()
            target.deleteRecursively()
            throw error
        }
    }

    fun import(type: ModelType, uri: Uri): LocalModel {
        val resolver = context.contentResolver
        var name = type.format
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                if (!it.isNull(0)) name = it.getString(0).take(160)
                if (!it.isNull(1)) size = it.getLong(1)
            }
        }
        check(directory.isDirectory || directory.mkdirs()) { "پوشهٔ مدل‌ها قابل ایجاد نیست." }
        val reserve = 32L * 1024 * 1024
        require(size < 0 || size <= directory.usableSpace - reserve) { "فضای خالی برای وارد کردن مدل کافی نیست." }
        val modelId = newId()
        val partial = File(directory, "$modelId.partial")
        val final = File(directory, modelId)
        try {
            val stream = requireNotNull(resolver.openInputStream(uri)) { "فایل مدل خوانده نشد." }
            stream.buffered().use { input ->
                val magic = ByteArray(4)
                val header = java.io.DataInputStream(input)
                header.readFully(magic)
                val signature = magic.decodeToString()
                val expected = if (type == ModelType.TEXT) signature == "GGUF" else signature == "lmgg"
                require(expected) { "فایل انتخاب‌شده باید از نوع ${type.format} باشد." }
                partial.outputStream().buffered().use { output ->
                    output.write(magic)
                    input.copyTo(output)
                }
            }
            check(size < 0 || partial.length() == size) { "فایل کامل خوانده نشد." }
            check(partial.renameTo(final)) { "ذخیرهٔ مدل کامل نشد." }
            val model = LocalModel(modelId, type, name, final.length())
            save(list() + model, null)
            return model
        } catch (error: Exception) {
            partial.delete()
            final.delete()
            throw error
        }
    }

    fun activate(model: LocalModel, test: Boolean = true) {
        require(list().contains(model) && available(model)) { "فایل مدل پیدا نشد." }
        if (test) {
            val candidate = inferenceFile(model)
            if (model.type == ModelType.TEXT) LocalInference.testTextModel(candidate)
            else LocalInference.transcribe(candidate, ShortArray(16000))
        }
        check(settings.edit().putString(model.type.name, model.id).commit()) { "انتخاب مدل ذخیره نشد." }
    }

    fun remove(model: LocalModel) {
        val clear = model.type.takeIf { settings.getString(it.name, null) == model.id }
        save(list().filterNot { it.id == model.id }, clear)
        file(model).deleteRecursively()
    }

    private fun save(models: List<LocalModel>, clear: ModelType?) {
        val payload = JSONArray()
        models.forEach { model ->
            payload.put(JSONObject().put("id", model.id).put("type", model.type.name).put("name", model.name).put("size", model.bytes))
        }
        val editor = settings.edit().putString("models", payload.toString())
        if (clear != null) editor.remove(clear.name)
        check(editor.commit()) { "فهرست مدل‌ها ذخیره نشد." }
    }
}

internal fun MainActivity.assistantSettings() {
    title(body, "دستیار آفلاین")
    card {
        line(this, "دستیار متنی و صوتی", if (assistantEnabled()) "فعال" else "غیرفعال") {
            prefs.edit().putBoolean(ASSISTANT_ENABLED, !assistantEnabled()).apply()
            AssistantWidget.refresh(this@assistantSettings)
            render()
        }
        line(this, "مدیریت مدل‌ها", "افزودن فایل، آزمون و انتخاب مدل فعال") { showAssistantModels() }
    }
}

private fun MainActivity.showAssistantModels() {
    val models = AssistantModels(this)
    val content = column().apply { pad(this, 20, 12) }
    val dialog = modal("مدیریت مدل‌های آفلاین").setView(scrolled(content)).setPositiveButton("بستن", null).create()
    val note = text("", 13, ui.muted)
    fun feedback(message: String) { if (dialog.isShowing) note.text = message }
    fun download(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { toast("مرورگر در دسترس نیست.") }
    }
    fun rebuild() {
        content.removeAllViews()
        note.text = "مدل‌ها را در مرورگر دانلود کنید و فایل را از حافظهٔ دستگاه وارد کنید."
        content.addView(note)
        ModelType.entries.forEach { type ->
            title(content, type.title)
            fun choose(shenava: Boolean = false) {
                if (!assistantModelBusy) openFile(false, "*/*") { uri ->
                    assistantModelBusy = true
                    feedback("در حال کپی مدل به حافظهٔ خصوصی…")
                    val app = applicationContext
                    assistantWork({
                        val catalog = AssistantModels(app)
                        if (shenava) catalog.importShenava(uri) else catalog.import(type, uri)
                    }) { result ->
                        assistantModelBusy = false
                        if (!dialog.isShowing) return@assistantWork
                        rebuild()
                        result.fold({ feedback("فایل اضافه شد. برای فعال‌سازی، آن را از فهرست انتخاب کنید.") },
                            { feedback(it.localizedMessage ?: "وارد کردن فایل موفق نبود.") })
                    }
                }
            }
            if (type == ModelType.SPEECH) {
                content.addView(pair(action("افزودن شنوا ریزه") { choose(shenava = true) }, action("دریافت شنوا ریزه") {
                    download("https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.0-sherpa-onnx/tree/main")
                }))
                space(content, 6)
            }
            content.addView(pair(action(if (type == ModelType.SPEECH) "افزودن Whisper" else "افزودن فایل") { choose() },
                action(if (type == ModelType.SPEECH) "دریافت Whisper" else "صفحهٔ دانلود") { download(type.downloads) }))
            space(content, 8)
            val active = models.active(type)
            if (type == ModelType.SPEECH && active != null) {
                content.addView(action("تست میکروفون") { showAssistant(micTest = true) })
                space(content, 6)
            }
            val items = models.list().filter { it.type == type }
            if (items.isEmpty()) line(content, "مدلی وارد نشده", type.format)
            items.forEach { model ->
                line(content, model.name,
                    "${if (active?.id == model.id) "فعال · " else ""}${number((model.bytes / (1024 * 1024)).toString())} مگابایت") {
                    modal(model.name).setItems(arrayOf("آزمون و فعال‌سازی", "فعال‌سازی بدون آزمون", "حذف فایل")) { _, which ->
                        if (!assistantModelBusy) {
                            if (which < 2) {
                                val test = which == 0
                                assistantModelBusy = true
                                feedback(if (test) "در حال آزمون سازگاری مدل…" else "در حال فعال‌سازی مدل…")
                                val app = applicationContext
                                assistantWork({ AssistantModels(app).activate(model, test) }) { result ->
                                    assistantModelBusy = false
                                    if (!dialog.isShowing) return@assistantWork
                                    rebuild()
                                    result.fold({ feedback(if (test) "آزمون موفق بود. مدل فعال شد." else "مدل بدون آزمون فعال شد.") },
                                        { feedback(it.localizedMessage ?: "فعال‌سازی مدل انجام نشد.") })
                                }
                            } else confirm("حذف فایل مدل", "نسخهٔ واردشده از فضای برنامه حذف می‌شود.", "حذف") {
                                val app = applicationContext
                                assistantWork({ AssistantModels(app).remove(model) }) { result ->
                                    if (dialog.isShowing) result.fold({ rebuild() }, { feedback(it.localizedMessage.orEmpty()) })
                                }
                            }
                        }
                    }.showRtl()
                }
            }
        }
    }
    rebuild()
    dialog.showRtl()
}
