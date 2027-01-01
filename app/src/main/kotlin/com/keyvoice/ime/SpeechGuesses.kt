package com.keyvoice.ime

import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.converter.CandidateText
import com.keyvoice.converter.JapaneseReader
import com.keyvoice.converter.KanaUtils
import com.keyvoice.converter.RegisteredWords
import com.keyvoice.converter.SimilarWords

/**
 * 字の抜けや取り違え、別の語への聞き違いで崩れた文から、本来の文を推測する。外れることがあるため、
 * 「もしかして」として示すだけで、自動では差し替えない。
 */
internal class SpeechGuesses(
    private val engine: LocalLlmEngine,
    private val reader: JapaneseReader,
    private val similar: SimilarWords? = null,
    private val registered: () -> List<Triple<String, String, Int>>,
) {
    private data class Clause(val range: IntRange, val reading: String, val before: String, val score: Float)
    /** [word] は個人辞書の語で、その範囲だけは変換せずに登録した表記を使う。 */
    private data class Guess(val clause: Clause, val reading: String, val score: Float, val word: RegisteredWords.Match? = null)

    suspend fun find(raw: String, before: String): List<String> {
        if (!engine.isZenzAvailable()) return emptyList()
        val rawTokens = reader.tokens(raw)
        val result = mutableListOf<String>()
        val numbers = rawTokens.filter { it.number }.map { it.surface }
        // 表記は、読みからの変換が必要なものだけ後で作る。
        val guesses = clauses(raw, before).flatMap { restored(it) + fromDictionary(raw, it) }
            .map { guess -> guess.score to suspend { convert(guess)?.let { raw.replaceRange(guess.clause.range, it) } } } +
            soundAlikes(raw, rawTokens, before).map { (text, score) -> score to suspend { text } }
        for ((_, make) in guesses.sortedByDescending { it.first }) {
            val text = make() ?: continue
            val tokens = reader.tokens(text)
            if (text in result || CandidateText.isNotationVariant(rawTokens, tokens)) continue
            // 数字の誤りは気づきにくいため、話した数字が変わる案は出さない。
            if (numbers.isNotEmpty() && tokens.filter { it.number }.map { it.surface } != numbers) continue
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

    /** 聞き違えて別の語になっていそうな範囲。[surprise] は、前後の文脈での現れにくさ。 */
    private class Slot(val range: IntRange, val reading: String, val sentence: IntRange, val surprise: Float)

    /** 文中で浮いている名詞を、音が近く、文脈に合う語へ置き換えた文。 */
    private suspend fun soundAlikes(raw: String, tokens: List<JapaneseReader.Token>, before: String): List<Pair<String, Float>> {
        if (similar == null) return emptyList()
        return slots(raw, tokens, before).sortedByDescending { it.surprise }.take(MAX_SLOTS).flatMap { slot ->
            val words = similar.find(raw.substring(slot.range), slot.reading)
            if (words.isEmpty()) return@flatMap emptyList()
            val texts = words.map { raw.replaceRange(slot.range, it.surface) }
            // 長い文でも待たせないよう、置き換えた語を含む文だけを比べる。
            val tail = raw.length - slot.sentence.last - 1
            val scores = engine.scoreTexts(before + raw.take(slot.sentence.first),
                (listOf(raw) + texts).map { closed(it.substring(slot.sentence.first, it.length - tail)) })
            val own = scores.first() ?: return@flatMap emptyList()
            texts.indices.mapNotNull { i ->
                val closeness = 1 - words[i].distance / SimilarWords.MAX_DISTANCE
                val gain = (scores[i + 1] ?: return@mapNotNull null) - own + closeness * SOUND_BONUS - SOUND_MARGIN
                if (gain < 0f) null else texts[i] to gain
            }
        }
    }

    private suspend fun slots(raw: String, tokens: List<JapaneseReader.Token>, before: String): List<Slot> {
        val starts = tokens.runningFold(0) { at, token -> at + token.surface.length }
        return Regex("[^。！？!?\n]+").findAll(raw).map { it.range }.toList().flatMap { sentence ->
            val inside = tokens.indices.filter { starts[it] >= sentence.first && starts[it + 1] <= sentence.last + 1 }
            val spans = inside.flatMap { nounSpans(tokens, it, inside.last()) }
                .filter { span -> span.none { tokens[it].number } && tokens.getOrNull(span.first - 1)?.number != true }.distinct()
            if (spans.isEmpty()) return@flatMap emptyList()
            // 語の切れ目までの確率の差から、語ごとの現れにくさを求める。
            val ends = inside.map { starts[it + 1] }
            val scores = ends.zip(engine.scoreTexts(before + raw.take(sentence.first), ends.map { raw.substring(sentence.first, it) })).toMap()
            spans.mapNotNull { span ->
                val from = starts[span.first]
                // 直後の語とのつながりの悪さも含める。
                val until = starts[minOf(span.last + 1, inside.last()) + 1]
                val head = if (from == sentence.first) 0f else scores[from] ?: return@mapNotNull null
                val whole = scores[until] ?: return@mapNotNull null
                Slot(from until starts[span.last + 1], span.joinToString("") { tokens[it].reading }, sentence, head - whole)
            }
        }
    }

    /** [at] から始まる、1語とみなせる範囲。聞き違いは複数の語に割れることがある。 */
    private fun nounSpans(tokens: List<JapaneseReader.Token>, at: Int, last: Int): List<IntRange> {
        fun noun(i: Int) = tokens[i].independentNoun && tokens[i].detail != "代名詞"
        if (!noun(at)) return emptyList()
        if (at > 0 && noun(at - 1)) return listOf(at..at)
        var end = at
        while (end < last && (noun(end + 1) || tokens[end + 1].detail == "接尾")) end++
        val spans = mutableListOf(at..at, at..end)
        if (end + 2 <= last && tokens[end + 1].partOfSpeech == "動詞" && tokens[end + 1].detail == "自立" &&
            tokens[end + 1].surface !in LIGHT_VERBS && tokens[end + 2].partOfSpeech == "助詞"
        ) spans += at..end + 1
        return spans
    }

    private fun closed(sentence: String) = if (sentence.last() in "。！？!?") sentence else "$sentence。"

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
        const val MAX_SLOTS = 2
        const val SOUND_BONUS = 3f
        const val SOUND_MARGIN = 6f
        val LIGHT_VERBS = setOf("し", "する", "さ")
    }
}
