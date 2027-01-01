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
}
