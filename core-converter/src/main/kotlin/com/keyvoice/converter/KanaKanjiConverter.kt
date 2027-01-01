package com.keyvoice.converter

/**
 * 従来型かな漢字変換（品詞接続考慮 Trie + Viterbi ラティス + 予測変換）と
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
        const val ATTACHED_PENALTY = 200
        const val UNUSUAL_PARTICLE_PENALTY = 2500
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

            // 2. 品詞接続コスト付き Viterbi による複合文節変換（2文字以上）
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

    // 句読点は打ったままを先頭にする。一覧の読みは通常の変換1件の後ろへ、件数を絞らず並べる。
    private fun withSymbols(ranked: List<Candidate>, reading: String): List<Candidate> {
        val symbols = SymbolCandidates.forReading(reading)
        if (symbols.isEmpty()) return ranked
        val head = if (SymbolCandidates.isPunctuation(reading)) {
            listOf(Candidate(reading, reading, 0, CandidateSource.LITERAL))
        } else {
            ranked.take(1)
        }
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
     * 簡易品詞接続コストを考慮した N-best Viterbi ラティス探索。
     * 長文でも文節数ペナルティが青天井にならないよう上限を設け、
     * 予測変換や曖昧候補・リテラルに通常の文節変換が負ける現象を防ぐ。
     */
    private fun viterbiConvert(reading: String, nBest: Int, fuzzy: Boolean): List<Candidate> {
        data class BeamNode(
            val text: String,
            val cost: Int,
            val segments: Int,
            val unknownChars: Int,
            val lastPos: PosTag?,
            val previous: BeamNode? = null,
            val end: Int = 0,
        )

        val n = reading.length
        val dp = Array(n + 1) { ArrayList<BeamNode>() }
        dp[0].add(BeamNode(text = "", cost = 0, segments = 0, unknownChars = 0, lastPos = null))

        val segmentPenalty = 720
        val unknownCharCost = 6200

        for (i in 0 until n) {
            if (dp[i].isEmpty()) continue
            val matches = dictionary.commonPrefixSearch(reading, i).toMutableList()
            // 読み全体が辞書にない場合も、文中の濁点・小書き・隣接フリックを拾う。
            if (fuzzy && n in 4..36) {
                val exactEnds = matches.map { it.first }
                for (end in (i + 2)..minOf(n, i + 8)) {
                    val part = reading.substring(i, end)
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
                        .sortedBy { it.cost }.take(2).map {
                            // 打ったとおりの語がない区間を1語の動詞にすると、名詞＋するの読み方を崩すので重めにする（りようする: 利用する）。
                            val verb = end !in exactEnds && it.pos == PosTag.VERB
                            it.copy(cost = it.cost + if (verb) SPLIT_KANA_PENALTY else SMALL_KANA_PENALTY)
                        }.toList()
                    if (omitted.isNotEmpty()) matches.add(end to omitted)
                    if (omitted.isNotEmpty() || end in exactEnds) continue
                    val alternatives = variants.asSequence().flatMap { dictionary.exactMatch(it).asSequence() }
                        .sortedBy { it.cost }.take(2).map { it.copy(cost = it.cost + 2100) }.toList()
                    if (alternatives.isNotEmpty()) matches.add(end to alternatives)
                }
                if (exactEnds.none { it >= i + 2 } && n - i >= 3) {
                    val part = reading.substring(i, minOf(i + 4, n))
                    val near = fuzzyMatcher.findFuzzyCandidates(part, "", 2)
                        .mapNotNull { it.matchedReading }.distinct()
                        .flatMap { dictionary.exactMatch(it).take(1) }
                        .map { it.copy(cost = it.cost + 3600) }
                    if (near.isNotEmpty()) matches.add(i + part.length to near)
                }
            }

            for ((end, entries) in matches) {
                val topEntries = entries.sortedBy { it.cost - dictionary.userBoost(it.reading, it.surface) }.take(3)
                for (entry in topEntries) {
                    val boost = dictionary.userBoost(entry.reading, entry.surface)
                    // 助詞のカタカナ・異字表記（ノ、之、デ）は、かなの助詞より後ろにする。
                    val unusual = if (entry.pos == PosTag.PARTICLE && entry.surface != entry.reading) UNUSUAL_PARTICLE_PENALTY else 0
                    val baseWordCost = maxOf(600, entry.cost + unusual - boost)
                    for (prev in dp[i]) {
                        val trans = transitionCost(prev.lastPos, entry.pos)
                        // 助詞・助動詞は語にくっつくので、区切りの追加コストを軽くする（彼は医師 > 彼廃止）。
                        val boundary = if (entry.pos == PosTag.PARTICLE || entry.pos == PosTag.AUX) {
                            ATTACHED_PENALTY
                        } else {
                            segmentPenalty
                        }
                        val edgeCost = maxOf(300, baseWordCost + trans + boundary)
                        dp[end].add(
                            BeamNode(
                                text = prev.text + entry.surface,
                                cost = prev.cost + edgeCost,
                                segments = prev.segments + 1,
                                unknownChars = prev.unknownChars,
                                lastPos = entry.pos,
                                previous = prev, end = end,
                            )
                        )
                    }
                }
            }

            // 未知語フォールバック（1文字ひらがな通過）
            val fallbackChar = reading[i].toString()
            for (prev in dp[i]) {
                dp[i + 1].add(
                    BeamNode(
                        text = prev.text + fallbackChar,
                        cost = prev.cost + unknownCharCost,
                        segments = prev.segments + 1,
                        unknownChars = prev.unknownChars + 1,
                        lastPos = PosTag.OTHER,
                        previous = prev, end = i + 1,
                    )
                )
            }

            // 次位置のビーム幅を制限して高速化
            for (pos in (i + 1)..n) {
                if (dp[pos].size > nBest * 4) {
                    val pruned = dp[pos]
                        .sortedBy { it.cost }
                        .distinctBy { it.text to it.lastPos }
                        .take(nBest * 3)
                    dp[pos].clear()
                    dp[pos].addAll(pruned)
                }
            }
        }

        // 文節の分け方はコストの合計で比べる。平均で比べると、安い助詞を挟んで細かく刻んだ誤変換が上に来る。
        val paths = dp[n]
            .map { node -> node to node.cost + eosTransitionCost(node.lastPos) + node.unknownChars * 750 }
            .sortedBy { it.second }
            .distinctBy { it.first.text }
            .take(nBest)
        val (best, bestTotal) = paths.firstOrNull() ?: return emptyList()
        // 辞書の単語や予測・曖昧候補と比べる値は、最良の分け方を1文節あたりに直して作る。
        val baseScore = (best.cost + eosTransitionCost(best.lastPos)) / maxOf(1, best.segments) +
            (if (best.segments > 1) minOf(900, (best.segments - 1) * 260) else 150) + best.unknownChars * 750

        return paths.map { (node, total) ->
            Candidate(
                text = node.text,
                segments = generateSequence(node) { it.previous }.mapNotNull { part ->
                    part.previous?.let { prev ->
                        reading.substring(prev.end, part.end) to part.text.substring(prev.text.length)
                    }
                }.toList().asReversed(),
                reading = reading,
                score = baseScore + (total - bestTotal) / 4,
                source = CandidateSource.CONVENTIONAL,
            )
        }
    }

    private fun transitionCost(prev: PosTag?, next: PosTag): Int {
        if (prev == null) {
            return when (next) {
                PosTag.PARTICLE -> 2400
                PosTag.AUX -> 2400
                PosTag.SUFFIX -> 2200
                PosTag.VERB_STEM -> 250
                else -> 0
            }
        }
        return when (prev) {
            PosTag.NOUN -> when (next) {
                PosTag.PARTICLE -> -280
                PosTag.SUFFIX -> -220
                PosTag.AUX -> -180
                PosTag.NOUN -> 120
                PosTag.VERB, PosTag.VERB_STEM, PosTag.ADJ -> 280
                else -> 200
            }
            PosTag.PREFIX -> when (next) {
                PosTag.NOUN, PosTag.ADJ -> -220
                else -> 900
            }
            PosTag.VERB_STEM -> when (next) {
                PosTag.AUX -> -380
                PosTag.PARTICLE -> -320
                PosTag.VERB, PosTag.SUFFIX -> 0
                else -> 750
            }
            PosTag.VERB -> when (next) {
                PosTag.PARTICLE -> -200
                PosTag.AUX -> -180
                PosTag.NOUN -> 40
                PosTag.VERB, PosTag.VERB_STEM -> 280
                else -> 180
            }
            PosTag.ADJ -> when (next) {
                PosTag.NOUN -> -180
                PosTag.PARTICLE, PosTag.AUX -> -150
                else -> 180
            }
            PosTag.ADVERB -> when (next) {
                PosTag.VERB, PosTag.VERB_STEM, PosTag.ADJ, PosTag.ADVERB, PosTag.NOUN -> -120
                PosTag.PARTICLE -> -60
                PosTag.AUX, PosTag.SUFFIX -> 850
                else -> 150
            }
            PosTag.PARTICLE -> when (next) {
                PosTag.NOUN, PosTag.VERB, PosTag.VERB_STEM, PosTag.ADJ, PosTag.ADVERB, PosTag.PREFIX -> -180
                PosTag.PARTICLE -> 320
                PosTag.AUX, PosTag.SUFFIX -> 900
                else -> 200
            }
            PosTag.AUX -> when (next) {
                PosTag.PARTICLE, PosTag.AUX -> -120
                PosTag.NOUN, PosTag.VERB, PosTag.ADJ, PosTag.ADVERB -> 180
                PosTag.SUFFIX -> 650
                else -> 200
            }
            PosTag.SUFFIX -> when (next) {
                PosTag.PARTICLE, PosTag.AUX -> -180
                PosTag.NOUN -> 220
                else -> 250
            }
            PosTag.OTHER -> 250
        }
    }

    private fun eosTransitionCost(lastPos: PosTag?): Int = when (lastPos) {
        PosTag.PREFIX -> 1800
        PosTag.VERB_STEM -> 900
        else -> 0
    }
}
