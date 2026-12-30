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
 * - LFM / Qwen: 音声認識結果の句読点候補
 */
class LocalLlmEngine(
    private val modelManager: ModelManager,
    private val nThreads: Int = 4,
) {
    private val zenzMutex = Mutex()
    private val polishMutex = Mutex()

    private var zenzHandle: Long = 0L
    private var loadedPolishModel: ModelId? = null
    private var polishHandle: Long = 0L

    fun isZenzAvailable(): Boolean =
        LlamaNative.isAvailable && modelManager.resolveSingleModelFile(ModelId.ZENZ_V31_XSMALL) != null

    fun isPolishLlmAvailable(model: ModelId): Boolean =
        LlamaNative.isAvailable && modelManager.resolveSingleModelFile(model) != null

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
        model: ModelId,
    ): String? = withContext(Dispatchers.Default) {
        if (!isPolishLlmAvailable(model) || rawTranscript.isBlank()) return@withContext null

        polishMutex.withLock {
            if (polishHandle != 0L && loadedPolishModel != model) {
                LlamaNative.nativeFreeModel(polishHandle)
                polishHandle = 0L
            }
            if (polishHandle == 0L) {
                loadedPolishModel = model
                val modelFile = modelManager.resolveSingleModelFile(model)
                    ?: return@withLock null
                polishHandle = LlamaNative.nativeLoadModel(
                    modelPath = modelFile.absolutePath,
                    nCtx = 768,
                    nThreads = nThreads,
                )
                if (polishHandle == 0L) return@withLock null
            }

            val prompt = buildPolishPrompt(rawTranscript)
            val grammar = buildPunctuationGrammar(rawTranscript)
            val maxTokens = (rawTranscript.length * 2 + 32).coerceIn(48, 256)
            val raw = LlamaNative.nativeCompleteWithGrammar(
                handle = polishHandle,
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = 0.0f,
                stopSeq = "<|im_end|>",
                grammar = grammar,
            )
            // 既知の例文復唱を除外し、残りは本文照合に通す。
            raw.trim().removePrefix(POLISH_EXAMPLE).trim().ifBlank { null }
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

        private const val POLISH_EXAMPLE = "明日は会議があります。資料を持ってきてください。"

        fun buildPolishPrompt(rawTranscript: String): String = buildString {
            append("<|im_start|>system\n")
            append("あなたは日本語音声文字起こしの句読点補完器です。")
            append("元の文字は1文字も変えず、自然な位置に「、」と文末の「。」だけを補って本文のみを出力してください。<|im_end|>\n")
            append("<|im_start|>user\n明日は会議があります資料を持ってきてください<|im_end|>\n")
            append("<|im_start|>assistant\n$POLISH_EXAMPLE<|im_end|>\n")
            append("<|im_start|>user\n今日は天気がいいので少し散歩してきました<|im_end|>\n")
            append("<|im_start|>assistant\n今日は天気がいいので、少し散歩してきました。<|im_end|>\n")
            append("<|im_start|>user\nはいわかりましたあとで連絡します<|im_end|>\n")
            append("<|im_start|>assistant\nはい、わかりました。あとで連絡します。<|im_end|>\n")
            append("<|im_start|>user\n")
            append(rawTranscript)
            append("<|im_end|>\n<|im_start|>assistant\n")
        }

        /**
         * 元の文字列を一切改変せず、許可された境界への「、」「。」挿入のみを許容する GBNF 文法を生成する。
         * これにより小型 LLM の本文書き換え・説明文付加・例文復唱による不採用を根本的に防ぐ。
         */
        fun buildPunctuationGrammar(source: String): String {
            if (source.isEmpty()) return ""
            val punctChars = "、。！？!?…"
            val sb = StringBuilder()
            sb.append("p ::= \"、\" | \"。\"\n")
            sb.append("endp ::= \"。\"\n")
            sb.append("root ::= ")
            var run = StringBuilder()
            fun flushRun() {
                if (run.isNotEmpty()) {
                    sb.append('"')
                    for (ch in run) {
                        when (ch) {
                            '\\' -> sb.append("\\\\")
                            '"' -> sb.append("\\\"")
                            '\n' -> sb.append("\\n")
                            '\r' -> sb.append("\\r")
                            '\t' -> sb.append("\\t")
                            else -> sb.append(ch)
                        }
                    }
                    sb.append("\" ")
                    run = StringBuilder()
                }
            }
            for (i in source.indices) {
                val c = source[i]
                run.append(c)
                val next = source.getOrNull(i + 1)
                if (next == null) {
                    flushRun()
                    if (c !in punctChars) {
                        sb.append("endp?")
                    }
                } else {
                    val canInsertPunct = c !in punctChars &&
                        next !in punctChars &&
                        !(c.code < 128 && next.code < 128)
                    if (canInsertPunct) {
                        flushRun()
                        sb.append("p? ")
                    }
                }
            }
            return sb.toString().trimEnd()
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
