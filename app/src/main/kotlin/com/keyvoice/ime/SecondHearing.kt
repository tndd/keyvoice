package com.keyvoice.ime

import android.app.ActivityManager
import android.content.Context
import com.keyvoice.ai.asr.MemoryPolicy
import com.keyvoice.ai.asr.SherpaOnnxAsrEngine
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ai.model.ModelManager
import com.keyvoice.ime.data.KeyVoiceSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 連続音声入力の区切りを、別の認識モデルで裏で聞き直す。
 * 読みごと崩れた誤りは文字だけからは直せないが、別のモデルは別の所を間違えるので、正しい語が残りやすい。
 */
internal class SecondHearing(
    private val context: Context,
    private val scope: CoroutineScope,
    private val modelManager: ModelManager,
    private val requiredMemory: Long = REQUIRED_MEMORY,
    private val settings: suspend () -> KeyVoiceSettings,
) {
    private val engine = SherpaOnnxAsrEngine(modelManager, numThreads = 2)
    private var latest: Pair<String, Deferred<String?>>? = null
    private var unload: Job? = null
    /** 読み込み中か読み込み済み。空きメモリは読み込みで減るので、始めた後は調べ直さない。 */
    @Volatile
    private var admitted = false

    /** 話し始めたら、先にモデルを読み込んでおく。 */
    fun prepare(used: ModelId) {
        scope.launch {
            val model = model(used) ?: return@launch
            try {
                runCatching { engine.prepare(model) }
            } finally {
                scheduleUnload()
            }
        }
    }

    /** [raw] と認識した [samples] を聞き直し始める。前の区切りの分は捨てる。 */
    @Synchronized
    fun start(raw: String, samples: FloatArray, used: ModelId) {
        latest?.second?.cancel()
        unload?.cancel()
        latest = raw to scope.async {
            val model = model(used)
            if (model == null) {
                // 使わなくなったら、読み込み済みの分を持ち続けない。
                if (admitted) release()
                return@async null
            }
            try {
                runCatching { engine.recognizeUtterance(model, samples) }.getOrNull()?.takeIf { it.isNotBlank() }
            } finally {
                scheduleUnload()
            }
        }
    }

    /** [raw] の聞き直しの結果。後から読点を足した文でもよい。していなければ null。 */
    suspend fun result(raw: String): String? =
        synchronized(this) { latest?.takeIf { letters(it.first) == letters(raw) }?.second }?.let { heard ->
            heard.join()
            if (heard.isCancelled) null else heard.await()
        }

    private fun letters(text: String) = text.filter(Char::isLetterOrDigit)

    private suspend fun model(used: ModelId): ModelId? {
        val current = settings()
        if (!current.secondHearing || current.memoryPolicy == MemoryPolicy.LOW_MEMORY) return null
        if (used == MODEL || !modelManager.isInstalled(MODEL)) return null
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        if (!admitted && memory.availMem - memory.threshold <= requiredMemory) return null
        admitted = true
        return MODEL
    }

    @Synchronized
    private fun scheduleUnload() {
        unload?.cancel()
        unload = scope.launch {
            delay(UNLOAD_MS)
            release()
        }
    }

    private suspend fun release() {
        admitted = false
        engine.release()
    }

    private companion object {
        /** 公開の録音100件では、TinyASR の誤り率 10.0% が、これとの食い違いを zenz に選ばせて 7.1% になった。 */
        val MODEL = ModelId.PARAKEET
        const val REQUIRED_MEMORY = 1_000_000_000L
        const val UNLOAD_MS = 60_000L
    }
}
