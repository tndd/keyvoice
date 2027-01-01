package com.keyvoice.ai.llm

/** 読点の位置だけが違う文を作る。語の並びと表記は変えない。 */
object PunctuationVariants {
    /** [at] から [remove] 文字を [insert] に置き換える。 */
    data class Edit(val at: Int, val remove: Int, val insert: String) {
        fun applyTo(text: String) = text.replaceRange(at, at + remove, insert)
    }

    private const val SENTENCE_END = "。．！？!?\n"
    private const val MAX_EDITS = 24

    /** これより不自然になる案は出さない。対数確率の差。 */
    private const val MIN_GAIN = -5f

    /** [boundaries] への読点の追加、今ある読点の削除、文中の句点から読点への変更。 */
    fun edits(text: String, boundaries: List<Int>): List<Edit> {
        val last = text.indexOfLast { it !in SENTENCE_END && !it.isWhitespace() }
        val changes = text.indices.filter { it <= last }.mapNotNull { i ->
            when (text[i]) {
                '、' -> Edit(i, 1, "")
                '。' -> Edit(i, 1, "、")
                else -> null
            }
        }
        val inserts = boundaries.filter { it in 1..last && !isMark(text[it - 1]) && !isMark(text[it]) }
            .map { Edit(it, 0, "、") }
        // 長い文では、直したいことの多い末尾側を優先する。
        return (changes + inserts).sortedBy { it.at }.takeLast(MAX_EDITS)
    }

    private fun isMark(char: Char) = char in "、，" || char in SENTENCE_END || char.isWhitespace()

    /** [edit] の影響を比べる範囲。句点を変える場合は前後の2文にまたがる。 */
    fun window(text: String, edit: Edit): IntRange {
        val start = (edit.at - 1 downTo 0).firstOrNull { text[it] in SENTENCE_END }?.plus(1) ?: 0
        val end = (edit.at + edit.remove until text.length).firstOrNull { text[it] in SENTENCE_END } ?: text.lastIndex
        return start..end
    }

    /**
     * 自然さがはっきり増す位置にだけ読点を足す。読点が続かないよう、高い順に間隔を空けて選ぶ。
     * しきい値は、公開データの文で足した読点の94%が元の文と一致した値。
     */
    fun insertConfident(text: String, gains: List<Pair<Edit, Float>>): String {
        val picked = mutableListOf<Int>()
        for ((edit, gain) in gains.sortedByDescending { it.second }) {
            val at = edit.at
            if (edit.remove != 0 || edit.insert != "、" || gain <= CONFIDENT_GAIN) continue
            if (at < MIN_PHRASE || at > text.length - MIN_PHRASE || picked.any { kotlin.math.abs(it - at) < SPACING }) continue
            if (text.substring(maxOf(0, at - SPACING + 1), minOf(text.length, at + SPACING - 1)).any { it in "、，" }) continue
            picked += at
        }
        return picked.sortedDescending().fold(text) { result, at -> Edit(at, 0, "、").applyTo(result) }
    }

    private const val CONFIDENT_GAIN = 1f
    private const val MIN_PHRASE = 2
    private const val SPACING = 5

    /**
     * 変更ごとの自然さの増減 [gains] から候補を作り、高い順に返す。
     * 2か所の変更も作るため、読点を別の位置へ移した案も入る。増減は足し合わせて見積もる。
     */
    fun combine(text: String, gains: List<Pair<Edit, Float>>, max: Int): List<ScoredText> {
        val best = gains.sortedByDescending { it.second }
        val singles = best.map { (edit, gain) -> ScoredText(edit.applyTo(text), gain) }
        val top = best.take(5)
        val pairs = top.indices.flatMap { i ->
            (i + 1 until top.size).map { j ->
                val (first, second) = listOf(top[i], top[j]).sortedByDescending { it.first.at }
                ScoredText(second.first.applyTo(first.first.applyTo(text)), first.second + second.second)
            }
        }
        return (singles + pairs).filter { it.score >= MIN_GAIN && it.text != text }
            .sortedByDescending { it.score }.distinctBy { it.text }.take(max)
    }
}
