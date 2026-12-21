package ir.hesabyar.app

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File

internal const val SHENAVA_NAME = "شنوا ریزه v1.0"
internal const val SHENAVA_MODEL = "model.onnx"
internal const val SHENAVA_TOKENS = "tokens.txt"
internal const val SHENAVA_BYTES = 116_700_660L
internal const val SHENAVA_SHA256 = "ec66d191f1eee10a1cc4b58ce5d2d328e160193975e118139e4600102550255b"

internal fun transcribeShenava(directory: File, audio: ShortArray, threads: Int): String {
    val model = File(directory, SHENAVA_MODEL)
    val tokens = File(directory, SHENAVA_TOKENS)
    require(model.length() == SHENAVA_BYTES && tokens.isFile) { "فایل‌های مدل شنوا ریزه کامل نیستند." }
    val recognizer = OfflineRecognizer(config = OfflineRecognizerConfig(
        featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
        modelConfig = OfflineModelConfig(
            nemo = OfflineNemoEncDecCtcModelConfig(model = model.absolutePath),
            tokens = tokens.absolutePath,
            numThreads = threads,
            provider = "cpu"
        )
    ))
    try {
        val samples = FloatArray(audio.size) { audio[it] / 32768f }
        try {
            val stream = recognizer.createStream()
            try {
                stream.acceptWaveform(samples, 16000)
                recognizer.decode(stream)
                return recognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        } finally {
            samples.fill(0f)
        }
    } finally {
        recognizer.release()
    }
}
