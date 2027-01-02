package com.keyvoice.converter

/**
 * 変換候補の生成元種別。
 */
enum class CandidateSource {
    /** ユーザー学習・履歴辞書 */
    USER_HISTORY,
    /** 従来の辞書・Viterbiかな漢字変換 */
    CONVENTIONAL,
    /** 曖昧入力・Typo吸収による候補 */
    FUZZY_TYPO,
    /** 打ち間違いを文全体の自然さから推測した候補。[Candidate.reading] は直した読み */
    GUESS,
    /** ローカルLLM（zenz / Qwen 等）による文脈変換候補 */
    LOCAL_LLM,
    /** ひらがな・カタカナ・生入力などのリテラル候補 */
    LITERAL,
}

/**
 * 変換候補 1 件を表すモデル。
 *
 * @property text 出力文字列
 * @property reading 元になった読み（学習用）
 * @property score 小さいほど優先度が高いコスト値
 * @property source 生成元種別
 * @property matchedReading 曖昧補正で実際にマッチした読み（通常時は null）
 */
data class Candidate(
    val text: String,
    val reading: String,
    val score: Int,
    val source: CandidateSource,
    val matchedReading: String? = null,
    val segments: List<Pair<String, String>> = emptyList(),
) {
    /** 辞書や学習から消せる候補か。読みをかなで書いただけの候補は、いつでも打てるよう残す。 */
    val isDeletable: Boolean
        get() = reading.isNotEmpty() && source != CandidateSource.LITERAL && reading != EnglishSwipeDecoder.SWIPE_READING_TAG &&
            KanaUtils.katakanaToHiragana(text) != KanaUtils.katakanaToHiragana(reading)

    val badge: String?
        get() = when (source) {
            CandidateSource.FUZZY_TYPO -> "曖"
            CandidateSource.GUESS -> "もしかして"
            else -> null
        }
}

/**
 * 変換リクエスト。
 */
data class ConversionRequest(
    val reading: String,
    val rawRomaji: String = "",
    val precedingContext: String = "",
    val enableFuzzy: Boolean = true,
    val maxCandidates: Int = 18,
)
