package com.keyvoice.converter

/**
 * 従来型かな漢字変換（Trie + Viterbiラティス + 予測変換）と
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

        if (reading.isNotEmpty()) {
            // 1. 辞書完全一致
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

            // 2. Viterbi による複合文節変換（2文字以上）
            if (reading.length >= 2) {
                for (path in viterbiConvert(reading, nBest = 4)) {
                    putCandidate(path)
                }
            }

            // 3. 前方一致予測変換
            for (entry in dictionary.predictPrefix(reading, limit = 8)) {
                if (entry.reading == reading) continue
                val boost = dictionary.userBoost(entry.reading, entry.surface)
                val penalty = (entry.reading.length - reading.length) * 420 + 300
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

        // 4. 曖昧・Typo候補（従来変換と併用）
        if (request.enableFuzzy) {
            val fuzzyCandidates = fuzzyMatcher.findFuzzyCandidates(
                reading = reading,
                rawRomaji = request.rawRomaji,
                limit = 6,
            )
            for (fc in fuzzyCandidates) {
                // 既に従来候補に同一表記がある場合は従来候補を優先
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
                    score = 7600,
                    source = CandidateSource.LITERAL,
                )
            )
            val katakana = KanaUtils.hiraganaToKatakana(reading)
            if (katakana != reading) {
                putCandidate(
                    Candidate(
                        text = katakana,
                        reading = reading,
                        score = 7700,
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
                    score = 8500,
                    source = CandidateSource.LITERAL,
                )
            )
        }

        return resultMap.values
            .sortedBy { it.score }
            .take(request.maxCandidates)
    }

    /**
     * 非同期に返ってきたローカルLLM（zenz等）の候補を既存候補リストへ自然に統合する。
     * LLM候補は最上位または上位2位付近に挿入し、重複は統合する。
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
            val existing = merged[llm.text]
            if (existing == null) {
                merged[llm.text] = llm
            }
        }

        for (c in baseCandidates) {
            merged.putIfAbsent(c.text, c)
        }

        return merged.values.take(maxCandidates)
    }

    fun learnSelection(reading: String, surface: String) {
        dictionary.recordSelection(reading, surface)
    }

    /**
     * 簡易 N-best Viterbi ラティス探索。
     * 単語数ペナルティを入れることで長い語を自然な文節として優先する。
     */
    private fun viterbiConvert(reading: String, nBest: Int): List<Candidate> {
        data class BeamNode(
            val text: String,
            val cost: Int,
            val segments: Int,
        )

        val n = reading.length
        val dp = Array(n + 1) { ArrayList<BeamNode>() }
        dp[0].add(BeamNode(text = "", cost = 0, segments = 0))

        val segmentPenalty = 950
        val unknownCharCost = 8200

        for (i in 0 until n) {
            if (dp[i].isEmpty()) continue
            val matches = dictionary.commonPrefixSearch(reading, i)

            for ((end, entries) in matches) {
                val topEntries = entries.take(3)
                for (entry in topEntries) {
                    val boost = dictionary.userBoost(entry.reading, entry.surface)
                    val edgeCost = maxOf(500, entry.cost - boost) + segmentPenalty
                    for (prev in dp[i]) {
                        dp[end].add(
                            BeamNode(
                                text = prev.text + entry.surface,
                                cost = prev.cost + edgeCost,
                                segments = prev.segments + 1,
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
                    )
                )
            }

            // 次位置のビーム幅を制限して高速化
            for (pos in (i + 1)..n) {
                if (dp[pos].size > nBest * 3) {
                    val pruned = dp[pos]
                        .sortedBy { it.cost }
                        .distinctBy { it.text }
                        .take(nBest * 2)
                    dp[pos].clear()
                    dp[pos].addAll(pruned)
                }
            }
        }

        return dp[n]
            .sortedBy { it.cost }
            .distinctBy { it.text }
            .take(nBest)
            .map { node ->
                // 複数文節の分割候補は1語完全一致より過剰に優遇されないよう分割ペナルティを加算する
                val avgCost = node.cost / maxOf(1, node.segments)
                val splitPenalty = if (node.segments > 1) (node.segments - 1) * 1400 else 200
                Candidate(
                    text = node.text,
                    reading = reading,
                    score = avgCost + splitPenalty,
                    source = CandidateSource.CONVENTIONAL,
                )
            }
    }
}
