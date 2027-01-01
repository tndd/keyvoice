package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ai.llm.SpeechPolishStyle
import com.keyvoice.ai.model.ModelId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 指示文の計算を使い回しても整形結果が変わらないことと、所要時間を確かめる。`-e llmProbe true` で実行する。 */
class PromptReuseProbeTest {
    @Test fun reusedPromptGivesSameOutput() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("llmProbe") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val engine = app.llmEngine
        assumeTrue(engine.isPolishLlmAvailable(ModelId.LFM_JP))
        val texts = listOf(
            "えーと明日の会議は3時からです",
            "きのうはあめだったのででんしゃでいきました",
            "資料をかくにんしたらあとで連絡します",
        )
        suspend fun polish(text: String, style: SpeechPolishStyle): String? {
            val start = System.nanoTime()
            val out = engine.polishSpeechWithLlm(text, ModelId.LFM_JP, style)
            Log.i("KVPROBE", "$style ${(System.nanoTime() - start) / 1_000_000}ms $text -> $out")
            return out
        }
        for (style in SpeechPolishStyle.entries) {
            // モデルを読み直すと、保存した状態がないので毎回すべて計算する。
            val fresh = texts.map { engine.unloadPolishLlm(); polish(it, style) }
            engine.unloadPolishLlm()
            val reused = texts.map { polish(it, style) }
            val again = texts.map { polish(it, style) }
            assertEquals(fresh, reused)
            assertEquals(fresh, again)
        }
    }
}
