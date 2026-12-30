package com.keyvoice.ime

/** 句読点を含む文字誤り率。保持するのは直前の行のみ。 */
internal object VoiceScore {
    fun distance(source: String, target: String): Int {
        val row = IntArray(target.length + 1) { it }
        source.forEachIndexed { i, a ->
            var diagonal = row[0]
            row[0] = i + 1
            target.forEachIndexed { j, b ->
                val previous = row[j + 1]
                row[j + 1] = minOf(previous + 1, row[j] + 1, diagonal + if (a == b) 0 else 1)
                diagonal = previous
            }
        }
        return row.last()
    }

    fun compare(reference: String, terms: String, raw: String, result: String) = buildString {
        if (reference.isNotBlank()) {
            val from = distance(reference, raw)
            val to = distance(reference, result)
            append(" • 文字誤り率 ${100 * from / reference.length}% → ${100 * to / reference.length}%")
            if (to > from) append("（整形で悪化）")
            if (raw != result && raw.length == result.length && raw.length == reference.length) {
                val correct = reference.indices.filter { reference[it] == raw[it] }
                if (correct.isNotEmpty()) {
                    val broken = correct.count { reference[it] != result[it] }
                    append(" • 正解文字の誤変更 $broken/${correct.size}")
                }
            }
        }
        val names = terms.split('、', ',').map(String::trim).filter(String::isNotEmpty).distinct()
        if (names.isNotEmpty()) append(" • 固有名詞 ${names.count { it in raw }} → ${names.count { it in result }}/${names.size}")
    }
}
