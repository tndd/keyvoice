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
     * zenz モデルによるニューラルかな漢字変換（単一最上位候補）を実行する。
     */
    suspend fun convertWithZenz(
        hiraganaReading: String,
        leftContext: String = "",
    ): String? = convertWithZenzCandidates(hiraganaReading, leftContext, maxCandidates = 1).firstOrNull()

    /**
     * zenz モデルによるニューラルかな漢字変換の N-best 複数候補を実行する。
     * プロンプトの KV キャッシュを再利用しつつ先頭トークン分岐で複数候補を生成する。
     */
    suspend fun convertWithZenzCandidates(
        hiraganaReading: String,
        leftContext: String = "",
        maxCandidates: Int = 4,
    ): List<String> = withContext(Dispatchers.Default) {
        if (!isZenzAvailable() || hiraganaReading.isBlank()) return@withContext emptyList()

        zenzMutex.withLock {
            if (zenzHandle == 0L) {
                val modelFile = modelManager.resolveSingleModelFile(ModelId.ZENZ_V31_XSMALL)
                    ?: return@withLock emptyList()
                zenzHandle = LlamaNative.nativeLoadModel(
                    modelPath = modelFile.absolutePath,
                    nCtx = 256,
                    nThreads = minOf(nThreads, 4),
                )
                if (zenzHandle == 0L) return@withLock emptyList()
            }

            val prompt = buildZenzPrompt(hiraganaReading, leftContext)
            val maxTokens = (hiraganaReading.length * 2 + 12).coerceIn(16, 64)
            val rawJoined = if (maxCandidates <= 1) {
                LlamaNative.nativeComplete(
                    handle = zenzHandle,
                    prompt = prompt,
                    maxTokens = maxTokens,
                    temperature = 0.0f,
                    stopSeq = "\n",
                )
            } else {
                LlamaNative.nativeCompleteNBest(
                    handle = zenzHandle,
                    prompt = prompt,
                    maxTokens = maxTokens,
                    stopSeq = "\n",
                    maxCandidates = maxCandidates.coerceIn(1, 5),
                )
            }
            parseNBestOutputs(rawJoined)
        }
    }

    /**
     * 選択範囲のテキストと前後文脈から、LFM / Qwen を用いて変換・同音異義語再変換候補を複数生成する。
     */
    suspend fun reconvertSelectionWithLlm(
        selectedText: String,
        leftContext: String,
        rightContext: String,
        model: ModelId,
        maxCandidates: Int = 4,
    ): List<String> = withContext(Dispatchers.Default) {
        val trimmed = selectedText.trim()
        if (!isPolishLlmAvailable(model) || trimmed.isEmpty() || trimmed.length > 80) {
            return@withContext emptyList()
        }

        polishMutex.withLock {
            if (polishHandle != 0L && loadedPolishModel != model) {
                LlamaNative.nativeFreeModel(polishHandle)
                polishHandle = 0L
            }
            if (polishHandle == 0L) {
                loadedPolishModel = model
                val modelFile = modelManager.resolveSingleModelFile(model)
                    ?: return@withLock emptyList()
                polishHandle = LlamaNative.nativeLoadModel(
                    modelPath = modelFile.absolutePath,
                    nCtx = 768,
                    nThreads = nThreads,
                )
                if (polishHandle == 0L) return@withLock emptyList()
            }

            val prompt = buildSelectionReconvertPrompt(trimmed, leftContext, rightContext)
            val maxTokens = (trimmed.length * 6 + 48).coerceIn(64, 192)
            val raw = LlamaNative.nativeComplete(
                handle = polishHandle,
                prompt = prompt,
                maxTokens = maxTokens,
                temperature = 0.25f,
                stopSeq = "<|im_end|>",
            )
            parseReconvertCandidates(raw, original = trimmed, maxCandidates = maxCandidates)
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

        fun parseNBestOutputs(rawJoined: String): List<String> {
            if (rawJoined.isBlank()) return emptyList()
            return rawJoined
                .split('\u001E')
                .mapNotNull(::cleanZenzOutput)
                .distinct()
        }

        fun buildSelectionReconvertPrompt(
            selectedText: String,
            leftContext: String,
            rightContext: String,
        ): String = buildString {
            val left = leftContext.takeLast(32)
            val right = rightContext.take(32)
            append("<|im_start|>system\n")
            append("あなたは日本語IMEの変換・再変換候補エンジンです。")
            append("前後文脈を踏まえ、【対象】の自然な表記候補（漢字変換・同音異義語修正・カタカナ/英字表記）を確度順に最大4個、1行に1候補だけ出力してください。")
            append("説明・番号・記号・括弧は一切出力しないでください。<|im_end|>\n")
            append("<|im_start|>user\n前: それ\n対象: 意外\n後: の方法も検討したい\n候補:<|im_end|>\n")
            append("<|im_start|>assistant\n以外\nいがい\nイガイ<|im_end|>\n")
            append("<|im_start|>user\n前: 先ほど送った\n対象: きょうのかいぎのしりょう\n後: を確認しました\n候補:<|im_end|>\n")
            append("<|im_start|>assistant\n今日の会議の資料\n今日の会議資料\n京の会議の資料<|im_end|>\n")
            append("<|im_start|>user\n前: $left\n対象: $selectedText\n後: $right\n候補:<|im_end>\n")
            append("<|im_start|>assistant\n")
        }

        fun parseReconvertCandidates(
            raw: String,
            original: String,
            maxCandidates: Int = 4,
        ): List<String> {
            if (raw.isBlank()) return emptyList()
            val maxAllowedLen = (original.length * 3 + 12).coerceAtLeast(16)
            return raw.lineSequence()
                .map { line ->
                    line.trim()
                        .removePrefix("- ")
                        .removePrefix("・")
                        .replace(Regex("^[1-9][.)．、\\s]+"), "")
                        .trim('「', '」', '"', '\'', ' ')
                }
                .filter { it.isNotEmpty() && it.length <= maxAllowedLen && '\n' !in it && !it.startsWith("候補") }
                .distinct()
                .take(maxCandidates)
                .toList()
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
