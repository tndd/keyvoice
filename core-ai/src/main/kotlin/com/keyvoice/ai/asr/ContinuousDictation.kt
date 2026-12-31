package com.keyvoice.ai.asr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.keyvoice.ai.model.ModelId
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 話した区切りごとに文字を渡し続ける音声入力。開始・停止は main スレッドから呼ぶ。 */
class ContinuousDictation(
    private val context: Context,
    private val engine: SherpaOnnxAsrEngine,
    private val onActive: (Boolean) -> Unit,
    private val onText: (String) -> Unit,
    private val onMessage: (String) -> Unit,
    private val onFinished: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var recording: AtomicBoolean? = null
    val isActive get() = recording?.get() == false

    fun start(model: ModelId) {
        if (isActive) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onMessage("KeyVoice アプリからマイクを許可してください。")
            return
        }
        val stop = AtomicBoolean(false)
        recording = stop
        onActive(true)
        val previous = job
        job = scope.launch {
            try {
                // 直前の区切りを入力し終えてから次を始め、順序を保つ。
                previous?.join()
                run(model, stop)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage(e.message ?: "音声認識に失敗しました")
            } finally {
                stop.set(true)
                if (recording === stop) onActive(false)
                onFinished()
            }
        }
    }

    private suspend fun run(model: ModelId, stop: AtomicBoolean) = coroutineScope {
        val chunks = Channel<FloatArray>(Channel.UNLIMITED)
        val loaded = CompletableDeferred<Unit>()
        launch(Dispatchers.IO) {
            loaded.await()
            try {
                readMicrophone(stop, Long.MAX_VALUE) { chunks.send(it) }
            } finally {
                chunks.close()
            }
        }
        engine.recognizeUtterances(
            model, chunks, SILENCE_LIMIT_SECONDS,
            onSilenceLimit = {
                stop.set(true)
                scope.launch { onMessage("無音が続いたため音声入力を終了しました") }
            },
            onLoaded = { loaded.complete(Unit) },
        ) { text ->
            withContext(Dispatchers.Main.immediate) {
                ensureActive()
                onText(text)
            }
        }
    }

    /** 録音を止め、話し終えた分は入力する。 */
    fun stop() {
        if (!isActive) return
        recording?.set(true)
        onActive(false)
    }

    /** 認識待ちの分も捨てる。 */
    fun cancel() {
        val wasActive = isActive
        recording?.set(true)
        job?.cancel()
        if (wasActive) onActive(false)
    }

    fun close() {
        cancel()
        scope.cancel()
    }

    private companion object {
        const val SILENCE_LIMIT_SECONDS = 60
    }
}
