package com.keyvoice.ai.asr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
import com.keyvoice.ai.llm.PolishResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

data class VoiceConfiguration(
    val plan: RecognitionPlan,
    val autoPolish: Boolean = false,
    val polish: suspend (String, String) -> PolishResult,
)

sealed interface VoiceSessionState {
    data object Idle : VoiceSessionState
    data object LoadingModel : VoiceSessionState
    data class Listening(val partialText: String, val elapsedSeconds: Int) : VoiceSessionState

    data class Processing(val rawText: String) : VoiceSessionState
    data class Ready(
        val rawText: String,
        val polishedText: String,
        val status: String = "認識完了",
        val alternative: String = "",
        val processingMillis: Long = 0,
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
    private val unloadPolish: suspend () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<VoiceSessionState>(VoiceSessionState.Idle)
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()
    private var recordJob: Job? = null
    private var idleUnloadJob: Job? = null
    private var memoryPolicy = MemoryPolicy.KEEP_WARM_FOLD
    @Volatile private var stop = AtomicBoolean(false)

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
                // 整形するのは比較画面だけ。キーボードには認識した文をそのまま返す。
                val result = if (allowReplay && (replay != null || config.autoPolish)) {
                    _state.value = VoiceSessionState.Processing(raw)
                    try {
                        config.polish(raw, alternative)
                    } catch (e: Exception) {
                        ensureActive()
                        PolishResult(raw, "整形失敗・原文")
                    }
                } else PolishResult(raw, "そのまま入力")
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
        // 最大60秒（約3.84 MB）。推論が遅くても録音側をブロックせず、停止後に残りを処理する。
        val chunks = Channel<FloatArray>(Channel.UNLIMITED)
        launch(Dispatchers.IO) {
            try {
                record(signal, chunks, saved)
                onRecorded()
                currentCoroutineContext().ensureActive()
                _state.update { if (signal === stop) VoiceSessionState.Processing("") else it }
            } finally {
                chunks.close()
            }
        }
        asrEngine.recognize(config, chunks) { text ->
            onAlternate(text)
            _state.update { old ->
                if (signal === stop && old is VoiceSessionState.Listening) old.copy(partialText = text) else old
            }
        }
    }

    private suspend fun record(signal: AtomicBoolean, chunks: Channel<FloatArray>, saved: MutableList<FloatArray>?) {
        var count = 0
        readMicrophone(signal, maxSamples = 16000L * 60) { samples ->
            count += samples.size
            _state.update { old ->
                if (signal.get() || signal !== stop) old else VoiceSessionState.Listening(
                    (old as? VoiceSessionState.Listening)?.partialText.orEmpty(), count / 16000,
                )
            }
            saved?.add(samples)
            chunks.send(samples)
        }
    }

    fun stopListening() {
        if (_state.value is VoiceSessionState.Listening) stop.set(true)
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
