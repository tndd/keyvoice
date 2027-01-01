package com.keyvoice.ai.llm

/** 文とその対数確率。値は同じ基準で比べるときだけ意味を持つ。 */
data class ScoredText(val text: String, val score: Float)

/** 区切りごとの変換候補を、全文の候補に組み立てる。 */
internal object SentenceCandidates {
    data class Segment(val options: List<ScoredText>, val delimiter: String)

    private val delimiters = "、。，．！？!?\n"

    /** 句読点のない長い読みは、生成上限を超えないように分ける。 */
    private const val MAX_LENGTH = 48
    private val particles = "はをがにでとも"

    private fun chunk(body: String): List<String> {
        val result = mutableListOf<String>()
        var rest = body
        while (rest.length > MAX_LENGTH) {
            // 語の途中を避けるため、後半にある助詞の直後を優先する。
            val cut = (MAX_LENGTH - 1 downTo MAX_LENGTH / 2).firstOrNull { rest[it] in particles }
                ?.plus(1) ?: MAX_LENGTH
            result += rest.take(cut)
            rest = rest.drop(cut)
        }
        result += rest
        return result
    }

    /** (本文, 直後の区切り文字) の並びにする。区切り文字は変換せずに残す。 */
    fun split(reading: String): List<Pair<String, String>> = splitAtDelimiters(reading).flatMap { (body, delimiter) ->
        val chunks = chunk(body)
        chunks.mapIndexed { index, part -> part to if (index == chunks.lastIndex) delimiter else "" }
    }

    private fun splitAtDelimiters(reading: String): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val body = StringBuilder()
        val delimiter = StringBuilder()
        for (char in reading) {
            if (char in delimiters) delimiter.append(char)
            else {
                if (delimiter.isNotEmpty()) {
                    result += body.toString() to delimiter.toString()
                    body.clear()
                    delimiter.clear()
                }
                body.append(char)
            }
        }
        if (body.isNotEmpty() || delimiter.isNotEmpty()) result += body.toString() to delimiter.toString()
        return result
    }

    /** 先頭は各区切りの最有力。以降は1か所だけ差し替え、確率の落ち込みが小さい順に並べる。[ScoredText.score] は先頭からの落ち込み。 */
    fun combine(segments: List<Segment>, max: Int): List<ScoredText> {
        if (segments.isEmpty() || max <= 0) return emptyList()
        fun join(index: Int, choice: Int) = segments.indices.joinToString("") { i ->
            val options = segments[i].options
            (options.getOrNull(if (i == index) choice else 0)?.text.orEmpty()) + segments[i].delimiter
        }
        val replacements = segments.indices.flatMap { i ->
            val options = segments[i].options
            (1 until options.size).map { Triple(i, it, options[0].score - options[it].score) }
        }.sortedBy { it.third }
        return (listOf(ScoredText(join(-1, 0), 0f)) + replacements.map { ScoredText(join(it.first, it.second), -it.third) })
            .distinctBy { it.text }.take(max)
    }
}
