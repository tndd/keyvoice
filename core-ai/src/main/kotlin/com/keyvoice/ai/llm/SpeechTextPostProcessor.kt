package com.keyvoice.ai.llm

import com.keyvoice.ai.model.ModelId

data class PolishResult(val text: String, val status: String)

class SpeechTextPostProcessor(
    private val llmEngine: LocalLlmEngine? = null,
) {
    suspend fun process(rawText: String, model: ModelId?): PolishResult {
        val cleaned = cleanByRules(rawText)
        if (model == null) return PolishResult(cleaned, "ルール整形")
        val candidate = if (cleaned.length <= 200 && "<|" !in cleaned) {
            llmEngine?.polishSpeechWithLlm(cleaned, model)
        } else null
        val name = model.displayName.substringBefore(" (")
        val safe = candidate?.let { acceptPunctuation(cleaned, it) }
        return if (safe == null) PolishResult(cleaned, name + " 不採用・ルール整形")
        else PolishResult(safe, name + if (safe == cleaned) " 変更なし" else " 句読点追加")
    }

    companion object {
        // 日本語の句読点の挿入以外は認めない。英数字列・URL・小数などの分割も防ぐ。
        fun acceptPunctuation(source: String, candidate: String): String? {
            val text = candidate.trim().replace(spacesBetweenJapaneseRegex, "")
            var pos = 0
            var additions = 0
            val maxAdditions = (source.length / 4 + 2).coerceAtLeast(2)
            for (c in text) {
                if (source.getOrNull(pos) == c) {
                    pos++
                    continue
                }
                if (c !in "、。" || pos == 0 || ++additions > maxAdditions) return null
                val before = source[pos - 1]
                val after = source.getOrNull(pos)
                if (before in "、。！？!?" || after != null && after in "、。！？!?") return null
                if (before.code < 128 && after != null && after.code < 128) return null
            }
            return text.takeIf { pos == source.length && !Regex("[、。]{2}").containsMatchIn(it) }
        }

        private val fillerPrefixRegex = Regex(
            "^(?:(?:えーと|えっと|えーっと|あのー|うーんと|うーん|そのー)[、,\\s]*)+"
        )
        private val fillerInlineRegex = Regex(
            "[、,\\s]+(?:えーと|えっと|えーっと|あのー|うーんと|うーん|そのー)[、,\\s]*"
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
            return text.trim().ifBlank { raw.trim() }
        }
    }
}
