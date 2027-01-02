package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Test

class JapaneseReaderTest {
    private val reader = JapaneseReader()

    private fun split(text: String): String {
        var result = text
        for (at in reader.commaPositions(text).reversed()) result = result.replaceRange(at, at, "/")
        return result
    }

    @Test fun commaPositionsFallBetweenPhrases() {
        assertEquals("今日は/雨なので/傘を/持っていってください。", split("今日は雨なので傘を持っていってください。"))
        assertEquals("でも/それだと/間に合わない。", split("でもそれだと間に合わない。"))
        // 読点の前後には重ねて打たない。
        assertEquals("駅に/着いたら、電話してください。", split("駅に着いたら、電話してください。"))
    }

    @Test fun readsCompoundsAsTheConversionDictionaryDoes() {
        val dictionary = TrieDictionary.loadBundled()
        val checked = JapaneseReader { dictionary }
        assertEquals("ごへんかんがおおい", checked.reading("誤変換が多い"))
        assertEquals("おんせいにゅうりょくのごにゅうりょく", checked.reading("音声入力の誤入力"))
        // 直す必要のない文は変えない。
        val plain = JapaneseReader()
        for (text in listOf("明日の会議の資料を送ります", "人気のある店で食事をした", "大人の方は一人三時間です", "誤りを直す", "東京都の市場を見学した"))
            assertEquals(plain.reading(text), checked.reading(text))
    }
}
