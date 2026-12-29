package com.keyvoice.ai.asr

import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ai.model.ModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 音声認識モデルのメモリ保持ポリシー。
 */
enum class MemoryPolicy(val idleUnloadMillis: Long, val label: String) {
    /** Galaxy Z Fold 7 向け：一定時間キャッシュしマイク押下直後の待ち時間をなくす */
    KEEP_WARM_FOLD(idleUnloadMillis = 5 * 60 * 1000L, label = "Fold 7 高速キャッシュ（5分保持）"),
    /** バランス型：60秒間未使用で自動アンロード */
    BALANCED(idleUnloadMillis = 60 * 1000L, label = "バランス（60秒保持）"),
    /** 省メモリ：音声入力終了ごとに即アンロード */
    LOW_MEMORY(idleUnloadMillis = 0L, label = "省メモリ（終了時即解放）"),
}

data class RecognitionPlan(
    val model: ModelId,
    val preview: Boolean = false,
    val useVad: Boolean = false,
) {
    init { require(model.isAsr) }
    val streaming get() = model == ModelId.NEMOTRON || preview
}

class SherpaOnnxAsrEngine(
    private val modelManager: ModelManager,
    private val numThreads: Int = 4,
) {
    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var online: OnlineRecognizer? = null
    private var vad: Vad? = null
    private var loaded: RecognitionPlan? = null

    private fun load(plan: RecognitionPlan) {
        if (loaded == plan) return
        releaseInternal()
        try {
            val id = plan.model
            check(modelManager.isInstalled(id)) { "音声モデルをモデル管理から導入してください" }
            val dir = modelManager.modelDir(id)
            if (id != ModelId.NEMOTRON) {
                val config = OfflineModelConfig(tokens = dir.resolve("tokens.txt").path, numThreads = numThreads)
                when (id) {
                    ModelId.PARAKEET -> config.nemo = OfflineNemoEncDecCtcModelConfig(
                        model = dir.resolve("model.int8.onnx").path,
                    )
                    ModelId.MOONSHINE_BASE_JA -> config.moonshine = OfflineMoonshineModelConfig(
                        encoder = dir.resolve("encoder_model.ort").path,
                        mergedDecoder = dir.resolve("decoder_model_merged.ort").path,
                    )
                    else -> error("未対応の音声モデルです")
                }
                recognizer = OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = config))
                if (plan.useVad) {
                    val file = checkNotNull(modelManager.resolveSingleModelFile(ModelId.SILERO_VAD))
                    vad = Vad(null, VadModelConfig(
                        sileroVadModelConfig = SileroVadModelConfig(
                            model = file.path, threshold = 0.45f, minSilenceDuration = 0.45f,
                            minSpeechDuration = 0.2f, windowSize = 512, maxSpeechDuration = 20f,
                        ),
                        sampleRate = 16000, numThreads = 2,
                    ))
                }
            }
            if (plan.streaming) {
                check(modelManager.isInstalled(ModelId.NEMOTRON)) { "Nemotron が未導入です" }
                val root = modelManager.modelDir(ModelId.NEMOTRON)
                val config = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = root.resolve("encoder.int8.onnx").path,
                        decoder = root.resolve("decoder.int8.onnx").path,
                        joiner = root.resolve("joiner.int8.onnx").path,
                    ),
                    tokens = root.resolve("tokens.txt").path, numThreads = numThreads,
                )
                online = OnlineRecognizer(null, OnlineRecognizerConfig(modelConfig = config, enableEndpoint = false))
            }
            loaded = plan
        } catch (failure: Throwable) {
            releaseInternal()
            throw failure
        }
    }

    private fun decode(samples: FloatArray): String {
        val rec = checkNotNull(recognizer)
        val stream = rec.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            rec.decode(stream)
            return cleanAsrOutput(rec.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    // 1録音の間はエンジンを占有し、設定変更・削除によるネイティブ解放と競合させない。
    suspend fun recognize(
        plan: RecognitionPlan,
        audio: ReceiveChannel<FloatArray>,
        onLoaded: () -> Unit = {},
        onPreview: (String) -> Unit = {},
    ): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            load(plan)
            currentCoroutineContext().ensureActive()
            val live = online
            val stream = live?.createStream()
            try {
                stream?.setOption("language", "ja")
                vad?.reset()
                onLoaded()
                val samples = FloatArray(16000 * 60)
                var count = 0
                val committed = mutableListOf<String>()
                var lastPreview = 0
                suspend fun drainVad() {
                    val detector = vad ?: return
                    while (!detector.empty()) {
                        currentCoroutineContext().ensureActive()
                        val text = decode(detector.front().samples)
                        detector.pop()
                        check(text.isNotBlank()) { "聞き取れない区間があります。発話区切りをオフにして再度お試しください。" }
                        committed.add(text)
                        if (live == null) onPreview(committed.joinToString(""))
                    }
                }
                for (chunk in audio) {
                    currentCoroutineContext().ensureActive()
                    chunk.copyInto(samples, count)
                    count += chunk.size
                    if (live != null && stream != null) {
                        stream.acceptWaveform(chunk, 16000)
                        while (live.isReady(stream)) {
                            live.decode(stream)
                            onPreview(cleanAsrOutput(live.getResult(stream).text))
                        }
                    } else if (plan.model == ModelId.MOONSHINE_BASE_JA && vad == null &&
                        count - lastPreview >= 19200) {
                        lastPreview = count
                        onPreview(decode(samples.copyOfRange(maxOf(0, count - 96000), count)))
                    }
                    vad?.acceptWaveform(chunk)
                    drainVad()
                }
                if (count < 3200 || samples.none { kotlin.math.abs(it) > 0.0001f }) return@withLock ""
                if (live != null && stream != null && plan.model == ModelId.NEMOTRON) {
                    // 最終チャンクと右文脈を無音で埋め、語尾を確定する。
                    stream.acceptWaveform(FloatArray(16000), 16000)
                    stream.inputFinished()
                    while (live.isReady(stream)) live.decode(stream)
                    return@withLock cleanAsrOutput(live.getResult(stream).text)
                }
                vad?.flush()
                drainVad()
                // 発話なしの判定後に全録音を渡すと、環境音から無関係な文章が生成される。
                if (vad != null) return@withLock committed.joinToString("")
                val recording = samples.copyOf(count)
                if (plan.model != ModelId.PARAKEET) return@withLock decode(recording)
                val parts = splitOnLongPauses(recording)
                val texts = parts.map {
                    currentCoroutineContext().ensureActive()
                    decode(it)
                }
                if (parts.size > 1 && texts.any { it.isBlank() }) decode(recording) else texts.joinToString("")
            } finally {
                stream?.release()
            }
        }
    }

    suspend fun release() = withContext(Dispatchers.IO) { mutex.withLock { releaseInternal() } }

    private fun releaseInternal() {
        vad?.release()
        vad = null
        online?.release()
        online = null
        recognizer?.release()
        recognizer = null
        loaded = null
    }

    companion object {
        // Parakeet は長い無音を挟むと前半を落とす場合がある。音声を捨てず、約1秒以上の静音の中央で区切る。
        internal fun splitOnLongPauses(samples: FloatArray): List<FloatArray> {
            val result = mutableListOf<FloatArray>()
            var start = 0
            var lastSound = -1
            for (i in samples.indices) {
                if (kotlin.math.abs(samples[i]) < 0.01f) continue
                if (lastSound >= 0 && i - lastSound >= 16000) {
                    val middle = (lastSound + i) / 2
                    result.add(samples.copyOfRange(start, middle))
                    start = middle
                }
                lastSound = i
            }
            if (start == 0) return listOf(samples)
            result.add(samples.copyOfRange(start, samples.size))
            return result
        }

        private val specialTagRegex = Regex("<\\|[^|]+\\|>")

        /**
         * 音声認識出力に含まれる特殊タグ (<|ja|>, <|endoftext|> 等) と余分な空白を除去する。
         */
        fun cleanAsrOutput(raw: String): String {
            return raw
                .replace(specialTagRegex, "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}
