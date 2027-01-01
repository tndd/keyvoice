package com.keyvoice.converter

import com.keyvoice.converter.JapaneseReader.Companion.isKanji
import com.keyvoice.converter.JapaneseReader.Companion.toHiragana
import com.keyvoice.converter.JapaneseReader.Token

/** 変換候補の表記ゆれの判定と、食い違う箇所の抽出。 */
object CandidateText {
    /** 「でき／出来」「打合せ／打ち合わせ」のように、書き方だけが違う文なら true。 */
    fun isNotationVariant(a: List<Token>, b: List<Token>): Boolean {
        val pairs = matches(a.map { it.surface }, b.map { it.surface })
        var i = 0
        var j = 0
        for ((x, y) in pairs + (a.size to b.size)) {
            if (!sameWords(a.subList(i, x), b.subList(j, y))) return false
            i = x + 1
            j = y + 1
        }
        return true
    }

    /**
     * [a] の文字範囲 [range] を [replacement] にすると [b] の表記になる。
     * [homophone] は、読みが同じで漢字の使い方が違う語。
     */
    data class Change(val range: IntRange, val replacement: String, val homophone: Boolean)

    /** [a] と [b] で語が食い違う箇所。書き方だけの違いと、記号や空白だけの違いは含めない。 */
    fun changes(a: List<Token>, b: List<Token>): List<Change> {
        val pairs = matches(a.map { it.surface }, b.map { it.surface })
        val result = mutableListOf<Change>()
        var i = 0
        var j = 0
        var at = 0
        for ((x, y) in pairs + (a.size to b.size)) {
            val from = a.subList(i, x)
            val to = b.subList(j, y)
            val before = from.joinToString("") { it.surface }
            val after = to.joinToString("") { it.surface }
            if (before.any(Char::isLetterOrDigit) && after.any(Char::isLetterOrDigit) && !sameWords(from, to)) {
                val sameReading = from.joinToString("") { it.reading } == to.joinToString("") { it.reading }
                result += Change(at until at + before.length, after,
                    sameReading && before.any(::isKanji) && after.any(::isKanji))
            }
            at += before.length + (a.getOrNull(x)?.surface?.length ?: 0)
            i = x + 1
            j = y + 1
        }
        return result
    }

    private fun sameWords(a: List<Token>, b: List<Token>): Boolean {
        val left = a.joinToString("") { it.surface }
        val right = b.joinToString("") { it.surface }
        if (fold(left) == fold(right)) return true
        if (a.joinToString("") { it.reading } != b.joinToString("") { it.reading }) return false
        val leftKanji = left.filter(::isKanji)
        val rightKanji = right.filter(::isKanji)
        if (leftKanji == rightKanji) return true
        // 片方がかな書きの場合。名詞は同音語の区別が失われるためまとめない。
        return leftKanji.isEmpty() && b.none { it.independentNoun } ||
            rightKanji.isEmpty() && a.none { it.independentNoun }
    }

    private fun fold(text: String) = toHiragana(text).lowercase()

    /**
     * [text] のうち [others] のどれかと食い違う文字範囲。漢字は熟語の切れ目まで広げる。
     */
    fun differences(text: String, others: List<String>): List<IntRange> {
        val marked = BooleanArray(text.length)
        for (other in others) {
            if (other == text) continue
            val same = matches(text.toList(), other.toList()).map { it.first }.toSet()
            for (i in text.indices) if (i !in same) marked[i] = true
        }
        for (i in text.indices) {
            if (marked[i] && isKanji(text[i])) {
                var j = i - 1
                while (j >= 0 && isKanji(text[j])) marked[j--] = true
            }
        }
        for (i in text.indices.reversed()) {
            if (marked[i] && isKanji(text[i])) {
                var j = i + 1
                while (j < text.length && isKanji(text[j])) marked[j++] = true
            }
        }
        val ranges = mutableListOf<IntRange>()
        for (i in text.indices) {
            if (!marked[i]) continue
            val last = ranges.lastOrNull()
            if (last != null && last.last == i - 1) ranges[ranges.lastIndex] = last.first..i else ranges += i..i
        }
        return ranges
    }

    /** 最長共通部分列の対応位置。 */
    private fun <T> matches(a: List<T>, b: List<T>): List<Pair<Int, Int>> {
        val length = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            length[i][j] = if (a[i] == b[j]) length[i + 1][j + 1] + 1 else maxOf(length[i + 1][j], length[i][j + 1])
        }
        val result = mutableListOf<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> result += i++ to j++
                length[i + 1][j] >= length[i][j + 1] -> i++
                else -> j++
            }
        }
        return result
    }
}
