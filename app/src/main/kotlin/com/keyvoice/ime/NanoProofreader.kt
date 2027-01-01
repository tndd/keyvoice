package com.keyvoice.ime

import android.content.Context
import com.google.mlkit.genai.common.DownloadCallback
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.proofreading.Proofreader
import com.google.mlkit.genai.proofreading.ProofreaderOptions
import com.google.mlkit.genai.proofreading.Proofreading
import com.google.mlkit.genai.proofreading.ProofreadingRequest
import com.google.common.util.concurrent.ListenableFuture
import com.keyvoice.ai.llm.SpeechTextPostProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * ML Kit の校正(Gemini Nano)。対応端末でだけ動く。Android は前面のアプリ以外からの利用を
 * 拒否することがあるため、キーボードから使えた結果かどうかを残して設定画面に出す。
 */
class NanoProofreader(private val context: Context) {
    enum class Result(val label: String) {
        NONE("まだ使っていません"),
        USED("利用できました"),
        BLOCKED("キーボードからの利用を Android に拒否されました"),
        UNAVAILABLE("この端末では使えません"),
        FAILED("失敗しました"),
    }

    private val preferences by lazy { context.getSharedPreferences("gemini_nano", Context.MODE_PRIVATE) }

    /** 直近にキーボードから整形を頼んだ結果。 */
    var lastResult: Result
        get() = Result.entries.find { it.name == preferences.getString(KEY_RESULT, null) } ?: Result.NONE
        private set(value) = preferences.edit().putString(KEY_RESULT, value.name).apply()

    private fun client(): Proofreader = Proofreading.getClient(
        ProofreaderOptions.builder(context)
            .setInputType(ProofreaderOptions.InputType.VOICE)
            .setLanguage(ProofreaderOptions.Language.JAPANESE)
            .build()
    )

    /** 校正した文。使えない場合は null で、呼び出し側が端末内の別のモデルを使う。 */
    suspend fun proofread(text: String): String? {
        var proofreader: Proofreader? = null
        return try {
            val opened = client().also { proofreader = it }
            if (opened.checkFeatureStatus().await() != FeatureStatus.AVAILABLE) {
                lastResult = Result.UNAVAILABLE
                return null
            }
            // 入力は256トークン未満に限られる。
            val parts = SpeechTextPostProcessor.splitIntoChunks(text, CHUNK_CHARS).map { part ->
                val request = ProofreadingRequest.builder(part).build()
                opened.runInference(request).await().results.firstOrNull()?.text ?: part
            }
            lastResult = Result.USED
            parts.joinToString("")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastResult = if (isBlocked(e)) Result.BLOCKED else Result.FAILED
            android.util.Log.w("KeyVoice", "Gemini Nano の校正に失敗", e)
            null
        } finally {
            proofreader?.close()
        }
    }

    /** 設定でオンにしたときに、使えるかを調べて必要ならモデルを取得する。 */
    suspend fun prepare(): String {
        var proofreader: Proofreader? = null
        return try {
            val opened = client().also { proofreader = it }
            when (opened.checkFeatureStatus().await()) {
                FeatureStatus.AVAILABLE -> "この端末にはモデルがあります"
                FeatureStatus.DOWNLOADING -> "モデルを取得中です"
                FeatureStatus.DOWNLOADABLE -> {
                    opened.downloadFeature(object : DownloadCallback {
                        override fun onDownloadStarted(bytesToDownload: Long) {}
                        override fun onDownloadProgress(totalBytesDownloaded: Long) {}
                        override fun onDownloadCompleted() {}
                        override fun onDownloadFailed(e: GenAiException) {}
                    }).await()
                    "モデルを取得しました"
                }
                else -> "この端末は対応していません"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("KeyVoice", "Gemini Nano の確認に失敗", e)
            "この端末では確認できませんでした"
        } finally {
            proofreader?.close()
        }
    }

    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addListener({
            try {
                continuation.resume(get())
            } catch (e: ExecutionException) {
                continuation.resumeWithException(e.cause ?: e)
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }, Runnable::run)
        continuation.invokeOnCancellation { cancel(true) }
    }

    private fun isBlocked(e: Exception) = (e as? GenAiException)?.errorCode == BACKGROUND_USE_BLOCKED ||
        e.message.orEmpty().contains("background", ignoreCase = true)

    private companion object {
        const val KEY_RESULT = "last_result"
        const val CHUNK_CHARS = 150
        /** 利用している版には定数がないため、公式の値を持つ。 */
        const val BACKGROUND_USE_BLOCKED = 30
    }
}
