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
        val merged = converter.mergeExternalCandidates(base, listOf(base.first().copy(text = "別案")))
        assertEquals(listOf("日本語", "ニホンゴ", "ﾆﾎﾝｺﾞ", "別案"), merged.map { it.text })
    }

    @Test
    fun bundledDictionaryLoadsSubstantialEntries() {
        assertTrue("Expected >= 10000 entries, got ${converter.dictionary.entryCount}", converter.dictionary.entryCount >= 10000)
    }

    @Test
    fun keepsSwipeAsOneLoanword() {
        for ((reading, text) in listOf("すわいぷ" to "スワイプ", "すわいぷにゅうりょく" to "スワイプ入力")) {
            assertEquals(text, converter.convert(ConversionRequest(reading = reading)).first().text)
        }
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
        assertEquals(base.first(), merged.first())
        assertEquals("日本語入力", merged[4].text)
        assertEquals(null, merged[4].badge)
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
        assertTrue("漢字" in converter.convert(ConversionRequest(reading = "かんじ")).take(2).map { it.text })
        assertEquals("食べた", converter.convert(ConversionRequest(reading = "たべた")).first().text)
        assertEquals("カタカナ", converter.convert(ConversionRequest(reading = "かたかな")).first().text)
    }

    @Test fun prefersOmittedSmallKanaInsideSentence() {
        fun top(reading: String) = converter.convert(ConversionRequest(reading = reading)).take(3).map { it.text }
        assertEquals("今日の天気", top("きようのてんき").first())
        assertEquals("今日の天気", top("きょうのてんき").first())
        // 打ったとおりに読める語は、小書きを補った語に置き換えない。
        assertTrue(converter.convert(ConversionRequest(reading = "きようなひと")).any { it.text == "器用な人" })
        assertTrue(top("きようなひと").toString(), top("きようなひと").none { it.startsWith("今日") })
        assertEquals("病気になる", converter.convert(ConversionRequest(reading = "びようきになる")).take(3).map { it.text }.first { it.startsWith("病") })
        assertTrue(top("りようする").toString(), "利用する" in top("りようする"))
        assertEquals("学校に行く", top("がつこうにいく").first())
        assertEquals("彼は医師が硬い", top("かれはいしがかたい").first())
    }

    @Test fun choosesWordsByConnectionCost() {
        fun top(reading: String) = converter.convert(ConversionRequest(reading = reading)).first().text
        assertEquals("書類を送ってください", top("しょるいをおくってください"))
        assertTrue(top("もうすぐつきます"), top("もうすぐつきます") in listOf("もうすぐ着きます", "もうすぐ付きます"))
        assertEquals("器用な人", top("きようなひと"))
        assertEquals("自転車", top("じてんしや"))
        assertEquals("郵便局", top("ゆうびんきよく"))
        assertEquals("この機能は便利です", converter.convert(ConversionRequest(reading = "このきのうはべんりです"))
            .take(2).map { it.text }.first { it.startsWith("この機能") })
        assertEquals("新しい機能を追加する", top("あたらしいきのうをついかする"))
        assertEquals("その件は確認中です", top("そのけんはかくにんちゅうです"))
        assertEquals("駅まで迎えに来て", top("えきまでむかえにきて"))
        assertEquals("橋を渡る", top("はしをわたる"))
    }

    private fun top(reading: String) = converter.convert(ConversionRequest(reading = reading)).first().text

    @Test fun keepsPunctuationAndConvertsAroundSymbols() {
        assertEquals("では、議員の不逮捕特権", top("では、ぎいんのふたいほとっけん"))
        assertEquals("に転校し、「自分の居場所はここなんだ」と感じ", top("にてんこうし、「じぶんのいばしょはここなんだ」とかんじ"))
        assertEquals("会議（オンライン）です！", top("かいぎ（おんらいん）です！"))
    }

    @Test fun knowsEverydayWordsOutsideTheSmallDictionary() {
        for ((reading, text) in listOf("こういしつ" to "更衣室", "じょうまえ" to "錠前", "いっぴょう" to "一票", "ぜんくつ" to "前屈")) {
            assertTrue(top(reading), converter.convert(ConversionRequest(reading = reading)).take(5).any { it.text == text })
        }
    }

    @Test fun doesNotReplaceReadableInputWithTypoCorrections() {
        assertEquals("修正されずにいた", top("しゅうせいされずにいた"))
        for (reading in listOf("きざな", "うつだ", "おきてねがおみてた")) {
            assertTrue(reading, converter.convert(ConversionRequest(reading = reading)).first().source != CandidateSource.FUZZY_TYPO)
        }
    }

    @Test fun offersArabicNumbers() {
        assertEquals("2005年", top("にせんごねん"))
        assertEquals("3000円", top("さんぜんえん"))
        assertTrue("1本" in converter.convert(ConversionRequest(reading = "いっぽん")).take(5).map { it.text })
        assertEquals("一般", top("いっぱん"))
        assertEquals("20", NumberForms.parse("二十"))
        assertEquals("2005", NumberForms.parse("二〇〇五"))
        assertEquals("12万3000", NumberForms.parse("十二万三千"))
        assertEquals(null, NumberForms.parse("十百"))
        assertEquals(null, NumberForms.parse("二三十"))
    }

    @Test fun predictsFrequentAndLearnedLongWords() {
        fun texts(converter: KanaKanjiConverter, reading: String) =
            converter.convert(ConversionRequest(reading = reading)).map { it.text }
        assertEquals("よろしくお願いします", texts(converter, "よろしくおね").first())
        assertEquals("お疲れ様", texts(converter, "おつかれさま").first())
        val local = KanaKanjiConverter(TrieDictionary.loadBundled())
        local.learnSelection("かいはつぶかいぎしつ", "開発部会議室")
        assertTrue("開発部会議室" in texts(local, "かい"))
    }

    @Test fun learnedSelectionComesFirst() {
        val local = KanaKanjiConverter(TrieDictionary.loadBundled())
        local.learnSelection("きかん", "器官")
        assertEquals("器官", local.convert(ConversionRequest(reading = "きかん")).first().text)
    }

    @Test fun groupsAuxiliariesWithThePrecedingWord() {
        val top = converter.convert(ConversionRequest(reading = "かいしゃにいきました")).first()
        assertEquals(listOf("かいしゃ" to "会社", "に" to "に", "いきました" to "行きました"), top.segments)
    }

    @Test fun listsBracketsSymbolsAndEmoji() {
        fun texts(reading: String) = converter.convert(ConversionRequest(reading = reading)).map { it.text }
        assertTrue(texts("かっこ").containsAll(listOf("「」", "“”", "（）")))
        assertEquals("「」", texts("かっこ").first())
        assertEquals("記号", texts("きごう").first())
        assertEquals("絵文字", texts("えもじ").first())
        assertTrue(texts("きごう").containsAll(listOf("記号", "※", "→")))
        assertTrue(texts("えもじ").size > 300)
        assertEquals("。", texts("。").first())
        assertTrue("．" in texts("。"))
    }

    @Test fun agreedLlmCandidateMovesToTheFront() {
        val reading = "いえにはやくかえる"
        val base = converter.convert(ConversionRequest(reading = reading))
        assertTrue(base.first().text != "家に早く帰る")
        val promoted = converter.promoteAgreed(base, reading, "家に早く帰る")
        assertEquals("家に早く帰る", promoted.first().text)
        assertEquals(base.toSet(), promoted.toSet())
        // 通常の候補にないものは先頭に出さない。
        assertEquals(base, converter.promoteAgreed(base, reading, "家に速く着く"))

        // 辞書の1語は動かさず、かなだけの表記にも戻さない。
        for ((kana, text) in listOf("にだんかいにんしょう" to "に段階認証", "いえにはやくかえる" to "いえにはやくかえる")) {
            val list = converter.convert(ConversionRequest(reading = kana))
            assertEquals(list, converter.promoteAgreed(list, kana, text))
        }

        val local = KanaKanjiConverter(TrieDictionary.loadBundled())
        local.learnSelection("きかん", "器官")
        val learned = local.convert(ConversionRequest(reading = "きかん"))
        assertEquals(learned, local.promoteAgreed(learned, "きかん", "期間"))
        val brackets = converter.convert(ConversionRequest(reading = "かっこ"))
        assertEquals(brackets, converter.promoteAgreed(brackets, "かっこ", "括弧"))
    }

    @Test fun llmCandidatesFollowConventionalOnes() {
        val base = converter.convert(ConversionRequest(reading = "きょう"))
        val merged = converter.mergeExternalCandidates(base, listOf(base.first().copy(text = "AI案")))
        assertEquals(base.take(4), merged.take(4))
        assertEquals("AI案", merged[4].text)
    }

    private fun KanaKanjiConverter.texts(reading: String) = convert(ConversionRequest(reading = reading)).map { it.text }

    @Test fun oneWrongChoiceDoesNotBuryTheRightWord() {
        val local = KanaKanjiConverter(TrieDictionary.loadBundled())
        assertEquals("誤変換", local.texts("ごへんかん").first())
        repeat(3) { local.learnSelection("ごへんかん", "ご変換") }
        assertEquals("ご変換", local.texts("ごへんかん").first())
        assertTrue(local.texts("ごへんかんがおおい").indexOf("誤変換が多い") in 0..2)
        // 正しい語を同じだけ選べば、元の順に戻る。
        repeat(3) { local.learnSelection("ごへんかん", "誤変換") }
        assertEquals("誤変換", local.texts("ごへんかん").first())
        assertEquals("誤変換が多い", local.texts("ごへんかんがおおい").first())
    }

    @Test fun hiddenWordsDisappearUntilChosenAgain() {
        val local = KanaKanjiConverter(TrieDictionary.loadBundled())
        local.learnSelection("ごへんかん", "ご変換")
        local.dictionary.hide("ごへんかん", "ご変換")
        assertTrue("ご変換" !in local.texts("ごへんかん"))
        assertEquals("誤変換が多い", local.texts("ごへんかんがおおい").first())
        // 同梱の辞書の語も消え、文の中でも使わない。
        local.dictionary.hide("きしゃ", "汽車")
        assertTrue("汽車" !in local.texts("きしゃ"))
        assertTrue(local.texts("きしゃにのる").none { "汽車" in it })
        // 保存して読み直しても消えたまま。選び直すか戻せば、また出る。
        val reloaded = KanaKanjiConverter(TrieDictionary.loadBundled())
        reloaded.dictionary.importHidden(local.dictionary.exportHidden())
        assertTrue("汽車" !in reloaded.texts("きしゃ"))
        reloaded.learnSelection("きしゃ", "汽車")
        assertEquals("汽車", reloaded.texts("きしゃ").first())
        local.dictionary.unhide("きしゃ", "汽車")
        assertTrue("汽車" in local.texts("きしゃ"))
    }
}
