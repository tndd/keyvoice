package com.keyvoice.ai

import com.keyvoice.ai.llm.SentenceCandidates
import com.keyvoice.ai.llm.SentenceCandidates.Option
import com.keyvoice.ai.llm.SentenceCandidates.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceCandidatesTest {
    @Test fun splitKeepsDelimiters() {
        assertEquals(listOf("きょうは" to "、", "はれ" to "。"), SentenceCandidates.split("きょうは、はれ。"))
        assertEquals(listOf("はれ" to ""), SentenceCandidates.split("はれ"))
    }

    @Test fun combineReplacesOneSegmentAtATime() {
        val segments = listOf(
            Segment(listOf(Option("記者は", -1f), Option("汽車は", -3f)), "、"),
            Segment(listOf(Option("帰社した", -1f), Option("帰社下", -2f)), "。"),
        )
        assertEquals(
            listOf("記者は、帰社した。", "記者は、帰社下。", "汽車は、帰社した。"),
            SentenceCandidates.combine(segments, 5),
        )
        assertEquals(1, SentenceCandidates.combine(segments, 1).size)
    }
}
