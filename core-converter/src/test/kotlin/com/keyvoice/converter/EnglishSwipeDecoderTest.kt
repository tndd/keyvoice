package com.keyvoice.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishSwipeDecoderTest {

    private fun simulateSwipe(word: String, jitterX: Float = 0f, jitterY: Float = 0f): List<SwipePoint> {
        val centers = EnglishSwipeDecoder.DEFAULT_KEY_CENTERS
        val pts = mutableListOf<SwipePoint>()
        val letters = word.lowercase().toList()
        for (i in letters.indices) {
            val pt = centers.getValue(letters[i])
            val offsetX = if (i % 2 == 0) jitterX else -jitterX
            val offsetY = if (i % 2 == 0) jitterY else -jitterY
            val cur = SwipePoint(pt.x + offsetX, pt.y + offsetY)
            if (pts.isNotEmpty()) {
                val prev = pts.last()
                for (step in 1..4) {
                    val t = step / 4f
                    pts.add(SwipePoint(prev.x + (cur.x - prev.x) * t, prev.y + (cur.y - prev.y) * t))
                }
            } else {
                pts.add(cur)
            }
        }
        return pts
    }

    @Test
    fun decodesCommonEnglishWordsAccurately() {
        val decoder = EnglishSwipeDecoder.loadBundled()
        val targets = listOf(
            "hello",
            "world",
            "keyboard",
            "voice",
            "android",
            "tomorrow",
            "meeting",
            "please",
            "thanks",
            "because",
        )
        for (word in targets) {
            val candidates = decoder.decode(simulateSwipe(word))
            assertTrue("Expected non-empty candidates for '$word'", candidates.isNotEmpty())
            assertEquals("Top candidate mismatch for '$word': ${candidates.map { it.text }}", word, candidates.first().text)
        }
    }

    @Test
    fun toleratesSlightFingerJitterDuringGlide() {
        val decoder = EnglishSwipeDecoder.loadBundled()
        val candidates = decoder.decode(simulateSwipe("hello", jitterX = 0.025f, jitterY = 0.03f))
        assertTrue("Expected 'hello' in top 2 candidates: ${candidates.map { it.text }}",
            candidates.take(2).any { it.text == "hello" })
    }

    @Test
    fun ignoresVeryShortTapMovement() {
        val decoder = EnglishSwipeDecoder.loadBundled()
        val p = EnglishSwipeDecoder.DEFAULT_KEY_CENTERS.getValue('a')
        val candidates = decoder.decode(listOf(p, SwipePoint(p.x + 0.005f, p.y)))
        assertTrue(candidates.isEmpty())
    }
}
