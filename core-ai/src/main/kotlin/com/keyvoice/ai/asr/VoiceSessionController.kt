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
    val variants: (suspend (String, String) -> List<String>)? = null,
    val autoPolish: Boolean = false,
    val polish: suspend (String, String) -> PolishResult,
)

internal enum class VoiceFinish { SEND, REVIEW, CONVERT, CONFIGURED }

sealed interface VoiceSessionState {
    data class Review(
        val raw: String,
        val variants: List<String>?,
        val choose: (String?) -> Unit,
    ) : VoiceSessionState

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
    private var finish = VoiceFinish.SEND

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
        finish = if (allowReplay) VoiceFinish.CONFIGURED else VoiceFinish.REVIEW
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
                val result = when (finish) {
                    VoiceFinish.CONFIGURED -> {
                        if (replay != null || autoPolishByDefault || config.autoPolish) {
                            _state.value = VoiceSessionState.Processing(raw)
                            try {
                                config.polish(raw, alternative)
                            } catch (e: Exception) {
                                ensureActive()
                                PolishResult(raw, "整形失敗・原文")
                            }
                        } else PolishResult(raw, "そのまま入力")
                    }
                    else -> resolveSpeech(raw, finish, { config.variants?.invoke(raw, alternative).orEmpty() }) {
                        _state.value = it
                    }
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
                    wasPolished = result.text != raw,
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

    fun stopListening(withPolish: Boolean? = null) = finishRecording(when (withPolish) {
        false -> VoiceFinish.SEND
        true -> VoiceFinish.CONVERT
        null -> VoiceFinish.CONFIGURED
    })

    fun reviewRecording() = finishRecording(VoiceFinish.REVIEW)

    private fun finishRecording(choice: VoiceFinish) {
        if (stop.get() || _state.value !is VoiceSessionState.Listening) return
        finish = choice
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

/** 確定前の選択は録音ジョブと同じ寿命にし、入力先変更後に結果を持ち越さない。 */
internal suspend fun resolveSpeech(
    raw: String,
    finish: VoiceFinish,
    generate: suspend () -> List<String>,
    publish: (VoiceSessionState) -> Unit,
): PolishResult {
    suspend fun choose(variants: List<String>?): String? {
        val answer = CompletableDeferred<String?>()
        publish(VoiceSessionState.Review(raw, variants) { answer.complete(it) })
        return answer.await()
    }
    val original = PolishResult(raw, "そのまま入力")
    if (finish == VoiceFinish.SEND || finish == VoiceFinish.REVIEW && choose(null) != null) return original
    publish(VoiceSessionState.Processing(raw))
    val variants = try {
        generate()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        emptyList()
    }
    currentCoroutineContext().ensureActive()
    val selection = choose(variants)
    return if (selection == null || selection !in variants) original else PolishResult(selection, "AI変換")
}
