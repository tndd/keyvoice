package com.keyvoice.ai.llm

import com.keyvoice.ai.model.ModelId

data class PolishResult(val text: String, val status: String)

class SpeechTextPostProcessor(
    private val llmEngine: LocalLlmEngine? = null,
) {
    suspend fun process(
        rawText: String,
        model: ModelId?,
        style: SpeechPolishStyle = SpeechPolishStyle.SMART_EDIT,
        context: SpeechContext = SpeechContext(),
    ): PolishResult {
        val cleaned = cleanByRules(rawText)
        if (cleaned.isEmpty()) return PolishResult("", "空入力")
        if (model == null) return PolishResult(cleaned, "ルール整形")

        val name = model.displayName.substringBefore(" (")
        val engine = llmEngine ?: return PolishResult(cleaned, "$name 未接続・ルール整形")

        if ("<|" in cleaned || cleaned.length > MAX_TOTAL_CHARS) {
            return PolishResult(cleaned, "$name 上限超過・ルール整形")
        }

        val chunks = splitIntoChunks(cleaned, maxChunkChars = CHUNK_TARGET_CHARS)
        val outputs = ArrayList<String>(chunks.size)
        var acceptedAny = false
        var modifiedAny = false

        for (chunk in chunks) {
            val candidate = engine.polishSpeechWithLlm(chunk, model, style, context)
            val safe = when (style) {
                SpeechPolishStyle.SMART_EDIT -> candidate?.let { acceptSmartEdit(chunk, it) }
                    ?: engine.polishSpeechWithLlm(chunk, model, SpeechPolishStyle.PUNCTUATION_ONLY)
                        ?.let { acceptPunctuation(chunk, it) }
                SpeechPolishStyle.PUNCTUATION_ONLY -> candidate?.let { acceptPunctuation(chunk, it) }
            }
            if (safe != null) {
                acceptedAny = true
                if (safe != chunk) modifiedAny = true
                outputs.add(safe)
            } else {
                outputs.add(chunk)
            }
        }

        if (!acceptedAny) {
            val errHint = if (engine.polishLastError != null) "読込失敗" else "不採用"
            return PolishResult(cleaned, "$name $errHint・ルール整形")
        }

        val merged = outputs.joinToString("")
        val detail = when {
            !modifiedAny || merged == cleaned -> "変更なし"
            style == SpeechPolishStyle.PUNCTUATION_ONLY -> "句読点追加"
            else -> "AI校正済み"
        }
        return PolishResult(merged, "$name $detail")
    }

    companion object {
        private const val CHUNK_TARGET_CHARS = 180
        private const val MAX_TOTAL_CHARS = 1200

        private val chatRefusalOrReplyPrefixes = listOf(
            "承知しました",
            "了解しました",
            "わかりました。",
            "分かりました。",
            "以下に",
            "こちらが",
            "修正しました",
            "校正しました",
            "申し訳ありません",
            "お役に立て",
            "Sure",
            "Here is",
        )

        /**
         * 長文を句点・読点・改行の自然な境界でチャンク分割する（200文字超でも LFM を適用可能にする）。
         */
        fun splitIntoChunks(text: String, maxChunkChars: Int = CHUNK_TARGET_CHARS): List<String> {
            if (text.length <= maxChunkChars) return listOf(text)
            val chunks = ArrayList<String>()
            var start = 0
            while (start < text.length) {
                val end = minOf(start + maxChunkChars, text.length)
                if (end == text.length) {
                    chunks.add(text.substring(start, end))
                    break
                }
                val minBreak = start + (maxChunkChars / 3)
                var splitAt = -1
                for (i in (end - 1) downTo minBreak) {
                    if (text[i] in "。！？!?\n") {
                        splitAt = i + 1
                        break
                    }
                }
                if (splitAt < 0) {
                    for (i in (end - 1) downTo minBreak) {
                        if (text[i] in "、, ") {
                            splitAt = i + 1
                            break
                        }
                    }
                }
                if (splitAt < 0) splitAt = end
                chunks.add(text.substring(start, splitAt))
                start = splitAt
            }
            return chunks
        }

        /**
         * AI 校正・整文結果の安全検証。
         * 誤字修正・同音異義語補正・漢字変換・句読点追加を許可しつつ、
         * 会話応答化・大幅要約・ハルシネーション・意味の全面逸脱だけを弾く。
         * 数字と否定は変えさせないが、「3時じゃなくて4時」のように言い直した側は省ける。
         */
        fun preservesFacts(source: String, candidate: String): Boolean {
            fun normalize(text: String) = normalizeDigits(text)
                .replace(Regex("(?<=[0-9])じ(?!ゅ)"), "時")
                .replace(Regex("(?<=[0-9])にち"), "日")
                .replace(Regex("(?<=[0-9])えん"), "円")
                .replace(Regex("(?<=[0-9])[ふぷ]ん"), "分")
                .replace(Regex("ごぜん(?=[0-9])"), "午前")
                .replace(Regex("ごご(?=[0-9])"), "午後")
            val text = normalize(source)
            val from = protectedPattern.findAll(text).toList()
            val to = protectedPattern.findAll(normalize(candidate)).map { it.value }.toList()
            val markers = correctionMarker.findAll(text).map { it.range }.toList()
            fun retracted(token: MatchResult): Boolean = markers.any { marker ->
                if (token.range.first in marker) return@any true
                val between = token.range.last + 1..<marker.first
                if (between.isEmpty() && token.range.last + 1 != marker.first) return@any false
                if (marker.first - token.range.last > RETRACT_CHARS || between.any { text[it] in "。！？!?\n" }) {
                    return@any false
                }
                // 数字を省くのは、言い直した後に別の数字が続く場合だけ。
                token.value.none { it.isDigit() || it in kanjiNumbers } || from.any {
                    it.range.first > marker.last && it.range.first - marker.last <= RETRACT_CHARS &&
                        it.value.any { c -> c.isDigit() || c in kanjiNumbers }
                }
            }
            // 残した語は順序も値も同じで、省いた語はすべて言い直した側にある。
            var reachable = setOf(0)
            for (token in from) {
                val droppable = retracted(token)
                reachable = reachable.flatMap { j ->
                    listOfNotNull((j + 1).takeIf { to.getOrNull(j) == token.value }, j.takeIf { droppable })
                }.toSet()
            }
            return to.size in reachable
        }

        private const val RETRACT_CHARS = 16
        private const val kanjiNumbers = "〇零一二三四五六七八九十百千万億"
        private val correctionMarker = Regex(
            "じゃなくて|ではなくて|じゃなく|ではなく|じゃなかった|じゃない(?=[、,])|(?:違う|違った|ちがう)(?=[、,])|間違えた|まちがえた|いや(?=[、,])"
        )

        private val protectedPattern = Regex(
            """https?://[a-zA-Z0-9./?=%_&+#:~@-]+|`[^`]+`|[a-zA-Z_][a-zA-Z0-9_.:/@+-]*|[0-9]+(?:[.,:/-][0-9]+)*(?:時間|万円|[年月日時分秒円個人件倍回歳割%％])?|[〇零一二三四五六七八九十百千万億]+(?=[年月日時分秒円個人])|午前|午後|ない|ません|なかった|禁止|不要|不可"""
        )

        fun acceptSmartEdit(source: String, candidate: String): String? {
            val cleaned = candidate
                .trim()
                .replace(spacesBetweenJapaneseRegex, "")
                .replace(Regex("[、,]{2,}"), "、")
                .replace(Regex("。{2,}"), "。")
            if (cleaned.isEmpty()) return null
            if ("<|" in cleaned || "|>" in cleaned) return null

            // 原文にないのに AI が会話応答・説明を始めた場合を拒否
            for (prefix in chatRefusalOrReplyPrefixes) {
                if (cleaned.startsWith(prefix) && !source.startsWith(prefix)) {
                    return null
                }
            }

            // 原文に改行がないのに箇条書き・複数段落へ膨張した場合を拒否
            val srcNewlines = source.count { it == '\n' }
            val candNewlines = cleaned.count { it == '\n' }
            if (candNewlines > srcNewlines + 2) return null

            // 長さ比の妥当性（漢字化で短くなるケースを許容しつつ、入力にない文の勝手な付け足しを防ぐ）
            val srcCoreLen = source.count { it !in "、。！？!?… \t\n" }.coerceAtLeast(1)
            val candCoreLen = cleaned.count { it !in "、。！？!?… \t\n" }
            if (candCoreLen == 0) return null
            // 言い直しを省くと短くなるので、下限を緩める。
            val kept = if (correctionMarker.containsMatchIn(source)) 0.3 else 0.45
            val minLen = if (srcCoreLen <= 10) maxOf(1, (srcCoreLen * 0.35).toInt()) else (srcCoreLen * kept).toInt()
            val maxLen = if (srcCoreLen <= 10) srcCoreLen + 5 else (srcCoreLen * 1.25 + 4).toInt()
            if (candCoreLen !in minLen..maxLen) return null

            // 原文中の数字（時刻・日付・金額など）が勝手に別数字へ改ざんされていないか確認
            if (!preservesFacts(source, cleaned)) return null

            // 原文が既に漢字を多く含む場合、無関係な文章への全面書き換えを防ぐ
            val srcKanji = source.filter { isKanji(it) }.toSet()
            if (srcKanji.size >= 3) {
                val candChars = cleaned.toSet()
                val keptRatio = srcKanji.count { it in candChars }.toFloat() / srcKanji.size.toFloat()
                if (keptRatio < 0.35f) return null
            }

            // 原文中のかな・英数・漢字の骨格が大幅に失われて別文章（会話返答等）になっていないか確認
            val srcHira = source.filter { it in '\u3041'..'\u3096' }
            val candHira = cleaned.filter { it in '\u3041'..'\u3096' }
            if (srcHira.length >= 6 && candHira.length >= 4) {
                val srcHiraSet = srcHira.toSet()
                val sharedHira = candHira.count { it in srcHiraSet }.toFloat() / candHira.length.toFloat()
                if (sharedHira < 0.45f) return null
            }

            return cleaned
        }

        // 厳格モード用：日本語の句読点の挿入以外は認めない。英数字列・URL・小数などの分割も防ぐ。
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

        private fun normalizeDigits(s: String): String {
            val sb = StringBuilder(s.length)
            for (ch in s) {
                if (ch in '０'..'９') {
                    sb.append(('0'.code + (ch.code - '０'.code)).toChar())
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun isKanji(ch: Char): Boolean = ch in '\u4E00'..'\u9FFF'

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
