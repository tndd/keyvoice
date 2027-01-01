package com.keyvoice.ai

import com.keyvoice.ai.asr.SherpaOnnxAsrEngine
import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.ai.llm.SpeechTextPostProcessor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextPostProcessorTest {

    @Test fun variantsRemoveEchoesAndChangedNumbers() {
        assertEquals(listOf("記者が来た", "汽車が来た"), LocalLlmEngine.distinctSpeechVariants(
            "きしゃがきた", listOf("きしゃがきた。", "記者が来た", "記者が来た！", "汽車が来た")))
        assertEquals(emptyList<String>(), LocalLlmEngine.distinctSpeechVariants(
            "15時に会う", listOf("16時に会う")))
    }

    @Test
    fun cleansAsrSpecialTags() {
        val cleaned = SherpaOnnxAsrEngine.cleanAsrOutput(
            "<|ja|><|NEUTRAL|><|Speech|><|woitn|>今日は 良い天気です"
        )
        assertEquals("今日は 良い天気です", cleaned)
    }

    @Test
    fun removesJapaneseFillersAndExtraSpaces() = runTest {
        val processor = SpeechTextPostProcessor(llmEngine = null)
        val result = processor.process("えーと、明日の 会議は えっと 10時からです", model = null).text
        assertEquals("明日の会議は、10時からです", result)
    }

    @Test
    fun rejectsRewritesEvenWhenLengthIsSimilar() {
        val source = "明日は15時に行かない"
        for (candidate in listOf("外 部 変 換 曖 昧 入 力 な ん で す か ね そ う で", "明日は15時に行く",
            "明日は16時に行かない", "明日は1、5時に行かない", "明日は", "")) {
            assertEquals(null, SpeechTextPostProcessor.acceptPunctuation(source, candidate))
        }
        assertEquals("明日は、15時に行かない。", SpeechTextPostProcessor.acceptPunctuation(source, "明 日 は、15時に行かない。"))
        assertEquals("あの人です", SpeechTextPostProcessor.cleanByRules("あの人です"))
    }

    @Test
    fun splitsLongInternalSilenceWithoutLosingSamples() {
        val audio = FloatArray(80000)
        audio[17000] = 0.2f
        audio[18000] = 0.1f
        audio[50000] = -0.1f
        val parts = SherpaOnnxAsrEngine.splitOnLongPauses(audio)
        assertEquals(2, parts.size)
        org.junit.Assert.assertArrayEquals(audio, parts[0] + parts[1], 0f)
    }

    @Test
    fun buildsZenzPromptFormatCorrectly() {
        assertEquals(
            "\uEE00ニホンゴ\uEE01",
            LocalLlmEngine.buildZenzPrompt("にほんご"),
        )
        assertEquals(
            "\uEE02今日は\uEE00テンキ\uEE01",
            LocalLlmEngine.buildZenzPrompt("てんき", leftContext = "今日は"),
        )
    }

    @Test
    fun appendsPeriodsOnPauseSegmentsWithoutDuplicatingTerminalPunctuation() {
        assertEquals("今日は晴れです。", SherpaOnnxAsrEngine.appendPeriodIfNeeded("今日は晴れです"))
        assertEquals("今日は晴れです。", SherpaOnnxAsrEngine.appendPeriodIfNeeded("今日は晴れです。"))
        assertEquals("本当ですか？", SherpaOnnxAsrEngine.appendPeriodIfNeeded("本当ですか？"))
        assertEquals(
            "明日は会議です。資料を持っていきます。",
            SherpaOnnxAsrEngine.buildPunctuatedSegments(listOf("明日は会議です", "", "資料を持っていきます")),
        )
    }

    @Test
    fun buildsPunctuationGrammarPreservingAsciiRunsAndEndingPeriod() {
        val grammar = LocalLlmEngine.buildPunctuationGrammar("明日は15時に行きます")
        assert(grammar.contains("""p ::= "、" | "。""""))
        assert(grammar.contains("""endp ::= "。""""))
        // ASCII 数字の 15 は分断されない
        assert(grammar.contains(""""15""""))
        assert(grammar.endsWith("endp?"))
    }

    @Test
    fun acceptsSmartEditCorrectionsAndRejectsHallucinations() {
        // ひらがな→漢字・誤変換修正・句読点追加を受け入れる
        assertEquals(
            "明日の会議の資料を確認お願いします。",
            SpeechTextPostProcessor.acceptSmartEdit(
                "あしたのかいぎのしりょうをかくにんおねがいします",
                "明日の会議の資料を確認お願いします。",
            ),
        )
        assertEquals(
            "それ以外の方法も検討したい。",
            SpeechTextPostProcessor.acceptSmartEdit(
                "それ意外の方法も検討したい",
                "それ以外の方法も検討したい。",
            ),
        )

        // 会話応答化・数字改ざん・無関係な書き換えは弾く
        assertEquals(
            null,
            SpeechTextPostProcessor.acceptSmartEdit(
                "明日は15時に会議があります",
                "承知しました。明日は15時に会議があります。",
            ),
        )
        assertEquals(
            null,
            SpeechTextPostProcessor.acceptSmartEdit(
                "明日は15時に会議があります",
                "明日は16時に会議があります。",
            ),
        )
        assertEquals(
            null,
            SpeechTextPostProcessor.acceptSmartEdit(
                "東京都新宿区の本社で定例会議を実施します",
                "昨日公園で犬と散歩しました。",
            ),
        )
    }

    @Test
    fun splitsLongTranscriptIntoNaturalChunks() {
        val longText = "今日はとても良い天気です。明日は会議があるので資料を確認します。夕方には電車で帰る予定です。"
        val chunks = SpeechTextPostProcessor.splitIntoChunks(longText, maxChunkChars = 30)
        assert(chunks.size >= 2)
        assertEquals(longText, chunks.joinToString(""))
        assert(chunks.first().endsWith("。"))
    }

    @Test
    fun sanitizesZenzPromptAndOutput() {
        assertEquals(
            "\uEE02今日は\u3000晴れ\uEE00テンキ\uEE01",
            LocalLlmEngine.buildZenzPrompt("てんき", leftContext = "今日は 晴れ\n"),
        )
        assertEquals(
            "日本語",
            LocalLlmEngine.cleanZenzOutput("<s>日本語</s>\n余計な行"),
        )
    }

    @Test
    fun selfCorrectionMayDropTheRetractedWords() {
        assertEquals(
            "4時からに変更です。",
            SpeechTextPostProcessor.acceptSmartEdit("3時からじゃなくて4時からに変更です", "4時からに変更です。"),
        )
        assertTrue(SpeechTextPostProcessor.preservesFacts("3万円じゃない、5万円です", "5万円です"))
        assertTrue(SpeechTextPostProcessor.preservesFacts("3時じゃなくて4時", "3時じゃなくて4時"))
        // 言い直した先の数字がなければ、省くと情報が消える。
        assertFalse(SpeechTextPostProcessor.preservesFacts("3時じゃなくて別の日にします", "別の日にします"))
        // 言い直しではない数字と否定は、これまでどおり守る。
        assertFalse(SpeechTextPostProcessor.preservesFacts("5人来ます。3時じゃなくて4時です", "4時です"))
        assertFalse(SpeechTextPostProcessor.preservesFacts("3時じゃなくて4時は行けません", "4時は行けます"))
        assertFalse(SpeechTextPostProcessor.preservesFacts("3時じゃなくて4時", "3時"))
        assertFalse(SpeechTextPostProcessor.preservesFacts("明日は行かない", "明日は行く"))
    }

    @Test
    fun rejectsAddedMorningOrAfternoon() {
        // LFM が元の文にない「午後」を足したことがある。
        assertEquals(null, SpeechTextPostProcessor.acceptSmartEdit("明日の会議は4時からです", "明日の会議は午後4時からです。"))
        assertFalse(SpeechTextPostProcessor.preservesFacts("午前9時に集合", "9時に集合"))
        assertTrue(SpeechTextPostProcessor.preservesFacts("ごご3時に集合", "午後3時に集合"))
    }
}
