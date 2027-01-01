package com.keyvoice.converter

/** 句読点の別表記と、「かっこ」「きごう」「えもじ」で並べる一覧。 */
object SymbolCandidates {
    /** 確定するとカーソルを内側に置く括弧の組。 */
    val brackets: List<String> = listOf(
        "「」", "『』", "（）", "()", "【】", "\u201c\u201d", "\u2018\u2019", "\"\"",
        "［］", "[]", "｛｝", "{}", "〈〉", "《》", "〔〕", "<>",
    )

    private val punctuation = mapOf(
        "、" to listOf("，", ","),
        "。" to listOf("．", "."),
        "？" to listOf("?", "⁉", "⁇"),
        "！" to listOf("!", "‼", "⁉"),
        "…" to listOf("‥", "・・・", "..."),
        "，" to listOf("、", ","),
        "．" to listOf("。", "."),
        "?" to listOf("？"),
        "!" to listOf("！"),
    )

    private val symbols: List<String> = (
        "※ 〒 → ← ↑ ↓ ⇒ ⇔ ★ ☆ ● ○ ◎ ◆ ◇ ■ □ ▲ △ ▼ ▽ ♪ ♡ ♥ ✓ × ÷ ± ≠ ≒ ≦ ≧ ∞ ℃ ° ￥ ＄ € £ ％ ‰ § " +
            "† ‡ … ‥ ・ 〜 ― ＠ ＃ ＆ ＊ 々 〆 ① ② ③ ④ ⑤ ⑥ ⑦ ⑧ ⑨ ⑩ Ⅰ Ⅱ Ⅲ α β γ δ π Σ Ω √ ∴ ∵ ∈ ⊂ ∪ ∩ ∠ ⊥ ∫"
        ).split(' ')

    /** 一覧として展開して見せる読み。 */
    fun isListReading(reading: String): Boolean = reading == "かっこ" || reading == "きごう" || reading == "えもじ"

    fun isPunctuation(text: String): Boolean = text in punctuation

    internal fun headword(reading: String): String? = when {
        isPunctuation(reading) -> reading
        reading == "きごう" -> "記号"
        reading == "えもじ" -> "絵文字"
        else -> null
    }

    fun isBracketPair(text: String): Boolean = text in brackets

    internal fun forReading(reading: String): List<String> = when (reading) {
        "かっこ" -> brackets
        "きごう" -> symbols + brackets
        "えもじ" -> EmojiCatalog.all
        else -> punctuation[reading].orEmpty()
    }
}
