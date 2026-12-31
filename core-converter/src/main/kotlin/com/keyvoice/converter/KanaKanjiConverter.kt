package com.keyvoice.converter

/**
 * 従来型かな漢字変換（品詞接続考慮 Trie + Viterbi ラティス + 予測変換）と
 * 曖昧・Typo吸収、ローカルLLM候補マージを統合するハイブリッド変換エンジン。
 */
class KanaKanjiConverter(
    val dictionary: TrieDictionary = TrieDictionary.loadBundled(),
) {
    private val fuzzyMatcher = FuzzyMatcher(dictionary)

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
        return withKanaForms(ranked, reading, request.maxCandidates)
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
     * 非同期に返ってきたローカルLLM（zenz等）の候補を既存候補リストへ自然に統合する。
     * LLM候補は最上位またはユーザー学習直後に挿入し、重複は統合する。
     */
    fun mergeExternalCandidates(
        baseCandidates: List<Candidate>,
        llmCandidates: List<Candidate>,
        maxCandidates: Int = 18,
    ): List<Candidate> {
        if (llmCandidates.isEmpty()) return baseCandidates
        val merged = LinkedHashMap<String, Candidate>()

        // ユーザー履歴最上位がある場合は1位を尊重し、LLM候補はその直後に差し込む
        val topHistory = baseCandidates.firstOrNull { it.source == CandidateSource.USER_HISTORY }
        if (topHistory != null) {
            merged[topHistory.text] = topHistory
        }

        for (llm in llmCandidates) {
            if (llm.text.isBlank()) continue
            merged.putIfAbsent(llm.text, llm)
        }

        for (c in baseCandidates) {
            merged.putIfAbsent(c.text, c)
        }

        return withKanaForms(merged.values.toList(), baseCandidates.firstOrNull()?.reading.orEmpty(), maxCandidates)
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
                    if (end in exactEnds) continue
                    val part = reading.substring(i, end)
                    val variants = dictionary.findReadingsByBaseKana(KanaUtils.toBaseKana(part))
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
                    val baseWordCost = maxOf(600, entry.cost - boost)
                    for (prev in dp[i]) {
                        val trans = transitionCost(prev.lastPos, entry.pos)
                        val edgeCost = maxOf(300, baseWordCost + trans + segmentPenalty)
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

        return dp[n]
            .map { node ->
                val eosPenalty = eosTransitionCost(node.lastPos)
                val totalWithEos = node.cost + eosPenalty
                val avgCost = totalWithEos / maxOf(1, node.segments)
                // 分割ペナルティは上限 900 に抑え、長文でもリテラル(8200)や曖昧候補に負けないようにする
                val splitPenalty = if (node.segments > 1) {
                    minOf(900, (node.segments - 1) * 260)
                } else {
                    150
                }
                val unknownPenalty = node.unknownChars * 750
                val score = avgCost + splitPenalty + unknownPenalty
                Candidate(
                    text = node.text,
                    segments = generateSequence(node) { it.previous }.mapNotNull { part ->
                        part.previous?.let { prev ->
                            reading.substring(prev.end, part.end) to part.text.substring(prev.text.length)
                        }
                    }.toList().asReversed(),
                    reading = reading,
                    score = score,
                    source = CandidateSource.CONVENTIONAL,
                )
            }
            .sortedBy { it.score }
            .distinctBy { it.text }
            .take(nBest)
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
