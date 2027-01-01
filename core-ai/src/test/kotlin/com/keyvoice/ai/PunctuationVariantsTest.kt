package com.keyvoice.ai

import com.keyvoice.ai.llm.PunctuationVariants
import com.keyvoice.ai.llm.PunctuationVariants.Edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PunctuationVariantsTest {
    private val text = "今日は、雨なので傘を持つ。明日は晴れ。"

    @Test fun editsKeepWordsAndSkipSentenceEnd() {
        val edits = PunctuationVariants.edits(text, listOf(3, 8, 16))
        assertEquals(listOf(Edit(3, 1, ""), Edit(8, 0, "、"), Edit(12, 1, "、"), Edit(16, 0, "、")), edits)
        for (edit in edits) {
            assertEquals(text.filterNot { it in "、。" }, edit.applyTo(text).filterNot { it in "、。" })
        }
        assertTrue(PunctuationVariants.edits("", emptyList()).isEmpty())
    }

    @Test fun windowCoversOnlyAffectedSentences() {
        assertEquals("今日は、雨なので傘を持つ。", text.substring(PunctuationVariants.window(text, Edit(8, 0, "、"))))
        assertEquals("明日は晴れ。", text.substring(PunctuationVariants.window(text, Edit(16, 0, "、"))))
        assertEquals(text, text.substring(PunctuationVariants.window(text, Edit(12, 1, "、"))))
    }

    @Test fun combineRanksByGainAndMovesComma() {
        val gains = listOf(Edit(3, 1, "") to 0.5f, Edit(8, 0, "、") to 2f, Edit(16, 0, "、") to -9f)
        assertEquals(
            listOf(
                "今日は雨なので、傘を持つ。明日は晴れ。",
                "今日は、雨なので、傘を持つ。明日は晴れ。",
                "今日は雨なので傘を持つ。明日は晴れ。",
            ),
            PunctuationVariants.combine(text, gains, 5).map { it.text },
        )
    }

    @Test
    fun insertsOnlyConfidentCommasWithSpacing() {
        val text = "今日は雨なので傘を持って行きます"
        fun at(position: Int, gain: Float) = PunctuationVariants.Edit(position, 0, "、") to gain
        assertEquals(
            "今日は雨なので、傘を持って行きます",
            PunctuationVariants.insertConfident(text, listOf(at(7, 3f), at(9, 2f), at(3, 0.5f), at(1, 5f))),
        )
        // 削除の案や、今ある読点の近くは対象にしない。
        assertEquals("はい、そうです", PunctuationVariants.insertConfident("はい、そうです", listOf(at(5, 4f))))
    }
}
