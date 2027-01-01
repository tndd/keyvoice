package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RomajiConverterTest {

    @Test
    fun convertsStandardRomajiAndSokuon() {
        val r1 = RomajiConverter.convert("konnnitiha")
        assertEquals("こんにちは", r1.confirmedKana)
        assertEquals("", r1.pendingRomaji)

        val r2 = RomajiConverter.convert("gakkou")
        assertEquals("がっこう", r2.confirmedKana)

        val r3 = RomajiConverter.convert("nihongo", flushTrailingN = true)
        assertEquals("にほんご", r3.confirmedKana)
    }

    @Test
    fun keepsPendingPrefixWhileTyping() {
        val r = RomajiConverter.convert("ohay")
        assertEquals("おは", r.confirmedKana)
        assertEquals("y", r.pendingRomaji)
    }

    @Test
    fun generatesFuzzyReadingsForRomajiTypo() {
        val variants = RomajiConverter.generateFuzzyReadings("arigaotu")
        assertTrue("Expected ありがとう in $variants", variants.contains("ありがとう"))

        val variants2 = RomajiConverter.generateFuzzyReadings("ohayuo")
        assertTrue("Expected おはよう in $variants2", variants2.contains("おはよう"))
    }

    @Test
    fun convertsLoanwordSpellings() {
        fun kana(romaji: String) = RomajiConverter.convert(romaji)
        assertEquals("まっちゃ", kana("matcha").confirmedKana)
        assertEquals(RomajiConverter.Result("ま", "tc"), kana("matc"))
        assertEquals("もーつぁると", kana("mo-tsaruto").confirmedKana)
        assertEquals("かく", kana("caqu").confirmedKana)
    }

    @Test
    fun keepsRomajiInStepWithDeletedKana() {
        assertEquals("ka", RomajiConverter.prefixFor("kaki", "か"))
        assertEquals("", RomajiConverter.prefixFor("sha", "し"))
        assertTrue(RomajiConverter.matches("kak", "か", "k"))
    }
}
