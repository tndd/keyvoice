package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.converter.ConversionRequest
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

    /**
     * scripts/conversion-eval の cases.tsv を files/ に置き、`-e conversionCases cases.tsv` で実行する。
     * 通常の変換と zenz の結果を files/keyvoice.tsv と files/zenz.tsv に書き出す。
     */
    @Test fun convertsEvaluationCases() = runBlocking {
        val name = InstrumentationRegistry.getArguments().getString("conversionCases")
        assumeTrue(name != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val cases = app.filesDir.resolve(name!!).readLines().map { it.split('\t') }
        app.converter.convert(ConversionRequest("てすと"))
        app.llmEngine.convertWithZenzCandidates("てすと")
        val times = List(2) { mutableListOf<Long>() }
        val results = List(2) { StringBuilder() }
        for (case in cases) {
            val context = case[2].takeLast(32)
            val runs: List<suspend () -> List<String>> = listOf(
                { app.converter.convert(ConversionRequest(case[3], precedingContext = context)).map { it.text } },
                { app.llmEngine.convertWithZenzCandidates(case[3], context, maxCandidates = 4) },
            )
            runs.forEachIndexed { index, run ->
                val start = System.nanoTime()
                val texts = run()
                times[index] += System.nanoTime() - start
                results[index].appendLine((listOf("${case[2]}|${case[3]}") + texts.take(10)).joinToString("\t"))
            }
        }
        listOf("keyvoice", "zenz").forEachIndexed { index, label ->
            app.filesDir.resolve("$label.tsv").writeText(results[index].toString())
            val sorted = times[index].sorted()
            Log.i("KVPROBE", "$label 中央値 ${sorted[sorted.size / 2] / 1e6}ms 95% ${sorted[sorted.size * 95 / 100] / 1e6}ms")
        }
    }
}
