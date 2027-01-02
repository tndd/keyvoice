package com.keyvoice.converter

import java.text.Normalizer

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
    private val wordSource = LatticeWordSource(dictionary, fuzzyMatcher)

    private companion object {
        const val CONVENTIONAL_BEFORE_LLM = 4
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

    /**
     * 入力文字列から変換候補を作る。打鍵ごとに、別スレッドからも呼ばれる。
     * [checkActive] は途中で何度か呼ぶので、不要になったら例外を投げてやめさせられる。
     */
    fun convert(request: ConversionRequest, checkActive: () -> Unit = {}): List<Candidate> = synchronized(dictionary) {
        candidates(request, checkActive)
    }

    private fun candidates(request: ConversionRequest, checkActive: () -> Unit): List<Candidate> {
        val reading = KanaUtils.katakanaToHiragana(request.reading.trim())
        if (reading.isEmpty() && request.rawRomaji.isEmpty()) return emptyList()

        val paths = if (reading.isEmpty()) emptyList() else {
            LatticeSearch(dictionary.lattice) {
                checkActive()
                wordSource.wordsFrom(reading, it, request.enableFuzzy)
            }.search(reading, N_BEST)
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
        val sorted = visible(reading, ranked)
            .sortedWith(compareByDescending<Candidate> { if (it.reading == reading) dictionary.userBoost(reading, it.text) else 0 }.thenBy { it.score })
            .distinctBy { it.text }
        val numbered = withArabicNumbers(sorted, paths, reading)
        val listed = (numbered + literals(reading, request.rawRomaji)).distinctBy { it.text }
        return withSymbols(withKanaForms(listed, reading, request.rawRomaji, request.maxCandidates), reading)
    }

    /** [reading] を打ったときの [candidates] から、消した候補を除く。 */
    fun visible(reading: String, candidates: List<Candidate>): List<Candidate> =
        if (!dictionary.hasHidden) candidates
        else candidates.filterNot { dictionary.isHidden(reading, it.text) || dictionary.isHidden(it.reading, it.text) }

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
        val words = lattice.words(reading).filter { it.surface == surface }.ifEmpty { listOf(wordSource.addedWord(reading, surface)) }
        return words.minOf {
            lattice.connection(LatticeDictionary.BOUNDARY_ID, it.leftId) + it.cost + lattice.connection(it.rightId, LatticeDictionary.BOUNDARY_ID)
        } - dictionary.userBoost(reading, surface)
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
        val extra = llmCandidates.filter { it.text.isNotBlank() && !dictionary.isHidden(it.reading, it.text) && known.add(it.text) }
        return baseCandidates.take(CONVENTIONAL_BEFORE_LLM) + extra + baseCandidates.drop(CONVENTIONAL_BEFORE_LLM)
    }

    /**
     * ローカルLLMの1位 [text] が通常の候補にもあるときだけ、その候補を先頭へ移す。
     * 両者が一致した読み方に限るので、読みにない語をLLMが作っても先頭には出ない。
     * 自分で選んで学習した候補と、記号の一覧の先頭は動かさない。
     * 先頭が辞書の1語（否が応でも・二段階認証）のときも動かさない。LLMは文脈のない単語に弱い。
     * かなだけの表記は必ず候補にあり、一致の裏付けにならないので対象にしない。
     */
    fun promoteAgreed(candidates: List<Candidate>, reading: String, text: String): List<Candidate> {
        val first = candidates.firstOrNull() ?: return candidates
        if (first.reading == reading && first.source == CandidateSource.USER_HISTORY) return candidates
        if (SymbolCandidates.forReading(reading).isNotEmpty()) return candidates
        if (dictionary.lattice.words(reading).any { it.surface == first.text }) return candidates
        if (text == reading || KanaUtils.katakanaToHiragana(text) == reading) return candidates
        // 全角・半角の違いは同じ候補とみなし、表記は通常の候補に合わせる。
        val key = normalized(text)
        val agreed = candidates.firstOrNull { it.reading == reading && normalized(it.text) == key } ?: return candidates
        return listOf(agreed) + (candidates - agreed)
    }

    private fun normalized(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)

    fun learnSelection(reading: String, surface: String) {
        dictionary.recordSelection(reading, surface)
    }
}
