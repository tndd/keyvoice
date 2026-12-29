package com.keyvoice.ai.llm

/**
 * 音声認識の生テキストを整形するポストプロセッサ。
 * ローカル LLM（Qwen 2.5 等）が利用可能かつ有効なら LLM で整形し、
 * 未導入・無効・失敗時は高速な日本語ルールベース整形へ自動フォールバックする。
 */
class SpeechTextPostProcessor(
    private val llmEngine: LocalLlmEngine? = null,
) {
    suspend fun process(
        rawText: String,
        useLocalLlm: Boolean = true,
        precedingContext: String = "",
    ): String {
        val ruleCleaned = cleanByRules(rawText)
        if (!useLocalLlm || llmEngine == null || !llmEngine.isPolishLlmAvailable()) {
            return ruleCleaned
        }

        val llmOutput = llmEngine.polishSpeechWithLlm(ruleCleaned, precedingContext)
        // ハルシネーション安全ガード：極端に長さが変わった場合はルール整形版を採用
        if (llmOutput != null && llmOutput.length in 1..(ruleCleaned.length * 2 + 20)) {
            return llmOutput
        }
        return ruleCleaned
    }

    companion object {
        private val fillerPrefixRegex = Regex(
            "^(?:(?:えーと|えっと|えーっと|あのー|あの|うーん|うーんと|まあ|そのー|なんか)[、,\\s]*)+"
        )
        private val fillerInlineRegex = Regex(
            "[、,\\s]+(?:えーと|えっと|えーっと|あのー|うーん|うーんと|そのー)[、,\\s]*"
        )
        private val multiPunctRegex = Regex("[、,]{2,}")
        private val spacesBetweenJapaneseRegex = Regex("(?<=[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}、。])\\s+(?=[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHan}、。])")

        /**
         * モデル未導入時でも動作する軽量ルールベース整形。
         */
        fun cleanByRules(raw: String): String {
            var text = raw.trim()
            if (text.isEmpty()) return ""

            text = text.replace(fillerPrefixRegex, "")
            text = text.replace(fillerInlineRegex, "、")
            text = text.replace(multiPunctRegex, "、")
            text = text.replace(spacesBetweenJapaneseRegex, "")
            text = text.trimStart('、', ',', ' ')
            return text.trim()
        }
    }
}
