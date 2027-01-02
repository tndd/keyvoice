package com.keyvoice.ai.asr

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** 端末テストでマイクの代わりに録音済みの音声を流す。通常は null。 */
object MicrophoneTestSource {
    @Volatile
    var source: (suspend (AtomicBoolean, suspend (FloatArray) -> Unit) -> Unit)? = null
}

// 停止直後の再開時も、前の AudioRecord を解放してから次を開く。
private val microphoneLock = Mutex()

/** 16kHz モノラルで、[stop] が立つか [maxSamples] に達するまで録音する。権限は呼び出し側で確認する。 */
@Suppress("MissingPermission")
internal suspend fun readMicrophone(
    stop: AtomicBoolean,
    maxSamples: Long,
    onStarted: () -> Unit = {},
    onChunk: suspend (FloatArray) -> Unit,
) = microphoneLock.withLock {
    currentCoroutineContext().ensureActive()
    if (stop.get()) return@withLock
    MicrophoneTestSource.source?.let {
        onStarted()
        return@withLock it(stop, onChunk)
    }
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
        onStarted()
        val buffer = ShortArray(512)
        var count = 0L
        while (!stop.get() && count < maxSamples) {
            currentCoroutineContext().ensureActive()
            val n = recorder.read(buffer, 0, minOf(buffer.size.toLong(), maxSamples - count).toInt())
            check(n >= 0) { "マイクの読み取りに失敗しました" }
            if (n == 0) { delay(10); continue }
            count += n
            onChunk(FloatArray(n) { buffer[it] / 32768f })
        }
    } finally {
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } finally {
            recorder.release()
        }
    }
}

/** 波形に出す音量（0〜1）。-54〜-9 dBFS を表示域に広げ、小声の変化も残す。 */
internal fun displayLevel(samples: FloatArray): Float {
    val rms = kotlin.math.sqrt(samples.sumOf { (it * it).toDouble() } / samples.size)
    return ((20 * kotlin.math.log10(rms.coerceAtLeast(1e-6)) + 54) / 45).toFloat().coerceIn(0f, 1f)
}
