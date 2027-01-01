package com.keyvoice.converter

import kotlin.math.abs

/** 聞き違えて別の語になった名詞に対し、音の近い語を辞書から探す。 */
class SimilarWords(private val entries: () -> List<DictEntry>) {
    /** [distance] は音の違いの大きさで、0 なら同じ読み、1 なら全く違う。 */
    data class Match(val surface: String, val distance: Float)

    /** 読みごとの表記。よく使う順。最初に使うときに作る。 */
    private val words: List<Pair<String, List<DictEntry>>> by lazy {
        entries().filter { entry ->
            entry.pos == PosTag.NOUN && entry.cost < MAX_COST && entry.reading.length in 2..7 &&
                entry.reading.all(KanaUtils::isKana) &&
                entry.surface.any { JapaneseReader.isKanji(it) || it in 'ァ'..'ヶ' }
        }.groupBy { it.reading }.map { (reading, list) -> reading to list.sortedBy { it.cost } }
    }

    /** [surface] と音の近い語。近い順で、同じくらいならよく使う語を先にする。 */
    fun find(surface: String, reading: String): List<Match> {
        if (reading.length !in 2..MAX_READING || !reading.all(KanaUtils::isKana)) return emptyList()
        return words.flatMap { (other, list) ->
            if (abs(other.length - reading.length) > 2) return@flatMap emptyList()
            val distance = distance(reading, other) / maxOf(reading.length, other.length)
            if (distance >= MAX_DISTANCE) emptyList()
            else list.filter { it.surface != surface && !(distance == 0f && sameWord(surface, it.surface)) }
                .take(2).map { it to distance }
        }.sortedBy { (entry, distance) -> distance + entry.cost / COST_SCALE }
            .take(MAX_MATCHES).map { (entry, distance) -> Match(entry.surface, distance) }
    }

    /** 「眼鏡」と「メガネ」のように、同じ読みで片方がかな書きなら、書き方だけの違いとみなす。 */
    private fun sameWord(a: String, b: String) = a.none(JapaneseReader::isKanji) || b.none(JapaneseReader::isKanji)

    /** 発音の並びごとの語。[words] と同じ順。 */
    private val sounds: List<String> by lazy { words.map { (reading, _) -> Phonemes.of(reading) } }

    /** [find] で足りないときに、発音の似た語まで広く集める。[Match.distance] は発音の違い。 */
    fun findWide(surface: String, reading: String): List<Match> {
        if (reading.length !in 2..MAX_READING || !reading.all(KanaUtils::isKana)) return emptyList()
        val sound = Phonemes.of(reading)
        return words.indices.map { it to Phonemes.distance(sound, sounds[it]) }
            .sortedBy { (i, distance) -> distance + words[i].second.first().cost / COST_SCALE }.take(MAX_WIDE)
            .flatMap { (i, distance) ->
                words[i].second.filter { it.surface != surface && !(distance == 0f && sameWord(surface, it.surface)) }
                    .take(2).map { Match(it.surface, distance) }
            }.distinctBy { it.surface }
    }

    private fun distance(a: String, b: String): Float {
        var row = FloatArray(b.length + 1) { it * MISSING }
        var next = FloatArray(b.length + 1)
        for (x in a) {
            next[0] = row[0] + MISSING
            for (j in b.indices) {
                next[j + 1] = minOf(row[j] + cost(x, b[j]), row[j + 1] + MISSING, next[j] + MISSING)
            }
            row = next.also { next = row }
        }
        return row[b.length]
    }

    companion object {
        /** かなどうしの違いの表。全部の語と比べるため、先に作っておく。 */
        private const val FIRST = '\u3041'
        private const val SIZE = 'ー' - FIRST + 1
        private val costs by lazy { FloatArray(SIZE * SIZE) { substitution(FIRST + it / SIZE, FIRST + it % SIZE) } }

        private fun cost(a: Char, b: Char) = costs[(a - FIRST) * SIZE + (b - FIRST)]

        /** 濁点や小書きだけの違いは特に近く、子音か母音が同じ字も近い。「ん」と「ー」も聞き分けにくい。 */
        private fun substitution(a: Char, b: Char): Float {
            if (a == b) return 0f
            if (a in "んー" && b in "んー") return 0.6f
            val x = KanaUtils.gridPosition(a) ?: return 1f
            val y = KanaUtils.gridPosition(b) ?: return 1f
            return if (x == y) 0.3f else if (x.first == y.first || x.second == y.second) 0.6f else 1f
        }

        const val MAX_DISTANCE = 0.45f
        private const val MISSING = 0.8f
        private const val MAX_COST = 6500
        private const val MAX_READING = 9
        private const val MAX_MATCHES = 16
        private const val MAX_WIDE = 160
        private const val COST_SCALE = 60000f
    }
}
