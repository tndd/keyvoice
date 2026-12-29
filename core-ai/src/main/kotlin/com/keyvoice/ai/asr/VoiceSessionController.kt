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

sealed interface VoiceSessionState {
    data object Idle : VoiceSessionState
    data object LoadingModel : VoiceSessionState
    data class Listening(
        val partialText: String,
        val amplitude: Float,
        val isSpeechDetected: Boolean,
        val elapsedSeconds: Int,
    ) : VoiceSessionState

    data class Processing(val rawText: String) : VoiceSessionState
    data class Ready(val rawText: String, val polishedText: String) : VoiceSessionState
    data class Error(val message: String) : VoiceSessionState
}

/**
 * AudioRecord + SherpaOnnxAsrEngine (+ Silero VAD) を連携して
 * リアルタイム感のあるローカル音声入力セッションを管理するコントローラ。
 */
class VoiceSessionController(
    private val context: Context,
    private val asrEngine: SherpaOnnxAsrEngine,
    private val postProcess: suspend (String) -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<VoiceSessionState>(VoiceSessionState.Idle)
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    private var recordJob: Job? = null
    private var idleUnloadJob: Job? = null
    private var memoryPolicy: MemoryPolicy = MemoryPolicy.KEEP_WARM_FOLD

    private val accumulatedSamples = ArrayList<Float>(16000 * 15)
    private val committedSegments = StringBuilder()

    @Volatile
    private var isRecordingFlag = false

    fun setMemoryPolicy(policy: MemoryPolicy) {
        memoryPolicy = policy
    }

    fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startListening() {
        if (isRecordingFlag) return
        idleUnloadJob?.cancel()

        if (!hasRecordPermission()) {
            _state.value = VoiceSessionState.Error("マイク権限が未許可です。KeyVoice アプリから許可してください。")
            return
        }

        if (!asrEngine.isModelAvailable()) {
            _state.value = VoiceSessionState.Error("音声認識モデル（Moonshine Base JA）が未インストールです。アプリからダウンロードしてください。")
            return
        }

        recordJob?.cancel()
        recordJob = scope.launch {
            _state.value = VoiceSessionState.LoadingModel
            val loadResult = asrEngine.ensureLoaded()
            if (loadResult.isFailure) {
                _state.value = VoiceSessionState.Error(
                    loadResult.exceptionOrNull()?.message ?: "音声モデルの起動に失敗しました"
                )
                return@launch
            }

            asrEngine.resetVad()
            accumulatedSamples.clear()
            committedSegments.clear()

            val sampleRate = 16000
            val minBufBytes = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBufBytes <= 0) {
                _state.value = VoiceSessionState.Error("この端末で音声録音バッファを確保できませんでした。")
                return@launch
            }

            val recorder = try {
                @Suppress("MissingPermission")
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBufBytes * 2, sampleRate * 2),
                )
            } catch (se: SecurityException) {
                _state.value = VoiceSessionState.Error("マイク権限エラー: ${se.message}")
                return@launch
            } catch (t: Throwable) {
                _state.value = VoiceSessionState.Error("録音初期化に失敗しました: ${t.message}")
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                _state.value = VoiceSessionState.Error("マイクの初期化に失敗しました。")
                return@launch
            }

            isRecordingFlag = true
            val startTimeMs = System.currentTimeMillis()
            var lastPreviewMs = startTimeMs
            val readBuf = ShortArray(512)

            try {
                recorder.startRecording()
                _state.value = VoiceSessionState.Listening(
                    partialText = "",
                    amplitude = 0f,
                    isSpeechDetected = false,
                    elapsedSeconds = 0,
                )

                while (isActive && isRecordingFlag) {
                    val readCount = recorder.read(readBuf, 0, readBuf.size)
                    if (readCount <= 0) {
                        delay(10)
                        continue
                    }

                    val floats = FloatArray(readCount)
                    var sumSq = 0.0
                    for (i in 0 until readCount) {
                        val f = readBuf[i] / 32768.0f
                        floats[i] = f
                        sumSq += f * f
                        accumulatedSamples.add(f)
                    }
                    // 最大60秒でバッファを安全上限に制限
                    if (accumulatedSamples.size > sampleRate * 60) {
                        isRecordingFlag = false
                        break
                    }

                    val rms = sqrt(sumSq / readCount).toFloat()
                    val amplitude = (rms * 5.0f).coerceIn(0f, 1f)
                    val (vadSpeech, completedSegments) = asrEngine.feedVadAndPopSegments(floats)

                    // VAD で確定した区間があれば即座に文字起こしして連結
                    for (seg in completedSegments) {
                        val res = asrEngine.transcribe(seg, sampleRate).getOrNull()
                        if (res != null && res.text.isNotBlank()) {
                            if (committedSegments.isNotEmpty()) committedSegments.append(" ")
                            committedSegments.append(res.text)
                        }
                    }

                    val now = System.currentTimeMillis()
                    var previewText = committedSegments.toString()
                    // 発話中も 1.2 秒ごとに最新 5 秒分をプレビュー認識してリアルタイム感を出す
                    if (now - lastPreviewMs >= 1200L && accumulatedSamples.size >= sampleRate / 2 && committedSegments.isEmpty()) {
                        lastPreviewMs = now
                        val tailSize = minOf(accumulatedSamples.size, sampleRate * 6)
                        val tailStart = accumulatedSamples.size - tailSize
                        val previewSlice = FloatArray(tailSize) { idx -> accumulatedSamples[tailStart + idx] }
                        val partial = asrEngine.transcribe(previewSlice, sampleRate).getOrNull()?.text.orEmpty()
                        if (partial.isNotBlank()) {
                            previewText = partial
                        }
                    }

                    _state.value = VoiceSessionState.Listening(
                        partialText = previewText,
                        amplitude = amplitude,
                        isSpeechDetected = vadSpeech || amplitude > 0.12f,
                        elapsedSeconds = ((now - startTimeMs) / 1000L).toInt(),
                    )
                }
            } catch (t: Throwable) {
                _state.value = VoiceSessionState.Error("録音中にエラーが発生しました: ${t.message}")
                return@launch
            } finally {
                isRecordingFlag = false
                try {
                    recorder.stop()
                } catch (_: Throwable) {
                }
                recorder.release()
            }

            finalizeTranscription(sampleRate)
        }
    }

    fun stopListening() {
        isRecordingFlag = false
    }

    fun cancelSession() {
        isRecordingFlag = false
        recordJob?.cancel()
        accumulatedSamples.clear()
        committedSegments.clear()
        _state.value = VoiceSessionState.Idle
        scheduleIdleUnload()
    }

    fun resetToIdle() {
        _state.value = VoiceSessionState.Idle
        scheduleIdleUnload()
    }

    private suspend fun finalizeTranscription(sampleRate: Int) {
        _state.value = VoiceSessionState.Processing(committedSegments.toString())

        val flushedSegments = asrEngine.flushVadAndPopSegments()
        for (seg in flushedSegments) {
            val res = asrEngine.transcribe(seg, sampleRate).getOrNull()
            if (res != null && res.text.isNotBlank()) {
                if (committedSegments.isNotEmpty()) committedSegments.append(" ")
                committedSegments.append(res.text)
            }
        }

        // VAD 未導入または VAD が短発話を逃した場合は全録音バッファを一括認識
        val rawText = if (committedSegments.isNotBlank()) {
            committedSegments.toString().trim()
        } else if (accumulatedSamples.size >= sampleRate / 5) {
            val fullArray = FloatArray(accumulatedSamples.size) { accumulatedSamples[it] }
            asrEngine.transcribe(fullArray, sampleRate).getOrNull()?.text.orEmpty()
        } else {
            ""
        }

        accumulatedSamples.clear()

        if (rawText.isBlank()) {
            _state.value = VoiceSessionState.Error("音声を聞き取れませんでした。もう一度お試しください。")
            scheduleIdleUnload()
            return
        }

        _state.value = VoiceSessionState.Processing(rawText)
        val polished = try {
            postProcess(rawText).ifBlank { rawText }
        } catch (_: Throwable) {
            rawText
        }

        _state.value = VoiceSessionState.Ready(
            rawText = rawText,
            polishedText = polished,
        )
        scheduleIdleUnload()
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        val policy = memoryPolicy
        idleUnloadJob = scope.launch {
            if (policy.idleUnloadMillis > 0L) {
                delay(policy.idleUnloadMillis)
            }
            asrEngine.unloadIfIdle(policy)
        }
    }
}
