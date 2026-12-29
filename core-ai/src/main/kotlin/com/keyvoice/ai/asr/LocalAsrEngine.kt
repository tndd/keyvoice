package com.keyvoice.ai.asr

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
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

data class AsrResult(
    val text: String,
    val detectedLang: String = "",
    val durationMs: Long = 0L,
)

/**
 * sherpa-onnx (SenseVoice Small + Silero VAD) を用いた完全オフライン音声認識エンジン。
 */
class SherpaOnnxAsrEngine(
    private val modelManager: ModelManager,
    private val numThreads: Int = 4,
) {
    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var vad: Vad? = null

    @Volatile
    var lastUsedAtMs: Long = 0L
        private set

    fun isModelAvailable(): Boolean = modelManager.resolveSenseVoiceFiles() != null

    fun isLoaded(): Boolean = recognizer != null

    suspend fun ensureLoaded(): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (recognizer != null) {
                lastUsedAtMs = System.currentTimeMillis()
                return@withLock Result.success(Unit)
            }
            val files = modelManager.resolveSenseVoiceFiles()
                ?: return@withLock Result.failure(
                    IllegalStateException("SenseVoice モデルが未ダウンロードです。KeyVoice アプリからダウンロードしてください。")
                )

            try {
                val senseVoiceConfig = OfflineSenseVoiceModelConfig(
                    model = files.first.absolutePath,
                    language = "ja",
                    useInverseTextNormalization = true,
                )
                val modelConfig = OfflineModelConfig(
                    senseVoice = senseVoiceConfig,
                    tokens = files.second.absolutePath,
                    numThreads = numThreads,
                    debug = false,
                    provider = "cpu",
                )
                val config = OfflineRecognizerConfig(modelConfig = modelConfig)
                recognizer = OfflineRecognizer(assetManager = null, config = config)

                // Silero VAD があれば同時に初期化
                modelManager.resolveSingleModelFile(ModelId.SILERO_VAD)?.let { vadFile ->
                    val sileroConfig = SileroVadModelConfig(
                        model = vadFile.absolutePath,
                        threshold = 0.45f,
                        minSilenceDuration = 0.45f,
                        minSpeechDuration = 0.2f,
                        windowSize = 512,
                        maxSpeechDuration = 20.0f,
                    )
                    val vadConfig = VadModelConfig(
                        sileroVadModelConfig = sileroConfig,
                        sampleRate = 16000,
                        numThreads = 2,
                        provider = "cpu",
                        debug = false,
                    )
                    vad = Vad(assetManager = null, config = vadConfig)
                }

                lastUsedAtMs = System.currentTimeMillis()
                Result.success(Unit)
            } catch (t: Throwable) {
                releaseInternal()
                Result.failure(IllegalStateException("音声モデルの読み込みに失敗しました: ${t.message}", t))
            }
        }
    }

    suspend fun transcribe(samples: FloatArray, sampleRate: Int = 16000): Result<AsrResult> =
        withContext(Dispatchers.Default) {
            if (samples.isEmpty()) {
                return@withContext Result.success(AsrResult(""))
            }
            val loadRes = ensureLoaded()
            if (loadRes.isFailure) {
                return@withContext Result.failure(loadRes.exceptionOrNull()!!)
            }

            mutex.withLock {
                val rec = recognizer
                    ?: return@withContext Result.failure(IllegalStateException("Recognizer が初期化されていません"))
                val startMs = System.currentTimeMillis()
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(samples, sampleRate)
                    rec.decode(stream)
                    val raw = rec.getResult(stream)
                    val cleaned = cleanSenseVoiceOutput(raw.text)
                    lastUsedAtMs = System.currentTimeMillis()
                    Result.success(
                        AsrResult(
                            text = cleaned,
                            detectedLang = raw.lang,
                            durationMs = System.currentTimeMillis() - startMs,
                        )
                    )
                } catch (t: Throwable) {
                    Result.failure(t)
                } finally {
                    stream.release()
                }
            }
        }

    suspend fun feedVadAndPopSegments(chunk: FloatArray): Pair<Boolean, List<FloatArray>> =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                val activeVad = vad ?: return@withLock (false to emptyList())
                activeVad.acceptWaveform(chunk)
                val speaking = activeVad.isSpeechDetected()
                val segments = ArrayList<FloatArray>()
                while (!activeVad.empty()) {
                    segments.add(activeVad.front().samples)
                    activeVad.pop()
                }
                speaking to segments
            }
        }

    suspend fun flushVadAndPopSegments(): List<FloatArray> = withContext(Dispatchers.Default) {
        mutex.withLock {
            val activeVad = vad ?: return@withLock emptyList()
            activeVad.flush()
            val segments = ArrayList<FloatArray>()
            while (!activeVad.empty()) {
                segments.add(activeVad.front().samples)
                activeVad.pop()
            }
            activeVad.reset()
            segments
        }
    }

    suspend fun resetVad() {
        mutex.withLock {
            vad?.reset()
        }
    }

    suspend fun unloadIfIdle(policy: MemoryPolicy) {
        if (policy.idleUnloadMillis == 0L) {
            release()
            return
        }
        val elapsed = System.currentTimeMillis() - lastUsedAtMs
        if (elapsed >= policy.idleUnloadMillis) {
            release()
        }
    }

    suspend fun release() = withContext(Dispatchers.IO) {
        mutex.withLock {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        try {
            vad?.release()
        } catch (_: Throwable) {
        }
        vad = null
        try {
            recognizer?.release()
        } catch (_: Throwable) {
        }
        recognizer = null
    }

    companion object {
        private val senseVoiceTagRegex = Regex("<\\|[^|]+\\|>")

        /**
         * SenseVoice の出力に含まれる特殊タグ (<|ja|>, <|NEUTRAL|>, <|Speech|> 等) を除去する。
         */
        fun cleanSenseVoiceOutput(raw: String): String {
            return raw
                .replace(senseVoiceTagRegex, "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}
