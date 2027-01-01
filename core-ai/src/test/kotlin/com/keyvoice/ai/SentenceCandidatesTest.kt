package com.keyvoice.ai

import com.keyvoice.ai.llm.SentenceCandidates
import com.keyvoice.ai.llm.ScoredText as Option
import com.keyvoice.ai.llm.SentenceCandidates.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceCandidatesTest {
    @Test fun splitKeepsDelimiters() {
        assertEquals(listOf("きょうは" to "、", "はれ" to "。"), SentenceCandidates.split("きょうは、はれ。"))
        assertEquals(listOf("はれ" to ""), SentenceCandidates.split("はれ"))
    }

    @Test fun splitChunksLongUnpunctuatedReading() {
        val reading = "あ".repeat(40) + "は" + "い".repeat(60) + "。"
        val parts = SentenceCandidates.split(reading)
        assertEquals(reading, parts.joinToString("") { it.first + it.second })
        assertEquals("あ".repeat(40) + "は", parts.first().first)
        assertEquals(true, parts.all { it.first.length <= 48 })
    }

    @Test fun combineReplacesOneSegmentAtATime() {
        val segments = listOf(
            Segment(listOf(Option("記者は", -1f), Option("汽車は", -3f)), "、"),
            Segment(listOf(Option("帰社した", -1f), Option("帰社下", -2f)), "。"),
        )
        assertEquals(
            listOf("記者は、帰社した。", "記者は、帰社下。", "汽車は、帰社した。"),
            SentenceCandidates.combine(segments, 5).map { it.text },
        )
        assertEquals(listOf(0f, -1f, -2f), SentenceCandidates.combine(segments, 5).map { it.score })
        assertEquals(1, SentenceCandidates.combine(segments, 1).size)
    }
}
