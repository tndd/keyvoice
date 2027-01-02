package com.keyvoice.ai.asr

import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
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
    /** 速度優先：一定時間キャッシュしマイク押下直後の待ち時間をなくす */
    KEEP_WARM_FOLD(idleUnloadMillis = 5 * 60 * 1000L, label = "速度優先（5分保持）"),
    /** バランス型：60秒間未使用で自動アンロード */
    BALANCED(idleUnloadMillis = 60 * 1000L, label = "バランス（60秒保持）"),
    /** 省メモリ：音声入力終了ごとに即アンロード */
    LOW_MEMORY(idleUnloadMillis = 0L, label = "省メモリ（終了時即解放）"),
}

/**
 * 発話中の「間（無音ポーズ）」を自動で句点「。」へ変換するモード。
 * リアルタイム音声認識（Nemotron）およびオフライン無音分割（Parakeet / Silero VAD）で利用する。
 */
enum class PausePunctuationMode(
    val label: String,
    val description: String,
    val silenceSeconds: Float,
) {
    OFF("オフ", "間による自動句点を行わない", 0f),
    SHORT("短め（0.65秒）", "短い息継ぎでも「。」で区切る", 0.65f),
    STANDARD("標準（0.95秒）", "自然な間で「。」を自動挿入（推奨）", 0.95f),
    LONG("長め（1.35秒）", "長めのポーズのときだけ「。」を挿入", 1.35f),
}

data class RecognitionPlan(
    val model: ModelId,
    val preview: Boolean = false,
    val useVad: Boolean = false,
    val pausePunctuation: PausePunctuationMode = PausePunctuationMode.OFF,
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
    @Volatile
    private var loaded: RecognitionPlan? = null

    private fun load(plan: RecognitionPlan) {
        if (loaded == plan) return
        releaseInternal()
        try {
            val id = plan.model
            check(modelManager.isInstalled(id)) { "音声モデルをモデル管理から導入してください" }
            val dir = modelManager.modelDir(id)
            if (id == ModelId.TINYASR) {
                TinyAsr.load(dir)
                loaded = plan
                return
            }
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
                val endpointEnabled = plan.pausePunctuation != PausePunctuationMode.OFF
                val endpointConfig = if (endpointEnabled) {
                    EndpointConfig(
                        rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 3.5f, minUtteranceLength = 0f),
                        rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = plan.pausePunctuation.silenceSeconds, minUtteranceLength = 0f),
                        rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0f, minUtteranceLength = 25f),
                    )
                } else {
                    EndpointConfig()
                }
                online = OnlineRecognizer(
                    null,
                    OnlineRecognizerConfig(
                        modelConfig = config,
                        endpointConfig = endpointConfig,
                        enableEndpoint = endpointEnabled,
                    ),
                )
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
                val lead = if (vad != null) SpeechLead() else null
                onLoaded()
                val samples = FloatArray(16000 * 60)
                var count = 0
                val committed = mutableListOf<String>()
                val liveCommitted = mutableListOf<String>()
                val pausePunct = plan.pausePunctuation != PausePunctuationMode.OFF
                var lastPreview = 0
                suspend fun drainVad() {
                    val detector = vad ?: return
                    while (!detector.empty()) {
                        currentCoroutineContext().ensureActive()
                        val speech = detector.front()
                        detector.pop()
                        val text = decode(checkNotNull(lead).extend(speech.start.toLong(), speech.samples))
                        // 環境音・咳などで VAD が反応して空文字になった区間はクラッシュさせず静かにスキップ
                        if (text.isBlank()) continue
                        committed.add(text)
                        if (live == null) {
                            val previewText = if (pausePunct) buildPunctuatedSegments(committed) else committed.joinToString("")
                            onPreview(previewText)
                        }
                    }
                }
                for (chunk in audio) {
                    currentCoroutineContext().ensureActive()
                    val copyLen = minOf(chunk.size, samples.size - count)
                    if (copyLen > 0) {
                        chunk.copyInto(samples, count, 0, copyLen)
                        count += copyLen
                    }
                    if (live != null && stream != null) {
                        stream.acceptWaveform(chunk, 16000)
                        while (live.isReady(stream)) {
                            live.decode(stream)
                        }
                        val currentText = cleanAsrOutput(live.getResult(stream).text)
                        if (pausePunct && live.isEndpoint(stream)) {
                            if (currentText.isNotBlank()) {
                                liveCommitted.add(appendPeriodIfNeeded(currentText))
                            }
                            live.reset(stream)
                            stream.setOption("language", "ja")
                            onPreview(liveCommitted.joinToString(""))
                        } else {
                            onPreview((liveCommitted + currentText).filter { it.isNotBlank() }.joinToString(""))
                        }
                    } else if (plan.model == ModelId.MOONSHINE_BASE_JA && vad == null &&
                        count - lastPreview >= 19200) {
                        lastPreview = count
                        onPreview(decode(samples.copyOfRange(maxOf(0, count - 96000), count)))
                    }
                    lead?.add(chunk)
                    vad?.acceptWaveform(chunk)
                    drainVad()
                }
                val hasSignal = count >= 3200 && (0 until count).any { kotlin.math.abs(samples[it]) > 0.0001f }
                if (!hasSignal) return@withLock ""
                if (live != null && stream != null) {
                    // 最終チャンクと右文脈を無音で埋め、語尾を確定する。
                    stream.acceptWaveform(FloatArray(16000), 16000)
                    stream.inputFinished()
                    while (live.isReady(stream)) live.decode(stream)
                    val tail = cleanAsrOutput(live.getResult(stream).text)
                    val segments = (liveCommitted + tail).filter { it.isNotBlank() }
                    val streamingText = if (pausePunct) buildPunctuatedSegments(segments) else segments.joinToString("")
                    if (plan.model == ModelId.NEMOTRON) return@withLock streamingText
                    onPreview(streamingText)
                }
                vad?.flush()
                drainVad()
                // 発話なしの判定後に全録音を渡すと、環境音から無関係な文章が生成される。
                if (vad != null) {
                    return@withLock if (pausePunct) buildPunctuatedSegments(committed) else committed.joinToString("")
                }
                val recording = samples.copyOf(count)
                if (plan.model == ModelId.TINYASR) return@withLock TinyAsr.recognizeRecording(recording)
                if (plan.model != ModelId.PARAKEET) {
                    val decoded = decode(recording)
                    return@withLock if (pausePunct) appendPeriodIfNeeded(decoded) else decoded
                }
                val silenceSamples = if (pausePunct) {
                    (16000f * plan.pausePunctuation.silenceSeconds).toInt().coerceAtLeast(8000)
                } else {
                    16000
                }
                val parts = splitOnLongPauses(recording, minSilenceSamples = silenceSamples)
                val texts = parts.map {
                    currentCoroutineContext().ensureActive()
                    decode(it)
                }
                if (parts.size > 1 && texts.any { it.isBlank() }) {
                    val decoded = decode(recording)
                    if (pausePunct) appendPeriodIfNeeded(decoded) else decoded
                } else {
                    if (pausePunct) buildPunctuatedSegments(texts) else texts.joinToString("")
                }
            } finally {
                stream?.release()
            }
        }
    }

    val isLoaded get() = loaded != null

    /** 最初の認識を待たせないよう、先に読み込む。 */
    suspend fun prepare(model: ModelId) = withContext(Dispatchers.Default) {
        mutex.withLock { load(RecognitionPlan(model)) }
    }

    /** 区切り済みの発話 [samples] を一括認識する。 */
    suspend fun recognizeUtterance(model: ModelId, samples: FloatArray): String = withContext(Dispatchers.Default) {
        require(model != ModelId.NEMOTRON)
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            load(RecognitionPlan(model))
            if (model == ModelId.TINYASR) TinyAsr.recognize(samples) else decode(samples)
        }
    }

    /**
     * 発話の区切りごとに一括認識して、文とその音声を [onText] へ渡す。[audio] が閉じるまで続ける。
     * 無音が [silenceLimitSeconds] 続いたら [onSilenceLimit] を一度呼ぶ。
     */
    suspend fun recognizeUtterances(
        model: ModelId,
        audio: ReceiveChannel<FloatArray>,
        silenceLimitSeconds: Int,
        onSilenceLimit: () -> Unit,
        onText: suspend (String, FloatArray) -> Unit,
    ) = withContext(Dispatchers.Default) {
        require(model != ModelId.NEMOTRON)
        mutex.withLock {
            load(RecognitionPlan(model))
            val file = modelManager.resolveSingleModelFile(ModelId.SILERO_VAD)?.takeIf { it.isFile }
                ?: modelManager.modelDir(ModelId.TINYASR).resolve("silero_vad.onnx")
            check(file.isFile) { "発話の区切りに使う Silero VAD をモデル管理から導入してください" }
            val detector = Vad(null, VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = file.path, threshold = 0.45f, minSilenceDuration = 0.6f,
                    minSpeechDuration = 0.2f, windowSize = 512, maxSpeechDuration = 20f,
                ),
                sampleRate = 16000, numThreads = 1,
            ))
            try {
                val lead = SpeechLead()
                var silent = 0
                var limited = false
                suspend fun drain() {
                    while (!detector.empty()) {
                        currentCoroutineContext().ensureActive()
                        val speech = detector.front()
                        detector.pop()
                        val samples = lead.extend(speech.start.toLong(), speech.samples)
                        val text = if (model == ModelId.TINYASR) TinyAsr.recognize(samples) else decode(samples)
                        currentCoroutineContext().ensureActive()
                        if (text.any { it.isLetterOrDigit() }) onText(text, samples)
                    }
                }
                for (chunk in audio) {
                    lead.add(chunk)
                    detector.acceptWaveform(chunk)
                    silent = if (detector.isSpeechDetected()) 0 else silent + chunk.size
                    if (!limited && silent >= silenceLimitSeconds * 16000) {
                        limited = true
                        onSilenceLimit()
                    }
                    drain()
                }
                detector.flush()
                drain()
            } finally {
                detector.release()
            }
        }
    }

    suspend fun release() = withContext(Dispatchers.IO) { mutex.withLock { releaseInternal() } }

    private fun releaseInternal() {
        if (loaded?.model == ModelId.TINYASR) TinyAsr.release()
        vad?.release()
        vad = null
        online?.release()
        online = null
        recognizer?.release()
        recognizer = null
        loaded = null
    }

    companion object {
        private const val TERMINAL_PUNCTUATION = "。！？!?…、,.：:"

        /**
         * セグメント末尾に句点「。」がなければ補完する。
         */
        fun appendPeriodIfNeeded(text: String): String {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.last() in TERMINAL_PUNCTUATION) trimmed else "$trimmed。"
        }

        /**
         * 間で区切られた発話セグメント群に句点「。」を補完して結合する。
         */
        fun buildPunctuatedSegments(segments: List<String>): String {
            return segments
                .mapNotNull { seg -> appendPeriodIfNeeded(seg).takeIf { it.isNotEmpty() } }
                .joinToString("")
        }

        // Parakeet は長い無音を挟むと前半を落とす場合がある。音声を捨てず、20ms フレーム RMS で静音の中央を検出して区切る。
        internal fun splitOnLongPauses(
            samples: FloatArray,
            minSilenceSamples: Int = 16000,
        ): List<FloatArray> {
            val frameSize = 320 // 20ms @ 16kHz
            if (samples.size < minSilenceSamples + frameSize * 2) return listOf(samples)

            val frameCount = (samples.size + frameSize - 1) / frameSize
            val energy = FloatArray(frameCount)
            for (f in 0 until frameCount) {
                val start = f * frameSize
                val end = minOf(start + frameSize, samples.size)
                var sumSq = 0.0
                var peak = 0f
                for (i in start until end) {
                    val v = samples[i]
                    val av = kotlin.math.abs(v)
                    if (av > peak) peak = av
                    sumSq += v.toDouble() * v.toDouble()
                }
                val rms = kotlin.math.sqrt(sumSq / (end - start)).toFloat()
                // 短い子音破裂音も落とさないよう RMS とピークのハイブリッド指標を使う
                energy[f] = maxOf(rms, peak * 0.2f)
            }

            // 下位20%フレームを環境ノイズフロアの目安として動的閾値を決定
            val sortedEnergy = energy.copyOf().apply { sort() }
            val noiseFloor = sortedEnergy[(frameCount * 0.2f).toInt().coerceIn(0, frameCount - 1)]
            val speechThreshold = maxOf(0.008f, noiseFloor * 2.2f).coerceAtMost(0.035f)
            val minSilenceFrames = (minSilenceSamples / frameSize).coerceAtLeast(1)

            val result = mutableListOf<FloatArray>()
            var segmentStart = 0
            var lastSpeechFrame = -1
            for (f in 0 until frameCount) {
                if (energy[f] < speechThreshold) continue
                if (lastSpeechFrame >= 0 && (f - lastSpeechFrame) >= minSilenceFrames) {
                    val midFrame = (lastSpeechFrame + f) / 2
                    val midSample = (midFrame * frameSize).coerceIn(segmentStart + 1, samples.size - 1)
                    result.add(samples.copyOfRange(segmentStart, midSample))
                    segmentStart = midSample
                }
                lastSpeechFrame = f
            }
            if (segmentStart == 0) return listOf(samples)
            result.add(samples.copyOfRange(segmentStart, samples.size))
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
