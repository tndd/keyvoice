package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarWordsTest {
    private val words = SimilarWords {
        listOf(
            DictEntry("しりょう", "資料", 3000, PosTag.NOUN), DictEntry("しりょう", "史料", 5000, PosTag.NOUN),
            DictEntry("しりょう", "飼料", 5500, PosTag.NOUN), DictEntry("しょうひん", "商品", 3000, PosTag.NOUN),
            DictEntry("じりょう", "磁量", 3000, PosTag.NOUN), DictEntry("きょうりゅう", "恐竜", 3000, PosTag.NOUN),
            DictEntry("しりょく", "知る", 3000, PosTag.VERB), DictEntry("しりょう", "珍資料", 9000, PosTag.NOUN),
            DictEntry("しりょう", "しりょう", 1000, PosTag.NOUN),
        )
    }

    @Test fun listsSameReadingFirstThenCloserSounds() {
        val found = words.find("死霊", "しりょう")
        assertEquals(listOf("資料", "史料", "磁量"), found.map { it.surface }.take(3))
        assertEquals(0f, found.first().distance)
        assertTrue(found[2].distance > 0f)
    }

    @Test fun skipsItselfDistantWordsAndOtherPartsOfSpeech() {
        val found = words.find("資料", "しりょう").map { it.surface }
        assertEquals(listOf("史料", "飼料"), found.take(2))
        assertTrue(found.toString(), found.none { it in listOf("資料", "恐竜", "知る", "珍資料", "しりょう") })
    }

    @Test fun ignoresDifferentSpellingsOfTheSameWord() {
        val glasses = SimilarWords { listOf(DictEntry("めがね", "メガネ", 3000, PosTag.NOUN), DictEntry("めがね", "眼鏡", 4000, PosTag.NOUN)) }
        assertTrue(glasses.find("眼鏡", "めがね").isEmpty())
        assertTrue(glasses.find("メガネ", "めがね").isEmpty())
        assertEquals(listOf("メガネ", "眼鏡"), glasses.find("メガ", "めが").map { it.surface })
    }

    @Test fun treatsNasalAndLongVowelAsClose() {
        val food = SimilarWords { listOf(DictEntry("かれし", "彼氏", 3000, PosTag.NOUN), DictEntry("かれー", "カレー", 3000, PosTag.NOUN)) }
        assertEquals("カレー", food.find("可憐", "かれん").first().surface)
    }

    @Test fun widerSearchFindsWordsSharingSounds() {
        val languages = SimilarWords {
            listOf(DictEntry("にほんご", "日本語", 3000, PosTag.NOUN), DictEntry("さくらんぼ", "桜桃", 3000, PosTag.NOUN), DictEntry("こんごう", "混合", 3000, PosTag.NOUN))
        }
        assertTrue(languages.find("混合", "こんごう").isEmpty())
        assertEquals(listOf("日本語", "桜桃"), languages.findWide("混合", "こんごう").map { it.surface })
    }

    @Test fun comparesPronunciationRatherThanSpelling() {
        assertEquals("koNgo:", Phonemes.of("こんごう"))
        assertEquals("kyo:Sicu", Phonemes.of("きょうしつ"))
        assertEquals("ke:ki", Phonemes.of("けーき"))
        assertEquals(0f, Phonemes.distance(Phonemes.of("おう"), Phonemes.of("おー")))
        assertTrue(Phonemes.distance(Phonemes.of("こんごう"), Phonemes.of("にほんご")) <
            Phonemes.distance(Phonemes.of("こんごう"), Phonemes.of("さくらんぼ")))
    }

    @Test fun ignoresReadingsThatAreNotKana() {
        assertTrue(words.find("3", "3").isEmpty())
        assertTrue(words.find("資", "し").isEmpty())
    }
}
