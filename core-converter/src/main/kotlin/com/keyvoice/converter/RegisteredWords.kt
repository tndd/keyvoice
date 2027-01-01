package com.keyvoice.converter

/** 個人辞書の語が、字の抜けや取り違えを含む読みのどこに当たるかを探す。 */
object RegisteredWords {
    /** 読みの文字範囲 [range] は [reading] の崩れた形。[cost] は崩れの大きさで、0 なら同じ読み。 */
    data class Match(val range: IntRange, val reading: String, val surface: String, val count: Int, val cost: Float)

    private const val MIN_LENGTH = 3

    // 読みの復元（llama_jni.cpp の RESTORE_ で始まる値と substitutionCost）と同じ重み。
    private const val MISSING = 5f
    private const val EXTRA = 6f
    private const val SIMILAR = 2.5f
    private const val NEAR = 5f
    private const val FAR = 9f

    private val rows = listOf(
        "あいうえお", "かきくけこ", "さしすせそ", "たちつてと", "なにぬねの",
        "はひふへほ", "まみむめも", "や ゆ よ", "らりるれろ", "わ   を",
    )

    private fun position(char: Char): Pair<Int, Int>? {
        val base = KanaUtils.toBaseKana(char.toString()).single()
        val row = rows.indexOfFirst { base in it }
        return if (row < 0 || base == ' ') null else row to rows[row].indexOf(base)
    }

    private fun substitution(a: Char, b: Char): Float {
        if (a == b) return 0f
        val x = position(a) ?: return FAR
        val y = position(b) ?: return FAR
        return if (x == y) SIMILAR else if (x.first == y.first || x.second == y.second) NEAR else FAR
    }

    /** 語ごとに最も近い1か所。[words] は読み・表記・選んだ回数の組。崩れが語の長さの半分を超えるものは含めない。 */
    fun find(text: String, words: List<Triple<String, String, Int>>): List<Match> = words.mapNotNull { (reading, surface, count) ->
        if (reading.length < MIN_LENGTH || !reading.all(KanaUtils::isKana)) null else closest(text, reading, surface, count)
    }.sortedBy { it.cost }

    private class Cell(val cost: Float, val edits: Int, val start: Int)

    private fun closest(text: String, reading: String, surface: String, count: Int): Match? {
        // 列 i は text の i 文字目まで。どこから始めてもよいので、最初の行の重みは 0。
        var row = Array(text.length + 1) { Cell(0f, 0, it) }
        for (char in reading) {
            val next = arrayOfNulls<Cell>(text.length + 1)
            for (i in 0..text.length) {
                var best = Cell(row[i].cost + MISSING, row[i].edits + 1, row[i].start)
                if (i > 0) {
                    val seen = text[i - 1]
                    val changed = if (seen == char) 0 else 1
                    val cost = if (KanaUtils.isKana(seen)) substitution(seen, char) else Float.MAX_VALUE
                    val previous = row[i - 1]
                    if (previous.cost + cost <= best.cost) best = Cell(previous.cost + cost, previous.edits + changed, previous.start)
                    val left = next[i - 1]!!
                    if (KanaUtils.isKana(seen) && left.cost + EXTRA < best.cost) best = Cell(left.cost + EXTRA, left.edits + 1, left.start)
                }
                next[i] = best
            }
            row = next.requireNoNulls()
        }
        val end = (1..text.length).minByOrNull { row[it].cost } ?: return null
        val cell = row[end]
        if (cell.start >= end || cell.edits > reading.length / 2) return null
        return Match(cell.start until end, reading, surface, count, cell.cost)
    }
}
