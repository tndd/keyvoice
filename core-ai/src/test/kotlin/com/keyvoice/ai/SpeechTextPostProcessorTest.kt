package com.keyvoice.ai

import com.keyvoice.ai.asr.SherpaOnnxAsrEngine
import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.ai.llm.SpeechTextPostProcessor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextPostProcessorTest {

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
}
