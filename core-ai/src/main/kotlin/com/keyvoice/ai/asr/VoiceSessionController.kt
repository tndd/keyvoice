package com.keyvoice.ai.asr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt
import com.keyvoice.ai.llm.PolishResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

data class VoiceConfiguration(
    val plan: RecognitionPlan,
    val explicitPolish: (suspend (String, String) -> PolishResult)? = null,
    val autoPolish: Boolean = false,
    val polish: suspend (String, String) -> PolishResult,
)

sealed interface VoiceSessionState {
    data object Idle : VoiceSessionState
    data object LoadingModel : VoiceSessionState
    data class Listening(
        val partialText: String,
        val amplitude: Float,
        val isSpeechDetected: Boolean,
        val elapsedSeconds: Int,
        val levels: List<Float> = emptyList(),
    ) : VoiceSessionState

    data class Processing(val rawText: String) : VoiceSessionState
    data class Ready(
        val rawText: String,
        val polishedText: String,
        val status: String = "認識完了",
        val alternative: String = "",
        val processingMillis: Long = 0,
        val wasPolished: Boolean = false,
    ) : VoiceSessionState
    data class Error(val message: String) : VoiceSessionState
}

/**
 * AudioRecord + SherpaOnnxAsrEngine (+ Silero VAD) を連携して
 * リアルタイム感のあるローカル音声入力セッションを管理するコントローラ。
 */
class VoiceSessionController(
    private val context: Context,
    private val asrEngine: SherpaOnnxAsrEngine,
    private val configuration: suspend () -> VoiceConfiguration,
    private val allowReplay: Boolean = false,
    private val autoPolishByDefault: Boolean = true,
    private val unloadPolish: suspend () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<VoiceSessionState>(VoiceSessionState.Idle)
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()
    private var recordJob: Job? = null
    private var idleUnloadJob: Job? = null
    private var memoryPolicy = MemoryPolicy.KEEP_WARM_FOLD
    @Volatile private var stop = AtomicBoolean(false)
    @Volatile private var polishOnStopOverride: Boolean? = null

    fun setMemoryPolicy(policy: MemoryPolicy) { memoryPolicy = policy }

    // 比較画面だけで保持する。IME からの録音は残さない。
    private var previous: List<FloatArray>? = null
    val canReplay get() = previous != null
    fun startListening() = start(null)
    fun replay() { previous?.let { start(it) } }

    private fun start(replay: List<FloatArray>?) {
        if (recordJob?.isActive == true) return
        if (replay == null && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            _state.value = VoiceSessionState.Error("KeyVoice アプリからマイクを許可してください。")
            return
        }
        if (replay == null) previous = null
        idleUnloadJob?.cancel()
        val signal = AtomicBoolean(false)
        stop = signal
        polishOnStopOverride = null
        recordJob = scope.launch {
            var alternative = ""
            var started = System.nanoTime()
            _state.value = VoiceSessionState.LoadingModel
            try {
                val config = configuration()
                val raw = if (replay == null) {
                    val saved = if (allowReplay) mutableListOf<FloatArray>() else null
                    val result = capture(config.plan, signal, saved, { started = System.nanoTime() }) {
                        if (config.plan.preview) alternative = it
                    }
                    ensureActive()
                    previous = saved
                    result
                } else {
                    val chunks = Channel<FloatArray>(Channel.UNLIMITED)
                    replay.forEach { chunks.trySend(it) }
                    chunks.close()
                    _state.value = VoiceSessionState.Processing("")
                    asrEngine.recognize(config.plan, chunks)
                }
                ensureActive()
                check(raw.any { it.isLetterOrDigit() }) { "音声を聞き取れませんでした。もう一度お試しください。" }
                val shouldPolish = polishOnStopOverride ?: (replay != null || autoPolishByDefault || config.autoPolish)
                val result = if (shouldPolish) {
                    _state.value = VoiceSessionState.Processing(raw)
                    try {
                        if (polishOnStopOverride == true && config.explicitPolish != null) {
                            config.explicitPolish.invoke(raw, alternative)
                        } else {
                            config.polish(raw, alternative)
                        }
                    } catch (e: Exception) {
                        ensureActive()
                        PolishResult(raw, "整形失敗・原文")
                    }
                } else {
                    PolishResult(raw, "そのまま入力")
                }
                ensureActive()
                val label = buildString {
                    append(config.plan.model.displayName)
                    if (config.plan.preview) append(" + 逐次")
                    if (config.plan.useVad) append(" + VAD")
                    if (config.plan.pausePunctuation != PausePunctuationMode.OFF) append(" + 間→。")
                    append(" • " + result.status)
                }
                _state.value = VoiceSessionState.Ready(
                    rawText = raw,
                    polishedText = result.text,
                    status = label,
                    alternative = alternative.takeUnless { it == raw }.orEmpty(),
                    processingMillis = (System.nanoTime() - started) / 1_000_000,
                    wasPolished = shouldPolish && result.text != raw,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _state.value = VoiceSessionState.Error(e.message ?: "音声認識に失敗しました")
            } finally {
                if (isActive) scheduleIdleUnload()
            }
        }
    }

    private suspend fun capture(config: RecognitionPlan, signal: AtomicBoolean, saved: MutableList<FloatArray>?, onRecorded: () -> Unit, onAlternate: (String) -> Unit) = coroutineScope {
        val loaded = CompletableDeferred<Unit>()
        // 最大60秒（約3.84 MB）。推論が遅くても録音側をブロックせず、停止後に残りを処理する。
        val chunks = Channel<FloatArray>(Channel.UNLIMITED)
        launch(Dispatchers.IO) {
            loaded.await()
            try {
                record(signal, chunks, saved)
                onRecorded()
                currentCoroutineContext().ensureActive()
                _state.update { if (signal === stop) VoiceSessionState.Processing("") else it }
            } finally {
                chunks.close()
            }
        }
        asrEngine.recognize(config, chunks, onLoaded = { loaded.complete(Unit) }) { text ->
            onAlternate(text)
            _state.update { old ->
                if (signal === stop && old is VoiceSessionState.Listening) old.copy(partialText = text) else old
            }
        }
    }

    @Suppress("MissingPermission")
    private suspend fun record(signal: AtomicBoolean, chunks: Channel<FloatArray>, saved: MutableList<FloatArray>?) {
        val rate = 16000
        val format = AudioFormat.ENCODING_PCM_16BIT
        val mono = AudioFormat.CHANNEL_IN_MONO
        val min = AudioRecord.getMinBufferSize(rate, mono, format)
        check(min > 0) { "録音バッファを確保できません" }
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, mono, format, maxOf(min * 2, rate * 2))
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "マイクの初期化に失敗しました" }
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "録音を開始できません" }
            val buffer = ShortArray(512)
            var count = 0
            val levels = ArrayDeque<Float>(32)
            while (!signal.get() && count < rate * 60) {
                currentCoroutineContext().ensureActive()
                val n = recorder.read(buffer, 0, minOf(buffer.size, rate * 60 - count))
                check(n >= 0) { "マイクの読み取りに失敗しました" }
                if (n == 0) { delay(10); continue }
                val samples = FloatArray(n) { buffer[it] / 32768f }
                count += n
                val rms = sqrt(samples.sumOf { (it * it).toDouble() } / n)
                val amplitude = (rms * 5).toFloat().coerceAtMost(1f)
                // 約1秒分の実測値。-54〜-9 dBFS を表示域に広げ、小声の変化も残す。
                if (levels.size == 32) levels.removeFirst()
                levels.addLast(((20 * kotlin.math.log10(rms.coerceAtLeast(1e-6)) + 54) / 45)
                    .toFloat().coerceIn(0f, 1f))
                _state.update { old ->
                    if (signal.get() || signal !== stop) old else VoiceSessionState.Listening(
                        (old as? VoiceSessionState.Listening)?.partialText.orEmpty(), amplitude, amplitude > 0.12f, count / rate, levels.toList(),
                    )
                }
                saved?.add(samples)
                chunks.send(samples)
            }
        } finally {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            } finally {
                recorder.release()
            }
        }
    }

    fun stopListening(withPolish: Boolean? = null) {
        polishOnStopOverride = withPolish
        stop.set(true)
    }

    fun cancelSession() {
        val wasActive = recordJob?.isActive == true || _state.value != VoiceSessionState.Idle
        previous = null
        stop.set(true)
        stop = AtomicBoolean(true)
        recordJob?.cancel()
        recordJob = null
        if (wasActive) {
            resetToIdle()
        }
    }

    fun close() {
        cancelSession()
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        scope.cancel()
    }

    fun resetToIdle() {
        _state.value = VoiceSessionState.Idle
        scheduleIdleUnload()
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch {
            delay(memoryPolicy.idleUnloadMillis)
            asrEngine.release()
            unloadPolish()
        }
    }
}
