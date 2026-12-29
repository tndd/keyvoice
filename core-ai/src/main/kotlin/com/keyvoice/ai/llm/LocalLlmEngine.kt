package com.keyvoice.ai.llm

import com.keyvoice.ai.model.ModelId
import com.keyvoice.ai.model.ModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * llama.cpp (JNI) を用いたオンデバイスローカル LLM 推論エンジン。
 * - zenz v3.1 xsmall: かな漢字文脈変換
 * - Qwen 2.5 0.5B Instruct: 音声認識テキストのフィラー除去・句読点整形・誤字補正
 */
class LocalLlmEngine(
    private val modelManager: ModelManager,
    private val nThreads: Int = 4,
) {
    private val zenzMutex = Mutex()
    private val polishMutex = Mutex()

    private var zenzHandle: Long = 0L
    private var polishHandle: Long = 0L

    fun isZenzAvailable(): Boolean =
        LlamaNative.isAvailable && modelManager.resolveSingleModelFile(ModelId.ZENZ_V31_XSMALL) != null

    fun isPolishLlmAvailable(): Boolean =
        LlamaNative.isAvailable && modelManager.resolveSingleModelFile(ModelId.QWEN25_05B_INSTRUCT) != null

    /**
     * zenz モデルによるニューラルかな漢字変換を実行する。
     */
    suspend fun convertWithZenz(
        hiraganaReading: String,
        leftContext: String = "",
    ): String? = withContext(Dispatchers.Default) {
        if (!isZenzAvailable() || hiraganaReading.isBlank()) return@withContext null

        zenzMutex.withLock {
            if (zenzHandle == 0L) {
                val modelFile = modelManager.resolveSingleModelFile(ModelId.ZENZ_V31_XSMALL)
                    ?: return@withLock null
                zenzHandle = LlamaNative.nativeLoadModel(
                    modelPath = modelFile.absolutePath,
                    nCtx = 256,
                    nThreads = minOf(nThreads, 4),
                )
                if (zenzHandle == 0L) return@withLock null
            }

            val prompt = buildZenzPrompt(hiraganaReading, leftContext)
            val maxTokens = (hiraganaReading.length * 2 + 12).coerceIn(16, 64)
            val raw = LlamaNative.nativeComplete(
                handle = zenzHandle,
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = 0.0f,
                stopSeq = "\n",
            )
            cleanZenzOutput(raw)
        }
    }

    /**
     * Qwen 2.5 等の汎用小型ローカル LLM で音声文字起こし結果を自然文に整形する。
     */
    suspend fun polishSpeechWithLlm(
        rawTranscript: String,
        precedingContext: String = "",
    ): String? = withContext(Dispatchers.Default) {
        if (!isPolishLlmAvailable() || rawTranscript.isBlank()) return@withContext null

        polishMutex.withLock {
            if (polishHandle == 0L) {
                val modelFile = modelManager.resolveSingleModelFile(ModelId.QWEN25_05B_INSTRUCT)
                    ?: return@withLock null
                polishHandle = LlamaNative.nativeLoadModel(
                    modelPath = modelFile.absolutePath,
                    nCtx = 512,
                    nThreads = nThreads,
                )
                if (polishHandle == 0L) return@withLock null
            }

            val prompt = buildPolishPrompt(rawTranscript, precedingContext)
            val maxTokens = (rawTranscript.length * 2 + 24).coerceIn(32, 192)
            val raw = LlamaNative.nativeComplete(
                handle = polishHandle,
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = 0.1f,
                stopSeq = "<|im_end|>",
            )
            raw.trim().ifBlank { null }
        }
    }

    suspend fun unloadZenz() = withContext(Dispatchers.IO) {
        zenzMutex.withLock {
            if (zenzHandle != 0L) {
                LlamaNative.nativeFreeModel(zenzHandle)
                zenzHandle = 0L
            }
        }
    }

    suspend fun unloadPolishLlm() = withContext(Dispatchers.IO) {
        polishMutex.withLock {
            if (polishHandle != 0L) {
                LlamaNative.nativeFreeModel(polishHandle)
                polishHandle = 0L
            }
        }
    }

    suspend fun releaseAll() {
        unloadZenz()
        unloadPolishLlm()
    }

    companion object {
        /**
         * zenz-v3 系プロンプト形式:
         * 左文脈あり: "\uEE02<左文脈>\uEE00<カタカナ読み>\uEE01"
         * 左文脈なし: "\uEE00<カタカナ読み>\uEE01"
         */
        fun buildZenzPrompt(hiraganaReading: String, leftContext: String = ""): String {
            val katakana = hiraganaToKatakana(hiraganaReading.trim())
            val trimmedCtx = leftContext.takeLast(32)
            return if (trimmedCtx.isNotEmpty()) {
                "\uEE02$trimmedCtx\uEE00$katakana\uEE01"
            } else {
                "\uEE00$katakana\uEE01"
            }
        }

        fun cleanZenzOutput(raw: String): String? {
            val cleaned = raw
                .replace("\uEE00", "")
                .replace("\uEE01", "")
                .replace("\uEE02", "")
                .lineSequence()
                .firstOrNull()
                ?.trim()
                .orEmpty()
            return cleaned.takeIf { it.isNotEmpty() }
        }

        fun buildPolishPrompt(rawTranscript: String, precedingContext: String = ""): String {
            val contextHint = if (precedingContext.isNotBlank()) {
                "直前の文脈: ${precedingContext.takeLast(80)}\n"
            } else {
                ""
            }
            return buildString {
                append("<|im_start|>system\n")
                append("あなたは日本語の音声入力テキスト整形アシスタントです。入力文の意味を変えずに、「えーと」「あのー」などのフィラーを除去し、自然な句読点と漢字仮名交じり文に整えて、整形後のテキストのみを出力してください。\n")
                append("<|im_end|>\n")
                append("<|im_start|>user\n")
                append(contextHint)
                append("音声認識テキスト: ")
                append(rawTranscript.trim())
                append("\n<|im_end|>\n")
                append("<|im_start|>assistant\n")
            }
        }

        private fun hiraganaToKatakana(text: String): String {
            val sb = StringBuilder(text.length)
            for (ch in text) {
                if (ch in '\u3041'..'\u3096') {
                    sb.append((ch.code + 0x60).toChar())
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}
