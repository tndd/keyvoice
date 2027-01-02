package com.keyvoice.ai.asr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.keyvoice.ai.model.ModelId
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 話した区切りごとに文字を渡し続ける音声入力。開始・停止は main スレッドから呼ぶ。 */
class ContinuousDictation(
    private val context: Context,
    private val engine: SherpaOnnxAsrEngine,
    private val onActive: (Boolean) -> Unit,
    /** 認識した文と、その音声、使ったモデル。 */
    private val onText: (String, FloatArray, ModelId) -> Unit,
    private val onMessage: (String) -> Unit,
    private val onFinished: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var recording: AtomicBoolean? = null
    val isActive get() = recording?.get() == false

    private val _levels = MutableStateFlow(emptyList<Float>())
    /** 直近の音量（古い順）。録音していない間は空。 */
    val levels = _levels.asStateFlow()

    fun start(selectModel: suspend () -> ModelId?) {
        if (isActive) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onMessage("KeyVoice アプリからマイクを許可してください。")
            return
        }
        val stop = AtomicBoolean(false)
        recording = stop
        val previous = job
        job = scope.launch {
            try {
                captureDictation(stop, onStarted = {
                    scope.launch { if (recording === stop && !stop.get()) onActive(true) }
                }, onSamples = { samples ->
                    if (recording === stop && !stop.get()) {
                        _levels.update { (it + displayLevel(samples)).takeLast(LEVEL_COUNT) }
                    }
                }) { chunks ->
                    // 録音を続けながら直前の認識を待ち、入力順を保つ。
                    previous?.join()
                    val model = checkNotNull(selectModel()) {
                        "モデル管理から TinyASR などの音声認識モデルを導入してください"
                    }
                    recognize(model, chunks, stop)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage(e.message ?: "音声認識に失敗しました")
            } finally {
                stop.set(true)
                if (recording === stop) {
                    _levels.value = emptyList()
                    onActive(false)
                    onFinished()
                }
            }
        }
    }

    private suspend fun recognize(model: ModelId, chunks: ReceiveChannel<FloatArray>, stop: AtomicBoolean) {
        engine.recognizeUtterances(
            model, chunks, SILENCE_LIMIT_SECONDS,
            onSilenceLimit = {
                stop.set(true)
                scope.launch { onMessage("無音が続いたため音声入力を終了しました") }
            },
        ) { text, samples ->
            withContext(Dispatchers.Main.immediate) {
                ensureActive()
                onText(text, samples, model)
            }
        }
    }

    /** 録音を止め、話し終えた分は入力する。 */
    fun stop() {
        if (!isActive) return
        recording?.set(true)
        _levels.value = emptyList()
        onActive(false)
    }

    /** 認識待ちの分も捨てる。 */
    fun cancel() {
        val wasActive = isActive
        recording?.set(true)
        // 再開直後は前の認識がまだ走っている。入力欄を離れる際は両方とも破棄する。
        scope.coroutineContext.cancelChildren()
        _levels.value = emptyList()
        if (wasActive) onActive(false)
    }

    fun close() {
        cancel()
        scope.cancel()
    }

    private companion object {
        const val SILENCE_LIMIT_SECONDS = 60
        const val LEVEL_COUNT = 14
    }
}

/** モデル準備中も冒頭から保存する。512サンプル単位で最大60秒分（約3.84 MB）。 */
internal suspend fun captureDictation(
    stop: AtomicBoolean,
    onStarted: () -> Unit,
    onSamples: (FloatArray) -> Unit = {},
    recognize: suspend (ReceiveChannel<FloatArray>) -> Unit,
) = coroutineScope {
    val chunks = Channel<FloatArray>(16000 * 60 / 512)
    val recorder = launch(Dispatchers.IO) {
        try {
            readMicrophone(stop, Long.MAX_VALUE, onStarted) {
                ensureActive()
                onSamples(it)
                check(chunks.trySend(it).isSuccess) { "音声認識が追いつかないため録音を停止しました" }
            }
        } finally {
            chunks.close()
        }
    }
    try {
        recognize(chunks)
    } finally {
        recorder.cancel()
    }
}
