package com.keyvoice.ai

import com.keyvoice.ai.asr.SherpaOnnxAsrEngine
import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.ai.llm.SpeechTextPostProcessor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextPostProcessorTest {

    @Test
    fun cleansSenseVoiceSpecialTags() {
        val cleaned = SherpaOnnxAsrEngine.cleanSenseVoiceOutput(
            "<|ja|><|NEUTRAL|><|Speech|><|woitn|>今日は 良い天気です"
        )
        assertEquals("今日は 良い天気です", cleaned)
    }

    @Test
    fun removesJapaneseFillersAndExtraSpaces() = runTest {
        val processor = SpeechTextPostProcessor(llmEngine = null)
        val result = processor.process("えーと、明日の 会議は えっと 10時からです", useLocalLlm = false)
        assertEquals("明日の会議は、10時からです", result)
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
}
