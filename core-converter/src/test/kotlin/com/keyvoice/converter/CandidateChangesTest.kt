package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Test

class CandidateChangesTest {
    private val reader = JapaneseReader()

    private fun changes(a: String, b: String) = CandidateText.changes(reader.tokens(a), reader.tokens(b))

    @Test fun findsHomophonesWithTheirPosition() {
        val change = changes("それ意外の方法もあります。", "それ以外の方法もあります。").single()
        assertEquals(2..3, change.range)
        assertEquals("以外", change.replacement)
        assertEquals(true, change.homophone)
    }

    @Test fun ignoresPunctuationAndMarksDifferentReadings() {
        assertEquals(emptyList<CandidateText.Change>(), changes("雨なので、行きます。", "雨なので行きます。"))
        assertEquals(listOf(false), changes("全数を数える。", "単数を数える。").map { it.homophone })
    }
}
