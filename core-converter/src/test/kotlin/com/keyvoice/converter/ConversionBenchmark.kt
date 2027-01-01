package com.keyvoice.converter

import java.io.File

/** scripts/conversion-eval の評価文を変換して TSV に書き出す。`./gradlew :core-converter:conversionBenchmark` で動かす。 */
fun main(args: Array<String>) {
    val cases = File(args[0]).readLines().map { it.split('\t') }
    val converter = KanaKanjiConverter()
    repeat(2) { cases.take(200).forEach { converter.convert(ConversionRequest(it[3])) } }
    val times = ArrayList<Long>()
    val lines = cases.distinctBy { it[2] to it[3] }.map { case ->
        val request = ConversionRequest(reading = case[3], precedingContext = case[2].takeLast(32))
        val started = System.nanoTime()
        val result = converter.convert(request)
        times += System.nanoTime() - started
        (listOf("${case[2]}|${case[3]}") + result.take(10).map { it.text }).joinToString("\t")
    }
    File(args[1]).apply { parentFile.mkdirs() }.writeText(lines.joinToString("\n", postfix = "\n"))
    times.sort()
    println("変換時間 中央値 %.2fms 95%% %.2fms 最大 %.2fms".format(
        times[times.size / 2] / 1e6, times[times.size * 95 / 100] / 1e6, times.last() / 1e6))
}
