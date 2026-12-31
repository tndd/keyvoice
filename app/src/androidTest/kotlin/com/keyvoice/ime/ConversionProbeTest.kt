package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 文全体の変換候補の件数と秒数を記録する。試用版に zenz を導入し `-e conversionProbe true` で実行する。
 * 結果は logcat の KVPROBE タグに出る。
 */
class ConversionProbeTest {
    private val readings = listOf(
        "きしゃはきしゃできしゃした",
        "こうえんでこうえんをきいた",
        "あしたのごごさんじにとうきょうえきのまるのうちみなみぐちでまちあわせよう。",
        "きょうのうちあわせはオンラインにへんこうできますか。",
        "ちょっとおくれそうだからさきにはじめておいて。",
        "しんじゅくからしぶやまでやまのてせんでなんぷんかかる。",
        "このファイルをギットハブにアップロードしてください。",
        "さっきのけんだけど、やっぱりらいしゅうにしよう。",
        "おつかれさまです。しりょうをかくにんしたられんらくします。",
        "かれはいしがかたいのでいしにそうだんしてもいしをかえなかった",
        // 区切りなしの生成上限を超える長さ。句読点ごとの変換で末尾まで残ることを確認する。
        "きょうはあさからあめがふっていたので、でんしゃでかいしゃにむかいました。とちゅうでじこがあって、とうちゃくがさんじゅっぷんほどおくれました。ごごのかいぎにはまにあったので、よていどおりしりょうをせつめいできました。",
    )

    @Test fun sentenceCandidates() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("conversionProbe") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        check(app.llmEngine.isZenzAvailable()) { "試用版のモデル管理で zenz v3.1 xsmall を導入してください" }
        // 初回のモデル読み込みを計測に含めない。
        app.llmEngine.convertSentenceCandidates("てすと")
        for (reading in readings) {
            var start = System.nanoTime()
            val before = app.llmEngine.convertWithZenzCandidates(reading, maxCandidates = 5)
            val beforeMs = (System.nanoTime() - start) / 1_000_000
            start = System.nanoTime()
            val after = app.llmEngine.convertSentenceCandidates(reading)
            val afterMs = (System.nanoTime() - start) / 1_000_000
            Log.i("KVPROBE", "読み=$reading")
            Log.i("KVPROBE", "  先頭分岐 ${before.size}件 ${beforeMs}ms $before")
            Log.i("KVPROBE", "  ビーム ${after.size}件 ${afterMs}ms $after")
        }
    }
}
