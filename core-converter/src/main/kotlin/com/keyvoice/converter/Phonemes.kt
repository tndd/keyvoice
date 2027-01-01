package com.keyvoice.converter

/** かなを発音の並びに直して比べる。「こんごう」と「にほんご」のように、かなではずれる共通の音を拾える。 */
internal object Phonemes {
    private const val VOWELS = "aiueo"
    private const val LONG = ':'
    private const val STOP = 'Q'
    private const val NASAL = 'N'

    private val units: Map<Char, String> = buildMap {
        val rows = listOf(
            "あいうえお" to "", "かきくけこ" to "k", "さしすせそ" to "s", "たちつてと" to "t", "なにぬねの" to "n",
            "はひふへほ" to "h", "まみむめも" to "m", "や ゆ よ" to "y", "らりるれろ" to "r", "がぎぐげご" to "g",
            "ざじずぜぞ" to "z", "だぢづでど" to "d", "ばびぶべぼ" to "b", "ぱぴぷぺぽ" to "p",
        )
        for ((row, consonant) in rows) row.forEachIndexed { i, kana -> if (kana != ' ') put(kana, consonant + VOWELS[i]) }
        // S=sh, C=ch, c=ts, j=じ
        putAll(mapOf('し' to "Si", 'ち' to "Ci", 'つ' to "cu", 'じ' to "ji", 'ぢ' to "ji", 'ふ' to "fu",
            'わ' to "wa", 'を' to "o", 'ん' to "$NASAL", 'っ' to "$STOP"))
    }

    fun of(kana: String): String = buildString {
        fun dropVowel() { if (isNotEmpty() && last() in VOWELS) setLength(length - 1) }
        for (char in kana) {
            val last = lastOrNull()
            when {
                char in "ゃゅょ" -> {
                    dropVowel()
                    if (isNotEmpty() && last() !in "SCj") append('y')
                    append("auo"["ゃゅょ".indexOf(char)])
                }
                char in "ぁぃぅぇぉ" -> {
                    dropVowel()
                    append(VOWELS["ぁぃぅぇぉ".indexOf(char)])
                }
                char == 'ー' || char == 'う' && (last == 'o' || last == 'u') || char == 'い' && last == 'e' -> append(LONG)
                else -> append(units[char] ?: char.toString())
            }
        }
    }

    /** 聞き分けにくい子音の組。 */
    private val close = listOf("kg", "sz", "Sj", "td", "Cj", "hbp", "nm", "mb", "rd", "nN", "SsC", "ctsC", "hkf", "yi", "wu")

    private fun substitution(a: Char, b: Char): Float = when {
        a == b -> 0f
        a in VOWELS && b in VOWELS -> 0.6f
        a in VOWELS != b in VOWELS -> 1.2f
        close.any { a in it && b in it } -> 0.4f
        else -> 0.7f
    }

    private fun gap(a: Char): Float = if (a == LONG || a == STOP) 0.35f else if (a == NASAL) 0.6f else 0.7f

    private const val SYMBOLS = 128
    private val costs = FloatArray(SYMBOLS * SYMBOLS) { substitution((it / SYMBOLS).toChar(), (it % SYMBOLS).toChar()) }

    private fun cost(a: Char, b: Char) =
        if (a.code < SYMBOLS && b.code < SYMBOLS) costs[a.code * SYMBOLS + b.code] else substitution(a, b)

    /** 発音の並び（[of] の結果）どうしの違い。0 なら同じ。 */
    fun distance(a: String, b: String): Float {
        var row = FloatArray(b.length + 1)
        for (j in b.indices) row[j + 1] = row[j] + gap(b[j])
        var next = FloatArray(b.length + 1)
        for (x in a) {
            next[0] = row[0] + gap(x)
            for (j in b.indices) next[j + 1] = minOf(row[j] + cost(x, b[j]), row[j + 1] + gap(x), next[j] + gap(b[j]))
            row = next.also { next = row }
        }
        return row[b.length] / maxOf(a.length, b.length, 1)
    }
}
