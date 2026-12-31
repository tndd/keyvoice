package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KanaKanjiConverterTest {

    private val converter: KanaKanjiConverter by lazy {
        KanaKanjiConverter(TrieDictionary.loadBundled())
    }

    @Test fun kanaFormsSurviveRankingAndAsyncMerge() {
        assertEquals("ｶﾞｯﾂﾎﾟｰｽﾞ･ｳﾞA", KanaUtils.halfWidthKatakana("ガッツポーズ・ヴA"))
        val base = converter.convert(ConversionRequest(reading = "にほんご", maxCandidates = 3))
        assertEquals(listOf("日本語", "ニホンゴ", "ﾆﾎﾝｺﾞ"), base.map { it.text })
        val merged = converter.mergeExternalCandidates(base, listOf(base.first().copy(text = "別案")), 3)
        assertEquals(listOf("別案", "ニホンゴ", "ﾆﾎﾝｺﾞ"), merged.map { it.text })
    }

    @Test
    fun bundledDictionaryLoadsSubstantialEntries() {
        assertTrue("Expected >= 10000 entries, got ${converter.dictionary.entryCount}", converter.dictionary.entryCount >= 10000)
    }

    @Test
    fun convertsCommonJapaneseWordsAndPhrases() {
        val res1 = converter.convert(ConversionRequest(reading = "にほんご"))
        assertTrue("Expected 日本語 in ${res1.map { it.text }}", res1.any { it.text == "日本語" })

        val res2 = converter.convert(ConversionRequest(reading = "きょうはてんき"))
        assertTrue(
            "Expected compound conversion containing 今日 and 天気 in ${res2.map { it.text }}",
            res2.any { it.text.contains("今日") && it.text.contains("天気") },
        )
    }

    @Test
    fun catchesDakutenAndSmallKanaOmissionsAsFuzzyCandidates() {
        // 小書き抜け: きよう -> きょう(今日)
        val res = converter.convert(ConversionRequest(reading = "きよう", enableFuzzy = true))
        assertTrue(
            "Expected 今日 from fuzzy reading きよう, got ${res.map { "${it.text}(${it.source})" }}",
            res.any { it.text == "今日" && it.source == CandidateSource.FUZZY_TYPO },
        )
    }

    @Test
    fun catchesTranspositionAndFlickTypos() {
        // 隣接転置: ありがうと -> ありがとう ('と' と 'う' の転置)
        val res1 = converter.convert(ConversionRequest(reading = "ありがうと", enableFuzzy = true))
        assertTrue(
            "Expected ありがとう from ありがうと, got ${res1.map { it.text }}",
            res1.any { it.text == "ありがとう" },
        )

        // 12キーフリック方向ミス: あろがとう -> ありがとう ('り' と 'ろ' は同じら行)
        val res2 = converter.convert(ConversionRequest(reading = "あろがとう", enableFuzzy = true))
        assertTrue(
            "Expected ありがとう from flick typo あろがとう, got ${res2.map { it.text }}",
            res2.any { it.text == "ありがとう" },
        )
    }

    @Test
    fun catchesRomajiTypoAlongsideConventionalCandidates() {
        val res = converter.convert(
            ConversionRequest(
                reading = "ありがおつ",
                rawRomaji = "arigaotu",
                enableFuzzy = true,
            )
        )
        assertTrue("Expected ありがとう in ${res.map { it.text }}", res.any { it.text == "ありがとう" })
    }

    @Test
    fun learnsUserSelectionAndMergesLocalLlmCandidates() {
        val localConverter = KanaKanjiConverter(TrieDictionary.loadBundled())
        localConverter.learnSelection("きーぼいす", "KeyVoice")
        val afterLearn = localConverter.convert(ConversionRequest(reading = "きーぼいす"))
        assertEquals("KeyVoice", afterLearn.first().text)
        assertEquals(CandidateSource.USER_HISTORY, afterLearn.first().source)

        val base = localConverter.convert(ConversionRequest(reading = "にほんご"))
        val llm = listOf(
            Candidate(
                text = "日本語入力",
                reading = "にほんご",
                score = 100,
                source = CandidateSource.LOCAL_LLM,
            )
        )
        val merged = localConverter.mergeExternalCandidates(base, llm)
        assertEquals("日本語入力", merged.first().text)
        assertEquals("AI", merged.first().badge)
    }

    @Test
    fun convertsMultiClauseSentencesWithoutLosingToLiteralsOrFuzzy() {
        val cases = listOf(
            "きょうはてんきがいいです" to listOf("今日", "天気"),
            "きのうかいしゃにいきました" to listOf("昨日", "会社", "行きました"),
            "あしたのかいぎのしりょうをかくにんします" to listOf("明日", "会議", "資料", "確認"),
            "にほんごのへんかんせいどをかいぜんする" to listOf("日本語", "変換", "精度", "改善"),
        )
        for ((reading, expectedTokens) in cases) {
            val candidates = converter.convert(ConversionRequest(reading = reading, enableFuzzy = true))
            val top = candidates.first()
            assertTrue(
                "Expected top candidate for '$reading' to not be literal hiragana, got ${candidates.take(5).map { "${it.text}(${it.score},${it.source})" }}",
                top.source != CandidateSource.LITERAL && top.source != CandidateSource.FUZZY_TYPO,
            )
            for (token in expectedTokens) {
                assertTrue(
                    "Expected top candidate '${top.text}' for '$reading' to contain '$token' (all=${candidates.take(5).map { it.text }})",
                    top.text.contains(token),
                )
            }
        }
    }

    @Test
    fun prioritizesKanjiOverHiraganaForCommonVerbsAndNouns() {
        assertEquals("見る", converter.convert(ConversionRequest(reading = "みる")).first().text)
        assertEquals("来る", converter.convert(ConversionRequest(reading = "くる")).first().text)
        assertEquals("漢字", converter.convert(ConversionRequest(reading = "かんじ")).first().text)
        assertEquals("食べた", converter.convert(ConversionRequest(reading = "たべた")).first().text)
        assertEquals("カタカナ", converter.convert(ConversionRequest(reading = "かたかな")).first().text)
    }
}
