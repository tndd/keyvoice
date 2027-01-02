package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ai.llm.SpeechContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 同梱の zenz で、読点の位置が違う候補の中身と所要時間を確かめる。結果は logcat の KVPROBE に出る。 */
class PunctuationVariantsProbeTest {
    @Test fun suggestsNaturalCommaPositions() = runBlocking {
        assumeModelEvaluation()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.llmEngine.isZenzAvailable())
        app.speechVariants("試し", SpeechContext(), null)
        val cases = mapOf(
            "今日は雨なので傘を持って行ってください。" to "今日は雨なので、傘を持って行ってください。",
            "さっきの件だけどやっぱり来週にしよう。" to "さっきの件だけど、やっぱり来週にしよう。",
            "駅に、着いたら電話してください。" to "駅に着いたら、電話してください。",
            "資料を確認したら。あとで連絡します。" to "資料を確認したら、あとで連絡します。",
            "先週お願いした件ですが進捗はいかがでしょうか。" to "先週お願いした件ですが、進捗はいかがでしょうか。",
        )
        for ((raw, expected) in cases) {
            val start = System.nanoTime()
            val variants = app.speechVariants(raw, SpeechContext(), null)
            Log.i("KVPROBE", "$raw ${(System.nanoTime() - start) / 1_000_000}ms $variants")
            assertTrue("$raw -> $variants", expected in variants.take(3))
        }
        // 長い録音でも候補が欠けず、本文の語は変わらない。
        val long = "今日は朝から雨が降っていたので電車で会社に向かいました。途中で事故があって到着が遅れました。".repeat(4)
        val start = System.nanoTime()
        val variants = app.speechVariants(long, SpeechContext(), null)
        Log.i("KVPROBE", "長文 ${long.length}字 ${(System.nanoTime() - start) / 1_000_000}ms ${variants.size}件")
        assertTrue(variants.any { it != long && it.replace("、", "") == long })
    }

    @Test fun sharedPrefixDoesNotChangeScores() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.llmEngine.isZenzAvailable())
        val texts = listOf("今日は雨なので傘を持つ。", "今日は雨なので、傘を持つ。", "今日は、雨なので傘を持つ。",
            "今日は雨", "今日は雨", "明日は晴れ。", "")
        val together = app.llmEngine.scoreTexts("お知らせ。", texts)
        for ((text, score) in texts.zip(together)) {
            val alone = app.llmEngine.scoreTexts("お知らせ。", listOf(text)).single()
            assertTrue("$text $alone $score", if (alone == null) score == null else kotlin.math.abs(alone - score!!) < 0.05f)
        }
        assertTrue(together.dropLast(1).all { it != null && it < 0f })
    }
}
