package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.converter.ConversionRequest
import com.keyvoice.ime.ime.CandidateCoordinator
import com.keyvoice.ime.ime.ImeUiState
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
     * 通常の変換、zenz 単独、両者が一致した候補を先頭にした結果を files/ の TSV に書き出す。
     */
    @Test fun convertsEvaluationCases() = runBlocking {
        val name = InstrumentationRegistry.getArguments().getString("conversionCases")
        assumeTrue(name != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val cases = app.filesDir.resolve(name!!).readLines().map { it.split('\t') }
        app.converter.convert(ConversionRequest("てすと"))
        app.llmEngine.convertWithZenzCandidates("てすと")
        val labels = listOf("keyvoice", "zenz", "merged")
        val results = labels.associateWith { StringBuilder() }
        // 読みの長さごとの zenz の所要時間。画面に出るまでは、これに打鍵の待ち時間が加わる。
        val times = mutableMapOf<String, MutableList<Long>>()
        for (case in cases) {
            val reading = case[3]
            val context = case[2].takeLast(32)
            val base = app.converter.convert(ConversionRequest(reading, precedingContext = context))
            val start = System.nanoTime()
            val texts = app.llmEngine.convertWithZenzCandidates(reading, context, maxCandidates = 4)
            val band = when { reading.length <= 8 -> "8字以下"; reading.length <= 20 -> "9〜20字"; else -> "21字以上" }
            times.getOrPut(band) { mutableListOf() } += System.nanoTime() - start
            val state = ImeUiState(composingKana = reading, candidates = base)
            val merged = CandidateCoordinator.merge(app.converter, state, reading, texts).candidates
            for ((label, list) in labels.zip(listOf(base.map { it.text }, texts, merged.map { it.text }))) {
                results.getValue(label).appendLine((listOf("${case[2]}|$reading") + list.take(10)).joinToString("\t"))
            }
        }
        for ((label, text) in results) app.filesDir.resolve("$label.tsv").writeText(text.toString())
        for ((band, list) in times) {
            val sorted = list.sorted().map { it / 1_000_000 }
            Log.i("KVPROBE", "$band ${sorted.size}件 中央値 ${sorted[sorted.size / 2]}ms 95% ${sorted[sorted.size * 95 / 100]}ms")
        }
    }

    /**
     * 文全体の候補の並べ方を比べる。`-e sentenceCases cases.tsv` で実行する。
     * ビーム探索の確率、文としての自然さ、両者の平均のそれぞれで、正解が1位・3位以内に入る割合を出す。
     */
    @Test fun ranksSentenceCandidates() = runBlocking {
        val name = InstrumentationRegistry.getArguments().getString("sentenceCases")
        assumeTrue(name != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val hits = sortedMapOf<String, IntArray>()
        for (case in app.filesDir.resolve(name!!).readLines().map { it.split('\t') }.filter { it[0].startsWith("ajimee") }) {
            val context = case[2].takeLast(32)
            val answers = case.drop(4).flatMap { it.split('\u241F', '\u001F') }.toSet()
            val found = app.llmEngine.convertSentenceCandidates(case[3], context)
            if (found.none { it.text in answers }) continue
            val natural = app.llmEngine.scoreTexts(context, found.map { it.text }).map { it ?: -999f }
            val orders = mapOf(
                "ビーム" to found.map { it.score }, "自然さ" to natural,
                "平均" to found.zip(natural) { a, b -> a.score + b },
            )
            for ((label, scores) in orders) {
                val rank = found.indices.sortedByDescending { scores[it] }.indexOfFirst { found[it].text in answers }
                val count = hits.getOrPut("${case[0]} $label") { IntArray(3) }
                count[0]++
                if (rank == 0) count[1]++
                if (rank < 3) count[2]++
            }
        }
        for ((label, n) in hits) Log.i("KVPROBE", "$label 正解を含む${n[0]}件 1位${n[1]} 3位以内${n[2]}")
    }
}
