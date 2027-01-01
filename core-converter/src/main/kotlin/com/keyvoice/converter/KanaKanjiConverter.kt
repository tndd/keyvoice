package com.keyvoice.converter

/**
 * 従来型かな漢字変換（単語間の接続コスト Trie + Viterbi ラティス + 予測変換）と
 * 曖昧・Typo吸収、ローカルLLM候補マージを統合するハイブリッド変換エンジン。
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
        const val DAKUTEN_PENALTY = 2100
        const val NEAR_KEY_PENALTY = 3600
        /** 辞書にない1文字を通すコスト。 */
        const val UNKNOWN_COST = 15000
        /** 学習した語など、Mozc にない語のコスト（学習の分を引く前）。 */
        const val ADDED_WORD_COST = 5000
        const val BEAM_WIDTH = 30
    }

    /**
     * 入力文字列から変換候補リストを同期生成する（< 15ms 目標）。
     */
    fun convert(request: ConversionRequest): List<Candidate> {
        val reading = KanaUtils.katakanaToHiragana(request.reading.trim())
        if (reading.isEmpty() && request.rawRomaji.isEmpty()) return emptyList()

        val resultMap = LinkedHashMap<String, Candidate>()

        fun putCandidate(candidate: Candidate) {
            val prev = resultMap[candidate.text]
            if (prev == null || candidate.score < prev.score) {
                resultMap[candidate.text] = candidate
            }
        }

        val hasExactMatch = reading.isNotEmpty() && dictionary.exactMatch(reading).isNotEmpty()

        if (reading.isNotEmpty()) {
            // 1. 辞書完全一致（最優先）
            for (entry in dictionary.exactMatch(reading)) {
                val boost = dictionary.userBoost(entry.reading, entry.surface)
                val source = if (boost > 0) CandidateSource.USER_HISTORY else CandidateSource.CONVENTIONAL
                putCandidate(
                    Candidate(
                        text = entry.surface,
                        reading = reading,
                        score = entry.cost - boost,
                        source = source,
                    )
                )
            }

            // 2. 単語間の接続コスト付き Viterbi による複合文節変換（2文字以上）
            if (reading.length >= 2) {
                for (path in viterbiConvert(reading, nBest = 5, fuzzy = request.enableFuzzy)) {
                    putCandidate(path)
                }
            }

            // 3. 前方一致予測変換（完全一致・文節変換を邪魔しない控えめな優先度）
            val basePredictPenalty = when {
                reading.length <= 2 -> 900
                hasExactMatch -> 1850
                else -> 1500
            }
            for (entry in dictionary.predictPrefix(reading, limit = 8)) {
                if (entry.reading == reading) continue
                val boost = dictionary.userBoost(entry.reading, entry.surface)
                val penalty = (entry.reading.length - reading.length) * 380 + basePredictPenalty
                putCandidate(
                    Candidate(
                        text = entry.surface,
                        reading = entry.reading,
                        score = entry.cost + penalty - boost,
                        source = if (boost > 0) CandidateSource.USER_HISTORY else CandidateSource.CONVENTIONAL,
                    )
                )
            }
        }

        // 4. 曖昧・Typo候補（従来変換と併用。通常変換がある場合はその後ろへ配置）
        if (request.enableFuzzy) {
            val fuzzyCandidates = fuzzyMatcher.findFuzzyCandidates(
                reading = reading,
                rawRomaji = request.rawRomaji,
                limit = 6,
            )
            for (fc in fuzzyCandidates) {
                if (fc.text !in resultMap) {
                    putCandidate(fc)
                }
            }
        }

        // 5. リテラル候補（ひらがな・カタカナ・生ローマ字）
        if (reading.isNotEmpty()) {
            putCandidate(
                Candidate(
                    text = reading,
                    reading = reading,
                    score = 8200,
                    source = CandidateSource.LITERAL,
                )
            )
            val katakana = KanaUtils.hiraganaToKatakana(reading)
            val narrow = KanaUtils.halfWidthKatakana(katakana)
            if (narrow != katakana) {
                putCandidate(Candidate(text = narrow, reading = reading, score = 8400, source = CandidateSource.LITERAL))
            }
            if (katakana != reading) {
                putCandidate(
                    Candidate(
                        text = katakana,
                        reading = reading,
                        score = 8300,
                        source = CandidateSource.LITERAL,
                    )
                )
            }
        }
        if (request.rawRomaji.isNotBlank() && request.rawRomaji != reading) {
            putCandidate(
                Candidate(
                    text = request.rawRomaji,
                    reading = reading.ifEmpty { request.rawRomaji },
                    score = 9000,
                    source = CandidateSource.LITERAL,
                )
            )
        }

        val ranked = resultMap.values
            .sortedBy {
                val contextual = it.text.length >= 2 && request.precedingContext.contains(it.text)
                it.score - (if (contextual) 1200 else 0)
            }
        return withSymbols(withKanaForms(ranked, reading, request.maxCandidates), reading)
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
    private fun withKanaForms(ranked: List<Candidate>, reading: String, limit: Int): List<Candidate> {
        if (ranked.size <= limit || limit <= 1) return ranked.take(limit)
        val wide = KanaUtils.hiraganaToKatakana(reading)
        val forms = setOf(wide, KanaUtils.halfWidthKatakana(wide))
        val fixed = ranked.drop(1).filter { it.text in forms }.take(limit - 1)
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

    /**
     * 単語どうしの接続コストを使う N-best Viterbi ラティス探索。
     * 語彙とコストは Mozc のもの（[LatticeDictionary]）で、学習した語と打ち間違いの補正をここで足す。
     */
    private fun viterbiConvert(reading: String, nBest: Int, fuzzy: Boolean): List<Candidate> {
        class Node(
            val text: String,
            val cost: Int,
            val unknownChars: Int,
            val rightId: Int,
            val word: LatticeWord?,
            val previous: Node?,
            val end: Int,
        )

        val lattice = dictionary.lattice
        val n = reading.length
        val dp = Array(n + 1) { ArrayList<Node>() }
        dp[0].add(Node("", 0, 0, LatticeDictionary.BOUNDARY_ID, null, null, 0))

        for (i in 0 until n) {
            if (dp[i].isEmpty()) continue
            val prevs = dp[i].sortedBy { it.cost }.distinctBy { it.text to it.rightId }.take(BEAM_WIDTH)
            for ((end, words) in latticeWords(reading, i, fuzzy)) {
                for (word in words) {
                    // この語へのつながりが安い2つだけを残す。
                    var best: Node? = null
                    var second: Node? = null
                    var bestCost = Int.MAX_VALUE
                    var secondCost = Int.MAX_VALUE
                    for (prev in prevs) {
                        val cost = prev.cost + lattice.connection(prev.rightId, word.leftId)
                        if (cost < bestCost) {
                            second = best
                            secondCost = bestCost
                            best = prev
                            bestCost = cost
                        } else if (cost < secondCost) {
                            second = prev
                            secondCost = cost
                        }
                    }
                    for ((prev, cost) in listOf(best to bestCost, second to secondCost)) {
                        if (prev == null) continue
                        dp[end].add(
                            Node(prev.text + word.surface, cost + word.cost, prev.unknownChars, word.rightId, word, prev, end)
                        )
                    }
                }
            }

            // 未知語フォールバック（1文字ひらがな通過）
            val prev = prevs.minBy { it.cost + lattice.connection(it.rightId, lattice.nounLeftId) }
            val unknown = LatticeWord(reading[i].toString(), lattice.nounLeftId, lattice.nounRightId, UNKNOWN_COST)
            dp[i + 1].add(
                Node(
                    prev.text + unknown.surface,
                    prev.cost + lattice.connection(prev.rightId, unknown.leftId) + unknown.cost,
                    prev.unknownChars + 1, unknown.rightId, unknown, prev, i + 1,
                )
            )
        }

        // 助動詞や接続助詞は前の語とまとめて1区切りにする（行き|まし|た → 行きました）。
        fun segments(node: Node): List<Pair<String, String>> {
            val result = ArrayList<Pair<String, String>>()
            for (part in generateSequence(node) { it.previous }.toList().asReversed()) {
                val prev = part.previous ?: continue
                val piece = reading.substring(prev.end, part.end) to part.word!!.surface
                if (part.word.attached && result.isNotEmpty()) {
                    val head = result.removeAt(result.lastIndex)
                    result.add(head.first + piece.first to head.second + piece.second)
                } else {
                    result.add(piece)
                }
            }
            return result
        }

        // 文節の分け方はコストの合計で比べる。平均で比べると、安い助詞を挟んで細かく刻んだ誤変換が上に来る。
        val paths = dp[n]
            .map { node -> node to node.cost + lattice.connection(node.rightId, LatticeDictionary.BOUNDARY_ID) }
            .sortedBy { it.second }
            .distinctBy { it.first.text }
            .take(nBest)
        val (best, bestTotal) = paths.firstOrNull() ?: return emptyList()
        // 辞書の単語や予測・曖昧候補と比べる値は、最良の分け方を1区切りあたりに直して作る。
        val count = segments(best).size
        val baseScore = bestTotal / maxOf(1, count) +
            (if (count > 1) minOf(900, (count - 1) * 260) else 150) + best.unknownChars * 750
        // 読み全体が辞書の語のときは、その語の並びは単語候補に任せる。
        val wholeWord = dictionary.exactMatch(reading).isNotEmpty()

        return paths.filterNot { (node, _) -> wholeWord && node.previous?.previous == null }.map { (node, total) ->
            Candidate(
                text = node.text,
                segments = segments(node),
                reading = reading,
                score = baseScore + (total - bestTotal) / 4,
                source = CandidateSource.CONVENTIONAL,
            )
        }
    }

    /** [start] から始まる語を、終了位置ごとに集める。 */
    private fun latticeWords(reading: String, start: Int, fuzzy: Boolean): Map<Int, List<LatticeWord>> {
        val lattice = dictionary.lattice
        val n = reading.length
        val result = LinkedHashMap<Int, MutableList<LatticeWord>>()
        for ((end, words) in lattice.prefixSearch(reading, start)) {
            result[end] = words.toMutableList()
        }

        // 辞書の語を、接続コストを持つ語にする。Mozc にない語は名詞として扱う。
        fun words(entry: DictEntry, penalty: Int): List<LatticeWord> {
            val known = lattice.words(entry.reading).filter { it.surface == entry.surface }
            val found = known.ifEmpty {
                val cost = if (lattice === LatticeDictionary.EMPTY) entry.cost else ADDED_WORD_COST
                listOf(LatticeWord(entry.surface, lattice.nounLeftId, lattice.nounRightId, cost))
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
        if (!fuzzy || n !in 4..36) return result
        val exactEnds = typed.map { it.first }
        for (end in (start + 2)..minOf(n, start + 8)) {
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
            val near = fuzzyMatcher.findFuzzyCandidates(part, "", 2)
                .mapNotNull { it.matchedReading }.distinct()
                .flatMap { dictionary.exactMatch(it).take(1) }
                .flatMap { words(it, NEAR_KEY_PENALTY) }
            if (near.isNotEmpty()) result.getOrPut(start + part.length) { ArrayList() }.addAll(near)
        }
        return result
    }
}
