package com.keyvoice.ai

import com.keyvoice.ai.asr.SpeechLead
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechLeadTest {
    /** n サンプル目の値が n の録音。 */
    private fun audio(from: Int, until: Int) = FloatArray(until - from) { (from + it).toFloat() }
    private fun SpeechLead.cut(from: Int, until: Int) = extend(from.toLong(), audio(from, until))

    @Test fun addsRealAudioBeforeSpeech() {
        val lead = SpeechLead(lead = 5, capacity = 100)
        lead.add(audio(0, 7))
        lead.add(audio(7, 40))
        assertArrayEquals(audio(15, 30), lead.cut(20, 30), 0f)
    }

    @Test fun doesNotRepeatPreviousSpeechOrGoBeforeTheRecording() {
        val lead = SpeechLead(lead = 5, capacity = 100)
        lead.add(audio(0, 60))
        assertArrayEquals(audio(0, 10), lead.cut(2, 10), 0f)
        assertArrayEquals(audio(10, 20), lead.cut(13, 20), 0f)
        // 長い発話が途中で分けられたときは、続きをそのまま渡す。
        assertArrayEquals(audio(20, 30), lead.cut(20, 30), 0f)
    }

    @Test fun keepsWorkingAfterTheBufferWrapsAround() {
        val lead = SpeechLead(lead = 5, capacity = 32)
        for (at in 0 until 1000 step 8) lead.add(audio(at, at + 8))
        assertArrayEquals(audio(985, 1000), lead.cut(990, 1000), 0f)
    }

    @Test fun returnsOnlySpeechWhenTheLeadIsNoLongerKept() {
        val lead = SpeechLead(lead = 5, capacity = 16)
        lead.add(audio(0, 40))
        assertEquals(20, lead.cut(20, 40).size)
    }
}
