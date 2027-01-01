package com.keyvoice.ai

import com.keyvoice.ai.asr.VoiceFinish
import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.ai.asr.resolveSpeech
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceFinishTest {
    @Test fun sendNeverCallsModelOrShowsReview() = runTest {
        val result = resolveSpeech("原文", VoiceFinish.SEND, { error("unexpected") }) { error("unexpected") }
        assertEquals("原文", result.text)
    }

    @Test fun reviewAllowsDirectSendOrOneGeneration() = runTest {
        for (convert in listOf(false, true)) {
            var calls = 0
            val result = resolveSpeech("原文", VoiceFinish.REVIEW, { calls++; listOf("候補") }) {
                if (it is VoiceSessionState.Review) {
                    it.choose(if (!convert) it.raw else it.variants?.single())
                }
            }
            assertEquals(if (convert) 1 else 0, calls)
            assertEquals(if (convert) "候補" else "原文", result.text)
        }
    }

    @Test fun failedConversionLeavesOriginalSelectable() = runTest {
        val result = resolveSpeech("原文", VoiceFinish.CONVERT, { error("no model") }) {
            if (it is VoiceSessionState.Review) {
                assertEquals(emptyList<String>(), it.variants)
                it.choose(it.raw)
            }
        }
        assertEquals("原文", result.text)
    }

    @Test fun guessIsAddedAfterVariantsAndReportedWhenChosen() = runTest {
        val shown = mutableListOf<List<String>>()
        var learned = ""
        val result = resolveSpeech("原文", VoiceFinish.CONVERT, { listOf("候補") }, { listOf("候補", "推測") }, { learned = it }) {
            if (it is VoiceSessionState.Review) {
                shown += it.guesses
                if (it.guesses.isNotEmpty()) it.choose("推測")
            }
        }
        assertEquals(listOf(emptyList(), listOf("推測")), shown)
        assertEquals("推測", result.text)
        assertEquals("推測", learned)
    }
}
