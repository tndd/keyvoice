package com.keyvoice.converter

/**
 * かな漢字変換の入口。文節変換（[LatticeSearch]）・予測・打ち間違いの補正・かな表記の候補を1列に並べる。
 *
 * 文節変換と、読み全体が1語の候補は、どちらもラティスの経路コストで比べる。
 * 予測と補正は、その語を打ち切った（正しく打った）場合の経路コストに、足りない分・違う分の重みを足して同じ列で比べる。
 */
class KanaKanjiConverter(
    val dictionary: TrieDictionary = TrieDictionary.loadBundled(),
) {
    private val fuzzyMatcher = FuzzyMatcher(dictionary)

    private companion object {
        const val CONVENTIONAL_BEFORE_LLM = 4
        /** 小書きの打ち忘れ（きよう→きょう）の追加コスト。 */
        const val SMALL_KANA_PENALTY = 300
        const val SMALL_KANA_MARGIN = 1000
        const val SPLIT_KANA_PENALTY = 1200
        const val DAKUTEN_PENALTY = 4000
        const val NEAR_KEY_PENALTY = 5000
        /** 学習した語など、Mozc にない語のコスト（学習の分を引く前）。 */
        const val ADDED_WORD_COST = 5000
        /** 位取りのある数（二千五）を1語とみなすコスト。 */
        const val NUMBER_COST = 3500
        const val N_BEST = 10
        /** 予測そのものの重み。打った文字が増えるほど当たりやすいので、1文字ごとに軽くする。 */
        const val PREDICT_COST = 4000
        const val PREDICT_TYPED_BONUS = 800
        /** 予測で足りない1文字ごとの重み。 */
        const val PREDICT_MISSING_COST = 400
        /** 読み全体を1語の打ち間違いとみなすときの重み。 */
        const val FUZZY_COST = 6000
        /** かなだけの候補は、漢字を含む候補に少し譲る（くる → 来る）。 */
        const val KANA_COST = 1500
        /** 左文脈に出た語を優先する分。 */
        const val CONTEXT_BONUS = 1200
    }

    /** 入力文字列から変換候補を作る。打鍵ごとに呼ばれる。 */
    fun convert(request: ConversionRequest): List<Candidate> {
        val reading = KanaUtils.katakanaToHiragana(request.reading.trim())
        if (reading.isEmpty() && request.rawRomaji.isEmpty()) return emptyList()

        val paths = if (reading.isEmpty()) emptyList() else {
            LatticeSearch(dictionary.lattice) { latticeWords(reading, it, request.enableFuzzy) }.search(reading, N_BEST)
        }
        val ranked = ArrayList<Candidate>()
        for (path in paths) {
            val learned = dictionary.userBoost(reading, path.text) > 0
            val context = if (path.text.length >= 2 && path.text in request.precedingContext) CONTEXT_BONUS else 0
            ranked += Candidate(
                text = path.text,
                reading = reading,
                score = path.cost - context + kanaCost(reading, path.text),
                source = if (learned) CandidateSource.USER_HISTORY else CandidateSource.CONVENTIONAL,
                segments = if (path.isSingleWord) emptyList() else path.segments,
            )
        }
        val words = wholeWords(reading)
        ranked += words
        // 読み全体を1語と読むのがいちばん自然なら、予測と補正をその語の後ろに置く。
        val word = words.minOfOrNull { it.score }
        val floor = if (word != null && paths.none { it.cost < word }) word + 1 else Int.MIN_VALUE
        ranked += predictions(reading, floor, ranked.minOfOrNull { it.score })
        if (request.enableFuzzy) ranked += typoCandidates(reading, request.rawRomaji, floor)
        // 読み全体を学習した候補を最優先にし、よく選ぶ順に並べる。
        val sorted = ranked
            .sortedWith(compareByDescending<Candidate> { if (it.reading == reading) dictionary.userBoost(reading, it.text) else 0 }.thenBy { it.score })
            .distinctBy { it.text }
        val numbered = withArabicNumbers(sorted, paths, reading)
        val listed = (numbered + literals(reading, request.rawRomaji)).distinctBy { it.text }
        return withSymbols(withKanaForms(listed, reading, request.rawRomaji, request.maxCandidates), reading)
    }

    /** 読み全体が1語の候補。N-best に入りきらない同音語を補う。 */
    private fun wholeWords(reading: String): List<Candidate> =
        (dictionary.lattice.words(reading).map { it.surface } + dictionary.exactMatch(reading).map { it.surface })
            .distinct()
            .map {
                Candidate(it, reading, wordCost(reading, it) + kanaCost(reading, it), sourceOf(reading, it))
            }

    /** 前方一致の予測。前に選んだ語は、長くても最良の変換 [best] のすぐ後ろに出す。 */
    private fun predictions(reading: String, floor: Int, best: Int?): List<Candidate> =
        dictionary.predictPrefix(reading, limit = 8).filter { it.reading != reading }.mapIndexed { index, entry ->
            val missing = entry.reading.length - reading.length
            val cost = wordCost(entry.reading, entry.surface) + missing * PREDICT_MISSING_COST +
                maxOf(0, PREDICT_COST - reading.length * PREDICT_TYPED_BONUS)
            val source = sourceOf(entry.reading, entry.surface)
            val recalled = source == CandidateSource.USER_HISTORY && reading.length >= 2 && best != null
            Candidate(entry.surface, entry.reading, maxOf(floor, if (recalled) minOf(cost, best!! + 1 + index) else cost), source)
        }

    private fun typoCandidates(reading: String, rawRomaji: String, floor: Int): List<Candidate> {
        return fuzzyMatcher.findFuzzyCandidates(reading, rawRomaji, limit = 6).map {
            val cost = wordCost(it.matchedReading ?: reading, it.text) + FUZZY_COST
            it.copy(score = maxOf(floor, cost))
        }
    }

    /** 読みをかなで書いただけの候補に足すコスト。ふだんかなで書く語（いい・スマホ）には足さない。 */
    private fun kanaCost(reading: String, text: String): Int {
        val isKana = text == reading || text == KanaUtils.hiraganaToKatakana(reading)
        return if (!isKana || dictionary.exactMatch(reading).firstOrNull()?.surface == text) 0 else KANA_COST
    }

    private fun sourceOf(reading: String, surface: String) =
        if (dictionary.userBoost(reading, surface) > 0) CandidateSource.USER_HISTORY else CandidateSource.CONVENTIONAL

    /** 1語だけを文頭から文末まで置いたときの経路コスト。 */
    private fun wordCost(reading: String, surface: String): Int {
        val lattice = dictionary.lattice
        val words = lattice.words(reading).filter { it.surface == surface }.ifEmpty { listOf(addedWord(reading, surface)) }
        return words.minOf {
            lattice.connection(LatticeDictionary.BOUNDARY_ID, it.leftId) + it.cost + lattice.connection(it.rightId, LatticeDictionary.BOUNDARY_ID)
        } - dictionary.userBoost(reading, surface)
    }

    /** Mozc にない語は名詞として扱う。 */
    private fun addedWord(reading: String, surface: String): LatticeWord {
        val lattice = dictionary.lattice
        val known = dictionary.exactMatch(reading).firstOrNull { it.surface == surface }?.cost ?: ADDED_WORD_COST
        val cost = if (lattice === LatticeDictionary.EMPTY) known else minOf(known, ADDED_WORD_COST)
        return LatticeWord(surface, lattice.nounLeftId, lattice.nounRightId, cost)
    }

    /** 最良の読み方に数があれば、算用数字の書き方も並べる。位取りのある数（二千五年）は算用数字を先にする。 */
    private fun withArabicNumbers(ranked: List<Candidate>, paths: List<LatticePath>, reading: String): List<Candidate> {
        val lattice = dictionary.lattice
        val sources = listOfNotNull(paths.firstOrNull()?.words) +
            lattice.words(reading).map(::listOf)
        for (words in sources) {
            val isNumber = { word: LatticeWord -> lattice.isNumber(word) || NumberForms.isCounted(word.surface) }
            val text = NumberForms.arabic(words, isNumber) ?: continue
            val kanji = words.joinToString("") { it.surface }
            val index = ranked.indexOfFirst { it.text == kanji }
            if (index < 0 || ranked.any { it.text == text }) continue
            val compound = kanji.windowed(2).any { pair -> pair.all(NumberForms::isNumeral) }
            val learned = ranked[index].source == CandidateSource.USER_HISTORY
            val candidate = ranked[index].copy(text = text, source = CandidateSource.CONVENTIONAL, segments = emptyList())
            return ranked.toMutableList().apply { add(if (compound && !learned) index else index + 1, candidate) }
        }
        return ranked
    }

    /** ひらがな・カタカナ・生ローマ字。 */
    private fun literals(reading: String, rawRomaji: String): List<Candidate> {
        val katakana = KanaUtils.hiraganaToKatakana(reading)
        val forms = listOf(reading, katakana, KanaUtils.halfWidthKatakana(katakana)).filter { it.isNotEmpty() } +
            listOf(rawRomaji).filter { it.isNotBlank() }
        return forms.distinct().map { Candidate(it, reading.ifEmpty { rawRomaji }, Int.MAX_VALUE, CandidateSource.LITERAL) }
    }

    // 句読点は打ったまま、括弧は「」を先頭にする。記号と絵文字は言葉そのものの後ろへ、件数を絞らず並べる。
    private fun withSymbols(ranked: List<Candidate>, reading: String): List<Candidate> {
        val symbols = SymbolCandidates.forReading(reading)
        if (symbols.isEmpty()) return ranked
        val head = SymbolCandidates.headword(reading)
            ?.let { listOf(Candidate(it, reading, 0, CandidateSource.LITERAL)) }.orEmpty()
        val list = symbols.mapIndexed { index, text -> Candidate(text, reading, 100 + index, CandidateSource.LITERAL) }
        return (head + list + ranked).distinctBy { it.text }
    }

    // 先頭候補は維持し、辞書や遅着したLLM候補で定型候補が押し出されるのを防ぐ。
    private fun withKanaForms(ranked: List<Candidate>, reading: String, rawRomaji: String, limit: Int): List<Candidate> {
        if (ranked.size <= limit || limit <= 1) return ranked.take(limit)
        val wide = KanaUtils.hiraganaToKatakana(reading)
        val forms = listOf(wide, KanaUtils.halfWidthKatakana(wide), reading, rawRomaji)
        val tail = ranked.drop(1)
        val fixed = forms.mapNotNull { form -> tail.firstOrNull { it.text == form } }.distinct().take(limit - 1)
        val keep = ranked.filterNot { it in fixed }.take(limit - fixed.size)
        return ranked.filter { it in keep || it in fixed }
    }

    /**
     * 非同期に返ってきたローカルLLM（zenz等）の候補を足す。
     * 通常の変換を先に見せるため、先頭の数件より後ろ（候補を展開した2段目以降）へ差し込む。
     */
    fun mergeExternalCandidates(
        baseCandidates: List<Candidate>,
        llmCandidates: List<Candidate>,
    ): List<Candidate> {
        val known = baseCandidates.mapTo(mutableSetOf()) { it.text }
        val extra = llmCandidates.filter { it.text.isNotBlank() && known.add(it.text) }
        return baseCandidates.take(CONVENTIONAL_BEFORE_LLM) + extra + baseCandidates.drop(CONVENTIONAL_BEFORE_LLM)
    }

    fun learnSelection(reading: String, surface: String) {
        dictionary.recordSelection(reading, surface)
    }

    /** [start] から始まる語を、終了位置ごとに集める。 */
    private fun latticeWords(reading: String, start: Int, fuzzy: Boolean): Map<Int, List<LatticeWord>> {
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
            val found = known.ifEmpty {
                listOf(addedWord(entry.reading, entry.surface))
            }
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
