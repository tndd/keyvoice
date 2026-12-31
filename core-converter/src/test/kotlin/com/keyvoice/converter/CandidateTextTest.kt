package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateTextTest {
    private val reader = JapaneseReader()
    private fun variant(a: String, b: String) = CandidateText.isNotationVariant(reader.tokens(a), reader.tokens(b))

    @Test fun readingKeepsDigitsLettersAndKana() {
        assertEquals("3時にGitHubをかくにん", reader.reading("3時にGitHubを確認"))
        assertEquals("コーヒーをのむ", reader.reading("コーヒーを飲む"))
    }

    @Test fun mergesOnlyNotationDifferences() {
        assertTrue(variant("変更できますか", "変更出来ますか"))
        assertTrue(variant("打ち合わせ", "打合せ"))
        assertTrue(variant("丸の内", "丸ノ内"))
        assertTrue(variant("GitHubに送る", "githubに送る"))
        assertTrue(variant("して下さい", "してください"))
        assertFalse(variant("意思が固い", "医師が固い"))
        assertFalse(variant("来期に移行", "来季に移行"))
        assertFalse(variant("先に始めて", "先に初めて"))
    }

    @Test fun marksDifferingWords() {
        fun marked(text: String, vararg others: String) =
            CandidateText.differences(text, others.toList()).map { text.substring(it.first, it.last + 1) }
        assertEquals(listOf("来季移行"), marked("来季移行します", "来期移行します"))
        assertEquals(listOf("医師"), marked("彼は医師が固い", "彼は意思が固い"))
        assertEquals(emptyList<String>(), marked("同じ文", "同じ文"))
    }
}
