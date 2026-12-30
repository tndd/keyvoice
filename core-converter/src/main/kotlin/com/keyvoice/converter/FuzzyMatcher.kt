package com.keyvoice.converter

/**
 * 曖昧入力・Typo（濁点/小書き抜け、文字転置、フリック方向ミス、編集距離1、ローマ字Typo）を
 * 高速に拾って変換候補を生成するマッチャー。
 */
class FuzzyMatcher(
    private val dictionary: TrieDictionary,
) {
    /**
     * 入力読み（および任意で生ローマ字）に対する曖昧・Typo補正候補を返す。
     */
    fun findFuzzyCandidates(
        reading: String,
        rawRomaji: String = "",
        limit: Int = 6,
    ): List<Candidate> {
        if (reading.length < 2 && rawRomaji.length < 3) return emptyList()

        val scored = LinkedHashMap<String, Candidate>()

        fun register(entry: DictEntry, penalty: Int, matchedReading: String) {
            if (matchedReading == reading) return
            val score = entry.cost + penalty - dictionary.userBoost(entry.reading, entry.surface)
            val existing = scored[entry.surface]
            if (existing == null || score < existing.score) {
                scored[entry.surface] = Candidate(
                    text = entry.surface,
                    reading = reading.ifEmpty { matchedReading },
                    score = score,
                    source = CandidateSource.FUZZY_TYPO,
                    matchedReading = matchedReading,
                )
            }
        }

        // 1. 濁点・半濁点・小書き抜け/間違い（例: がっこう <-> かっこう, きよう -> きょう）
        if (reading.length >= 2) {
            val base = KanaUtils.toBaseKana(reading)
            for (altReading in dictionary.findReadingsByBaseKana(base)) {
                if (altReading == reading) continue
                for (entry in dictionary.exactMatch(altReading).take(2)) {
                    register(entry, penalty = 1250, matchedReading = altReading)
                }
            }
        }

        // 2. 隣接2文字の転置（例: ありがおつ -> ありがとう, おはうよ -> おはよう）
        if (reading.length >= 3) {
            val chars = reading.toCharArray()
            for (i in 0 until chars.size - 1) {
                if (chars[i] == chars[i + 1]) continue
                val swapped = chars.copyOf()
                swapped[i] = chars[i + 1]
                swapped[i + 1] = chars[i]
                val alt = String(swapped)
                for (entry in dictionary.exactMatch(alt).take(2)) {
                    register(entry, penalty = 1550, matchedReading = alt)
                }
                // 転置 + 濁点抜けの組み合わせもチェック
                val altBase = KanaUtils.toBaseKana(alt)
                for (baseMatch in dictionary.findReadingsByBaseKana(altBase)) {
                    if (baseMatch == reading) continue
                    for (entry in dictionary.exactMatch(baseMatch).take(1)) {
                        register(entry, penalty = 1800, matchedReading = baseMatch)
                    }
                }
            }
        }

        // 3. 12キーフリック同一キー誤爆（例: ありがとう を あろがとう と誤フリック）
        if (reading.length in 2..12) {
            val flickMatches = ArrayList<Pair<String, Int>>()
            searchFlickMistakes(
                node = dictionary.root,
                reading = reading,
                index = 0,
                mistakesUsed = 0,
                maxMistakes = 1,
                path = StringBuilder(),
                out = flickMatches,
            )
            for ((altReading, _) in flickMatches) {
                for (entry in dictionary.exactMatch(altReading).take(2)) {
                    register(entry, penalty = 1650, matchedReading = altReading)
                }
            }
        }

        // 4. 編集距離1（1文字抜け・1文字余分・1文字誤打）を Trie 枝刈り探索で拾う
        if (reading.length in 3..12 && scored.size < limit) {
            val editMatches = LinkedHashSet<String>()
            searchEditDistanceOne(
                node = dictionary.root,
                reading = reading,
                index = 0,
                editsUsed = 0,
                path = StringBuilder(),
                out = editMatches,
                maxResults = 24,
            )
            for (altReading in editMatches) {
                for (entry in dictionary.exactMatch(altReading).take(1)) {
                    register(entry, penalty = 2050, matchedReading = altReading)
                }
            }
        }

        // 5. ローマ字入力由来の Typo 候補（例: konnnitiha, arigaotu, ohayuo）
        if (rawRomaji.length >= 3) {
            for (altReading in RomajiConverter.generateFuzzyReadings(rawRomaji)) {
                if (altReading == reading) continue
                for (entry in dictionary.exactMatch(altReading).take(2)) {
                    register(entry, penalty = 1450, matchedReading = altReading)
                }
            }
        }

        return scored.values
            .sortedBy { it.score }
            .take(limit)
    }

    private fun searchFlickMistakes(
        node: TrieDictionary.TrieNode,
        reading: String,
        index: Int,
        mistakesUsed: Int,
        maxMistakes: Int,
        path: StringBuilder,
        out: MutableList<Pair<String, Int>>,
    ) {
        if (out.size >= 24) return
        if (index == reading.length) {
            if (mistakesUsed > 0 && !node.entries.isNullOrEmpty()) {
                out.add(path.toString() to mistakesUsed)
            }
            return
        }

        val target = reading[index]
        // 完全一致を優先
        node.children[target]?.let { child ->
            path.append(target)
            searchFlickMistakes(child, reading, index + 1, mistakesUsed, maxMistakes, path, out)
            path.setLength(path.length - 1)
        }

        if (mistakesUsed < maxMistakes) {
            val siblings = KanaUtils.flickSiblings(target)
            for ((edgeChar, child) in node.children) {
                if (edgeChar == target) continue
                val edgeBase = KanaUtils.toBaseKana(edgeChar.toString()).firstOrNull() ?: edgeChar
                if (edgeBase in siblings) {
                    path.append(edgeChar)
                    searchFlickMistakes(child, reading, index + 1, mistakesUsed + 1, maxMistakes, path, out)
                    path.setLength(path.length - 1)
                }
            }
        }
    }

    private fun searchEditDistanceOne(
        node: TrieDictionary.TrieNode,
        reading: String,
        index: Int,
        editsUsed: Int,
        path: StringBuilder,
        out: MutableSet<String>,
        maxResults: Int,
    ) {
        if (out.size >= maxResults) return

        if (index == reading.length) {
            if (editsUsed == 1 && !node.entries.isNullOrEmpty()) {
                out.add(path.toString())
            }
            // 末尾1文字の抜け（挿入）
            if (editsUsed == 0) {
                for ((edgeChar, child) in node.children) {
                    if (!child.entries.isNullOrEmpty()) {
                        out.add(path.toString() + edgeChar)
                        if (out.size >= maxResults) return
                    }
                }
            }
            return
        }

        val target = reading[index]
        // 一致
        node.children[target]?.let { child ->
            path.append(target)
            searchEditDistanceOne(child, reading, index + 1, editsUsed, path, out, maxResults)
            path.setLength(path.length - 1)
        }

        if (editsUsed == 0) {
            // 1文字余計に打った（削除）
            searchEditDistanceOne(node, reading, index + 1, 1, path, out, maxResults)

            for ((edgeChar, child) in node.children) {
                if (out.size >= maxResults) return
                if (edgeChar != target) {
                    // 1文字置換
                    path.append(edgeChar)
                    searchEditDistanceOne(child, reading, index + 1, 1, path, out, maxResults)
                    path.setLength(path.length - 1)
                }
                // 1文字抜け（挿入）
                path.append(edgeChar)
                searchEditDistanceOne(child, reading, index, 1, path, out, maxResults)
                path.setLength(path.length - 1)
            }
        }
    }
}
