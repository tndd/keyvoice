package com.keyvoice.converter

/** ラティスに並べる語を集める。Mozc の語彙に、数・学習した語・打ち間違いを補った語を足す。 */
internal class LatticeWordSource(
    private val dictionary: TrieDictionary,
    private val fuzzyMatcher: FuzzyMatcher,
) {
    private companion object {
        /** 小書きの打ち忘れ（きよう→きょう）の追加コスト。 */
        const val SMALL_KANA_PENALTY = 300
        const val SMALL_KANA_MARGIN = 1000
        const val SPLIT_KANA_PENALTY = 1200
        const val DAKUTEN_PENALTY = 4000
        const val NEAR_KEY_PENALTY = 5000
        /** 学習した語など、Mozc にない語のコスト（学習の分を引く前）。 */
        const val ADDED_WORD_COST = 5000
        /** 学習で加えた語を、同じ読みの辞書の語より後ろに置く分。学習1回分の優先より小さくする。 */
        const val HOMOPHONE_MARGIN = 1000
        /** 位取りのある数（二千五）を1語とみなすコスト。 */
        const val NUMBER_COST = 3500
    }

    /** Mozc にない語は名詞として扱う。 */
    fun addedWord(reading: String, surface: String): LatticeWord {
        val lattice = dictionary.lattice
        val known = dictionary.exactMatch(reading).firstOrNull { it.surface == surface }?.cost ?: ADDED_WORD_COST
        if (lattice === LatticeDictionary.EMPTY) return LatticeWord(surface, lattice.nounLeftId, lattice.nounRightId, known)
        val base = minOf(known, ADDED_WORD_COST)
        // 一度の選び間違い（ご変換）が、文の中で同じ読みの正しい語（誤変換）を埋もれさせないようにする。
        val homophone = if (dictionary.isAdded(reading, surface)) lattice.words(reading).minOfOrNull { it.cost } else null
        val cost = if (homophone == null) base else maxOf(base, homophone + HOMOPHONE_MARGIN)
        return LatticeWord(surface, lattice.nounLeftId, lattice.nounRightId, cost)
    }

    /** [start] から始まる語を、終了位置ごとに集める。候補から消した語は除く。 */
    fun wordsFrom(reading: String, start: Int, fuzzy: Boolean): Map<Int, List<LatticeWord>> {
        val found = collect(reading, start, fuzzy)
        if (!dictionary.hasHidden) return found
        return found.mapValues { (end, words) ->
            val part = reading.substring(start, end)
            words.filterNot { dictionary.isHidden(part, it.surface) }
        }.filterValues { it.isNotEmpty() }
    }

    private fun collect(reading: String, start: Int, fuzzy: Boolean): Map<Int, List<LatticeWord>> {
        val lattice = dictionary.lattice
        val n = reading.length
        val result = LinkedHashMap<Int, MutableList<LatticeWord>>()
        for ((end, words) in lattice.prefixSearch(reading, start)) {
            result[end] = words.toMutableList()
        }
        for ((end, number) in NumberForms.readKana(reading, start)) {
            val word = lattice.number(number, NUMBER_COST) ?: break
            result.getOrPut(end) { ArrayList() }.add(word)
        }

        // 辞書の語を、接続コストを持つ語にする。Mozc にない語は名詞として扱う。
        fun words(entry: DictEntry, penalty: Int): List<LatticeWord> {
            val known = lattice.words(entry.reading).filter { it.surface == entry.surface }
            val found = known.ifEmpty { listOf(addedWord(entry.reading, entry.surface)) }
            val boost = dictionary.userBoost(entry.reading, entry.surface)
            return found.map { it.copy(cost = maxOf(0, it.cost + penalty - boost)) }
        }

        val typed = dictionary.commonPrefixSearch(reading, start)
        for ((end, entries) in typed) {
            for (entry in entries) {
                if (lattice === LatticeDictionary.EMPTY || dictionary.userBoost(entry.reading, entry.surface) > 0) {
                    val added = words(entry, 0)
                    val list = result.getOrPut(end) { ArrayList() }
                    list.removeAll { word -> added.any { it.surface == word.surface } }
                    list.addAll(added)
                }
            }
        }

        // 読み全体が辞書にない場合も、文中の濁点・小書き・隣接フリックを拾う。
        if (!fuzzy || n !in 4..36 || !KanaUtils.isKana(reading[start])) return result
        val exactEnds = typed.map { it.first }
        for (end in (start + 2)..minOf(n, start + 8)) {
            // 句読点や記号をまたぐ補正はしない（「では、」の読点を打ち間違いとして消さない）。
            if (!KanaUtils.isKana(reading[end - 1])) break
            val part = reading.substring(start, end)
            val variants = dictionary.findReadingsByBaseKana(KanaUtils.toBaseKana(part))
            // 打ったとおりの語があっても、小書きの打ち忘れは比べる（きよう: 器用 / 今日）。
            // 「な」が続くときは形容動詞として打ったとおりに読む（きような: 器用な）。
            // 打ったとおりにも語があるときは、はるかによく使う語だけを比べる（りよう: 利用を量で崩さない）。
            // 活用の途中の形は単独の語として数えない。
            val typedCost = dictionary.exactMatch(part).filter { it.pos != PosTag.VERB_STEM }
                .minOfOrNull { it.cost } ?: Int.MAX_VALUE
            val omitted = if (reading.getOrNull(end) == 'な') emptyList() else variants.asSequence()
                .filter { KanaUtils.omitsSmallKana(part, it) }
                .flatMap { dictionary.exactMatch(it).asSequence() }
                .filter { it.cost < typedCost - SMALL_KANA_MARGIN }
                .sortedBy { it.cost }.take(2).flatMap {
                    // 打ったとおりの語がない区間を1語の動詞にすると、名詞＋するの読み方を崩すので重めにする（りようする: 利用する）。
                    val verb = end !in exactEnds && it.pos == PosTag.VERB
                    words(it, if (verb) SPLIT_KANA_PENALTY else SMALL_KANA_PENALTY).asSequence()
                }.toList()
            if (omitted.isNotEmpty()) result.getOrPut(end) { ArrayList() }.addAll(omitted)
            if (omitted.isNotEmpty() || end in exactEnds) continue
            val alternatives = variants.asSequence().flatMap { dictionary.exactMatch(it).asSequence() }
                .sortedBy { it.cost }.take(2).flatMap { words(it, DAKUTEN_PENALTY).asSequence() }.toList()
            if (alternatives.isNotEmpty()) result.getOrPut(end) { ArrayList() }.addAll(alternatives)
        }
        if (exactEnds.none { it >= start + 2 } && n - start >= 3) {
            val part = reading.substring(start, minOf(start + 4, n))
            val near = if (!part.all(KanaUtils::isKana)) emptyList() else fuzzyMatcher.findFuzzyCandidates(part, "", 2)
                .mapNotNull { it.matchedReading }.distinct()
                .flatMap { dictionary.exactMatch(it).take(1) }
                .flatMap { words(it, NEAR_KEY_PENALTY) }
            if (near.isNotEmpty()) result.getOrPut(start + part.length) { ArrayList() }.addAll(near)
        }
        return result
    }
}
