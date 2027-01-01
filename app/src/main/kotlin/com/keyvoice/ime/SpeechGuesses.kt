package com.keyvoice.ime

import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.converter.CandidateText
import com.keyvoice.converter.JapaneseReader
import com.keyvoice.converter.KanaUtils
import com.keyvoice.converter.RegisteredWords

/**
 * 字の抜けや取り違えで崩れた文から、本来の文を推測する。外れることがあるため、
 * 「もしかして」として示すだけで、自動では差し替えない。
 */
internal class SpeechGuesses(
    private val engine: LocalLlmEngine,
    private val reader: JapaneseReader,
    private val registered: () -> List<Triple<String, String, Int>>,
) {
    private data class Clause(val range: IntRange, val reading: String, val before: String, val score: Float)
    /** [word] は個人辞書の語で、その範囲だけは変換せずに登録した表記を使う。 */
    private data class Guess(val clause: Clause, val reading: String, val score: Float, val word: RegisteredWords.Match? = null)

    suspend fun find(raw: String, before: String): List<String> {
        if (!engine.isZenzAvailable()) return emptyList()
        val rawTokens = reader.tokens(raw)
        val result = mutableListOf<String>()
        val guesses = clauses(raw, before).flatMap { restored(it) + fromDictionary(raw, it) }.sortedByDescending { it.score }
        for (guess in guesses) {
            val text = raw.replaceRange(guess.clause.range, convert(guess) ?: continue)
            if (text in result || CandidateText.isNotationVariant(rawTokens, reader.tokens(text))) continue
            result += text
            if (result.size == MAX_GUESSES) break
        }
        return result
    }

    /**
     * 12キーで打った未確定の読みから、打ち間違える前の読みと表記を推測する。
     * 打ちかけの読みは元から不自然に見えるため、はっきり自然になるものだけを返す。
     */
    suspend fun typed(reading: String, before: String): List<Pair<String, String>> {
        if (reading.length !in MIN_TYPED..MAX_CLAUSE || !reading.all(KanaUtils::isKana) || !engine.isZenzAvailable()) return emptyList()
        val context = before.takeLast(CONTEXT)
        val own = engine.scoreReadings(listOf(reading), context).single() ?: return emptyList()
        val clause = Clause(reading.indices, reading, context, own)
        return engine.restoreReading(reading, context, flick = true)
            .map { Guess(clause, JapaneseReader.toHiragana(it.text), it.score - own) }
            .plus(fromDictionary(reading, clause))
            // 末尾に字を足しただけのものは、打ち間違いではなく打ちかけの続き。
            .filter { it.score >= TYPED_MARGIN && (it.word != null || !it.reading.startsWith(reading)) }.sortedByDescending { it.score }.take(MAX_TYPED)
            .mapNotNull { guess ->
                val fixed = guess.word?.let { guess.reading.replaceRange(it.range, it.reading) } ?: guess.reading
                convert(guess)?.let { fixed to it }
            }.distinctBy { it.second }
    }

    /** 崩れていそうな、読みとして不自然な区切り。 */
    private suspend fun clauses(raw: String, before: String): List<Clause> {
        val found = Regex("[^、。，．！？!?\\s]+").findAll(raw).map { it.range }.mapNotNull { range ->
            val reading = reader.reading(raw.substring(range))
            if (reading.length !in MIN_CLAUSE..MAX_CLAUSE) null
            else Clause(range, reading, (before + raw.take(range.first)).takeLast(CONTEXT), 0f)
        }.toList()
        return found.mapNotNull { clause ->
            engine.scoreReadings(listOf(clause.reading), clause.before).single()?.let { clause.copy(score = it) }
        }.sortedBy { it.score / it.reading.length }.take(MAX_CLAUSES)
    }

    /** 元の読みより自然なものだけを使う。正しい文に余計な候補を出さないため。 */
    private suspend fun restored(clause: Clause): List<Guess> = engine.restoreReading(clause.reading, clause.before)
        .map { Guess(clause, JapaneseReader.toHiragana(it.text), it.score - clause.score) }
        .filter { it.score >= 0f }.take(MAX_GUESSES)

    private suspend fun fromDictionary(raw: String, clause: Clause): List<Guess> {
        val matches = RegisteredWords.find(clause.reading, registered()).mapNotNull { match ->
            if (match.surface in raw) return@mapNotNull null
            val spoken = reader.tokens(match.surface).joinToString("") { it.reading }
            // 読みが合っている語は、通常の変換候補に任せる。
            if (match.cost == 0f && spoken == match.reading) null else match to spoken
        }.take(MAX_WORDS)
        if (matches.isEmpty()) return emptyList()
        // 誤認識した形を読みとして登録した語もあるため、自然さは表記の読みで測る。
        val scores = engine.scoreReadings(matches.map { (match, spoken) -> clause.reading.replaceRange(match.range, spoken) }, clause.before)
        return matches.zip(scores).mapNotNull { (item, score) ->
            val (match, _) = item
            // 登録した読みと同じなら、崩れ方まで登録されている。
            val bonus = if (match.cost == 0f) EXACT_BONUS else if (match.count >= 2) FREQUENT_BONUS else ONCE_BONUS
            val gain = (score ?: return@mapNotNull null) - match.cost + bonus - clause.score
            if (gain < 0f) null else Guess(clause, clause.reading, gain, match)
        }
    }

    private suspend fun convert(guess: Guess): String? {
        val before = guess.clause.before
        val word = guess.word ?: return engine.convertWithZenz(guess.reading, before)
        val head = guess.reading.substring(0, word.range.first)
        val tail = guess.reading.substring(word.range.last + 1)
        val left = if (head.isEmpty()) "" else engine.convertWithZenz(head, before) ?: head
        val right = if (tail.isEmpty()) "" else engine.convertWithZenz(tail, before + left + word.surface) ?: tail
        return left + word.surface + right
    }

    /** [raw] を [chosen] に直したときに覚える語。 */
    fun wordsToLearn(raw: String, chosen: String): List<Pair<String, String>> =
        CandidateText.changes(reader.tokens(raw), reader.tokens(chosen)).flatMap { reader.tokens(it.replacement) }
            .filter { token ->
                token.independentNoun && token.reading.length >= 3 && token.reading.all { it in 'ぁ'..'ゖ' || it == 'ー' } &&
                    token.surface.any { JapaneseReader.isKanji(it) || it in 'ァ'..'ヶ' }
            }.map { it.reading to it.surface }.distinct()

    private companion object {
        const val MAX_GUESSES = 4
        const val MAX_CLAUSES = 2
        const val MAX_WORDS = 8
        const val MIN_CLAUSE = 3
        const val MAX_CLAUSE = 40
        const val CONTEXT = 32
        const val MIN_TYPED = 4
        const val MAX_TYPED = 2
        const val TYPED_MARGIN = 3f
        const val ONCE_BONUS = 4f
        const val FREQUENT_BONUS = 9f
        const val EXACT_BONUS = 12f
    }
}
