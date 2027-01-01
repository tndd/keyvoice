package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegisteredWordsTest {
    private fun find(text: String, vararg words: Pair<String, String>) =
        RegisteredWords.find(text, words.map { Triple(it.first, it.second, 1) })

    @Test fun findsGarbledWordInsideSentence() {
        val match = find("あたらしいきぼどのせってい", "きーぼーど" to "キーボード").single()
        assertEquals("きぼど", "あたらしいきぼどのせってい".substring(match.range))
        assertEquals(10f, match.cost)
    }

    @Test fun exactReadingCostsNothingAndVoicingIsCheaperThanOtherMistakes() {
        assertEquals(0f, find("きーぼーどをかう", "きーぼーど" to "キーボード").single().cost)
        val voicing = find("てさいん", "でざいん" to "デザイン")
        assertEquals(emptyList<Any>(), voicing.filter { it.cost == 0f })
        assertEquals(2.5f, find("でさいん", "でざいん" to "デザイン").single().cost)
    }

    @Test fun ignoresShortWordsAndDistantText() {
        assertTrue(find("はしをわたる", "はし" to "橋").isEmpty())
        assertTrue(find("あしたのてんき", "きーぼーど" to "キーボード").isEmpty())
        assertTrue(find("", "きーぼーど" to "キーボード").isEmpty())
        // 数字は読みの一部とみなさない。
        assertTrue(find("3じに", "さんじに" to "三時に").none { it.range.first == 0 })
    }
}
