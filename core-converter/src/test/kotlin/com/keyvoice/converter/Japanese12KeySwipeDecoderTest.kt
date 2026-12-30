package com.keyvoice.converter

import org.junit.Assert.assertTrue
import org.junit.Test

class Japanese12KeySwipeDecoderTest {

    private val decoder = Japanese12KeySwipeDecoder.loadBundled()

    private fun glidePathForKeys(keys: List<Int>): List<SwipePoint> {
        val centers = Japanese12KeySwipeDecoder.DEFAULT_KEY_CENTERS
        val out = mutableListOf<SwipePoint>()
        for (k in keys) {
            val target = centers.getValue(k)
            if (out.isNotEmpty()) {
                val prev = out.last()
                for (step in 1..4) {
                    val t = step / 4f
                    out.add(SwipePoint(prev.x + (target.x - prev.x) * t, prev.y + (target.y - prev.y) * t))
                }
            } else {
                out.add(target)
            }
        }
        return out
    }

    @Test
    fun decodesCommonJapaneseWordsOn12KeyGrid() {
        // ありがとう: あ(0) -> ら(8) -> か(1) -> た(3) -> あ(0)
        val arigatou = decoder.decode(glidePathForKeys(listOf(0, 8, 1, 3, 0)))
        assertTrue("Expected ありがとう in $arigatou", arigatou.take(3).any { it.reading == "ありがとう" })

        // おはよう: あ(0) -> は(5) -> や(7) -> あ(0)
        val ohayou = decoder.decode(glidePathForKeys(listOf(0, 5, 7, 0)))
        assertTrue("Expected おはよう in $ohayou", ohayou.take(3).any { it.reading == "おはよう" })

        // よろしく: や(7) -> ら(8) -> さ(2) -> か(1)
        val yoroshiku = decoder.decode(glidePathForKeys(listOf(7, 8, 2, 1)))
        assertTrue("Expected よろしく in $yoroshiku", yoroshiku.take(3).any { it.reading == "よろしく" })

        // 資料 (しりょう): さ(2) -> ら(8) -> や(7) -> あ(0)
        val shiryou = decoder.decode(glidePathForKeys(listOf(2, 8, 7, 0)))
        assertTrue("Expected 資料 in $shiryou", shiryou.take(4).any { it.text == "資料" || it.reading == "しりょう" })

        // 大丈夫 (だいじょうぶ): た(3) -> あ(0) -> さ(2) -> や(7) -> あ(0) -> は(5)
        val daijoubu = decoder.decode(glidePathForKeys(listOf(3, 0, 2, 7, 0, 5)))
        assertTrue("Expected 大丈夫 in $daijoubu", daijoubu.take(3).any { it.text == "大丈夫" || it.reading == "だいじょうぶ" })
    }
}
